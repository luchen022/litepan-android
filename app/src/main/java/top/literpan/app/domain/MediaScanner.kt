package top.literpan.app.domain

/**
 * 目录扫描结果。
 */
data class ScanResult(
    val files: List<ScannedFile>,
    val skippedNonMedia: Int,
    val skippedDirs: Int,
    val truncated: Boolean,
    val reachedLimit: Boolean,
    /** 成功配对到视频的附件数量（nfo + 图片） */
    val matchedArtifacts: Int = 0,
    /**
     * 扫描过程中走过的目录，含父子关系。
     *
     * 用途：文件夹右侧圆点要做**递归聚合** ——
     * A 下面有 A1..A10，A1 全选了，A 应显示半满。
     * 光看每个目录自己的文件不够，必须知道谁是谁的子目录。
     */
    val dirs: List<ScannedDir> = emptyList(),
)

/** 扫描过程中经过的一个目录 */
data class ScannedDir(
    val dirId: String,
    val parentId: String?,
    val name: String,
)

/** 扫描到的附件（nfo / 图片） */
data class ScannedArtifact(
    val fileId: String,
    val name: String,
    val pickCode: String,
)

data class ScannedFile(
    val fileId: String,
    val parentId: String,
    /** 相对扫描根目录的路径，形如 "S01/E01.mkv"；根下文件则为文件名 */
    val relativePath: String,
    val name: String,
    val size: Long,
    val pickCode: String,
    /** 同目录下的 `<视频名>.nfo` */
    val nfo: ScannedArtifact? = null,
    val poster: ScannedArtifact? = null,
    val fanart: ScannedArtifact? = null,
    val thumb: ScannedArtifact? = null,
) {
    val hasAnyArtifact: Boolean
        get() = nfo != null || poster != null || fanart != null || thumb != null
}

/**
 * 远程目录扫描器。
 *
 * 除了找视频，还会把**同目录**的刮削附件配对到每个视频：
 * ```
 * 文件夹/
 *   视频.mkv
 *   视频.mkv.nfo 或 视频.nfo
 *   poster.jpg / fanart.jpg / thumb.jpg
 * ```
 *
 * 图片是目录级共享的（一个文件夹多集共用一张海报），所以同目录内所有视频都挂上。
 *
 * 与网络层解耦：只依赖 `listDir` 函数，便于单元测试。
 * 规则对齐 requirements.md 2.3.4「文件夹扫描规则」。
 */
class MediaScanner(
    private val listDir: suspend (dirId: String) -> List<ScanEntry>,
    private val maxFiles: Int = 5000,
    private val maxDirs: Int = 200,
) {

    suspend fun scan(
        rootId: String,
        rootName: String = "",
        includeSubDirs: Boolean = true,
        onProgress: (scannedDirs: Int, foundFiles: Int) -> Unit = { _, _ -> },
    ): ScanResult {
        val files = mutableListOf<ScannedFile>()
        var skippedMedia = 0
        var skippedDirs = 0
        var dirsVisited = 0
        var limitHit = false
        var matchedArtifacts = 0

        // 广度优先，避免深层递归爆栈
        val queue = ArrayDeque<Triple<String, String, String?>>() // dirId, prefix, parentId
        queue.add(Triple(rootId, "", null))

        // 记录走过的目录，供上层做递归聚合
        val dirs = mutableListOf<ScannedDir>()
        dirs += ScannedDir(dirId = rootId, parentId = null, name = rootName)

        while (queue.isNotEmpty()) {
            if (files.size >= maxFiles) {
                limitHit = true
                break
            }
            if (dirsVisited >= maxDirs) {
                limitHit = true
                break
            }

            val (dirId, prefix, parentId) = queue.removeFirst()
            dirsVisited++
            onProgress(dirsVisited, files.size)

            val entries = try {
                listDir(dirId)
            } catch (e: Exception) {
                // 单个子目录失败不该让整个扫描崩掉
                skippedDirs++
                continue
            }

            // 先在本目录内配对附件，再处理视频
            val mediaEntries = entries.filter { !it.isDir && MediaFormats.isMedia(it.name) }
            val artifactIndex = ArtifactIndex.from(entries)

            for (entry in entries) {
                if (entry.isDir) {
                    if (MediaFormats.shouldSkipDir(entry.name)) {
                        skippedDirs++
                        continue
                    }
                    if (includeSubDirs) {
                        val childPrefix = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                        dirs += ScannedDir(dirId = entry.id, parentId = dirId, name = entry.name)
                        queue.add(Triple(entry.id, childPrefix, dirId))
                    } else {
                        skippedDirs++
                    }
                }
            }

            for (media in mediaEntries) {
                if (files.size >= maxFiles) {
                    limitHit = true
                    break
                }
                val rel = if (prefix.isEmpty()) media.name else "$prefix/${media.name}"
                val matched = artifactIndex.match(media.name)
                if (matched.anyFound) matchedArtifacts += matched.countFound()
                files += ScannedFile(
                    fileId = media.id,
                    parentId = dirId,
                    relativePath = rel,
                    name = media.name,
                    size = media.size,
                    pickCode = media.pickCode,
                    nfo = matched.nfo,
                    poster = matched.poster,
                    fanart = matched.fanart,
                    thumb = matched.thumb,
                )
            }

            // 非媒体文件不计入 skipped 的只有被配对的附件，其余照旧计数
            skippedMedia += entries.count {
                !it.isDir && !MediaFormats.isMedia(it.name) && !artifactIndex.isArtifact(it.name)
            }
        }

        return ScanResult(
            files = files,
            skippedNonMedia = skippedMedia,
            skippedDirs = skippedDirs,
            truncated = limitHit,
            reachedLimit = files.size >= maxFiles,
            matchedArtifacts = matchedArtifacts,
        )
    }
}

