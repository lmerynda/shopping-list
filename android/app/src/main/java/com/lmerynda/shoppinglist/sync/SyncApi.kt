package com.lmerynda.shoppinglist.sync

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import com.lmerynda.shoppinglist.domain.SCAN_QUANTITY_MAX
import com.lmerynda.shoppinglist.domain.ScannedItem
import com.lmerynda.shoppinglist.domain.validItemName
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A list as the server knows it (docs/native-app-plan.md, "Sync protocol"). */
data class RemoteList(
    val id: String,
    val name: String,
    val ownerId: Long,
    val ownerName: String,
    val createdAt: String,
    val deleted: Boolean,
    /** Who the list is shared with; the server tells only the owner ([] for members). */
    val shareEmails: List<String>,
)

data class RemoteItem(
    val id: String,
    val listId: String,
    val name: String,
    val normalizedName: String,
    val categoryKey: String,
    val status: String,
    val createdAt: String,
    val updatedAt: String,
    val completedAt: String?,
    val deleted: Boolean,
)

/** One row of a push answer: the server's current row, or gone (it doesn't exist or the account can't see it). */
sealed interface Answer<out T> {
    val id: String
    data class Row<T>(override val id: String, val row: T) : Answer<T>
    data class Gone(override val id: String) : Answer<Nothing>
}

data class PushList(val id: String, val name: String, val createdAt: String, val deleted: Boolean, val shareEmails: List<String>)
data class PushItem(
    val id: String,
    val listId: String,
    val name: String,
    val status: String,
    val createdAt: String,
    val updatedAt: String,
    val completedAt: String?,
    /** This device's revision of the item (its localRev): with the device id it names the edit, so a retry is a no-op. */
    val rev: Long,
)

data class PushAnswer(val lists: List<Answer<RemoteList>>, val items: List<Answer<RemoteItem>>)
data class Changes(val cursor: Long, val hasMore: Boolean, val lists: List<RemoteList>, val items: List<RemoteItem>)
data class Account(val userId: Long, val email: String, val displayName: String, val defaultShareEmails: List<String>)
data class SignedIn(val token: String, val account: Account)

class HttpError(val status: Int, message: String) : IOException(message)

/** The backend's REST API. Every call blocks; run it off the main thread. */
class SyncApi(private val baseUrl: String, val http: OkHttpClient = defaultClient()) {

    /** Signs in with a Google ID token (issued for the app's web client id); the server checks it with Google. */
    fun googleSignIn(idToken: String): SignedIn =
        call("POST", "/api/auth/google", null, JSONObject().put("idToken", idToken), read = ::parseSignedIn)

    /** The local stack's test sign-in (dev builds only: production has no test routes). */
    fun testSignIn(email: String, displayName: String): SignedIn =
        call("POST", "/api/test/login", null, JSONObject().put("email", email).put("displayName", displayName), read = ::parseSignedIn)

    fun session(token: String): Account = call("GET", "/api/session", token, null, read = ::parseAccount)

    fun getShareSettings(token: String): List<String> =
        call("GET", "/api/share-settings", token, null) { it.getJSONArray("emails").strings() }

    /**
     * The same, giving up after [limitMillis] in all (connect, a stalled server, the read): the New list dialog waits on
     * it. A coroutine timeout can't stop OkHttp's blocking call, so the cap is on the call; it throws an IOException.
     */
    fun getShareSettingsQuickly(token: String, limitMillis: Long): List<String> =
        call("GET", "/api/share-settings", token, null, http.newBuilder().callTimeout(limitMillis, TimeUnit.MILLISECONDS).build()) {
            it.getJSONArray("emails").strings()
        }

    fun putShareSettings(token: String, emails: List<String>): List<String> {
        return call("PUT", "/api/share-settings", token, JSONObject().put("emails", JSONArray(emails))) { it.getJSONArray("emails").strings() }
    }

    fun push(token: String, deviceId: String, lists: List<PushList>, items: List<PushItem>): PushAnswer {
        val body = JSONObject()
            .put("deviceId", deviceId)
            .put(
                "lists",
                JSONArray(
                    lists.map {
                        JSONObject().put("id", it.id).put("name", it.name).put("createdAt", it.createdAt).put("deleted", it.deleted)
                            .put("shareEmails", JSONArray(it.shareEmails))
                    },
                ),
            )
            .put("items", JSONArray(items.map {
                JSONObject().put("id", it.id).put("listId", it.listId).put("name", it.name).put("status", it.status)
                    .put("createdAt", it.createdAt).put("updatedAt", it.updatedAt).put("completedAt", it.completedAt ?: JSONObject.NULL)
                    .put("rev", it.rev)
            }))
        return call("POST", "/api/sync/push", token, body, read = ::parsePushAnswer)
    }

