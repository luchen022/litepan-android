package top.literpan.app.domain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文件夹递归扫描的行为验证。
 * 对应 requirements.md 2.3.4「文件夹扫描规则」。
 */
class MediaScannerTest {

    /** 构造一棵测试目录树：root -> [a.mkv, Subs/, S01/(e1.mp4, e2.txt), Sample/] */
    private fun tree(): Map<String, List<ScanEntry>> = mapOf(
        "root" to listOf(
            ScanEntry("f1", "a.mkv", false, 100, "pc1"),
            ScanEntry("d_subs", "Subs", true, 0, ""),
            ScanEntry("d_s01", "S01", true, 0, ""),
            ScanEntry("d_sample", "Sample", true, 0, ""),
            ScanEntry("f2", "notes.txt", false, 10, "pc2"),
        ),
        "d_subs" to listOf(
            ScanEntry("s1", "a.chs.srt", false, 1, "pc3"),
        ),
        "d_s01" to listOf(
            ScanEntry("e1", "e1.mp4", false, 200, "pc4"),
            ScanEntry("e2", "e2.txt", false, 5, "pc5"),
            ScanEntry("d_deep", "Extras", true, 0, ""),
        ),
        "d_deep" to listOf(
            ScanEntry("x1", "trailer.mp4", false, 50, "pc6"),
        ),
        "d_sample" to listOf(
            ScanEntry("s2", "sample.mkv", false, 30, "pc7"),
        ),
    )

    private fun scanner(maxFiles: Int = 5000) = MediaScanner(
        listDir = { id -> tree()[id] ?: emptyList() },
        maxFiles = maxFiles,
    )

    @Test
    fun `递归扫描应找出全部视频并跳过非媒体与排除目录`() = runBlocking {
        val result = scanner().scan(rootId = "root")

        // a.mkv + e1.mp4；Sample/Subs/Extras 都被排除
        assertEquals(2, result.files.size)
        assertEquals(setOf("f1", "e1"), result.files.map { it.fileId }.toSet())
        assertTrue("应跳过 txt 等非媒体", result.skippedNonMedia >= 2)
    }

    @Test
    fun `相对路径应保留层级`() = runBlocking {
        val result = scanner().scan(rootId = "root")
        val byId = result.files.associateBy { it.fileId }
        assertEquals("a.mkv", byId["f1"]!!.relativePath)
        assertEquals("S01/e1.mp4", byId["e1"]!!.relativePath)
    }

    @Test
    fun `关闭包含子目录时只扫当前层`() = runBlocking {
        val result = scanner().scan(rootId = "root", includeSubDirs = false)
        assertEquals(1, result.files.size)
        assertEquals("f1", result.files[0].fileId)
    }

    @Test
    fun `超过上限时应截断并标记`() = runBlocking {
        val result = scanner(maxFiles = 1).scan(rootId = "root")
        assertEquals(1, result.files.size)
        assertTrue("应标记达到上限", result.reachedLimit || result.truncated)
    }

    @Test
    fun `空目录返回空结果不报错`() = runBlocking {
        val empty = MediaScanner(listDir = { emptyList() })
            .scan(rootId = "none")
        assertEquals(0, empty.files.size)
        assertFalse(empty.truncated)
    }

    @Test
    fun `单个子目录请求失败不应中断整体扫描`() = runBlocking {
        val s = MediaScanner(
            listDir = { id ->
                if (id == "d_s01") throw RuntimeException("网络错误") else tree()[id] ?: emptyList()
            }
        )
        val result = s.scan(rootId = "root")
        // 根目录下的 a.mkv 仍应被找到
        assertEquals(1, result.files.size)
        assertEquals("f1", result.files[0].fileId)
    }

    @Test
    fun `pick_code 应透传给扫描结果`() = runBlocking {
        val result = scanner().scan(rootId = "root")
        val byId = result.files.associateBy { it.fileId }
        assertEquals("pc1", byId["f1"]!!.pickCode)
        assertEquals("pc4", byId["e1"]!!.pickCode)
    }
}
