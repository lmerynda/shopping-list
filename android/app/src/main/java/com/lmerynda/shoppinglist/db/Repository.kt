package com.lmerynda.shoppinglist.db

import androidx.room.withTransaction
import com.lmerynda.shoppinglist.domain.DictionaryEntry
import com.lmerynda.shoppinglist.domain.HistoryRow
import com.lmerynda.shoppinglist.domain.inferDefaultCategory
import com.lmerynda.shoppinglist.domain.isoTimestamp
import com.lmerynda.shoppinglist.domain.normalizeItemName
import com.lmerynda.shoppinglist.domain.respellDictionary
import com.lmerynda.shoppinglist.domain.spellItemName
import com.lmerynda.shoppinglist.domain.validItemName
import com.lmerynda.shoppinglist.domain.validListName
import com.lmerynda.shoppinglist.sync.SyncEngine
import com.lmerynda.shoppinglist.sync.normalizeShareEmails
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.util.UUID

/** Told about every local edit. The sync engine replaces [NoSync]. */
fun interface SyncTrigger {
    fun localChange()
}

object NoSync : SyncTrigger {
    override fun localChange() = Unit
}

/** A list is mine when it was made on this device without an account, or the account owns it. */
fun isMine(ownerId: Long?, accountUserId: Long?): Boolean = ownerId == null || ownerId == accountUserId

/**
 * Every user action is one Room transaction that marks the row dirty and bumps its localRev, followed by a
 * [SyncTrigger] poke. Nothing here touches the network.
 */
