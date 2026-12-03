package top.literpan.app.domain

/** 支持的媒体扩展名，对齐 LitePan settings/registry.go:206 的默认列表 */
object MediaFormats {
    val VIDEO = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "ts", "m2ts",
        "mpg", "mpeg", "webm", "m4v", "iso", "rmvb"
    )
    val AUDIO = setOf("mp3", "flac", "aac", "wav", "m4a")
    val MEDIA = VIDEO + AUDIO

    /** 扫描时跳过的非正片目录 */
    val SKIP_DIRS = setOf(
        "subs", "subtitles", "sample", "featurettes", "extras",
        "trailers", "behind the scenes", "deleted scenes"
    )

    fun extensionOf(name: String): String {
        val idx = name.lastIndexOf('.')
        if (idx < 0 || idx == name.length - 1) return ""
        return name.substring(idx + 1).lowercase()
    }

    fun isMedia(name: String): Boolean = extensionOf(name) in MEDIA

    fun shouldSkipDir(name: String): Boolean {
        val lower = name.trim().lowercase()
        return lower.startsWith(".") || lower in SKIP_DIRS
    }

    /** 去掉扩展名，用作无 NFO 时的标题 */
    fun titleFromFileName(name: String): String {
        val idx = name.lastIndexOf('.')
        return if (idx > 0) name.substring(0, idx) else name
    }

    fun isIso(name: String): Boolean = extensionOf(name) == "iso"
}
