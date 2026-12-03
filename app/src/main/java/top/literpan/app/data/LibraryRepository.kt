package top.literpan.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import top.literpan.app.data.local.AppDatabase
import top.literpan.app.data.local.LibraryEntity
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.data.local.MediaEntryEntity.Companion.META_NFO
import top.literpan.app.data.local.MediaEntryEntity.Companion.META_NONE
import top.literpan.app.data.local.MediaEntryEntity.Companion.MEDIA_MOVIE
import top.literpan.app.data.local.MediaEntryEntity.Companion.MEDIA_TV
import top.literpan.app.data.local.MediaEntryEntity.Companion.MEDIA_UNKNOWN
import top.literpan.app.domain.MediaFormats
import top.literpan.app.domain.NfoData
import top.literpan.app.domain.NfoParser
import java.io.File
import java.util.UUID

/**
 * 影视库仓库。
 *
 * NFO 与海报由 App 自己管理，存放在私有目录：
 *   literpan/libraries/{libraryId}/entries/{entryId}/meta.nfo
 *   literpan/libraries/{libraryId}/entries/{entryId}/poster.jpg
 */
class LibraryRepository(
    context: Context,
    private val db: AppDatabase,
    private val accounts: AccountRepository,
) {
    private val root: File = File(context.filesDir, "literpan/libraries").apply { mkdirs() }

    fun observeLibraries(): Flow<List<LibraryEntity>> = db.libraryDao().observeLibraries()

    fun observeEntries(libraryId: String): Flow<List<MediaEntryEntity>> =
        db.libraryDao().observeEntries(libraryId)

    suspend fun libraries(): List<LibraryEntity> = db.libraryDao().getAll()

    suspend fun library(id: String): LibraryEntity? = db.libraryDao().get(id)

    suspend fun createLibrary(name: String, accountId: String, remoteRootId: String): LibraryEntity =
        withContext(Dispatchers.IO) {
            val entity = LibraryEntity(
                id = UUID.randomUUID().toString(),
                name = name.trim().ifBlank { "影视库" },
                accountId = accountId,
                remoteRootId = remoteRootId,
            )
            db.libraryDao().upsert(entity)
            entryDir(entity.id, entity.id).mkdirs()
            entity
        }

    suspend fun deleteLibrary(libraryId: String) = withContext(Dispatchers.IO) {
        db.libraryDao().deleteEntriesOfLibrary(libraryId)
        db.libraryDao().delete(libraryId)
        runCatching { File(root, libraryId).deleteRecursively() }
    }

    /** 入库：只选网盘文件，不配 NFO。已存在的不重复添加。 */
    suspend fun addFiles(
        libraryId: String,
        accountId: String,
        files: List<InboundFile>,
    ): Int = withContext(Dispatchers.IO) {
        var added = 0
        files.forEach { f ->
            if (db.libraryDao().findEntry(libraryId, f.fileId) != null) return@forEach
            val entryId = UUID.randomUUID().toString()
            entryDir(libraryId, entryId).mkdirs()
            db.libraryDao().upsertEntry(
                MediaEntryEntity(
                    id = entryId,
                    libraryId = libraryId,
                    accountId = accountId,
                    remoteFileId = f.fileId,
                    remoteParentId = f.parentId,
                    remoteFileName = f.name,
                    remoteSize = f.size,
                    remotePath = f.path,
                    ext = MediaFormats.extensionOf(f.name),
                    pickCode = f.pickCode,
                    mediaType = MEDIA_UNKNOWN,
                    metaState = META_NONE,
                    title = MediaFormats.titleFromFileName(f.name),
                )
            )
            added++
        }
        added
    }

    suspend fun entry(entryId: String): MediaEntryEntity? = db.libraryDao().getEntry(entryId)

    /** 上传 NFO：原样保存并解析。 */
    suspend fun attachNfo(entryId: String, nfoText: String): NfoData =
        withContext(Dispatchers.IO) {
            val entry = db.libraryDao().getEntry(entryId)
                ?: throw IllegalStateException("条目不存在")
            val parsed = NfoParser.parse(nfoText)
            val dir = entryDir(entry.libraryId, entryId)
            dir.mkdirs()
            File(dir, "meta.nfo").writeText(nfoText, Charsets.UTF_8)
            applyNfo(entry, parsed)
            parsed
        }

    /** 手动填写：生成标准 NFO 后再走同一解析链路，保证数据形态统一。 */
    suspend fun saveManualMeta(
        entryId: String,
        title: String,
        year: Int?,
        mediaType: String,
        season: Int?,
        episode: Int?,
        plot: String,
        actors: List<Pair<String, String>>,
    ): NfoData = withContext(Dispatchers.IO) {
        val entry = db.libraryDao().getEntry(entryId)
            ?: throw IllegalStateException("条目不存在")
        val nfoText = NfoParser.build(
            title = title,
            year = year,
            mediaType = mediaType,
            plot = plot,
            actors = actors,
        )
        val parsed = NfoParser.parse(nfoText)
        val dir = entryDir(entry.libraryId, entryId)
        dir.mkdirs()
        File(dir, "meta.nfo").writeText(nfoText, Charsets.UTF_8)
        applyNfo(entry, parsed, season, episode)
        parsed
    }

    /** 上传海报。独立于 NFO，可只传海报不传 NFO。 */
    suspend fun attachPoster(entryId: String, bytes: ByteArray): String =
        withContext(Dispatchers.IO) {
            val entry = db.libraryDao().getEntry(entryId)
                ?: throw IllegalStateException("条目不存在")
            val dir = entryDir(entry.libraryId, entryId)
            dir.mkdirs()
            val target = File(dir, "poster.jpg")
            target.writeBytes(bytes)
            db.libraryDao().upsertEntry(entry.copy(posterLocalPath = target.absolutePath))
            target.absolutePath
        }

    suspend fun deleteEntry(entryId: String) = withContext(Dispatchers.IO) {
        val entry = db.libraryDao().getEntry(entryId) ?: return@withContext
        db.libraryDao().deleteEntry(entryId)
        runCatching { entryDir(entry.libraryId, entryId).deleteRecursively() }
    }

    suspend fun markStale(entryId: String, stale: Boolean) {
        db.libraryDao().markStale(entryId, stale)
    }

    suspend fun savePickCode(entryId: String, pickCode: String) = withContext(Dispatchers.IO) {
        val entry = db.libraryDao().getEntry(entryId) ?: return@withContext
        db.libraryDao().upsertEntry(entry.copy(pickCode = pickCode))
    }

    suspend fun updateProgress(entryId: String, positionMs: Long) {
        db.libraryDao().updateProgress(entryId, positionMs)
    }

    private suspend fun applyNfo(
        entry: MediaEntryEntity,
        parsed: NfoData,
        season: Int? = entry.season,
        episode: Int? = entry.episode,
    ) {
        db.libraryDao().upsertEntry(
            entry.copy(
                metaState = META_NFO,
                nfoLocalPath = File(entryDir(entry.libraryId, entry.id), "meta.nfo").absolutePath,
                mediaType = parsed.mediaType.ifBlank {
                    when (entry.mediaType) {
                        MEDIA_MOVIE, MEDIA_TV -> entry.mediaType
                        else -> MEDIA_UNKNOWN
                    }
                },
                title = parsed.title.ifBlank { entry.title.ifBlank { MediaFormats.titleFromFileName(entry.remoteFileName) } },
                year = parsed.year,
                plot = parsed.plot,
                actorsJson = parsed.actorsJson,
                tmdbId = parsed.tmdbId,
                season = season,
                episode = episode,
            )
        )
    }

    fun entryDir(libraryId: String, entryId: String): File =
        File(File(File(root, libraryId), "entries"), entryId)
}

data class InboundFile(
    val fileId: String,
    val parentId: String,
    val name: String,
    val size: Long,
    val path: String,
    val pickCode: String,
)
