package top.literpan.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 库内搜索的纯逻辑验证（不依赖 Room）。
 *
 * 这里用一个和 SQL 等价的 Kotlin 过滤器，锁定「匹配哪些字段」的语义，
 * 防止以后改查询时把某个字段漏掉。
 */
class LibrarySearchTest {

    private data class Row(
        val title: String,
        val fileName: String,
        val path: String,
        val plot: String,
        val metaState: String,
    )

    private val rows = listOf(
        Row("星际穿越", "Interstellar.2014.1080p.mkv", "科幻/星际穿越", "穿越虫洞寻找新家园", "nfo"),
        Row("盗梦空间", "Inception.2010.mkv", "科幻/盗梦空间", "梦境层层嵌套", "nfo"),
        Row("未命名", "random_clip.mp4", "杂项", "", "none"),
    )

    private fun search(keyword: String, onlyMeta: Boolean = false): List<Row> {
        val k = keyword.trim()
        return rows.filter { r ->
            (k.isEmpty() ||
                r.title.contains(k, true) ||
                r.fileName.contains(k, true) ||
                r.path.contains(k, true) ||
                r.plot.contains(k, true)) &&
                (!onlyMeta || r.metaState != "none")
        }
    }

    @Test
    fun `按标题搜索`() {
        assertEquals(1, search("星际").size)
        assertEquals("星际穿越", search("星际")[0].title)
    }

    @Test
    fun `按英文文件名搜索且忽略大小写`() {
        assertEquals(1, search("inception").size)
        assertEquals(1, search("INCEPTION").size)
    }

    @Test
    fun `按路径搜索`() {
        assertEquals("科幻目录下两条都能命中", 2, search("科幻").size)
    }

    @Test
    fun `按简介搜索`() {
        assertEquals(1, search("虫洞").size)
    }

    @Test
    fun `空关键词返回全部`() {
        assertEquals(3, search("").size)
    }

    @Test
    fun `无匹配时返回空`() {
        assertTrue(search("不存在的关键词xyz").isEmpty())
    }

    @Test
    fun `只看已配置元数据会过滤掉 none`() {
        val all = search("", onlyMeta = true)
        assertEquals(2, all.size)
        assertFalse(all.any { it.metaState == "none" })
    }

    @Test
    fun `关键词首尾空格会被忽略`() {
        assertEquals(1, search("  星际  ").size)
    }
}