class Repository(
    private val db: AppDatabase,
    private val sync: SyncTrigger = NoSync,
    private val now: () -> Instant = Instant::now,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val dao = db.dao()

    val listSummaries: Flow<List<ListSummary>> = dao.observeListSummaries()
    val history: Flow<List<HistoryRow>> = dao.observeHistory().map { rows ->
        rows.map { HistoryRow(it.listId, it.name, it.normalizedName, it.updatedAt) }
    }
    val dictionary: Flow<List<DictionaryEntry>> = dao.observeItemHistory().map { entries ->
        entries.map { DictionaryEntry(it.displayName, it.normalizedName, it.useCount, it.lastUsedAt) }
    }
    val accountUserId: Flow<Long?> = dao.observeKv(Kv.USER_ID).map { it?.toLongOrNull() }
    val displayName: Flow<String?> = dao.observeKv(Kv.DISPLAY_NAME)
    val email: Flow<String?> = dao.observeKv(Kv.EMAIL)
    val theme: Flow<String?> = dao.observeKv(Kv.THEME)
    val sessionLost: Flow<Boolean> = dao.observeKv(Kv.SESSION_LOST).map { it != null }
    val shareEmails: Flow<List<String>> = dao.observeKv(Kv.SHARE_EMAILS).map { SyncEngine.parseEmails(it.orEmpty()) }
    val unsyncedCount: Flow<Int> = dao.observeUnsyncedCount()
    val sharesRejected: Flow<Boolean> = dao.observeKv(Kv.SHARES_REJECTED).map { it != null }

    /** Default sharing for new lists; kept locally and sent before the next push (works offline). */
    suspend fun setShareEmails(emails: List<String>) {
        db.withTransaction {
            dao.putKv(KvEntity(Kv.SHARE_EMAILS, JSONArray(normalizeShareEmails(emails)).toString()))
            dao.putKv(KvEntity(Kv.SHARES_DIRTY, "1"))
            dao.deleteKv(Kv.SHARES_REJECTED)
        }
        sync.localChange()
    }

    fun list(id: String): Flow<ListEntity?> = dao.observeList(id)
    fun items(listId: String): Flow<List<ItemEntity>> = dao.observeItems(listId)

    /** Returns the new list's id, or null when the name is empty or too long. */
    /** [sharedWith]: who it is shared with, as the New list dialog showed it (empty when signed out). */
    suspend fun createList(name: String, sharedWith: List<String>): String? {
        val trimmed = validListName(name) ?: return null
        val id = newId()
        db.withTransaction {
            // Shared with exactly the people the dialog named, even if defaults change before the list reaches the server.
            dao.insertList(
                ListEntity(
                    id, trimmed, null, null, isoTimestamp(now()), deleted = false, dirty = true, localRev = 1,
                    sharedWith = JSONArray(normalizeShareEmails(sharedWith)).toString(),
                ),
            )
        }
        sync.localChange()
        return id
    }

    /** Tombstones the list (its items disappear with it). Returns false when the list isn't mine or is gone. */
    suspend fun deleteList(id: String): Boolean {
        val deleted = db.withTransaction {
            val list = dao.list(id)
            val userId = dao.kv(Kv.USER_ID)?.toLongOrNull()
            if (list == null || list.deleted || !isMine(list.ownerId, userId)) return@withTransaction false
            dao.upsertList(list.copy(deleted = true, dirty = true, localRev = list.localRev + 1))
            true
        }
        if (deleted) sync.localChange()
        return deleted
    }

    /**
     * Adds an item unless an active item with the same normalized name is already on the list (the server's rule).
     * A checked item of that name is put back instead of adding a second one, so the list never holds the same name
     * twice (a chip tap plus an Undo used to leave two Milks to buy). Either way the name goes into the dictionary, as
     * the server's `addListItem` records history before its check. The name is stored in the dictionary's spelling
     * ([spellItemName]: "Maka" as "Mąka", "Cukeir" as "Cukier"); an item already on the list under the name as typed (a
     * "Maka" synced from elsewhere) counts as the same item. Returns the item's id, or null when nothing changed.
     */
    suspend fun addItem(listId: String, name: String): String? {
        val typed = validItemName(name) ?: return null
        val trimmed = spellItemName(typed)
        val normalized = normalizeItemName(trimmed)
        val keys = listOf(normalized, normalizeItemName(typed)).distinct()
        val id = db.withTransaction {
            val list = dao.list(listId)
            if (list == null || list.deleted) return@withTransaction null
            val timestamp = isoTimestamp(now())
            val known = dao.itemHistory(normalized)
            dao.upsertItemHistory(ItemHistoryEntity(normalized, trimmed, (known?.useCount ?: 0) + 1, timestamp))
            if (keys.any { dao.activeCount(listId, it) > 0 }) return@withTransaction null
            val checked = keys.firstNotNullOfOrNull { dao.completedItem(listId, it) }
            if (checked != null) {
                dao.upsertItem(
                    checked.copy(
                        name = trimmed, normalizedName = normalized, status = ItemEntity.ACTIVE, completedAt = null,
                        updatedAt = timestamp, dirty = true, localRev = checked.localRev + 1,
                    ),
                )
                return@withTransaction checked.id
            }
            val id = newId()
            dao.insertItem(
                ItemEntity(
                    id = id, listId = listId, name = trimmed, normalizedName = normalized,
                    categoryKey = inferDefaultCategory(trimmed), status = ItemEntity.ACTIVE,
                    createdAt = timestamp, updatedAt = timestamp, completedAt = null,
                    deleted = false, dirty = true, localRev = 1,
                ),
            )
            id
        }
        if (id != null) sync.localChange()
        return id
    }

    suspend fun markBought(itemId: String): Boolean = updateItem(itemId) { item, timestamp ->
        item.copy(status = ItemEntity.COMPLETED, completedAt = item.completedAt ?: timestamp)
    }

    /** Puts a checked item back, unless the same name is already to buy (then nothing changes). */
    suspend fun reAdd(itemId: String): Boolean =
        updateItem(itemId, skip = { item -> dao.activeCount(item.listId, item.normalizedName) > 0 }) { item, _ ->
            item.copy(status = ItemEntity.ACTIVE, completedAt = null)
        }

    private suspend fun updateItem(
        itemId: String,
        skip: suspend (ItemEntity) -> Boolean = { false },
        change: (ItemEntity, String) -> ItemEntity,
    ): Boolean {
        val changed = db.withTransaction {
            val item = dao.item(itemId)
            val list = item?.let { dao.list(it.listId) }
            if (item == null || item.deleted || list == null || list.deleted || skip(item)) return@withTransaction false
            val timestamp = isoTimestamp(now())
            dao.upsertItem(change(item, timestamp).copy(updatedAt = timestamp, dirty = true, localRev = item.localRev + 1))
            true
        }
        if (changed) sync.localChange()
        return changed
    }

    /**
     * Rewrites the device's item dictionary in the dictionary's spelling ([respellDictionary]): "Maka" becomes "Mąka",
     * merged into an existing "Mąka" entry with the higher use count and latest use. Idempotent, run at every start, so
     * names stored before the spelling rule existed are cleaned once. Items on lists are left as they are: they are
     * shared with the server and the list's other members.
     */
    suspend fun respellItemHistory() {
        db.withTransaction {
            val entries = dao.allItemHistory()
            val cleaned = respellDictionary(entries.map { DictionaryEntry(it.displayName, it.normalizedName, it.useCount, it.lastUsedAt) })
                .map { ItemHistoryEntity(it.normalizedName, it.name, it.useCount, it.lastUsedAt) }
            val keep = cleaned.map { it.normalizedName }.toSet()
            for (entry in entries) if (entry.normalizedName !in keep) dao.deleteItemHistory(entry.normalizedName)
            for (entry in cleaned) if (entry !in entries) dao.upsertItemHistory(entry)
        }
    }

    /** `light`, `dark`, or null to follow the system. */
    suspend fun setTheme(theme: String?) {
        if (theme == null) dao.deleteKv(Kv.THEME) else dao.putKv(KvEntity(Kv.THEME, theme))
    }
}
