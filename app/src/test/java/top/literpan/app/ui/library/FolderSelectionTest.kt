package top.literpan.app.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文件夹选择圆点的三态判定。
 *
 * 这三态直接决定圆点画成实心 / 半满 / 空心，
 * 判定错了用户看到的勾选状态就是假的。
 */
class FolderSelectionTest {

    @Test
    fun `全部选中判定为全选`() {
        val stat = FolderSelection(total = 5, selected = 5, known = true)
        assertTrue(stat.allSelected)
        assertFalse(stat.noneSelected)
    }

    @Test
    fun `一个都没选判定为未选`() {
        val stat = FolderSelection(total = 5, selected = 0, known = true)
        assertFalse(stat.allSelected)
        assertTrue(stat.noneSelected)
    }

    @Test
    fun `选了部分既不是全选也不是未选`() {
        val stat = FolderSelection(total = 5, selected = 2, known = true)
        assertFalse(stat.allSelected)
        assertFalse(stat.noneSelected)
    }

    @Test
    fun `空文件夹不算全选`() {
        // total 为 0 时不能判为「全选」，否则空目录会显示实心圆
        val empty = FolderSelection(total = 0, selected = 0, known = true)
        assertFalse(empty.allSelected)
        assertTrue(empty.noneSelected)
    }

    @Test
    fun `选够了但总数未知时仍算全选`() {
        val stat = FolderSelection(total = 3, selected = 3, known = true)
        assertTrue(stat.allSelected)
    }

    @Test
    fun `选中数超过总数时仍算全选`() {
        // 防御性：数据异常时不要让圆点落进「部分选中」的诡异状态
        val stat = FolderSelection(total = 2, selected = 3, known = true)
        assertTrue(stat.allSelected)
    }

    @Test
    fun `已入库但本次没勾，仍算有内容`() {
        // 这是用户反馈的核心问题：入库过的文件夹不能显示成空心
        val stat = FolderSelection(total = 0, selected = 0, ingested = 3, known = true)
        assertTrue("已入库就该显示有内容", stat.hasContent)
        assertFalse("但本次一个都没勾", stat.selected > 0)
        assertFalse(stat.allSelected)
    }

    @Test
    fun `已入库且本次也勾了，算有内容`() {
        val stat = FolderSelection(total = 5, selected = 2, ingested = 3, known = true)
        assertTrue(stat.hasContent)
        assertFalse(stat.allSelected)
    }

    @Test
    fun `库里没有且本次没勾，才是空`() {
        val stat = FolderSelection(total = 0, selected = 0, ingested = 0, known = true)
        assertFalse(stat.hasContent)
        assertTrue(stat.isEmpty)
    }

    @Test
    fun `已入库数量不影响全选判定`() {
        // 全选只看本次勾选比例，跟库里已有多少无关
        val full = FolderSelection(total = 4, selected = 4, ingested = 9, known = true)
        assertTrue(full.allSelected)
    }

    @Test
    fun `ingested 默认为 0 兼容旧调用`() {
        val stat = FolderSelection(total = 2, selected = 1, known = true)
        assertEquals(0, stat.ingested)
        assertTrue(stat.hasContent)
    }

    @Test
    fun `未知目录不算全选`() {
        // 没扫描过的目录，即使 total/selected 有值也不能判为全选
        val stat = FolderSelection(total = 5, selected = 5, known = false)
        assertFalse("未知目录不能算全选", stat.allSelected)
    }

    @Test
    fun `未知但库里有内容时仍有内容标记`() {
        val stat = FolderSelection(total = 0, selected = 0, ingested = 3, known = false)
        assertTrue(stat.hasContent)
        assertFalse(stat.allSelected)
    }
}