/** 扫描器需要的目录条目最小信息，避免依赖网络层类型 */
data class ScanEntry(
    val id: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val pickCode: String,
)

/** 一个目录内的附件索引，负责把附件配到具体视频 */
internal class ArtifactIndex(
    private val nfos: List<ScanEntry>,
    private val posters: List<ScanEntry>,
    private val fanarts: List<ScanEntry>,
    private val thumbs: List<ScanEntry>,
    private val allArtifactNames: Set<String>,
) {

    fun isArtifact(name: String): Boolean =
        allArtifactNames.contains(name.lowercase())

    /**
     * nfo 优先按 `<视频完整名>.nfo`（含扩展名，如 a.mkv.nfo），
     * 再按 `<视频去扩展名>.nfo`（如 a.nfo）。
     */
    fun match(videoName: String): MatchedArtifacts {
        val lower = videoName.lowercase()
        val baseName = lower.substringBeforeLast('.')
        val nfo = nfos.firstOrNull { it.name.lowercase() == "$lower.nfo" }
            ?: nfos.firstOrNull { it.name.lowercase() == "$baseName.nfo" }
        return MatchedArtifacts(
            nfo = nfo?.toArtifact(),
            poster = posters.firstOrNull()?.toArtifact(),
            fanart = fanarts.firstOrNull()?.toArtifact(),
            thumb = thumbs.firstOrNull()?.toArtifact(),
        )
    }

    companion object {
        private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp")

        fun from(entries: List<ScanEntry>): ArtifactIndex {
            val files = entries.filter { !it.isDir }
            val images = files.filter { isImage(it.name) }

            fun pick(vararg names: String): List<ScanEntry> =
                images.filter { img -> names.any { img.name.lowercase() == it } }

            val posters = pick("poster.jpg", "poster.jpeg", "poster.png", "poster.webp")
            // fanart 常见别名：fanart / backdrop / background
            val fanarts = pick(
                "fanart.jpg", "fanart.jpeg", "fanart.png", "fanart.webp",
                "backdrop.jpg", "backdrop.png",
                "background.jpg", "background.png",
            )
            val thumbs = pick("thumb.jpg", "thumb.jpeg", "thumb.png", "thumb.webp")

            val nfos = files.filter { it.name.lowercase().endsWith(".nfo") }

            val artifactNames = (posters + fanarts + thumbs + nfos)
                .map { it.name.lowercase() }
                .toSet()

            return ArtifactIndex(nfos, posters, fanarts, thumbs, artifactNames)
        }

        private fun isImage(name: String): Boolean =
            name.substringAfterLast('.', "").lowercase() in IMAGE_EXTS
    }
}

internal data class MatchedArtifacts(
    val nfo: ScannedArtifact?,
    val poster: ScannedArtifact?,
    val fanart: ScannedArtifact?,
    val thumb: ScannedArtifact?,
) {
    val anyFound: Boolean
        get() = nfo != null || poster != null || fanart != null || thumb != null

    fun countFound(): Int =
        listOfNotNull(nfo, poster, fanart, thumb).size
}

private fun ScanEntry.toArtifact() = ScannedArtifact(
    fileId = id,
    name = name,
    pickCode = pickCode,
)
