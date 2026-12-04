package top.literpan.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY createdAt ASC")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun get(id: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefault(): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE accounts SET isDefault = 0")
    suspend fun clearDefault()

    @Query("UPDATE accounts SET isDefault = 1 WHERE id = :id")
    suspend fun markDefault(id: String)
}

@Dao
interface DirDao {
    @Query("SELECT * FROM dir_entries WHERE accountId = :accountId AND parentId = :parentId ORDER BY isDir DESC, sortIndex ASC, name ASC")
    suspend fun getEntries(accountId: String, parentId: String): List<DirEntryEntity>

    @Query("SELECT * FROM dir_entries WHERE accountId = :accountId AND parentId = :parentId ORDER BY isDir DESC, sortIndex ASC, name ASC")
    fun observeEntries(accountId: String, parentId: String): Flow<List<DirEntryEntity>>

    @Query("SELECT * FROM dir_meta WHERE accountId = :accountId AND parentId = :parentId")
    suspend fun getMeta(accountId: String, parentId: String): DirMetaEntity?

    /**
     * 事务内先删旧条目再批量插入，避免读到半截数据。
     */
    @Transaction
    suspend fun replaceEntries(
        accountId: String,
        parentId: String,
        parentName: String,
        entries: List<DirEntryEntity>,
    ) {
        deleteEntries(accountId, parentId)
        insertEntries(entries)
        upsertMeta(
            DirMetaEntity(
                accountId = accountId,
                parentId = parentId,
                parentName = parentName,
                fetchedAt = System.currentTimeMillis(),
                dirty = false,
                itemCount = entries.size,
            )
        )
    }

