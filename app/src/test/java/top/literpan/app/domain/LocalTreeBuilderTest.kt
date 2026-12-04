package top.literpan.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.literpan.app.data.local.KnownDir

/**
 * 从本地缓存重建目录树的验证。
 *
 * 核心场景（用户实际遇到）：
 * ```
 * A/
 *   A1/  ← 10 个子目录，共 100 个视频，全部已入库
 *   A2/  ← 有视频但都没入库
 * ```
 * 期望：不扫描网络，直接用 dir_entries + media_entries 算出
 * A1 全满、A 半满、A2 空。
 */
class LocalTreeBuilderTest {

    private fun d(parent: String, id: String, name: String = id) =
        KnownDir(parentId = parent, itemId = id, name = name)

    private fun f(parent: String, id: String, name: String) =
        KnownDir(parentId = parent, itemId = id, name = name)

    private val isMedia: (String) -> Boolean = { it.endsWith(".mkv") || it.endsWith(".mp4") }

    /** 大多数用例假设「目录列表都拉取过」，即内容全已知 */
    private val LISTED_ALL: Set<String> = setOf("A", "A1", "A2", "A3", "L0", "L1", "L2", "L3", "L4", "B1", "B2", "B3", "X1")

    @Test
    fun `纯本地数据就能算出父目录的入库进度`() {
        // 目录结构：A -> A1..A3；A1 -> B1..B3
        val dirs = buildList {
            add(d("root", "A"))
            for (i in 1..3) add(d("A", "A$i"))
            for (j in 1..3) add(d("A1", "B$j"))
        }

        // 文件：B1..B3 各 10 个视频；A2、A3 各 2 个
        val files = buildList {
            for (j in 1..3) {
                repeat(10) { k -> add(f("B$j", "B${j}_$k", "v$k.mkv")) }
            }
            repeat(2) { k -> add(f("A2", "A2_$k", "x$k.mkv")) }
            repeat(2) { k -> add(f("A3", "A3_$k", "y$k.mkv")) }
        }

        // 已入库：B1..B3 全部 30 个都入库了
        val ingested = mapOf("B1" to 10, "B2" to 10, "B3" to 10)

        val result = LocalTreeBuilder.build(
            rootId = "A",
            dirs = dirs,
            files = files,
            ingestedByParent = ingested,
            listedDirIds = LISTED_ALL,
            isMedia = isMedia,
        )

        val a1 = result.states["A1"]!!
        assertEquals("A1 子树应有 30 个视频", 30, a1.total)
        assertEquals("A1 应全部入库", 30, a1.ingested)
        assertTrue("A1 应显示全满", a1.fullyIngested)

        val a = result.states["A"]!!
        assertEquals("A 子树应有 34 个视频", 34, a.total)
        assertEquals("A 应入库 30 个", 30, a.ingested)
        assertTrue("A 应显示半满", a.partiallyIngested)
        assertFalse("A 不该全满", a.fullyIngested)

        val a2 = result.states["A2"]!!
        assertEquals(2, a2.total)
        assertEquals(0, a2.ingested)
        assertTrue("A2 应有内容但未入库", a2.noneIngested)
    }

    @Test
    fun `只保留 rootId 子树内的目录`() {
        val dirs = listOf(
            d("root", "A"),
            d("A", "A1"),
            d("other", "X1"),  // 不属于 A 的分支
        )
        val files = listOf(f("A1", "f1", "a.mkv"), f("X1", "f2", "b.mkv"))
        val ingested = emptyMap<String, Int>()

        val result = LocalTreeBuilder.build("A", dirs, files, ingested, LISTED_ALL, isMedia)
        assertTrue("A1 应在结果里", "A1" in result.states)
        assertFalse("X1 不该在结果里", "X1" in result.states)
        assertEquals("只统计 A 子树", 1, result.states["A"]!!.total)
    }

    @Test
    fun `非媒体文件不计入总数`() {
        val dirs = listOf(d("root", "A"))
        val files = listOf(
            f("A", "m1", "movie.mkv"),
            f("A", "n1", "info.nfo"),
            f("A", "p1", "poster.jpg"),
        )
        val result = LocalTreeBuilder.build("A", dirs, files, emptyMap(), LISTED_ALL, isMedia)
        assertEquals("只有 1 个是视频", 1, result.states["A"]!!.total)
    }

    @Test
    fun `没有直接文件但有子目录时仍能汇总`() {
        val dirs = listOf(d("root", "A"), d("A", "A1"))
        val files = listOf(f("A1", "v", "v.mkv"))
        val ingested = mapOf("A1" to 1)
        val result = LocalTreeBuilder.build("A", dirs, files, ingested, LISTED_ALL, isMedia)
        // A 自己没有直接文件，但应汇总 A1 的
        assertEquals(1, result.states["A"]!!.total)
        assertEquals(1, result.states["A"]!!.ingested)
        assertTrue(result.states["A"]!!.fullyIngested)
    }

    @Test
    fun `空目录结构返回空状态`() {
        val result = LocalTreeBuilder.build("A", emptyList(), emptyList(), emptyMap(), emptySet(), isMedia)
        // rootId 本身会被创建为一个节点
        assertTrue("至少有根节点", result.states.containsKey("A"))
        assertEquals(0, result.states["A"]!!.total)
    }

