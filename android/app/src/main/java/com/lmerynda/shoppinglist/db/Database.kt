package com.lmerynda.shoppinglist.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.lmerynda.shoppinglist.domain.CategorizedItem
import kotlinx.coroutines.flow.Flow

/**
 * A list. `ownerId == null` means it was created on this device before any sign-in, so it is mine.
 * [sharedWith] is the default sharing when the list was made here (a JSON array of emails): the server shares the list
 * with exactly those people when it first receives it, so defaults changed while it waited offline don't apply.
 * Lists that came from the server keep "[]"; they exist there already.
 */
@Entity(tableName = "lists")
data class ListEntity(
    @PrimaryKey val id: String,
    val name: String,
    val ownerId: Long?,
    val ownerName: String?,
    val createdAt: String,
    val deleted: Boolean,
    val dirty: Boolean,
    val localRev: Long,
    @ColumnInfo(defaultValue = "[]") val sharedWith: String,
)

@Entity(tableName = "items", indices = [Index("listId")])
data class ItemEntity(
    @PrimaryKey val id: String,
    val listId: String,
    val name: String,
    val normalizedName: String,
    override val categoryKey: String,
    val status: String,
    override val createdAt: String,
    val updatedAt: String,
    override val completedAt: String?,
    val deleted: Boolean,
    val dirty: Boolean,
    val localRev: Long,
) : CategorizedItem {
    companion object {
        const val ACTIVE = "active"
        const val COMPLETED = "completed"
    }
}

/**
 * The account's item dictionary, the device's copy of the server's `user_item_history`: every name ever added, with how
 * often and when. It outlives the lists and items it came from (a deleted list's names are still suggested) and is
 * cleared only with the account, at sign-out.
 */
@Entity(tableName = "item_history")
data class ItemHistoryEntity(
    @PrimaryKey val normalizedName: String,
    val displayName: String,
    val useCount: Int,
    val lastUsedAt: String,
)

@Entity(tableName = "kv")
data class KvEntity(@PrimaryKey val key: String, val value: String)

/** Settings and session keys stored in `kv`. */
object Kv {
    const val THEME = "theme"
    const val USER_ID = "userId"
    const val DISPLAY_NAME = "displayName"
    const val EMAIL = "email"
    const val TOKEN = "token"
    /** The last change version pulled from the server. */
    const val CURSOR = "cursor"
    /** Default sharing emails, a JSON array; `SHARES_DIRTY` = "1" while an offline edit waits to be sent. */
    const val SHARE_EMAILS = "shareEmails"
    const val SHARES_DIRTY = "sharesDirty"
    /** A random id this install sends with each push, so the server can tell this device's retries apart. */
    const val DEVICE_ID = "deviceId"
    /** "1" when the server refused the last sharing edit: Settings says so; lists and items keep syncing. */
    const val SHARES_REJECTED = "sharesRejected"
    /** "1" when the server refused the token: data stays, sync waits for the same account to sign in again. */
    const val SESSION_LOST = "sessionLost"
}

data class ListSummary(
    val id: String,
    val name: String,
    val ownerId: Long?,
    val ownerName: String?,
    val activeCount: Int,
    val completedCount: Int,
    /** JSON array: who a list made on this phone was shared with ("[]" otherwise). */
    val sharedWith: String,
)

data class HistoryRowRecord(
    val listId: String,
    val name: String,
    val normalizedName: String,
    val updatedAt: String,
)

@Dao
interface ShoppingDao {
    @Query(
        """
        SELECT lists.id, lists.name, lists.ownerId, lists.ownerName, lists.sharedWith,
               COUNT(CASE WHEN items.status = 'active' THEN 1 END) AS activeCount,
               COUNT(CASE WHEN items.status = 'completed' THEN 1 END) AS completedCount
        FROM lists
        LEFT JOIN items ON items.listId = lists.id AND items.deleted = 0
        WHERE lists.deleted = 0
        GROUP BY lists.id
        ORDER BY lists.name COLLATE NOCASE, lists.name, lists.id
        """,
    )
    fun observeListSummaries(): Flow<List<ListSummary>>

    @Query("SELECT * FROM lists WHERE id = :id AND deleted = 0")
    fun observeList(id: String): Flow<ListEntity?>

