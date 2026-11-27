package com.lmerynda.shoppinglist.sync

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

fun RemoteList.toEntity(localRev: Long) =
    ListEntity(id, name, ownerId, ownerName, createdAt, deleted = false, dirty = false, localRev = localRev, sharedWith = "[]")

fun RemoteItem.toEntity(localRev: Long) = ItemEntity(
    id = id, listId = listId, name = name, normalizedName = normalizedName, categoryKey = categoryKey, status = status,
    createdAt = createdAt, updatedAt = updatedAt, completedAt = completedAt, deleted = false, dirty = false, localRev = localRev,
)

fun ListEntity.toPush() = PushList(id, name, createdAt, deleted, SyncEngine.parseEmails(sharedWith))

fun ItemEntity.toPush() = PushItem(id, listId, name, status, createdAt, updatedAt, completedAt)

/** Default sharing emails the way the server stores them: trimmed, lower-case, unique, sorted. */
fun normalizeShareEmails(emails: List<String>): List<String> =
    emails.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().sorted()

private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

fun isPlausibleEmail(email: String) = EMAIL.matches(email.trim())

/** Backoff after a failed sync: 1 s doubling, capped at 30 s. */
fun backoffMillis(failures: Int): Long = if (failures <= 0) 0 else minOf(30_000L, 1_000L shl minOf(failures - 1, 5))
