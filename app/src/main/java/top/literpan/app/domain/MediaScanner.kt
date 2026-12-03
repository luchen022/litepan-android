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
)

data class ScannedFile(
    val fileId: String,
    val parentId: String,
    /** 相对扫描根目录的路径，形如 "S01/E01.mkv"；根下文件则为文件名 */
    val relativePath: String,
    val name: String,
    val size: Long,
    val pickCode: String,
)

/**
 * 远程目录扫描器。
 *
 * 与网络层解耦：只依赖两个函数，便于单元测试。
 * 规则对齐 requirements.md 2.3.4「文件夹扫描规则」：
 * - 默认递归全部子目录
 * - 跳过 . 开头与 Subs/Subtitles/Sample/Featurettes 等目录
 * - 单次上限 5000 个媒体文件，超出中止并提示
 * - 非媒体文件计数跳过，不报错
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

        // 广度优先，避免深层递归爆栈
        val queue = ArrayDeque<Pair<String, String>>() // dirId to relativePrefix
        queue.add(rootId to "")

        while (queue.isNotEmpty()) {
            if (files.size >= maxFiles) {
                limitHit = true
                break
            }
            if (dirsVisited >= maxDirs) {
                limitHit = true
                break
            }

            val (dirId, prefix) = queue.removeFirst()
            dirsVisited++
            onProgress(dirsVisited, files.size)

            val entries = try {
                listDir(dirId)
            } catch (e: Exception) {
                // 单个子目录失败不该让整个扫描崩掉
                skippedDirs++
                continue
            }

            for (entry in entries) {
                if (entry.isDir) {
                    if (MediaFormats.shouldSkipDir(entry.name)) {
                        skippedDirs++
                        continue
                    }
                    if (includeSubDirs) {
                        val childPrefix = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                        queue.add(entry.id to childPrefix)
                    } else {
                        skippedDirs++
                    }
                } else {
                    if (!MediaFormats.isMedia(entry.name)) {
                        skippedMedia++
                        continue
                    }
                    if (files.size >= maxFiles) {
                        limitHit = true
                        break
                    }
                    val rel = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                    files += ScannedFile(
                        fileId = entry.id,
                        parentId = dirId,
                        relativePath = rel,
                        name = entry.name,
                        size = entry.size,
                        pickCode = entry.pickCode,
                    )
                }
            }
        }

        return ScanResult(
            files = files,
            skippedNonMedia = skippedMedia,
            skippedDirs = skippedDirs,
            truncated = limitHit,
            reachedLimit = files.size >= maxFiles,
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