    @Query("SELECT * FROM items WHERE listId = :listId AND deleted = 0")
    fun observeItems(listId: String): Flow<List<ItemEntity>>

    @Query(
        """
        SELECT items.listId, items.name, items.normalizedName, items.updatedAt
        FROM items JOIN lists ON lists.id = items.listId
        WHERE items.deleted = 0 AND lists.deleted = 0
        """,
    )
    fun observeHistory(): Flow<List<HistoryRowRecord>>

    @Query("SELECT * FROM item_history")
    fun observeItemHistory(): Flow<List<ItemHistoryEntity>>

    @Query("SELECT * FROM item_history WHERE normalizedName = :normalizedName")
    suspend fun itemHistory(normalizedName: String): ItemHistoryEntity?

    @Upsert
    suspend fun upsertItemHistory(entry: ItemHistoryEntity)

    @Query("SELECT * FROM item_history")
    suspend fun allItemHistory(): List<ItemHistoryEntity>

    @Query("DELETE FROM item_history WHERE normalizedName = :normalizedName")
    suspend fun deleteItemHistory(normalizedName: String)

    @Query("DELETE FROM item_history")
    suspend fun deleteAllItemHistory()

    @Query("SELECT * FROM lists WHERE id = :id")
    suspend fun list(id: String): ListEntity?

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun item(id: String): ItemEntity?

    @Query(
        "SELECT COUNT(*) FROM items WHERE listId = :listId AND normalizedName = :normalizedName AND status = 'active' AND deleted = 0",
    )
    suspend fun activeCount(listId: String, normalizedName: String): Int

    /** The most recently checked item of that name on the list, if any. */
    @Query(
        "SELECT * FROM items WHERE listId = :listId AND normalizedName = :normalizedName AND status = 'completed' AND deleted = 0 " +
            "ORDER BY completedAt DESC LIMIT 1",
    )
    suspend fun completedItem(listId: String, normalizedName: String): ItemEntity?

    @Insert
    suspend fun insertList(list: ListEntity)

    @Insert
    suspend fun insertItem(item: ItemEntity)

    @Upsert
    suspend fun upsertList(list: ListEntity)

    @Upsert
    suspend fun upsertItem(item: ItemEntity)

    @Query("SELECT value FROM kv WHERE `key` = :key")
    fun observeKv(key: String): Flow<String?>

    @Query("SELECT value FROM kv WHERE `key` = :key")
    suspend fun kv(key: String): String?

    @Upsert
    suspend fun putKv(entry: KvEntity)

    @Query("DELETE FROM kv WHERE `key` = :key")
    suspend fun deleteKv(key: String)

    // Sync

    @Query("SELECT * FROM lists WHERE dirty = 1 LIMIT :limit")
    suspend fun dirtyLists(limit: Int): List<ListEntity>

    @Query("SELECT * FROM items WHERE dirty = 1 LIMIT :limit")
    suspend fun dirtyItems(limit: Int): List<ItemEntity>

    /** Dirty lists and items, plus a waiting default-sharing edit (sign-out would lose it too). */
    @Query(
        """
        SELECT (SELECT COUNT(*) FROM lists WHERE dirty = 1) + (SELECT COUNT(*) FROM items WHERE dirty = 1)
             + (SELECT COUNT(*) FROM kv WHERE `key` = 'sharesDirty')
        """,
    )
    fun observeUnsyncedCount(): Flow<Int>

    @Query("DELETE FROM lists WHERE id = :id")
    suspend fun deleteListRow(id: String)

    @Query("DELETE FROM items WHERE listId = :listId")
    suspend fun deleteItemsOfList(listId: String)

    @Query("DELETE FROM items WHERE id = :id")
    suspend fun deleteItemRow(id: String)

    @Query("DELETE FROM lists")
    suspend fun deleteAllLists()

    @Query("DELETE FROM items")
    suspend fun deleteAllItems()

    @Query("DELETE FROM kv WHERE `key` <> :keep")
    suspend fun deleteKvExcept(keep: String)
}

@Database(
    entities = [ListEntity::class, ItemEntity::class, KvEntity::class, ItemHistoryEntity::class],
    version = 3,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): ShoppingDao

    companion object {
        fun open(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "shopping.db").build()
    }
}
