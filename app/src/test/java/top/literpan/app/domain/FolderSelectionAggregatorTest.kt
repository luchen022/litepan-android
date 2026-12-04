package top.literpan.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文件夹递归聚合 —— 对应用户明确描述的场景。
 *
 * ```
 * A/
 *   A1/  10 个子目录（B1..B10），每个 10 个视频，全选
 *   A2/ ... A10/  各含视频但都没选
 * ```
 * 期望：A1 全满、A 半满、A2..A10 空。
 */
class FolderSelectionAggregatorTest {

    private fun dir(id: String, parent: String?, name: String = id) =
        ScannedDir(dirId = id, parentId = parent, name = name)

    @Test
    fun `父目录汇总子目录的选中状态 —— 用户场景`() {
        // A -> A1..A3；A1 -> B1..B3
        val dirs = buildList {
            add(dir("A", null))
            for (i in 1..3) add(dir("A$i", "A"))
            for (j in 1..3) add(dir("B$j", "A1"))
        }

        // 全部扫描过
        val visited = dirs.map { it.dirId }.toSet()

        // 每个 B 目录有 10 个视频；A2、A3 各有 2 个视频
        val filesByDir = buildMap {
            for (j in 1..3) put("B$j", 10)
            put("A2", 2)
            put("A3", 3)
        }

        // B1..B3 全选（30 个）；A2、A3 一个没选
        val selectedByDir = buildMap {
            for (j in 1..3) put("B$j", 10)
            put("A2", 0)
            put("A3", 0)
        }

        val agg = FolderSelectionAggregator.aggregate(dirs, visited, filesByDir, selectedByDir)

        // A1 的子树：30 个视频，全部选中 → 全满
        val a1 = agg["A1"]!!
        assertEquals(30, a1.total)
        assertEquals(30, a1.selected)
        assertTrue("A1 应显示全满", a1.allSelected)

        // B1..B3 各自 10/10 → 全满
        for (j in 1..3) {
            val b = agg["B$j"]!!
            assertEquals(10, b.total)
            assertEquals(10, b.selected)
            assertTrue("B$j 应全满", b.allSelected)
        }

        // A2、A3 有自己的视频但没选 → 已知但空
        assertTrue("A2 应有 2 个但没选", agg["A2"]!!.knownEmpty)
        assertTrue("A3 应有 3 个但没选", agg["A3"]!!.knownEmpty)

        // A 的子树：A1 的 30 + A2 的 2 + A3 的 3 = 35，其中 30 选中 → 半满
        val a = agg["A"]!!
        assertEquals(35, a.total)
        assertEquals(30, a.selected)
        assertTrue("A 应显示半满", a.partial)
        assertFalse("A 不应全满", a.allSelected)
    }

    @Test
    fun `整个树全选时根节点全满`() {
        val dirs = listOf(
            dir("root", null),
            dir("x", "root"),
            dir("y", "root"),
        )
        val visited = setOf("root", "x", "y")
        val files = mapOf("x" to 5, "y" to 7)
        val selected = mapOf("x" to 5, "y" to 7)

        val agg = FolderSelectionAggregator.aggregate(dirs, visited, files, selected)
        assertTrue(agg["root"]!!.allSelected)
        assertEquals(12, agg["root"]!!.total)
    }

    @Test
    fun `一个都没选时根节点为空`() {
        val dirs = listOf(dir("root", null), dir("x", "root"))
        val visited = setOf("root", "x")
        val files = mapOf("x" to 3)
        val selected = emptyMap<String, Int>()

        val agg = FolderSelectionAggregator.aggregate(dirs, visited, files, selected)
        assertTrue(agg["root"]!!.knownEmpty)
        assertEquals(0, agg["root"]!!.selected)
    }

