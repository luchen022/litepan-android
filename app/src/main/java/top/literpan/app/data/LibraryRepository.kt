package top.literpan.app.data

import android.graphics.Bitmap
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import top.literpan.app.data.local.AppDatabase
import top.literpan.app.data.local.LibraryEntity
import top.literpan.app.data.local.EntryActorEntity
import top.literpan.app.data.local.EntryGenreEntity
import top.literpan.app.data.local.GenreCount
import top.literpan.app.data.local.ActorCount
import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.data.local.MediaEntryEntity.Companion.META_NFO
import top.literpan.app.data.local.MediaEntryEntity.Companion.META_NONE
import top.literpan.app.data.local.MediaEntryEntity.Companion.MEDIA_MOVIE
import top.literpan.app.data.local.MediaEntryEntity.Companion.MEDIA_TV
import top.literpan.app.data.local.MediaEntryEntity.Companion.MEDIA_UNKNOWN
import top.literpan.app.domain.MediaFormats
import top.literpan.app.domain.NfoData
import top.literpan.app.data.remote.SmallFileUploader
import top.literpan.app.domain.NfoParser
import top.literpan.app.domain.PlaybackProgress
import top.literpan.app.domain.SearchScope
import top.literpan.app.domain.ScannedArtifact
import java.io.File
import java.io.IOException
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
    private val appContext: Context = context.applicationContext
    private val root: File = File(context.filesDir, "literpan/libraries").apply { mkdirs() }

    fun observeLibraries(): Flow<List<LibraryEntity>> = db.libraryDao().observeLibraries()

    fun observeEntries(libraryId: String): Flow<List<MediaEntryEntity>> =
        db.libraryDao().observeEntries(libraryId)

    /**
     * 每个网盘目录里已入库的媒体数量。
     * 用于添加视频时文件夹圆点的「已入库」状态。
     */
    suspend fun countMediaByParent(libraryId: String): Map<String, Int> =
        db.libraryDao().countMediaByParent(libraryId).associate { it.parentId to it.itemCount }

    /**
     * 保存播放进度。
     *
     * @param positionMs 退出时的毫秒位置
     * @param durationMs 总时长；0 表示未知，不覆盖已有值
     */
    suspend fun savePlayback(
        entryId: String,
        positionMs: Long,
        durationMs: Long,
    ) = withContext(Dispatchers.IO) {
        val finished = PlaybackProgress.isFinished(positionMs, durationMs)
        db.libraryDao().updatePlayback(
            id = entryId,
            positionMs = positionMs,
            durationMs = durationMs,
            playedAt = System.currentTimeMillis(),
            playedToEnd = finished,
        )
    }

    /** 「继续观看」列表 */
    fun observeContinueWatching(limit: Int = 20): Flow<List<MediaEntryEntity>> =
        db.libraryDao().observeContinueWatching(limit)

    /** 全部条目（跨库） */
    suspend fun allEntries(): List<MediaEntryEntity> = db.libraryDao().getAllEntries()

    /** 某条目的演员（按 order 排序） */
    suspend fun actorsOf(entryId: String): List<EntryActorEntity> =
        db.libraryDao().actorsOf(entryId)

    /** 某条目的类型标签 */
    suspend fun genresOf(entryId: String): List<EntryGenreEntity> =
        db.libraryDao().genresOf(entryId)

    /** 全部类型及作品数 */
    suspend fun allGenres(): List<GenreCount> = db.libraryDao().allGenres()

    /** 全部演员及作品数 */
    suspend fun allActors(): List<ActorCount> = db.libraryDao().allActors()

    /**
     * 按演员名查所有作品（跨库）。
     *
     * 走 entry_actors 关联表 + 索引，不再全量扫描内存过滤。
     */
    suspend fun entriesByActor(actorName: String): List<MediaEntryEntity> =
        if (actorName.isBlank()) emptyList() else db.libraryDao().entriesByActor(actorName)

    /**
     * 按类型查所有作品（跨库）。
     *
     * 走 entry_genres 关联表 + 索引。
     */
    suspend fun entriesByGenre(genre: String): List<MediaEntryEntity> =
        if (genre.isBlank()) emptyList() else db.libraryDao().entriesByGenre(genre)



    suspend fun libraries(): List<LibraryEntity> = db.libraryDao().getAll()

    suspend fun library(id: String): LibraryEntity? = db.libraryDao().get(id)

    /** 库内搜索：标题 / 文件名 / 路径 / 简介 */
    fun searchEntries(
        libraryId: String,
        keyword: String,
        onlyWithMeta: Boolean = false,
        scope: SearchScope = SearchScope.ALL,
    ): Flow<List<MediaEntryEntity>> =
        db.libraryDao().searchEntries(
            libraryId = libraryId,
            keyword = keyword.trim(),
            onlyWithMeta = onlyWithMeta,
            matchTitle = scope.title,
            matchFileName = scope.fileName,
            matchPlot = scope.plot,
            matchActor = scope.actor,
            matchGenre = scope.genre,
        )

    // ---------------------------------------------------------------- 改名

    /** 重命名影视库。名称不能为空，首尾空格会去掉。 */
    suspend fun renameLibrary(libraryId: String, newName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val trimmed = newName.trim()
            if (trimmed.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("名称不能为空"))
            }
            if (trimmed.length > 40) {
                return@withContext Result.failure(IllegalArgumentException("名称不能超过 40 个字符"))
            }
            val lib = db.libraryDao().get(libraryId)
                ?: return@withContext Result.failure(IllegalStateException("库不存在"))
            // 同名检查（排除自己）
            val duplicate = db.libraryDao().getAll()
                .any { it.id != libraryId && it.name.equals(trimmed, ignoreCase = true) }
            if (duplicate) {
                return@withContext Result.failure(IllegalArgumentException("已有同名的库"))
            }
            runCatching { db.libraryDao().upsert(lib.copy(name = trimmed)) }
                .fold(
                    onSuccess = { Result.success(Unit) },
                    onFailure = { Result.failure(it) },
                )
        }

    /** 设置库封面图 */
    suspend fun setLibraryCover(libraryId: String, bytes: ByteArray): String =
        withContext(Dispatchers.IO) {
            val lib = db.libraryDao().get(libraryId)
                ?: throw IllegalStateException("库不存在")
            val dir = File(File(root, libraryId), "cover").apply { mkdirs() }
            val target = File(dir, "cover.jpg")
            target.writeBytes(bytes)
            db.libraryDao().upsert(lib.copy(coverPath = target.absolutePath))
            target.absolutePath
        }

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
        // 关联表按 entryId 关联，必须在删条目之前清理
        db.libraryDao().deleteActorsOfLibrary(libraryId)
        db.libraryDao().deleteGenresOfLibrary(libraryId)
        db.libraryDao().deleteEntriesOfLibrary(libraryId)
        db.libraryDao().delete(libraryId)
        runCatching { File(root, libraryId).deleteRecursively() }
    }

    /**
     * 入库。已存在的不重复添加。
     *
     * 若 InboundFile 带刮削附件（同目录的 nfo / 海报），入库后立即抓取。
     * 抓取失败不回滚入库 —— 视频本身可用，元数据稍后能补。
     *
     * @param withArtifacts 是否抓取附件
     * @param onProgress 进度回调（已完成 / 总数，当前文件名）
     */
    suspend fun addFiles(
        libraryId: String,
        accountId: String,
        files: List<InboundFile>,
        withArtifacts: Boolean = true,
        onProgress: (done: Int, total: Int, current: String) -> Unit = { _, _, _ -> },
    ): AddResult = withContext(Dispatchers.IO) {
        var added = 0
        var skipped = 0
        var updated = 0
        var artifactFiles = 0
        val errors = mutableListOf<String>()

        files.forEachIndexed { index, f ->
            onProgress(index, files.size, f.name)

            // 已存在的条目：不再简单跳过。
            // 之前这里直接 skipped++ 就跳过了，导致已入库的视频永远不会补刮削，
            // 网盘上的 nfo / 海报更新了也同步不过来。
            val existing = db.libraryDao().findEntry(libraryId, f.fileId)
            if (existing != null) {
                skipped++
                if (!withArtifacts || f.artifacts.isEmpty) return@forEachIndexed

                // 只有附件确实有变化才重新下载，避免每次刷新都全量重下
                if (!needsArtifactRefresh(existing, f.artifacts)) return@forEachIndexed
                val result = runCatching {
                    fetchArtifacts(existing.id, f.artifacts, force = false)
                }.getOrElse { FetchResult(0, listOf(it.message.orEmpty())) }
                artifactFiles += result.successCount
                updated++
                result.errors.take(2).forEach { errors += "${f.name}: $it" }
                return@forEachIndexed
            }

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

            if (withArtifacts && !f.artifacts.isEmpty) {
                val result = runCatching { fetchArtifacts(entryId, f.artifacts) }
                    .getOrElse { FetchResult(0, listOf(it.message.orEmpty())) }
                artifactFiles += result.successCount
                result.errors.take(2).forEach { errors += "${f.name}: $it" }
            }
        }
        onProgress(files.size, files.size, "")
        AddResult(
            added = added,
            skipped = skipped,
            updated = updated,
            artifactCount = artifactFiles,
            errors = errors,
        )
    }

    suspend fun entry(entryId: String): MediaEntryEntity? = db.libraryDao().getEntry(entryId)

    /** 库内条目总数 */
    suspend fun entriesCount(libraryId: String): Int = db.libraryDao().countEntries(libraryId)

    /**
     * 一次性数据修复：已有本地刮削附件但状态仍是 none 的条目。
     * 启动时跑一次即可，幂等。
     */
    suspend fun repairMetaState(): Int = withContext(Dispatchers.IO) {
        runCatching { db.libraryDao().repairMetaStateFromArtifacts() }.getOrDefault(0)
    }

    /**
     * 一次性本地重解析：本地已有 meta.nfo 但结构化字段为空的条目。
     *
     * 适用于升级后新增字段的场景 —— 文件已经在本地，不需要重新下载，
     * 直接用新解析器重读一遍即可。启动时跑一次，幂等。
     *
     * @return 成功重解析的条目数
     */
    suspend fun reparseLocalNfos(): Int = withContext(Dispatchers.IO) {
        val candidates = runCatching { db.libraryDao().entriesNeedingNfoReparse() }
            .getOrDefault(emptyList())
        var ok = 0
        candidates.forEach { entry ->
            val path = entry.nfoLocalPath ?: return@forEach
            val file = File(path)
            if (!file.exists()) return@forEach
            runCatching {
                val parsed = NfoParser.parse(file.readText(Charsets.UTF_8))
                applyNfo(entry, parsed)
                ok++
            }
        }
        ok
    }

    /**
     * 强制重新解析某个条目的本地 NFO（详情页「重新解析」用）。
     */
    suspend fun reparseEntryNfo(entryId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val entry = db.libraryDao().getEntry(entryId)
            ?: return@withContext Result.failure(IllegalStateException("条目不存在"))
        val path = entry.nfoLocalPath
        if (path.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("这个条目没有本地 NFO"))
        }
        val file = File(path)
        if (!file.exists()) {
            return@withContext Result.failure(IllegalStateException("本地 NFO 文件已丢失，请刷新目录重新下载"))
        }
        runCatching {
            val parsed = NfoParser.parse(file.readText(Charsets.UTF_8))
            applyNfo(entry, parsed)
        }
    }

    /** 上传 NFO：原样保存并解析。 */
    /**
     * 读取条目当前的 NFO 原文，供用户直接编辑。
     *
     * 本地没有 meta.nfo 时，按当前条目数据生成一份标准 NFO，
     * 让用户在一个合理的基础上改，而不是面对空白。
     */
    suspend fun nfoTextOf(entryId: String): String = withContext(Dispatchers.IO) {
        val entry = db.libraryDao().getEntry(entryId) ?: return@withContext ""
        val file = File(entryDir(entry.libraryId, entryId), "meta.nfo")
        if (file.exists() && file.length() > 0) {
            runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        } else {
            // 没有本地文件就按现有数据生成
            val actors = db.libraryDao().actorsOf(entryId).map { it.name to it.role }
            val genres = db.libraryDao().genresOf(entryId).map { it.genre }
            NfoParser.build(
                title = entry.title.ifBlank { entry.remoteFileName },
                year = entry.year,
                mediaType = entry.mediaType,
                plot = entry.plot,
                actors = actors,
                originalTitle = entry.originalTitle,
                director = entry.director,
                genres = genres,
                rating = entry.rating,
                runtimeMinutes = entry.runtimeMinutes,
                premiered = entry.premiered,
                studio = entry.studio,
                countryCode = entry.countryCode,
                mpaa = entry.mpaa,
                tagline = entry.tagline,
                trailer = entry.trailer,
            )
        }
    }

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
        originalTitle: String = "",
        director: String = "",
        genres: List<String> = emptyList(),
        rating: Double? = null,
        runtimeMinutes: Int? = null,
        premiered: String = "",
        studio: String = "",
        countryCode: String = "",
        mpaa: String = "",
        tagline: String = "",
        trailer: String = "",
    ): NfoData = withContext(Dispatchers.IO) {
        val entry = db.libraryDao().getEntry(entryId)
            ?: throw IllegalStateException("条目不存在")
        val nfoText = NfoParser.build(
            title = title,
            year = year,
            mediaType = mediaType,
            plot = plot,
            actors = actors,
            originalTitle = originalTitle,
            director = director,
            genres = genres,
            rating = rating,
            runtimeMinutes = runtimeMinutes,
            premiered = premiered,
            studio = studio,
            countryCode = countryCode,
            mpaa = mpaa,
            tagline = tagline,
            trailer = trailer,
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

    /**
     * 保存播放页截下来的两张海报。
     *
     * 抓帧和裁剪在播放页做完了（画面就在屏幕上，PixelCopy 直接读像素），
     * 这里只负责落盘和（可选）上传，不再碰视频源。
     */
    suspend fun saveCapturedPosters(
        entryId: String,
        portrait: android.graphics.Bitmap,
        landscape: android.graphics.Bitmap,
        uploadToCloud: Boolean,
    ): CaptureResult = withContext(Dispatchers.IO) {
        val entry = db.libraryDao().getEntry(entryId)
            ?: return@withContext CaptureResult.Failure("条目不存在")

        val dir = entryDir(entry.libraryId, entryId)
        dir.mkdirs()

        val baseName = entry.remoteFileName.substringBeforeLast('.', entry.remoteFileName)
            .ifBlank { "video" }

        val portraitFile = File(dir, "$baseName-poster.jpg")
        val landscapeFile = File(dir, "$baseName-fanart.jpg")

        val ok = runCatching {
            portraitFile.outputStream().use { portrait.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            landscapeFile.outputStream().use { landscape.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        }.isSuccess

        portrait.recycle()
        landscape.recycle()

        if (!ok) return@withContext CaptureResult.Failure("保存图片失败，可能是存储空间不足")

        // 本地立即生效：详情页马上能看到
        db.libraryDao().upsertEntry(
            entry.copy(
                posterLocalPath = portraitFile.absolutePath,
                fanartLocalPath = landscapeFile.absolutePath,
            )
        )

        val uploadNote = if (uploadToCloud) {
            uploadPosters(entry, portraitFile, landscapeFile)
        } else null

        CaptureResult.Success(
            portraitPath = portraitFile.absolutePath,
            landscapePath = landscapeFile.absolutePath,
            uploadNote = uploadNote,
        )
    }

    /**
     * 把两张海报传到视频所在的网盘目录。
     *
     * 文件名用 `原视频名-poster.jpg` / `原视频名-fanart.jpg`，
     * 这样同目录多个视频时不会互相覆盖。
     */
    /**
     * 查这个条目本地有哪些可上传的文件。
     *
     * 让上传对话框能准确显示：哪些有、哪些没有（没截过图就不能选图片）。
     */
    suspend fun uploadableFiles(entryId: String): UploadableInfo =
        withContext(Dispatchers.IO) {
            val entry = db.libraryDao().getEntry(entryId)
                ?: return@withContext UploadableInfo(false, false, 0)
            val dir = entryDir(entry.libraryId, entryId)

            val hasNfo = File(dir, "meta.nfo").let { it.exists() && it.length() > 0 }
            val imageCount = listOf(
                entry.posterLocalPath,
                entry.fanartLocalPath,
                entry.thumbLocalPath,
            ).count { path ->
                path != null && File(path).let { it.exists() && it.length() > 0 }
            }
            UploadableInfo(hasNfo = hasNfo, hasImages = imageCount > 0, imageCount = imageCount)
        }

    /**
     * 把条目本地的 NFO 和/或图片上传到视频所在的网盘目录。
     *
     * 用户手工改过 NFO、换过海报之后，需要能把本地的成果推回云盘，
     * 否则下次刷新会被网盘的旧文件覆盖掉。
     *
     * **可以选择传什么**：截图流程本身可能已经把图片传上去了，
     * 再传一遍纯属浪费流量，而且会让网盘文件 ID 变化（触发重新下载）。
     * 所以分成 NFO 和图片两个开关，各传各的。
     *
     * 只传真正存在的文件，缺哪个跳过并在结果里说明。
     */
    suspend fun uploadAllToCloud(
        entryId: String,
        uploadNfo: Boolean = true,
        uploadImages: Boolean = true,
    ): UploadAllResult =
        withContext(Dispatchers.IO) {
            val entry = db.libraryDao().getEntry(entryId)
                ?: return@withContext UploadAllResult.Failure("条目不存在")

            val dir = entryDir(entry.libraryId, entryId)
            val base = entry.remoteFileName.substringBeforeLast('.', entry.remoteFileName)
                .ifBlank { "video" }

            // 文件名要和网盘侧约定一致，刷新时才能对上
            val files = buildList {
                if (uploadNfo) {
                    File(dir, "meta.nfo")
                        .takeIf { it.exists() && it.length() > 0 }
                        ?.let { add(NfoUpload(it, "$base.nfo")) }
                }
                if (uploadImages) {
                    entry.posterLocalPath?.let { File(it) }
                        ?.takeIf { it.exists() && it.length() > 0 }
                        ?.let { add(NfoUpload(it, "$base-poster.jpg")) }
                    entry.fanartLocalPath?.let { File(it) }
                        ?.takeIf { it.exists() && it.length() > 0 }
                        ?.let { add(NfoUpload(it, "$base-fanart.jpg")) }
                    entry.thumbLocalPath?.let { File(it) }
                        ?.takeIf { it.exists() && it.length() > 0 }
                        ?.let { add(NfoUpload(it, "$base-thumb.jpg")) }
                }
            }

            if (files.isEmpty()) {
                val what = when {
                    uploadNfo && uploadImages -> "NFO 和图片"
                    uploadNfo -> "NFO"
                    uploadImages -> "图片"
                    else -> "（未选择任何内容）"
                }
                return@withContext UploadAllResult.Failure("本地没有可上传的$what")
            }

            CrashLogger.log(
                appContext, "UploadAll",
                "开始上传 ${files.size} 个文件到 target=${entry.remoteParentId}：" +
                    files.joinToString(", ") { it.name },
            )

            val api = accounts.apiFor(entry.accountId)
            val uploader = SmallFileUploader(api) { msg ->
                CrashLogger.log(appContext, "UploadAll", msg)
            }
            val ok = mutableListOf<String>()
            val failed = mutableListOf<String>()
            val skipped = mutableListOf<String>()

            files.forEach { item ->
                when (val r = uploader.upload(entry.remoteParentId, item.name, item.file)) {
                    is SmallFileUploader.Result.Success ->
                        if (r.skipped) skipped.add(item.name) else ok.add(item.name)
                    is SmallFileUploader.Result.Failure ->
                        failed.add("${item.name}（${r.reason}）")
                }
            }

            val summary = buildString {
                append("成功 ${ok.size} 个")
                if (skipped.isNotEmpty()) append("，跳过 ${skipped.size} 个（同名已存在）")
                if (failed.isNotEmpty()) {
                    append("，失败 ${failed.size} 个：")
                    append(failed.joinToString("；"))
                }
            }
            CrashLogger.log(appContext, "UploadAll", summary)

            if (ok.isEmpty()) {
                UploadAllResult.Failure(summary)
            } else {
                UploadAllResult.Success(ok.size, failed.size, summary)
            }
        }

    private suspend fun uploadPosters(
        entry: MediaEntryEntity,
        portrait: File,
        landscape: File,
    ): String {
        return try {
            val api = accounts.apiFor(entry.accountId)
            val uploader = SmallFileUploader(api) { msg ->
                CrashLogger.log(appContext, "PosterUpload", msg)
            }
            val parentId = entry.remoteParentId

            CrashLogger.log(
                appContext, "PosterUpload",
                "开始上传 target=$parentId 竖版=${portrait.length()}B 横版=${landscape.length()}B",
            )

            val base = entry.remoteFileName.substringBeforeLast('.', entry.remoteFileName)
            val p1 = uploader.upload(
                targetDirId = parentId,
                fileName = "$base-poster.jpg",
                file = portrait,
            )
            val p2 = uploader.upload(
                targetDirId = parentId,
                fileName = "$base-fanart.jpg",
                file = landscape,
            )

            val result = when {
                p1 is SmallFileUploader.Result.Success &&
                    p2 is SmallFileUploader.Result.Success ->
                    "已上传到网盘同目录"

                p1 is SmallFileUploader.Result.Failure ->
                    "海报上传失败：${p1.reason}（本地已保存）"

                else -> "横版上传失败，竖版已上传"
            }
            CrashLogger.log(appContext, "PosterUpload", "结果：$result")
            result
        } catch (e: Exception) {
            CrashLogger.log(appContext, "PosterUpload", "异常：${e.message}")
            "上传失败：${e.message}（本地已保存）"
        }
    }

    suspend fun deleteEntry(entryId: String) = withContext(Dispatchers.IO) {
        // 先清关联数据，避免留下孤儿行
        db.libraryDao().deleteActorsOf(entryId)
        db.libraryDao().deleteGenresOf(entryId)
        val entry = db.libraryDao().getEntry(entryId) ?: return@withContext
        db.libraryDao().deleteEntry(entryId)
        runCatching { entryDir(entry.libraryId, entryId).deleteRecursively() }
    }

    /**
     * 为一个目录下**已入库**的视频同步刮削附件。
     *
     * 用于库管理页刷新：先刷新目录缓存，再根据目录里当前的附件情况
     * 更新已有条目的 nfo / 海报。之前刷新只更新目录列表，已入库的视频
     * 刮削信息永远不会更新，这正是用户反馈的问题。
     *
     * @param dirEntries 该目录刷新后的条目（用于配对附件）
     * @return 实际更新的条目数
     */
    suspend fun syncArtifactsForDir(
        libraryId: String,
        accountId: String,
        dirId: String,
        dirEntries: List<top.literpan.app.domain.ScanEntry>,
        force: Boolean = false,
    ): SyncResult = withContext(Dispatchers.IO) {
        val videos = dirEntries.filter { !it.isDir && MediaFormats.isMedia(it.name) }
        if (videos.isEmpty()) return@withContext SyncResult(0, 0)

        // 用与扫描完全一致的配对逻辑，保证规则统一
        val index = top.literpan.app.domain.ArtifactIndex.from(dirEntries)
        var checked = 0
        var updated = 0
        val errors = mutableListOf<String>()

        videos.forEach { v ->
            val entry = db.libraryDao().findEntry(libraryId, v.id) ?: return@forEach
            checked++
            val matched = index.match(v.name)
            val artifacts = ArtifactSet(
                nfo = matched.nfo,
                poster = matched.poster,
                fanart = matched.fanart,
                thumb = matched.thumb,
            )
            if (artifacts.isEmpty) return@forEach
            if (!force && !needsArtifactRefresh(entry, artifacts)) return@forEach

            val result = runCatching { fetchArtifacts(entry.id, artifacts, force) }
                .getOrElse { FetchResult(0, listOf(it.message.orEmpty())) }
            if (result.successCount > 0) updated++
            // NFO 失败要单独挑出来提示，否则「有图无信息」时用户完全不知道为什么
            result.nfoError?.let { errors += "${v.name}: $it" }
            result.errors.take(1).forEach { errors += "${v.name}: $it" }
        }

        SyncResult(checked, updated, errors)
    }

    /**
     * 判断附件是否需要重新下载。
     *
     * 规则：网盘上该附件的 fileId 与本地记录的不同 → 需要更新。
     * 本地还没下载过（记录为空）→ 需要下载。
     * 网盘上已没有该附件（artifacts 里为 null）→ 不动（不主动删本地已有的）。
     */
    private fun needsArtifactRefresh(entry: MediaEntryEntity, artifacts: ArtifactSet): Boolean {
        fun changed(incoming: ScannedArtifact?, recorded: String?, localPath: String?): Boolean {
            if (incoming == null) return false
            // 本地没有文件 → 一定需要下载（覆盖旧版本升级上来的条目）
            if (localPath.isNullOrBlank() || !File(localPath).exists()) return true
            // fileId 不同 → 网盘上换过图，需要更新
            return incoming.fileId != recorded
        }
        return changed(artifacts.nfo, entry.nfoRemoteId, entry.nfoLocalPath) ||
            changed(artifacts.poster, entry.posterRemoteId, entry.posterLocalPath) ||
            changed(artifacts.fanart, entry.fanartRemoteId, entry.fanartLocalPath) ||
            changed(artifacts.thumb, entry.thumbRemoteId, entry.thumbLocalPath)
    }

    /**
     * 从网盘原文件夹抓取刮削附件并存到本地。
     *
     * 支持的结构（用户已整理好的形态）：
     * ```
     * 文件夹/
     *   视频.mkv
     *   视频.mkv.nfo 或 视频.nfo
     *   poster.jpg  fanart.jpg  thumb.jpg
     * ```
     *
     * 每一项失败不影响其他项；返回实际成功的文件名列表。
     */
    suspend fun fetchArtifacts(
        entryId: String,
        artifacts: ArtifactSet,
        force: Boolean = false,
    ): FetchResult =
        withContext(Dispatchers.IO) {
            val entry = db.libraryDao().getEntry(entryId)
                ?: return@withContext FetchResult(0, listOf("条目不存在"))

            val api = accounts.apiFor(entry.accountId)
            val ua = accounts.currentUserAgent()
            val dir = entryDir(entry.libraryId, entryId).apply { mkdirs() }
            val fetched = mutableListOf<String>()
            val errors = mutableListOf<String>()
            var nfoError: String? = null

            var posterPath = entry.posterLocalPath
            var fanartPath = entry.fanartLocalPath
            var thumbPath = entry.thumbLocalPath
            var nfoPath = entry.nfoLocalPath
            var nfoRemoteId = entry.nfoRemoteId
            var posterRemoteId = entry.posterRemoteId
            var fanartRemoteId = entry.fanartRemoteId
            var thumbRemoteId = entry.thumbRemoteId

            // ---- NFO：下载后按同样链路解析
            artifacts.nfo?.let { art ->
                if (!force && art.fileId == entry.nfoRemoteId && !entry.nfoLocalPath.isNullOrBlank()) {
                    // 未变化且本地已有，跳过下载
                } else runCatching {
                    val bytes = download(api, ua, art, entry.remoteFileName)
                    val target = File(dir, "meta.nfo")
                    target.writeBytes(bytes)
                    val parsed = NfoParser.parse(target.readText(Charsets.UTF_8))
                    // 注意：applyNfo 会写库，之后必须重新读回最新状态，
                    // 否则末尾那次 upsert 会把解析结果覆盖回旧值
                    applyNfo(entry, parsed, nfoRemoteId = art.fileId)
                    nfoPath = target.absolutePath
                    nfoRemoteId = art.fileId
                    fetched += art.name
                }.onFailure {
                    nfoError = "NFO 解析失败：${it.message}"
                    errors += nfoError!!
                }
            }

            // 关键：NFO 解析后重新读取，带上最新的 title/plot/metaState，
            // 避免下面用旧 entry 覆盖掉刚解析出的元数据
            val latest = db.libraryDao().getEntry(entryId) ?: entry

            // ---- 图片：直接落盘
            suspend fun saveImage(art: ScannedArtifact?, fileName: String, recorded: String?): String? {
                if (art == null) return null
                // 未变化且本地已有文件时跳过下载
                if (!force && art.fileId == recorded) {
                    val existing = File(dir, fileName)
                    if (existing.exists()) return existing.absolutePath
                }
                return runCatching {
                    val bytes = download(api, ua, art, fileName)
                    val target = File(dir, fileName)
                    target.writeBytes(bytes)
                    fetched += art.name
                    target.absolutePath
                }.getOrElse {
                    errors += "${art.name}: ${it.message}"
                    null
                }
            }

            saveImage(artifacts.poster, "poster.jpg", entry.posterRemoteId)?.let { posterPath = it }
            saveImage(artifacts.fanart, "fanart.jpg", entry.fanartRemoteId)?.let { fanartPath = it }
            saveImage(artifacts.thumb, "thumb.jpg", entry.thumbRemoteId)?.let { thumbPath = it }

            // 兜底：没有 poster 但有 fanart 时，海报墙用 fanart 也能看
            if (posterPath.isNullOrBlank() && !fanartPath.isNullOrBlank()) {
                posterPath = fanartPath
            }

            // 有任意刮削附件落到本地，就算「已配置」，不再只看是否有 nfo。
            // 之前只认 nfo，导致只有海报的条目永远显示「待配置」。
            val hasAnyLocalArtifact = !posterPath.isNullOrBlank() ||
                !fanartPath.isNullOrBlank() ||
                !thumbPath.isNullOrBlank() ||
                !nfoPath.isNullOrBlank()

            db.libraryDao().upsertEntry(
                latest.copy(
                    nfoLocalPath = nfoPath,
                    posterLocalPath = posterPath,
                    fanartLocalPath = fanartPath,
                    thumbLocalPath = thumbPath,
                    nfoRemoteId = nfoRemoteId,
                    posterRemoteId = posterRemoteId,
                    fanartRemoteId = fanartRemoteId,
                    thumbRemoteId = thumbRemoteId,
                    metaState = if (hasAnyLocalArtifact) META_NFO else latest.metaState,
                )
            )
            FetchResult(fetched.size, errors, nfoError)
        }

    /** 取直链并下载到内存。附件都很小（图片/文本），直接读进 byte 数组。 */
    private suspend fun download(
        api: top.literpan.app.data.remote.Pan115Api,
        ua: String,
        art: ScannedArtifact,
        fallbackName: String,
    ): ByteArray {
        val link = api.resolveDownloadUrl(art.pickCode, ua, fallbackName)
        val req = okhttp3.Request.Builder()
            .url(link.url)
            .header("User-Agent", ua)
            .header("Referer", "https://115.com/")
            .header("Accept-Encoding", "identity")
            .build()
        attachmentClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} 下载 ${art.name} 失败")
            val body = resp.body ?: throw IOException("${art.name} 响应为空")
            val bytes = body.bytes()
            if (bytes.isEmpty()) throw IOException("${art.name} 内容为空")
            return bytes
        }
    }

    private val attachmentClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    suspend fun markStale(entryId: String, stale: Boolean) {
        db.libraryDao().markStale(entryId, stale)
    }

    suspend fun savePickCode(entryId: String, pickCode: String) = withContext(Dispatchers.IO) {
        val entry = db.libraryDao().getEntry(entryId) ?: return@withContext
        db.libraryDao().upsertEntry(entry.copy(pickCode = pickCode))
    }

    /**
     * 把 NFO 解析结果写入数据库。
     *
     * 所有字段都落到**结构化列**，演员和类型写进关联表 ——
     * 不再塞 JSON，这样才能建索引、按演员/类型做 SQL 查询。
     */
    private suspend fun applyNfo(
        entry: MediaEntryEntity,
        parsed: NfoData,
        season: Int? = entry.season,
        episode: Int? = entry.episode,
        nfoRemoteId: String? = entry.nfoRemoteId,
    ) {
        val dao = db.libraryDao()
        val genres = parsed.extra["genre"].orEmpty()
            .split('/', '、', ',', '|')
            .map { it.trim() }
            .filter { it.isNotBlank() }

        dao.upsertEntry(
            entry.copy(
                metaState = META_NFO,
                nfoRemoteId = nfoRemoteId,
                nfoLocalPath = File(entryDir(entry.libraryId, entry.id), "meta.nfo").absolutePath,
                mediaType = parsed.mediaType.ifBlank {
                    when (entry.mediaType) {
                        MEDIA_MOVIE, MEDIA_TV -> entry.mediaType
                        else -> MEDIA_UNKNOWN
                    }
                },
                title = parsed.title.ifBlank {
                    entry.title.ifBlank { MediaFormats.titleFromFileName(entry.remoteFileName) }
                },
                originalTitle = parsed.originalTitle,
                year = parsed.year,
                plot = parsed.plot,
                rating = parsed.extra["rating"]?.toDoubleOrNull(),
                runtimeMinutes = parsed.extra["runtime"]?.toIntOrNull(),
                director = parsed.extra["director"].orEmpty(),
                premiered = parsed.extra["premiered"].orEmpty(),
                studio = parsed.extra["studio"].orEmpty(),
                num = parsed.extra["num"].orEmpty(),
                countryCode = parsed.extra["countryCode"].orEmpty(),
                mpaa = parsed.extra["mpaa"].orEmpty(),
                trailer = parsed.extra["trailer"].orEmpty(),
                seriesName = parsed.extra["series"].orEmpty(),
                setName = parsed.extra["set"].orEmpty(),
                tagline = parsed.extra["tagline"].orEmpty(),
                tmdbId = parsed.tmdbId,
                season = season,
                episode = episode,
                // 结构化数据已经落库，遗留 JSON 列不再写入
                actorsJson = "[]",
                metaJson = "{}",
            )
        )

        // 演员：先清后插，避免重解析后残留旧演员
        dao.deleteActorsOf(entry.id)
        if (parsed.actors.isNotEmpty()) {
            dao.upsertActors(
                parsed.actors.mapIndexed { index, a ->
                    EntryActorEntity(
                        entryId = entry.id,
                        name = a.name,
                        role = a.role,
                        thumb = a.thumb,
                        order = index,
                    )
                }
            )
        }

        // 类型
        dao.deleteGenresOf(entry.id)
        if (genres.isNotEmpty()) {
            dao.upsertGenres(genres.distinct().map { EntryGenreEntity(entry.id, it) })
        }
    }

    fun entryDir(libraryId: String, entryId: String): File =
        File(File(File(root, libraryId), "entries"), entryId)
}

/** 截图海报的结果 */
sealed interface CaptureResult {
    data class Success(
        val portraitPath: String,
        val landscapePath: String,
        /** 上传到网盘的附加说明；null 表示没要求上传 */
        val uploadNote: String?,
    ) : CaptureResult

    data class Failure(val reason: String) : CaptureResult
}

data class InboundFile(
    val fileId: String,
    val parentId: String,
    val name: String,
    val size: Long,
    val path: String,
    val pickCode: String,
    /** 同目录刮削附件，入库后自动下载 */
    val artifacts: ArtifactSet = ArtifactSet(),
)

/** 一个视频对应的刮削附件集合 */
data class ArtifactSet(
    val nfo: ScannedArtifact? = null,
    val poster: ScannedArtifact? = null,
    val fanart: ScannedArtifact? = null,
    val thumb: ScannedArtifact? = null,
) {
    val isEmpty: Boolean
        get() = nfo == null && poster == null && fanart == null && thumb == null
}

data class FetchResult(
    val successCount: Int,
    val errors: List<String>,
    /** NFO 单独失败时置位，便于上层明确提示「有图但没解析出信息」 */
    val nfoError: String? = null,
)

/** 目录级刮削同步结果 */
data class SyncResult(
    /** 该目录下已入库的视频数 */
    val checkedEntries: Int,
    /** 实际更新了附件的条目数 */
    val updatedEntries: Int,
    val errors: List<String> = emptyList(),
)

data class AddResult(
    val added: Int,
    val skipped: Int,
    /** 已存在但刮削附件有更新、被重新同步的条目数 */
    val updated: Int = 0,
    val artifactCount: Int,
    val errors: List<String>,
)

/**
 * metaJson / actorsJson 的编解码。
 *
 * **用 org.json（Android 内置），不用 Moshi，也不碰正则。**
 *
 * 走过两次弯路：
 * 1. 用正则解析 JSON —— 裸 `}` 在 Android ICU 下编译失败，直接崩。
 * 2. 改用 Moshi + KotlinJsonAdapterFactory —— 该工厂依赖 kotlin-reflect，
 *    项目没这个依赖，release 包经 R8 后失效，解析静默返回空，
 *    结果是「评分、演员全都不显示」。
 *
 * 这两个字段结构极简单（string -> string / 三个 string 的对象数组），
 * org.json 完全够用，零反射、零混淆风险。
 */
object MetaJsonCodec {

    fun toJson(map: Map<String, String>): String = runCatching {
        org.json.JSONObject().apply {
            map.forEach { (k, v) -> put(k, v) }
        }.toString()
    }.getOrElse { "{}" }

    fun parse(json: String): Map<String, String> {
        if (json.isBlank() || json == "{}") return emptyMap()
        return runCatching {
            val obj = org.json.JSONObject(json)
            buildMap {
                obj.keys().forEach { key ->
                    val value = obj.opt(key)
                    if (value != null && value != org.json.JSONObject.NULL) {
                        put(key, value.toString())
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun parseActors(json: String): List<ActorEntry> {
        if (json.isBlank() || json == "[]") return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name").orEmpty()
                if (name.isBlank()) return@mapNotNull null
                ActorEntry(
                    name = name,
                    role = o.optString("role").orEmpty(),
                    thumb = o.optString("thumb").orEmpty(),
                )
            }
        }.getOrDefault(emptyList())
    }
}

/** 演员数据，与 NfoParser.actorsJson 的输出结构一致 */
data class ActorEntry(
    val name: String = "",
    val role: String = "",
    val thumb: String = "",
)

fun parseMetaJson(json: String): Map<String, String> = MetaJsonCodec.parse(json)

fun parseActorsJson(json: String): List<ActorEntry> = MetaJsonCodec.parseActors(json)

private fun Map<String, String>.toJson(): String = MetaJsonCodec.toJson(this)

/** 待上传的本地文件与其在网盘上的目标文件名 */
private data class NfoUpload(val file: File, val name: String)

/** 整条目上传的结果 */
sealed interface UploadAllResult {
    data class Success(val uploaded: Int, val failed: Int, val summary: String) :
        UploadAllResult

    data class Failure(val reason: String) : UploadAllResult
}

/** 条目本地可上传的内容概况，用于上传对话框 */
data class UploadableInfo(
    val hasNfo: Boolean,
    val hasImages: Boolean,
    val imageCount: Int,
)
