package top.literpan.app.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文件夹圆点状态 —— 语义是「已入库进度 + 本次勾选」。
 *
 * 圆点表达的是「这个文件夹（含子目录）里的视频，已经覆盖了多少」。
 * 已入库算覆盖，本次在添加页勾选的也算覆盖。
 */
class FolderSelectionTest {

    @Test
    fun `全部入库时显示满`() {
        val s = FolderSelection(total = 10, selected = 0, ingested = 10, known = true)
        assertTrue(s.allFilled)
        assertFalse("满了就不再是半满", s.partial)
        assertEquals(10, s.covered)
    }

    @Test
    fun `部分入库显示半满`() {
        val s = FolderSelection(total = 10, selected = 0, ingested = 4, known = true)
        assertFalse(s.allFilled)
        assertTrue(s.partial)
    }

    @Test
    fun `一个都没入库且没勾选时为空`() {
        val s = FolderSelection(total = 10, selected = 0, ingested = 0, known = true)
        assertFalse(s.allFilled)
        assertFalse(s.partial)
        assertTrue(s.empty)
        assertFalse(s.hasContent)
    }

    @Test
    fun `已入库加上本次勾选合并计算`() {
        // 已入库 3 + 本次勾 2 = 覆盖 5，总数 10 → 半满
        val s = FolderSelection(total = 10, selected = 2, ingested = 3, known = true)
        assertEquals(5, s.covered)
        assertTrue(s.partial)
    }

    @Test
    fun `已入库加勾选够总数就是满`() {
        val s = FolderSelection(total = 10, selected = 4, ingested = 6, known = true)
        assertEquals(10, s.covered)
        assertTrue(s.allFilled)
    }

    @Test
    fun `未知目录不判定为满`() {
        val s = FolderSelection(total = 5, selected = 0, ingested = 5, known = false)
        assertFalse("没扫描过不能判满", s.allFilled)
    }

    @Test
    fun `存在未知分支时不判满`() {
        // 已知部分全入库了，但还有没扫描的分支，可能还有漏的
        val s = FolderSelection(total = 5, selected = 0, ingested = 5, known = true, hasUnknown = true)
        assertFalse("有未知分支不能算满", s.allFilled)
    }

    @Test
    fun `空目录不算满`() {
        val s = FolderSelection(total = 0, selected = 0, ingested = 0, known = true)
        assertFalse("没有视频就谈不上全满", s.allFilled)
        assertTrue(s.empty)
    }

    @Test
    fun `入库数超过总数仍判满`() {
        // 数据异常兜底，不该让圆点落进诡异状态
        val s = FolderSelection(total = 3, selected = 0, ingested = 5, known = true)
        assertTrue(s.allFilled)
    }

    @Test
    fun `只勾选未入库也算有内容`() {
        val s = FolderSelection(total = 8, selected = 3, ingested = 0, known = true)
        assertTrue(s.hasContent)
        assertTrue(s.partial)
    }
}