    @Query("DELETE FROM dir_entries WHERE accountId = :accountId AND parentId = :parentId")
    suspend fun deleteEntries(accountId: String, parentId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntries(entries: List<DirEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMeta(meta: DirMetaEntity)

    /** 写操作后标记该目录需重新拉取。 */
    @Query("UPDATE dir_meta SET dirty = 1 WHERE accountId = :accountId AND parentId = :parentId")
    suspend fun markDirty(accountId: String, parentId: String)

    /** 也要清子项，避免子目录残留。 */
    @Query("DELETE FROM dir_entries WHERE accountId = :accountId AND parentId = :parentId")
    suspend fun purgeDirEntries(accountId: String, parentId: String)

    @Query("DELETE FROM dir_meta WHERE accountId = :accountId")
    suspend fun clearMetaByAccount(accountId: String)

    @Query("DELETE FROM dir_entries WHERE accountId = :accountId")
    suspend fun clearEntriesByAccount(accountId: String)

    @Transaction
    suspend fun clearByAccount(accountId: String) {
        clearEntriesByAccount(accountId)
        clearMetaByAccount(accountId)
    }

    @Query("SELECT COUNT(*) FROM dir_meta WHERE accountId = :accountId")
    suspend fun countDirs(accountId: String): Int

    @Query("SELECT COUNT(*) FROM dir_entries WHERE accountId = :accountId")
    suspend fun countItems(accountId: String): Int

    @Query("SELECT COUNT(*) FROM dir_meta")
    suspend fun countAllDirs(): Int

    @Query("SELECT COUNT(*) FROM dir_entries")
    suspend fun countAllItems(): Int

    /**
     * 把"有 meta 但没有任何条目"的目录标记为 dirty。
     * 用于修复旧版本把拉取失败固化成空目录的问题，下次进入会自动重拉。
     */
    @Query(
        """
        UPDATE dir_meta SET dirty = 1
        WHERE NOT EXISTS (
            SELECT 1 FROM dir_entries e
            WHERE e.accountId = dir_meta.accountId AND e.parentId = dir_meta.parentId
        )
        """
    )
    suspend fun markEmptyDirsDirty()

    /** 列出没有任何条目的目录，便于界面提示 */
    @Query(
        """
        SELECT parentId FROM dir_meta
        WHERE NOT EXISTS (
            SELECT 1 FROM dir_entries e
            WHERE e.accountId = dir_meta.accountId AND e.parentId = dir_meta.parentId
        )
        """
    )
    suspend fun listEmptyDirIds(): List<String>
}

@Dao
interface LibraryDao {
    @Query("SELECT * FROM libraries ORDER BY createdAt ASC")
    fun observeLibraries(): Flow<List<LibraryEntity>>

    @Query("SELECT * FROM libraries ORDER BY createdAt ASC")
    suspend fun getAll(): List<LibraryEntity>

    @Query("SELECT * FROM libraries WHERE id = :id")
    suspend fun get(id: String): LibraryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(library: LibraryEntity)

    @Query("DELETE FROM libraries WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM media_entries WHERE libraryId = :libraryId ORDER BY addedAt DESC")
    fun observeEntries(libraryId: String): Flow<List<MediaEntryEntity>>

    @Query("SELECT * FROM media_entries WHERE libraryId = :libraryId ORDER BY addedAt DESC")
    suspend fun getEntries(libraryId: String): List<MediaEntryEntity>

    /**
     * 全部条目，用于「演员作品」「类型作品」这类跨库检索。
     *
     * actorsJson / metaJson 是 JSON 字段，SQL 无法直接匹配，
     * 只能在内存里过滤 —— 所以这里一次取全量，交由上层筛选。
     * 库里条数量级在千以内，一次加载可接受。
     */
    @Query("SELECT * FROM media_entries ORDER BY addedAt DESC")
    suspend fun getAllEntries(): List<MediaEntryEntity>

    /**
     * 库内搜索。关键词匹配标题、原始文件名、简介，空关键词返回全部。
     * 用 LIKE 做本地过滤，不打网络 —— 库里条目数量有限，足够快。
     */
    @Query(
        """
        SELECT * FROM media_entries
        WHERE libraryId = :libraryId
          AND (:keyword = ''
               OR title LIKE '%' || :keyword || '%'
               OR remoteFileName LIKE '%' || :keyword || '%'
               OR remotePath LIKE '%' || :keyword || '%'
               OR plot LIKE '%' || :keyword || '%')
          AND (:onlyWithMeta = 0 OR metaState != 'none')
        ORDER BY addedAt DESC
        """
    )
    fun searchEntries(
        libraryId: String,
        keyword: String,
        onlyWithMeta: Boolean,
    ): Flow<List<MediaEntryEntity>>

    /** 库内条目总数，用于管理页展示 */
    @Query("SELECT COUNT(*) FROM media_entries WHERE libraryId = :libraryId")
    suspend fun countEntries(libraryId: String): Int

    @Query("SELECT * FROM media_entries WHERE id = :id")
    suspend fun getEntry(id: String): MediaEntryEntity?

    @Query("SELECT * FROM media_entries WHERE libraryId = :libraryId AND remoteFileId = :remoteFileId LIMIT 1")
    suspend fun findEntry(libraryId: String, remoteFileId: String): MediaEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntry(entry: MediaEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntries(entries: List<MediaEntryEntity>)

    @Query("DELETE FROM media_entries WHERE id = :id")
    suspend fun deleteEntry(id: String)

    @Query("DELETE FROM media_entries WHERE libraryId = :libraryId")
    suspend fun deleteEntriesOfLibrary(libraryId: String)

    @Query("UPDATE media_entries SET playProgress = :progress WHERE id = :id")
    suspend fun updateProgress(id: String, progress: Long)

    @Query("UPDATE media_entries SET stale = :stale WHERE id = :id")
    suspend fun markStale(id: String, stale: Boolean)

    /**
     * 一次性修复：把已经有本地海报/背景图/缩略图、但 metaState 仍是 none 的条目纠正为 nfo。
     *
     * 旧逻辑只在解析 NFO 时置位，只有图片没有 nfo 的条目永远停在「待配置」。
     */
    @Query(
        """
        UPDATE media_entries
        SET metaState = 'nfo'
        WHERE metaState = 'none'
          AND (posterLocalPath IS NOT NULL
               OR fanartLocalPath IS NOT NULL
               OR thumbLocalPath IS NOT NULL)
        """
    )
    suspend fun repairMetaStateFromArtifacts(): Int

    @Query("SELECT COUNT(*) FROM media_entries WHERE libraryId = :libraryId AND metaState = 'none'")
    fun observeUnconfiguredCount(libraryId: String): Flow<Int>

    /**
     * 找出本地已有 NFO 文件、但额外信息（metaJson）还是空的条目。
     * 用于新版本上线后一次性本地重解析，不需要重新下载。
     */
    @Query(
        """
        SELECT * FROM media_entries
        WHERE nfoLocalPath IS NOT NULL
          AND nfoLocalPath != ''
          AND (metaJson = '{}' OR metaJson = '' OR actorsJson = '[]' OR actorsJson = '')
        """
    )
    suspend fun entriesNeedingNfoReparse(): List<MediaEntryEntity>
}
