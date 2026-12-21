package com.lmerynda.shoppinglist.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.lmerynda.shoppinglist.ShoppingApp
import com.lmerynda.shoppinglist.db.AppDatabase
import com.lmerynda.shoppinglist.db.Kv
import com.lmerynda.shoppinglist.db.KvEntity
import com.lmerynda.shoppinglist.db.SyncTrigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import java.io.IOException
import com.lmerynda.shoppinglist.domain.ScannedItem
import com.lmerynda.shoppinglist.scan.scanHistoryDir
import com.lmerynda.shoppinglist.scan.scanPhotoDir
import java.util.concurrent.TimeUnit

/**
 * Keeps Room and the server converging (docs/native-app-plan.md, "Sync protocol"). Room stays the source of truth:
 * nothing here blocks the UI, and a failure only delays sync. Does nothing until an account is signed in.
 */
class SyncEngine(
    private val context: Context,
    private val db: AppDatabase,
    private val api: SyncApi,
) : SyncTrigger {
    private val dao = db.dao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val runLock = Mutex()
    private var socket: WebSocket? = null
    private var live = false
    private var socketFailures = 0

    init {
        scope.launch { loop() }
    }

    /** A local edit: sync now, and let WorkManager finish the job if the app closes first. */
    override fun localChange() {
        requestSync()
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .build(),
        )
    }

    fun requestSync() {
        wake.trySend(Unit)
    }

    /** The app came to the foreground: sync, and keep a live channel open while it stays there. */
    fun onForeground() {
        foreground = true
        startLive()
    }

    fun onBackground() {
        foreground = false
        stopLive()
    }

    @Volatile private var foreground = false

    private fun startLive() {
        live = true
        requestSync()
        scope.launch { openSocket() }
    }

    private fun stopLive() {
        live = false
        socket?.close(1000, null)
        socket = null
    }

    /** False while the server can't be reached (no network, or the last sync failed to connect). */
    val reachable = MutableStateFlow(true)

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            requestSync()
            if (live && socket == null) scope.launch { openSocket() }
        }

        override fun onLost(network: Network) {
            reachable.value = false
        }
    }

    fun watchNetwork() {
        context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networkCallback)
    }

    private suspend fun loop() {
        var failures = 0
        while (true) {
            if (failures == 0) wake.receive() else withTimeoutOrNull(backoffMillis(failures)) { wake.receive() }
            failures = when (syncOnce()) {
                Outcome.DONE, Outcome.IDLE -> 0
                Outcome.RETRY -> failures + 1
            }
        }
    }

    enum class Outcome { DONE, IDLE, RETRY }

    /** One full round: share settings, push until nothing is dirty, pull until the feed is empty. */
    suspend fun syncOnce(): Outcome = runLock.withLock {
        val token = dao.kv(Kv.TOKEN) ?: return Outcome.IDLE
        if (dao.kv(Kv.SESSION_LOST) != null) return Outcome.IDLE
        try {
            pushShareSettings(token)
            push(token)
            pull(token)
            reachable.value = true
            Outcome.DONE
        } catch (error: HttpError) {
            if (error.status == 401) {
                dao.putKv(KvEntity(Kv.SESSION_LOST, "1"))
                stopLive()
                Outcome.IDLE
            } else {
                Log.w(TAG, "sync refused: ${error.status} ${error.message}")
                // The server isn't serving us: a partner's changes aren't arriving either.
                if (error.status >= 500) reachable.value = false
                Outcome.RETRY
            }
        } catch (error: IOException) {
            Log.i(TAG, "sync deferred: ${error.message}")
            reachable.value = false
            Outcome.RETRY
        }
    }

    /**
     * Default sharing both ways: a local edit is sent; otherwise the account's current defaults are fetched, so a change
     * made on the web (someone removed) reaches this phone before it shares a new list with them. A refused local edit
     * is left as it is for the user to correct.
     */
    private suspend fun pushShareSettings(token: String) {
        if (dao.kv(Kv.SHARES_DIRTY) == null) {
            // Every sync would otherwise GET them, once per live update too; a minute old is fresh enough here, and
            // the New list dialog asks for a fresh copy itself (refreshShareSettings).
            if (System.currentTimeMillis() - sharesFetchedAt < 60_000) return
            fetchShareSettings(token)
            return
        }
        val sent = dao.kv(Kv.SHARE_EMAILS).orEmpty()
        val saved = try {
            api.putShareSettings(token, parseEmails(sent))
        } catch (refused: HttpError) {
            if (refused.status != 400) throw refused
            // The server won't take this list of people. Say so in Settings and go on with lists and items; trying
            // again would fail the same way until the user edits it.
            db.withTransaction {
                if (dao.kv(Kv.SHARE_EMAILS).orEmpty() == sent) {
                    dao.putKv(KvEntity(Kv.SHARES_REJECTED, "1"))
                    dao.deleteKv(Kv.SHARES_DIRTY)
                }
            }
            return
        }
        db.withTransaction {
            // An edit made meanwhile stays dirty for the next round.
            if (dao.kv(Kv.SHARE_EMAILS).orEmpty() == sent) {
                dao.putKv(KvEntity(Kv.SHARE_EMAILS, JSONArray(saved).toString()))
                dao.deleteKv(Kv.SHARES_DIRTY)
            }
        }
    }

    @Volatile private var sharesFetchedAt = 0L

    /** This install's device id, made on first use (sign-out clears it with the rest; a new one is fine). */
    private suspend fun deviceId(): String = db.withTransaction {
        dao.kv(Kv.DEVICE_ID) ?: java.util.UUID.randomUUID().toString().also { dao.putKv(KvEntity(Kv.DEVICE_ID, it)) }
    }

    private suspend fun fetchShareSettings(token: String, limitMillis: Long? = null) {
        if (dao.kv(Kv.SHARES_REJECTED) != null) return
        val emails = if (limitMillis == null) api.getShareSettings(token) else api.getShareSettingsQuickly(token, limitMillis)
        val current = JSONArray(emails).toString()
        db.withTransaction {
            if (dao.kv(Kv.SHARES_DIRTY) == null && dao.kv(Kv.SHARES_REJECTED) == null) dao.putKv(KvEntity(Kv.SHARE_EMAILS, current))
        }
        sharesFetchedAt = System.currentTimeMillis()
    }

    /**
     * Fetches default sharing now (the New list dialog, so a list isn't shared with someone removed on the web a moment
     * ago). Offline, or with a local edit waiting, the phone's copy stands. Returns whether the copy is fresh from the
     * server (false: the phone's saved copy stands).
     */
    suspend fun refreshShareSettings(): Boolean {
        val token = dao.kv(Kv.TOKEN) ?: return true
        if (dao.kv(Kv.SESSION_LOST) != null || dao.kv(Kv.SHARES_DIRTY) != null) return false
        try {
            // A shopper waits on this; weak signal must not hold Create for a 20-second read timeout.
            withContext(Dispatchers.IO) { fetchShareSettings(token, limitMillis = 2_000) }
            return true
        } catch (offline: IOException) {
            Log.i(TAG, "share settings not refreshed: ${offline.message}")
        } catch (refused: HttpError) {
            Log.i(TAG, "share settings not refreshed: ${refused.status}")
        }
        return false
    }

    /**
     * Better scan of a list photo (a JPEG) on the server. Null when there is no usable session (signed out, or sync
     * paused until the shopper signs in again). A 401 pauses sync the way a sync round would.
     */
    suspend fun scanPhoto(jpeg: ByteArray): List<ScannedItem>? {
        val token = dao.kv(Kv.TOKEN) ?: return null
        if (dao.kv(Kv.SESSION_LOST) != null) return null
        try {
            return withContext(Dispatchers.IO) { api.scanPhoto(token, jpeg) }
        } catch (error: HttpError) {
            if (error.status == 401) {
                dao.putKv(KvEntity(Kv.SESSION_LOST, "1"))
                stopLive()
            }
            throw error
        }
    }

    private suspend fun push(token: String) {
        repeat(MAX_ROUNDS) {
            val lists = dao.dirtyLists(BATCH)
            val items = dao.dirtyItems(BATCH)
            if (lists.isEmpty() && items.isEmpty()) return
            val sentListRevs = lists.associate { it.id to it.localRev }
            val sentItemRevs = items.associate { it.id to it.localRev }
            val answer = api.push(token, deviceId(), lists.map { it.toPush() }, items.map { it.toPush() })
            db.withTransaction {
                for (entry in answer.lists) {
                    val local = dao.list(entry.id)
                    val row = (entry as? Answer.Row)?.row
                    when (afterPush(sentListRevs.getValue(entry.id), local?.localRev, entry is Answer.Gone, row?.deleted == true)) {
                        Apply.KEEP_LOCAL -> Unit
                        Apply.DELETE -> deleteListLocally(entry.id)
                        Apply.REPLACE -> dao.upsertList(row!!.toEntity(local!!.localRev))
                    }
                }
                for (entry in answer.items) {
                    val local = dao.item(entry.id)
                    val row = (entry as? Answer.Row)?.row
                    when (afterPush(sentItemRevs.getValue(entry.id), local?.localRev, entry is Answer.Gone, row?.deleted == true)) {
                        Apply.KEEP_LOCAL -> Unit
                        Apply.DELETE -> dao.deleteItemRow(entry.id)
                        Apply.REPLACE -> dao.upsertItem(row!!.toEntity(local!!.localRev))
                    }
                }
            }
        }
    }

    private suspend fun pull(token: String) {
        repeat(MAX_ROUNDS) {
            val since = dao.kv(Kv.CURSOR)?.toLongOrNull() ?: 0L
            val changes = api.changes(token, since, BATCH)
            db.withTransaction {
                for (list in changes.lists) {
                    val local = dao.list(list.id)
                    when (afterPull(local?.dirty == true, list.deleted)) {
                        Apply.KEEP_LOCAL -> Unit
                        Apply.DELETE -> deleteListLocally(list.id)
                        Apply.REPLACE -> dao.upsertList(list.toEntity(local?.localRev ?: 0))
                    }
                }
                for (item in changes.items) {
                    val local = dao.item(item.id)
                    when (afterPull(local?.dirty == true, item.deleted)) {
                        Apply.KEEP_LOCAL -> Unit
                        Apply.DELETE -> dao.deleteItemRow(item.id)
                        Apply.REPLACE -> dao.upsertItem(item.toEntity(local?.localRev ?: 0))
                    }
                }
                dao.putKv(KvEntity(Kv.CURSOR, changes.cursor.toString()))
            }
            if (!changes.hasMore) return
        }
    }

    private suspend fun deleteListLocally(listId: String) {
        dao.deleteItemsOfList(listId)
        dao.deleteListRow(listId)
    }

    private suspend fun openSocket() {
        if (!live || socket != null) return
        val token = dao.kv(Kv.TOKEN) ?: return
        if (dao.kv(Kv.SESSION_LOST) != null) return
        val request = Request.Builder().url(api.webSocketUrl(token)).build()
        socket = api.http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socketFailures = 0
                // Anything missed while disconnected.
                requestSync()
            }

            override fun onMessage(webSocket: WebSocket, text: String) = requestSync()

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = reconnect(webSocket)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = reconnect(webSocket)
        })
    }

    private fun reconnect(closed: WebSocket) {
        if (socket !== closed) return
        socket = null
        if (!live) return
        socketFailures += 1
        // Live updates stopped: a sync now finds out whether the server is still there (and says so if not).
        requestSync()
        scope.launch {
            delay(backoffMillis(socketFailures))
            openSocket()
        }
    }

    // Account

    /** Stores a fresh sign-in. Another account's data is dropped first; this device's own lists become the account's. */
    suspend fun signIn(signedIn: SignedIn) {
        val account = signedIn.account
        db.withTransaction {
            val previous = dao.kv(Kv.USER_ID)?.toLongOrNull()
            if (previous != null && previous != account.userId) clearAccountData()
            dao.putKv(KvEntity(Kv.TOKEN, signedIn.token))
            dao.putKv(KvEntity(Kv.USER_ID, account.userId.toString()))
            dao.putKv(KvEntity(Kv.DISPLAY_NAME, account.displayName))
            dao.putKv(KvEntity(Kv.EMAIL, account.email))
            if (dao.kv(Kv.SHARES_DIRTY) == null) dao.putKv(KvEntity(Kv.SHARE_EMAILS, JSONArray(account.defaultShareEmails).toString()))
            dao.deleteKv(Kv.SESSION_LOST)
        }
        startLiveIfForeground()
        requestSync()
    }

    /** Clears the device back to a fresh, account-less state (the theme stays). */
    suspend fun signOut() {
        stopLive()
        runLock.withLock { db.withTransaction { clearAccountData() } }
    }

    private suspend fun clearAccountData() {
        dao.deleteAllItems()
        dao.deleteAllLists()
        dao.deleteAllItemHistory()
        dao.deleteKvExcept(Kv.THEME)
        scanPhotoDir(context).deleteRecursively()
        scanHistoryDir(context).deleteRecursively()
    }

    private fun startLiveIfForeground() {
        if (foreground) startLive()
    }

    companion object {
        private const val TAG = "SyncEngine"
        private const val WORK_NAME = "sync"
        private const val BATCH = 500
        private const val MAX_ROUNDS = 50

        fun parseEmails(json: String): List<String> =
            if (json.isEmpty()) emptyList() else JSONArray(json).let { array -> (0 until array.length()).map { array.getString(it) } }
    }
}

/** Finishes a sync after the app was closed; retried by WorkManager while the server can't be reached. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when ((applicationContext as ShoppingApp).sync.syncOnce()) {
        SyncEngine.Outcome.RETRY -> Result.retry()
        else -> Result.success()
    }
}
