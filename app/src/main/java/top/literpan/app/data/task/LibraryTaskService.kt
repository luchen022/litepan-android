package top.literpan.app.data.task

import top.literpan.app.data.AccountRepository
import top.literpan.app.data.ArtifactSet
import top.literpan.app.data.DirectoryRepository
import top.literpan.app.data.InboundFile
import top.literpan.app.data.LibraryRepository
import top.literpan.app.data.local.LibraryEntity
import top.literpan.app.domain.MediaFormats
import top.literpan.app.domain.MediaScanner
import top.literpan.app.domain.ScanEntry

/**
 * 把库里耗时的操作包装成后台任务。
 *
 * 这些操作以前都跑在 ViewModel 的 viewModelScope 里，用户切个 Tab
 * 或关掉面板就中断了，也不会留下任何可见状态。现在统一交给 TaskManager：
 * 排队执行、有进度、可取消、完成有结果。
 */
class LibraryTaskService(
    private val tasks: TaskManager,
    private val dirRepo: DirectoryRepository,
    private val libraryRepo: LibraryRepository,
    private val accounts: AccountRepository,
) {

    /**
     * 扫描一个文件夹，找出全部视频与刮削附件。
     * 扫完不自动入库，交由调用方在确认页勾选后调 [startImport]。
     */
    fun startScan(
        library: LibraryEntity,
        dirId: String,
        dirName: String,
        includeSubDirs: Boolean,
        onScanned: (ScanTaskResult) -> Unit,
    ): String = tasks.start(
        kind = TaskKind.SCAN,
        title = "扫描「$dirName」",
    ) {
        val scanner = MediaScanner(
            listDir = { id ->
                // 这里在挂起函数里，可以检查取消并等待恢复
                checkpoint()
                dirRepo.listDirCached(library.accountId, id).entries
            }
        )
        val result = scanner.scan(
            rootId = dirId,
            rootName = dirName,
            includeSubDirs = includeSubDirs,
            onProgress = { dirs, files ->
                progress(dirs, "已扫描 $dirs 个目录，找到 $files 个视频")
            },
        )
        checkpoint()
        val payload = ScanTaskResult(
            dirId = dirId,
            dirName = dirName,
            files = result.files,
            skippedNonMedia = result.skippedNonMedia,
            skippedDirs = result.skippedDirs,
            truncated = result.truncated,
            matchedArtifacts = result.matchedArtifacts,
            dirs = result.dirs,
        )
        onScanned(payload)
        "扫描完成：找到 ${result.files.size} 个视频" +
            if (result.matchedArtifacts > 0) "，配对 ${result.matchedArtifacts} 个刮削附件" else ""
    }

    /**
     * 入库。files 已由调用方勾选好。
     */
    fun startImport(
        library: LibraryEntity,
        files: List<InboundFile>,
        withArtifacts: Boolean,
        onDone: (String) -> Unit = {},
    ): String = tasks.start(
        kind = TaskKind.IMPORT,
        title = "入库 ${files.size} 个视频",
    ) {
        setTotal(files.size)
        val result = libraryRepo.addFiles(
            libraryId = library.id,
            accountId = library.accountId,
            files = files,
            withArtifacts = withArtifacts,
            onProgress = { done, total, current ->
                progress(done, current.ifBlank { "共 $total 个" })
            },
        )
        checkpoint()
        val summary = buildString {
            append("已入库 ${result.added} 个")
            if (result.updated > 0) append("，更新刮削 ${result.updated} 个")
            if (result.artifactCount > 0) append("，抓取 ${result.artifactCount} 个附件")
            if (result.errors.isNotEmpty()) append("；${result.errors.first()}")
        }
        onDone(summary)
        summary
    }

    /**
     * 刷新单个目录：绕过缓存重拉 + 同步已入库视频的刮削。
     */
    fun startRefreshDir(
        library: LibraryEntity,
        dirId: String,
        dirName: String,
        forceScrape: Boolean,
    ): String = tasks.start(
        kind = TaskKind.REFRESH_DIR,
        title = "刷新「$dirName」",
    ) {
        detail("正在拉取目录…")
        val refreshed = dirRepo.refreshDir(library.accountId, dirId)
        checkpoint()

        detail("正在同步刮削信息…")
        val sync = libraryRepo.syncArtifactsForDir(
            libraryId = library.id,
            accountId = library.accountId,
            dirId = dirId,
            dirEntries = refreshed.entries,
            force = forceScrape,
        )
        checkpoint()

        buildString {
            append("目录 ${refreshed.entries.size} 项")
            if (refreshed.changed) append("（有变化）")
            append("；已入库 ${sync.checkedEntries} 个视频，更新刮削 ${sync.updatedEntries} 个")
            sync.errors.firstOrNull()?.let { append("；$it") }
        }
    }

    /**
     * 递归刷新整棵子树。每个目录都做「重拉 + 刮削同步」。
     */
    fun startRefreshRecursive(
        library: LibraryEntity,
        rootId: String,
        rootName: String,
        forceScrape: Boolean,
    ): String = tasks.start(
        kind = TaskKind.REFRESH_RECURSIVE,
        title = "递归刷新「$rootName」",
    ) {
        val pending = ArrayDeque<String>()
        pending.add(rootId)
        val visited = mutableSetOf<String>()
        var dirs = 0
        var syncedEntries = 0
        var failed = 0
        // 防御：万一目录结构成环或异常庞大
        val guardLimit = 300

        while (pending.isNotEmpty() && dirs < guardLimit) {
            checkpoint()
            val id = pending.removeFirst()
            if (!visited.add(id)) continue

            progress(dirs, "已处理 $dirs 个目录，更新刮削 $syncedEntries 个")
            val refreshed = runCatching { dirRepo.refreshDir(library.accountId, id) }
                .getOrNull()
            if (refreshed == null) {
                failed++
                continue
            }
            dirs++
            refreshed.entries.filter { it.isDir }.forEach { pending.add(it.id) }

            runCatching {
                val sync = libraryRepo.syncArtifactsForDir(
                    libraryId = library.id,
                    accountId = library.accountId,
                    dirId = id,
                    dirEntries = refreshed.entries,
                    force = forceScrape,
                )
                syncedEntries += sync.updatedEntries
            }.onFailure { failed++ }
        }

        buildString {
            append("处理 $dirs 个目录，更新刮削 $syncedEntries 个")
            if (failed > 0) append("，失败 $failed 个")
            if (dirs >= guardLimit) append("（已达 ${guardLimit} 个目录上限）")
        }
    }
}