    @Test
    fun `多层嵌套逐级汇总`() {
        val dirs = buildList {
            add(d("root", "L0"))
            for (i in 1..4) add(d("L${i - 1}", "L$i"))
        }
        val files = listOf(f("L4", "v", "v.mkv"))
        val ingested = mapOf("L4" to 1)
        val result = LocalTreeBuilder.build("L0", dirs, files, ingested, LISTED_ALL, isMedia)
        for (i in 0..4) {
            assertEquals("L$i 应汇总到 1", 1, result.states["L$i"]!!.total)
            assertEquals("L$i 应入库 1", 1, result.states["L$i"]!!.ingested)
            assertTrue("L$i 应全满", result.states["L$i"]!!.fullyIngested)
        }
    }

    @Test
    fun `已入库数量超过总数时不崩`() {
        val dirs = listOf(d("root", "A"))
        val files = listOf(f("A", "v", "v.mkv"))
        // 数据异常：入库数比视频数还多
        val ingested = mapOf("A" to 5)
        val result = LocalTreeBuilder.build("A", dirs, files, ingested, LISTED_ALL, isMedia)
        assertTrue("异常数据仍判为全满，不该崩", result.states["A"]!!.fullyIngested)
    }

    @Test
    fun `重建出的目录列表包含父子关系`() {
        val dirs = listOf(d("root", "A"), d("A", "A1"))
        val result = LocalTreeBuilder.build("A", dirs, emptyList(), emptyMap(), LISTED_ALL, isMedia)
        val a1 = result.dirs.first { it.dirId == "A1" }
        assertEquals("A", a1.parentId)
        val root = result.dirs.first { it.dirId == "A" }
        assertEquals(null, root.parentId)
    }

    @Test
    fun `只扫描了一个子目录时父目录必须是部分扫描`() {
        // 用户实际遇到的 bug 场景：A 下有 A1..A3，只进过 A1。
        // A 的列表拉过 => dir_entries 里知道有 A1/A2/A3
        // 但只有 A1 被进去过（dir_meta 有 A1），A2/A3 内容未知
        val dirs = buildList {
            add(d("root", "A"))
            for (i in 1..3) add(d("A", "A$i"))
        }
        val files = listOf(f("A1", "v1", "a.mkv"), f("A1", "v2", "b.mkv"))
        val ingested = mapOf("A1" to 2)
        val listed = setOf("A", "A1")

        val result = LocalTreeBuilder.build("A", dirs, files, ingested, listed, isMedia)

        val a1 = result.states["A1"]!!
        assertTrue("A1 自己已知且全入库", a1.fullyIngested)
        assertFalse("A1 没有未知分支", a1.hasUnknown)

        val a = result.states["A"]!!
        assertTrue("A 应被标记为有未知分支", a.hasUnknown)
        assertFalse("A 绝不能判为全部收录", a.fullyIngested)
        assertTrue("A 应显示为部分收录", a.partiallyIngested)
        assertTrue("A 应被标记为部分扫描", a.partiallyScanned)
    }

    @Test
    fun `所有子目录都扫描过时父目录才算完全已知`() {
        val dirs = listOf(d("root", "A"), d("A", "A1"), d("A", "A2"))
        val files = listOf(f("A1", "v1", "a.mkv"), f("A2", "v2", "b.mkv"))
        val ingested = mapOf("A1" to 1, "A2" to 1)

        val result = LocalTreeBuilder.build("A", dirs, files, ingested, LISTED_ALL, isMedia)
        val a = result.states["A"]!!
        assertFalse("两个子目录都扫过，A 不该有未知分支", a.hasUnknown)
        assertTrue("A 应判为全部收录", a.fullyIngested)
    }

    @Test
    fun `部分子目录扫描且有未入库内容时为部分扫描`() {
        // A 下有 A1/A2；A1 进过且只入库一半，A2 从未进入
        val dirs = listOf(d("root", "A"), d("A", "A1"), d("A", "A2"))
        val files = listOf(f("A1", "v1", "a.mkv"), f("A1", "v2", "b.mkv"))
        val ingested = mapOf("A1" to 1)
        val listed = setOf("A", "A1")

        val result = LocalTreeBuilder.build("A", dirs, files, ingested, listed, isMedia)
        val a = result.states["A"]!!
        assertTrue("A2 没进过，A 应有未知分支", a.hasUnknown)
        assertTrue(a.partiallyScanned)
        assertFalse(a.fullyIngested)
        assertFalse("已知部分也没入库完，不该是 noneIngested", a.noneIngested)
    }

    @Test
    fun `完全没扫描时不算部分扫描`() {
        // 只建了根节点，什么都没进过
        val result = LocalTreeBuilder.build("A", emptyList(), emptyList(), emptyMap(), emptySet(), isMedia)
        val a = result.states["A"]!!
        assertFalse("没任何内容时谈不上「部分扫描」", a.partiallyScanned)
        assertFalse(a.fullyIngested)
    }
}
