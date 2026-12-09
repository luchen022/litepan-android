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

    /**
     * 本地搜索文件名。
     *
     * **只查本地已缓存的 dir_entries，不发任何网络请求。**
     * 这符合项目原则：浏览过的目录结构本来就在库里，
     * 搜索没必要再走一遍 115。
     *
     * LIKE 用 name 字段，仅匹配**已浏览过**的目录（没扫过的搜不到）。
     */
    @Query(
        """
        SELECT * FROM dir_entries
        WHERE accountId = :accountId AND name LIKE '%' || :keyword || '%'
        ORDER BY isDir DESC, name ASC
        LIMIT :limit
        """
    )
    suspend fun searchFileNames(
        accountId: String,
        keyword: String,
        limit: Int = 200,
    ): List<DirEntryEntity>

    /** 按 itemId 查单条，用于拼路径时逐级向上找 */
    @Query("SELECT * FROM dir_entries WHERE accountId = :accountId AND itemId = :itemId LIMIT 1")
    suspend fun entryById(accountId: String, itemId: String): DirEntryEntity?

    @Query("SELECT * FROM dir_meta WHERE accountId = :accountId AND parentId = :parentId")
    suspend fun getMeta(accountId: String, parentId: String): DirMetaEntity?

    /**
     * 已拉取过列表的目录 id 集合。
     *
     * `dir_meta` 每个被拉取过的目录都有一行（含 fetchedAt），
     * 这是判断「这个目录里有什么我到底知不知道」的唯一可靠依据。
     * 不能只看 dir_entries 里有没有子行 —— 空目录不会有子行。
     */
    @Query("SELECT parentId FROM dir_meta WHERE accountId = :accountId")
    suspend fun listedDirIds(accountId: String): List<String>

    /**
     * 某个账号下**已知的全部目录**（parentId, itemId, name）。
     *
     * 只取 isDir=1 的行。dir_entries 里已经缓存了所有浏览过/扫描过的目录结构，
     * 用这些数据就能在本地重建整棵目录树 —— 不需要再发网络请求。
     */
    @Query(
        """
        SELECT parentId, itemId, name FROM dir_entries
        WHERE accountId = :accountId AND isDir = 1
        """
    )
    suspend fun allDirs(accountId: String): List<KnownDir>

    /**
     * 某个账号下**已知的全部视频文件**（parentId, itemId, name）。
     * 用于统计每个目录里有多少可入库的视频。
     */
    @Query(
        """
        SELECT parentId, itemId, name FROM dir_entries
        WHERE accountId = :accountId AND isDir = 0
        """
    )
    suspend fun allFiles(accountId: String): List<KnownDir>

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

    @Query("SELECT * FROM media_entries ORDER BY addedAt DESC")
    suspend fun getAllEntries(): List<MediaEntryEntity>

    // ---------------------------------------------------------------- 关联表

    @Query("SELECT * FROM entry_actors WHERE entryId = :entryId ORDER BY `order` ASC")
    suspend fun actorsOf(entryId: String): List<EntryActorEntity>

    @Query("SELECT * FROM entry_genres WHERE entryId = :entryId")
    suspend fun genresOf(entryId: String): List<EntryGenreEntity>

    /**
     * 按演员查所有作品 —— **走索引，不再全表扫描**。
     *
     * 名字用 COLLATE NOCASE 做大小写不敏感匹配：
     * 西文名字常出现 "Tom Hanks" / "tom hanks" 混写。
     */
    @Query(
        """
        SELECT m.* FROM media_entries m
        INNER JOIN entry_actors a ON a.entryId = m.id
        WHERE a.name = :name COLLATE NOCASE
        ORDER BY m.addedAt DESC
        """
    )
    suspend fun entriesByActor(name: String): List<MediaEntryEntity>

    /** 按类型查所有作品，同样走索引 */
    @Query(
        """
        SELECT m.* FROM media_entries m
        INNER JOIN entry_genres g ON g.entryId = m.id
        WHERE g.genre = :genre COLLATE NOCASE
        ORDER BY m.addedAt DESC
        """
    )
    suspend fun entriesByGenre(genre: String): List<MediaEntryEntity>

    /** 某个类型下有多少作品 */
    @Query("SELECT COUNT(*) FROM entry_genres WHERE genre = :genre COLLATE NOCASE")
    suspend fun countByGenre(genre: String): Int

    /** 所有类型标签及数量，可用于「标签云」或筛选 */
    @Query(
        """
        SELECT genre, COUNT(*) AS itemCount FROM entry_genres
        GROUP BY genre COLLATE NOCASE
        ORDER BY itemCount DESC
        """
    )
    suspend fun allGenres(): List<GenreCount>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertActors(actors: List<EntryActorEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGenres(genres: List<EntryGenreEntity>)

    @Query("DELETE FROM entry_actors WHERE entryId = :entryId")
    suspend fun deleteActorsOf(entryId: String)

    @Query("DELETE FROM entry_genres WHERE entryId = :entryId")
    suspend fun deleteGenresOf(entryId: String)

    /** 删除条目时连带清掉关联数据，否则会留下孤儿行 */
    @Query("DELETE FROM entry_actors WHERE entryId IN (SELECT id FROM media_entries WHERE libraryId = :libraryId)")
    suspend fun deleteActorsOfLibrary(libraryId: String)

    @Query("DELETE FROM entry_genres WHERE entryId IN (SELECT id FROM media_entries WHERE libraryId = :libraryId)")
    suspend fun deleteGenresOfLibrary(libraryId: String)

    /**
     * 演员名字列表，用于「全部演员」页或搜索建议。
     */
    @Query(
        """
        SELECT a.name, COUNT(*) AS itemCount FROM entry_actors a
        GROUP BY a.name COLLATE NOCASE
        ORDER BY itemCount DESC
        """
    )
    suspend fun allActors(): List<ActorCount>

    /**
     * 旧数据迁移用：查出所有还带着 actorsJson / metaJson 的条目。
     */
    @Query(
        """
        SELECT * FROM media_entries
        WHERE (actorsJson != '[]' AND actorsJson != '')
           OR (metaJson != '{}' AND metaJson != '')
        """
    )
    suspend fun entriesWithLegacyJson(): List<MediaEntryEntity>

    /**
     * 库内搜索。**支持的字段由调用方指定**。
     *
     * 每个 `matchXxx` 是开关：只有为 1 的字段参与匹配。
     * 演员和类型在关联表里，用 EXISTS 子查询而不是 JOIN ——
     * JOIN 会让一个条目因为多个演员而重复出现多行。
     *
     * 关键词为空时返回全部（不受字段开关影响）。
     */
    @Query(
        """
        SELECT * FROM media_entries
        WHERE libraryId = :libraryId
          AND (:keyword = ''
               OR (:matchTitle = 1 AND title LIKE '%' || :keyword || '%')
               OR (:matchFileName = 1 AND remoteFileName LIKE '%' || :keyword || '%')
               OR (:matchPlot = 1 AND plot LIKE '%' || :keyword || '%')
               OR (:matchActor = 1 AND EXISTS (
                     SELECT 1 FROM entry_actors a
                     WHERE a.entryId = media_entries.id AND a.name LIKE '%' || :keyword || '%'
                   ))
               OR (:matchGenre = 1 AND EXISTS (
                     SELECT 1 FROM entry_genres g
                     WHERE g.entryId = media_entries.id AND g.genre LIKE '%' || :keyword || '%'
                   )))
          AND (:onlyWithMeta = 0 OR metaState != 'none')
        ORDER BY addedAt DESC
        """
    )
    fun searchEntries(
        libraryId: String,
        keyword: String,
        onlyWithMeta: Boolean,
        matchTitle: Boolean,
        matchFileName: Boolean,
        matchPlot: Boolean,
        matchActor: Boolean,
        matchGenre: Boolean,
    ): Flow<List<MediaEntryEntity>>

    /**
     * 每个网盘目录里已入库的媒体数量。
     *
     * 用于「添加视频」时文件夹右侧的圆点 —— 已入库的条目本来就有记录，
     * 不必等用户点进去才知道那个文件夹里有什么。
     * 一次查全部再按 parentId 分组，避免逐个目录发查询。
     */
    @Query(
        """
        SELECT remoteParentId AS parentId, COUNT(*) AS itemCount
        FROM media_entries
        WHERE libraryId = :libraryId
        GROUP BY remoteParentId
        """
    )
    suspend fun countMediaByParent(libraryId: String): List<ParentMediaCount>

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

    /**
     * 保存播放进度。每个字段单独更新，避免整行覆盖。
     *
     * @param positionMs 退出时停在的毫秒位置
     * @param durationMs 视频总时长；传 0 表示不知道（不更新）
     * @param playedToEnd 是否播到结尾
     */
    @Query(
        """
        UPDATE media_entries
        SET playPositionMs = :positionMs,
            durationMs = CASE WHEN :durationMs > 0 THEN :durationMs ELSE durationMs END,
            lastPlayedAt = :playedAt,
            playedToEnd = :playedToEnd
        WHERE id = :id
        """
    )
    suspend fun updatePlayback(
        id: String,
        positionMs: Long,
        durationMs: Long,
        playedAt: Long,
        playedToEnd: Boolean,
    )

    /**
     * 有观看进度、且没看完的条目 —— 用于「继续观看」列表。
     * 只挑真正播过一段的（超过 5 秒），避免点开就退出的误记。
     */
    @Query(
        """
        SELECT * FROM media_entries
        WHERE playPositionMs > 5000 AND playedToEnd = 0
        ORDER BY lastPlayedAt DESC
        LIMIT :limit
        """
    )
    fun observeContinueWatching(limit: Int = 20): Flow<List<MediaEntryEntity>>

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
     * 找出本地已有 NFO 文件、但结构化字段（评分/导演/演员）为空的条目。
     * 用于新版本上线后一次性本地重解析，不需要重新下载。
     */
    @Query(
        """
        SELECT m.* FROM media_entries m
        WHERE m.nfoLocalPath IS NOT NULL
          AND m.nfoLocalPath != ''
          AND (
            m.rating IS NULL
            AND m.director = ''
            AND NOT EXISTS (SELECT 1 FROM entry_actors a WHERE a.entryId = m.id)
          )
        """
    )
    suspend fun entriesNeedingNfoReparse(): List<MediaEntryEntity>
}
