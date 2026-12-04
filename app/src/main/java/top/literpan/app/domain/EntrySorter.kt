package top.literpan.app.domain

import top.literpan.app.data.local.MediaEntryEntity
import top.literpan.app.data.parseMetaJson

/** 作品列表排序方式 */
enum class SortMode(val label: String) {
    /** 评分从高到低，无评分的排最后 */
    RATING("评分"),
    /** 标题字母/拼音顺序 */
    TITLE("名称"),
    /** 年份新到旧 */
    YEAR("年份"),
    /** 最近入库 */
    RECENT("入库时间"),
}

/**
 * 作品列表排序。
 *
 * 排序规则设计要求：
 * - **无评分的条目永远排在最后**，不管升序降序 —— 把没评分的混在高分里最烦人。
 * - 标题排序用 `Collator` 自然序，中文能按拼音排，不是按 Unicode 码点。
 * - 同分/同名时用 id 兜底，保证顺序稳定（否则每次刷新位置乱跳）。
 */
object EntrySorter {

    fun sort(entries: List<MediaEntryEntity>, mode: SortMode): List<MediaEntryEntity> {
        val comparator = comparatorFor(mode)
        return entries.sortedWith(comparator)
    }

    private fun comparatorFor(mode: SortMode): Comparator<MediaEntryEntity> {
        val byTitle = Comparator<MediaEntryEntity> { a, b ->
            val cmp = collator.compare(displayTitle(a), displayTitle(b))
            if (cmp != 0) cmp else a.id.compareTo(b.id)
        }
        return when (mode) {
            SortMode.RATING ->
                // 无评分当 -1，永远垫底，不会混进高分里
                compareByDescending<MediaEntryEntity> { ratingOf(it) ?: -1.0 }
                    .then(byTitle)

            SortMode.TITLE -> byTitle

            SortMode.YEAR ->
                compareByDescending<MediaEntryEntity> { it.year ?: Int.MIN_VALUE }
                    .then(byTitle)

            SortMode.RECENT ->
                compareByDescending<MediaEntryEntity> { it.addedAt }
                    .thenBy { it.id }
        }
    }

    /**
     * 提取评分。metaJson 里存的是字符串，可能是 "8.1" 也可能带后缀。
     * 解析不出来就当没有评分。
     */
    fun ratingOf(entry: MediaEntryEntity): Double? {
        val raw = parseMetaJson(entry.metaJson)["rating"]?.trim() ?: return null
        if (raw.isBlank()) return null
        // 兼容 "8.1/10"、"8.1分" 这类写法
        val numeric = Regex("[-+]?[0-9]*\\.?[0-9]+").find(raw)?.value ?: return null
        return numeric.toDoubleOrNull()
    }

    fun displayTitle(entry: MediaEntryEntity): String =
        entry.title.ifBlank { entry.remoteFileName }

    /**
     * 中文按拼音排序需要 Collator。构造失败时退回普通字符串比较，
     * 不让排序本身把界面搞崩。
     */
    private val collator: java.text.Collator by lazy {
        runCatching {
            java.text.Collator.getInstance(java.util.Locale.CHINA).apply {
                strength = java.text.Collator.PRIMARY
            }
        }.getOrElse { java.text.Collator.getInstance() }
    }
}