    fun changes(token: String, since: Long, limit: Int = 500): Changes =
        call("GET", "/api/sync/changes?since=$since&limit=$limit", token, null, read = ::parseChanges)

    /**
     * Better scan: the server reads the photo (a JPEG) with Claude and returns its items. A model takes a while with a
     * photo, so this call waits longer than the others.
     */
    fun scanPhoto(token: String, jpeg: ByteArray): List<ScannedItem> =
        send("POST", "/api/scan", token, jpeg.toRequestBody(JPEG), http.newBuilder().readTimeout(90, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS).build(), ::parseScanAnswer)

    fun webSocketUrl(token: String) = baseUrl.replaceFirst("http", "ws") + "/ws?token=" + token

    /**
     * Sends the request and reads the answer with [read]. An answer that isn't what the API sends (not JSON, a field
     * missing: a proxy or captive portal) is an IOException like a network failure, so the callers' offline and retry
     * paths handle it instead of the app crashing on a JSONException.
     */
    private fun <T> call(
        method: String,
        path: String,
        token: String?,
        body: JSONObject?,
        client: OkHttpClient = http,
        read: (JSONObject) -> T,
    ): T = send(method, path, token, body?.toString()?.toRequestBody(JSON), client, read)

    private fun <T> send(
        method: String,
        path: String,
        token: String?,
        body: RequestBody?,
        client: OkHttpClient,
        read: (JSONObject) -> T,
    ): T {
        val request = Request.Builder().url(baseUrl + path).apply {
            token?.let { header("Authorization", "Bearer $it") }
            method(method, body)
        }.build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(text).opt("error")?.toString() }.getOrNull() ?: "Request failed"
                throw HttpError(response.code, message)
            }
            try {
                return read(if (text.isEmpty()) JSONObject() else JSONObject(text))
            } catch (unexpected: JSONException) {
                throw IOException("Unexpected answer from the server for $method $path", unexpected)
            }
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        private val JPEG = "image/jpeg".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()

        /** The items of a better scan; a row with no usable name is skipped, the quantity kept to 1-99. */
        fun parseScanAnswer(json: JSONObject): List<ScannedItem> = json.getJSONArray("items").objects().mapNotNull { item ->
            validItemName(item.getString("name"))?.let { ScannedItem(it, item.getInt("quantity").coerceIn(1, SCAN_QUANTITY_MAX)) }
        }

        fun parseSignedIn(answer: JSONObject) = SignedIn(answer.getString("token"), parseAccount(answer.getJSONObject("session")))

        fun parseAccount(session: JSONObject): Account {
            val user = session.getJSONObject("user")
            return Account(user.getLong("id"), user.getString("email"), user.getString("displayName"), session.getJSONArray("defaultShareEmails").strings())
        }

        fun parseList(json: JSONObject) = RemoteList(
            id = json.getString("id"),
            name = json.getString("name"),
            ownerId = json.getLong("ownerId"),
            ownerName = json.getString("ownerName"),
            createdAt = json.getString("createdAt"),
            deleted = json.getBoolean("deleted"),
            shareEmails = json.getJSONArray("shareEmails").strings(),
        )

        fun parseItem(json: JSONObject) = RemoteItem(
            id = json.getString("id"),
            listId = json.getString("listId"),
            name = json.getString("name"),
            normalizedName = json.getString("normalizedName"),
            categoryKey = json.getString("categoryKey"),
            status = json.getString("status"),
            createdAt = json.getString("createdAt"),
            updatedAt = json.getString("updatedAt"),
            completedAt = if (json.isNull("completedAt")) null else json.getString("completedAt"),
            deleted = json.getBoolean("deleted"),
        )

        fun parsePushAnswer(json: JSONObject) = PushAnswer(
            lists = json.getJSONArray("lists").objects().map { answer(it, ::parseList) },
            items = json.getJSONArray("items").objects().map { answer(it, ::parseItem) },
        )

        fun parseChanges(json: JSONObject) = Changes(
            cursor = json.getLong("cursor"),
            hasMore = json.getBoolean("hasMore"),
            lists = json.getJSONArray("lists").objects().map(::parseList),
            items = json.getJSONArray("items").objects().map(::parseItem),
        )

        private fun <T> answer(json: JSONObject, parse: (JSONObject) -> T): Answer<T> =
            if (json.optBoolean("gone")) Answer.Gone(json.getString("id")) else Answer.Row(json.getString("id"), parse(json))

        private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
        private fun JSONArray.strings() = (0 until length()).map { getString(it) }
    }
}