    @Test
    fun `未扫描的目录标记为未知而不是空`() {
        val dirs = listOf(dir("root", null), dir("x", "root"))
        // 只扫描了 root，没进 x
        val visited = setOf("root")
        val files = emptyMap<String, Int>()
        val selected = emptyMap<String, Int>()

        val agg = FolderSelectionAggregator.aggregate(dirs, visited, files, selected)
        assertFalse("x 没扫描过，不能判定为已知", agg["x"]!!.known)
        assertFalse(agg["x"]!!.allSelected)
    }

    @Test
    fun `子孙被扫描过时父节点也算已知，但自身未扫仍有未知`() {
        val dirs = listOf(dir("root", null), dir("x", "root"), dir("y", "x"))
        // root 本身没进，但 x/y 扫过
        val visited = setOf("x", "y")
        val files = mapOf("y" to 4)
        val selected = mapOf("y" to 4)

        val agg = FolderSelectionAggregator.aggregate(dirs, visited, files, selected)
        assertTrue("子孙已知，父节点也算已知", agg["root"]!!.known)
        // root 自己没扫过 → 它的直接文件数未知 → 不能判定全选
        assertFalse("自身未扫描时不能判定全选", agg["root"]!!.allSelected)
        assertTrue("但存在未知分支", agg["root"]!!.hasUnknown)
        assertEquals(4, agg["root"]!!.total)
    }

    @Test
    fun `多层深嵌套能正确汇总`() {
        // 5 层链
        val dirs = buildList {
            add(dir("d0", null))
            for (i in 1..4) add(dir("d$i", "d${i - 1}"))
        }
        val visited = dirs.map { it.dirId }.toSet()
        val files = mapOf("d4" to 2)
        val selected = mapOf("d4" to 2)

        val agg = FolderSelectionAggregator.aggregate(dirs, visited, files, selected)
        // 每一层都应汇总到最底下的 2 个
        for (i in 0..4) {
            assertEquals("d$i 应汇总到 2", 2, agg["d$i"]!!.total)
            assertTrue("d$i 应全满", agg["d$i"]!!.allSelected)
        }
    }

    @Test
    fun `空目录树返回空结果`() {
        assertTrue(
            FolderSelectionAggregator.aggregate(
                emptyList(), emptySet(), emptyMap(), emptyMap(),
            ).isEmpty()
        )
    }

    @Test
    fun `单个根目录没有子节点时只看自己`() {
        val dirs = listOf(dir("root", null))
        val visited = setOf("root")
        val agg = FolderSelectionAggregator.aggregate(
            dirs, visited, mapOf("root" to 3), mapOf("root" to 3),
        )
        assertTrue(agg["root"]!!.allSelected)
        assertEquals(3, agg["root"]!!.total)
    }

    @Test
    fun `部分子目录未知时不把未知当作空`() {
        val dirs = listOf(
            dir("root", null),
            dir("known", "root"),
            dir("unknown", "root"),
        )
        val visited = setOf("root", "known")
        val files = mapOf("known" to 3)
        val selected = mapOf("known" to 3)

        val agg = FolderSelectionAggregator.aggregate(dirs, visited, files, selected)
        // 已知部分全选，但还有未知分支 → 不能判定 root 全满
        assertFalse("存在未知分支时不能算全满", agg["root"]!!.allSelected)
        assertEquals(3, agg["root"]!!.total)
        assertEquals(3, agg["root"]!!.selected)
    }

    @Test
    fun `同层多分支求和不漏`() {
        val dirs = listOf(
            dir("root", null),
            dir("a", "root"),
            dir("b", "root"),
        )
        val visited = setOf("root", "a", "b")
        val files = mapOf("a" to 2, "b" to 5)
        val selected = mapOf("a" to 2, "b" to 3)

        val agg = FolderSelectionAggregator.aggregate(dirs, visited, files, selected)
        assertEquals(7, agg["root"]!!.total)
        assertEquals(5, agg["root"]!!.selected)
        assertTrue(agg["root"]!!.partial)
    }
}
