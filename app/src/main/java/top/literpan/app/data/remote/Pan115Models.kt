package top.literpan.app.data.remote

/** 115 统一响应外壳（transport.go:50-55） */
data class Pan115Envelope(
    val state: Any? = null,
    val code: Long = 0,
    val message: String = "",
    val data: Any? = null,
) {
    /** state 兼容 true / 1 / "true" 三种形式（transport.go:205-222） */
    val isSuccess: Boolean
        get() = when (state) {
            null -> true
            is Boolean -> state
            is Number -> state.toInt() == 1
            is String -> state.trim().equals("true", ignoreCase = true)
            else -> false
        }
}

/** 目录/文件条目，字段名沿用 115 返回的缩写（models.go:22-51） */
data class Pan115FileEntry(
    val fid: String? = null,
    val fileId: String? = null,
    val fn: String? = null,
    val fileName: String? = null,
    val fc: String? = null,
    val fileCategory: String? = null,
    val aid: String? = null,
    val pid: String? = null,
    val parentId: String? = null,
    val pc: String? = null,
    val pickCode: String? = null,
    val pickcode: String? = null,
    val sha1: String? = null,
    val sizeByte: String? = null,
    val s: String? = null,
    val fs: String? = null,
    val size: String? = null,
    val thumb: String? = null,
    val thumbnail: String? = null,
    val upt: String? = null,
    val t: String? = null,
    val uetime: String? = null,
    val code: String? = null,
) {
    val entryId: String
        get() = (fid?.trim().orEmpty().ifBlank { fileId?.trim().orEmpty() })

    val entryName: String
        get() = (fn?.trim().orEmpty().ifBlank { fileName?.trim().orEmpty() })

    val isDirectory: Boolean
        get() {
            val category = fileCategory?.trim().orEmpty()
            if (category.isNotEmpty()) return category == "0"
            return fc?.trim() == "0"
        }

    val entrySize: Long
        get() = listOf(fs, sizeByte, s, size)
            .mapNotNull { it?.trim()?.toLongOrNull() }
            .firstOrNull { it > 0 } ?: 0L

    val entryPickCode: String
        get() = listOf(pc, pickCode, pickcode, code)
            .mapNotNull { it?.trim() }
            .firstOrNull { it.isNotEmpty() }.orEmpty()

    val entrySha1: String
        get() = sha1?.trim().orEmpty()

    val entryThumb: String
        get() = (thumb?.trim().orEmpty().ifBlank { thumbnail?.trim().orEmpty() })

    val entryModifiedAt: Long
        get() = listOf(upt, t, uetime)
            .mapNotNull { it?.trim()?.toLongOrNull() }
            .firstOrNull { it > 0 } ?: 0L

    /** aid 为 7 / 120 表示回收站内容（models.go:188-195） */
    val isTrashed: Boolean
        get() = aid?.trim() in setOf("7", "120")
}

data class Pan115ListPage(
    val count: Long = 0,
    val data: List<Pan115FileEntry> = emptyList(),
)

data class Pan115DownloadInfo(
    val url: String,
    val size: Long = 0,
    val fileName: String = "",
)

data class Pan115UserInfo(
    val userId: Long = 0,
    val userName: String = "",
    val usedBytes: Long = 0,
    val totalBytes: Long = 0,
    val vipName: String = "",
)
