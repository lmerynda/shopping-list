package com.lmerynda.shoppinglist.sync

import org.json.JSONArray
import com.lmerynda.shoppinglist.db.ItemEntity
import com.lmerynda.shoppinglist.db.ListEntity

/** What to do with a local row when the server's version of it arrives. */
enum class Apply { KEEP_LOCAL, DELETE, REPLACE }

/**
 * The server answered a push for a row sent at [sentRev]. [localRev] is the row's localRev now (null: the row is
 * no longer on the device). Gone always wins; otherwise an edit made while the request was in flight is kept and
 * pushed next round.
 */
fun afterPush(sentRev: Long, localRev: Long?, gone: Boolean, deleted: Boolean): Apply = when {
    localRev == null -> Apply.KEEP_LOCAL
    gone -> Apply.DELETE
    localRev != sentRev -> Apply.KEEP_LOCAL
    deleted -> Apply.DELETE
    else -> Apply.REPLACE
}

/** A row from the changes feed. A pending local change is pushed first and the server decides; tombstones delete. */
fun afterPull(localDirty: Boolean, deleted: Boolean): Apply = when {
    localDirty -> Apply.KEEP_LOCAL
    deleted -> Apply.DELETE
    else -> Apply.REPLACE
}

/** Who it is shared with comes from the server, so it is right for lists made anywhere (empty for a member). */
fun RemoteList.toEntity(localRev: Long) = ListEntity(
    id, name, ownerId, ownerName, createdAt, deleted = false, dirty = false, localRev = localRev,
    sharedWith = JSONArray(shareEmails).toString(),
)

fun RemoteItem.toEntity(localRev: Long) = ItemEntity(
    id = id, listId = listId, name = name, normalizedName = normalizedName, categoryKey = categoryKey, status = status,
    createdAt = createdAt, updatedAt = updatedAt, completedAt = completedAt, deleted = false, dirty = false, localRev = localRev,
)

// Only addresses the server accepts: one it refuses would fail the whole push.
// Snapshots come from default sharing, capped at 20 on both sides, so the cap only guards data from before it.
fun ListEntity.toPush() =
    PushList(id, name, createdAt, deleted, SyncEngine.parseEmails(sharedWith).filter(::isPlausibleEmail).take(MAX_SHARE_EMAILS))

fun ItemEntity.toPush() = PushItem(id, listId, name, status, createdAt, updatedAt, completedAt, rev = localRev)

/** Default sharing emails the way the server stores them: trimmed, lower-case, unique, sorted. */
fun normalizeShareEmails(emails: List<String>): List<String> =
    emails.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().sorted()

/**
 * zod's email pattern (`z.email()` on the server, zod 4.6), so the app accepts exactly what the server will: an address
 * the server refuses would otherwise sit in default sharing and fail every sync. SyncMergeTest checks the same cases.
 */
private val EMAIL = Regex("^(?:[A-Za-z0-9_'+\\-]+\\.)*[A-Za-z0-9_'+\\-]*[A-Za-z0-9_+-]@(?:[A-Za-z0-9][A-Za-z0-9\\-]*\\.)+[A-Za-z]{2,}$")

/** The server's limits: 254 characters an address, 20 people in default sharing. */
const val MAX_EMAIL_LENGTH = 254
const val MAX_SHARE_EMAILS = 20

fun isPlausibleEmail(email: String) = email.trim().let { it.length <= MAX_EMAIL_LENGTH && EMAIL.matches(it) }

/** Backoff after a failed sync: 1 s doubling, capped at 30 s. */
fun backoffMillis(failures: Int): Long = if (failures <= 0) 0 else minOf(30_000L, 1_000L shl minOf(failures - 1, 5))