/** 扫描任务产出的数据，用于填充确认页 */
data class ScanTaskResult(
    val dirId: String,
    val dirName: String,
    val files: List<top.literpan.app.domain.ScannedFile>,
    val skippedNonMedia: Int,
    val skippedDirs: Int,
    val truncated: Boolean,
    val matchedArtifacts: Int,
    /** 扫描走过的目录树，用于文件夹圆点的递归聚合 */
    val dirs: List<top.literpan.app.domain.ScannedDir> = emptyList(),
)

/** 从 ScanEntry 构造 InboundFile（保留相对路径与附件） */
fun buildInboundFiles(
    entries: List<top.literpan.app.domain.ScannedFile>,
    selected: Set<String>,
): List<InboundFile> = entries
    .filter { it.fileId in selected }
    .map {
        InboundFile(
            fileId = it.fileId,
            parentId = it.parentId,
            name = it.name,
            size = it.size,
            path = it.relativePath,
            pickCode = it.pickCode,
            artifacts = ArtifactSet(
                nfo = it.nfo,
                poster = it.poster,
                fanart = it.fanart,
                thumb = it.thumb,
            ),
        )
    }

/** 从扫描条目里挑出可直接入库的视频（选文件模式用） */
fun ScanEntry.isImportableMedia(): Boolean =
    !isDir && MediaFormats.isMedia(name)
