package top.literpan.app.domain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 刮削附件配对验证。
 *
 * 目标结构（用户整理好的形态）：
 * ```
 * 文件夹/
 *   视频.mkv
 *   视频.mkv.nfo 或 视频.nfo
 *   poster.jpg  fanart.jpg  thumb.jpg
 * ```
 */
class ArtifactPairingTest {

    private fun entry(id: String, name: String, isDir: Boolean = false) =
        ScanEntry(id, name, isDir, 0, "pc_$id")

    @Test
    fun `同名 nfo 与目录级图片应正确配对`() = runBlocking {
        val tree = mapOf(
            "d1" to listOf(
                entry("v1", "电影 A.mkv"),
                entry("n1", "电影 A.mkv.nfo"),
                entry("p1", "poster.jpg"),
                entry("f1", "fanart.jpg"),
                entry("t1", "thumb.jpg"),
                entry("o1", "其它说明.txt"),
            )
        )
        val result = MediaScanner(listDir = { tree[it] ?: emptyList() }).scan("d1")

        assertEquals(1, result.files.size)
        val f = result.files[0]
        assertNotNull("应配对 nfo", f.nfo)
        assertEquals("电影 A.mkv.nfo", f.nfo!!.name)
        assertNotNull("应配对 poster", f.poster)
        assertEquals("poster.jpg", f.poster!!.name)
        assertNotNull("应配对 fanart", f.fanart)
        assertNotNull("应配对 thumb", f.thumb)
        assertEquals(4, result.matchedArtifacts)
        assertTrue(f.hasAnyArtifact)
    }

    @Test
    fun `去扩展名的 nfo 也能配对`() = runBlocking {
        val tree = mapOf(
            "d1" to listOf(
                entry("v1", "电影 B.mp4"),
                entry("n1", "电影 B.nfo"),
            )
        )
        val result = MediaScanner(listDir = { tree[it] ?: emptyList() }).scan("d1")
        assertEquals(1, result.files.size)
        assertNotNull(result.files[0].nfo)
        assertEquals("电影 B.nfo", result.files[0].nfo!!.name)
    }

    @Test
    fun `nfo 不应跨视频误配`() = runBlocking {
        val tree = mapOf(
            "d1" to listOf(
                entry("v1", "A.mkv"),
                entry("v2", "B.mkv"),
                entry("n1", "A.nfo"),
            )
        )
        val result = MediaScanner(listDir = { tree[it] ?: emptyList() }).scan("d1")
        val byName = result.files.associateBy { it.name }
        assertNotNull("A 应配上 nfo", byName["A.mkv"]!!.nfo)
        assertNull("B 不应误配 A 的 nfo", byName["B.mkv"]!!.nfo)
    }

    @Test
    fun `同目录多集应共用同一张海报`() = runBlocking {
        val tree = mapOf(
            "d1" to listOf(
                entry("v1", "E01.mkv"),
                entry("v2", "E02.mkv"),
                entry("p1", "poster.jpg"),
                entry("f1", "fanart.jpg"),
            )
        )
        val result = MediaScanner(listDir = { tree[it] ?: emptyList() }).scan("d1")
        assertEquals(2, result.files.size)
        result.files.forEach {
            assertNotNull("每集都应挂上海报", it.poster)
            assertNotNull("每集都应挂上背景图", it.fanart)
        }
        // 附件计数按"视频×附件"累加
        assertEquals(4, result.matchedArtifacts)
    }

    @Test
    fun `backdrop 可作为 fanart 的别名`() = runBlocking {
        val tree = mapOf(
            "d1" to listOf(
                entry("v1", "X.mkv"),
                entry("b1", "backdrop.jpg"),
            )
        )
        val result = MediaScanner(listDir = { tree[it] ?: emptyList() }).scan("d1")
        assertNotNull(result.files[0].fanart)
        assertEquals("backdrop.jpg", result.files[0].fanart!!.name)
    }

    @Test
    fun `截图等其它图片不应被当成海报`() = runBlocking {
        val tree = mapOf(
            "d1" to listOf(
                entry("v1", "Y.mkv"),
                entry("s1", "screenshot.jpg"),
                entry("s2", "thumb-01.jpg"),
            )
        )
        val result = MediaScanner(listDir = { tree[it] ?: emptyList() }).scan("d1")
        assertNull("screenshot.jpg 不该当海报", result.files[0].poster)
        assertNull("thumb-01.jpg 不该当缩略图", result.files[0].thumb)
    }

    @Test
    fun `图片不应被计入跳过的非媒体文件`() = runBlocking {
        val tree = mapOf(
            "d1" to listOf(
                entry("v1", "Z.mkv"),
                entry("p1", "poster.jpg"),
                entry("f1", "fanart.jpg"),
                entry("t1", "thumb.jpg"),
                entry("n1", "Z.nfo"),
                entry("o1", "readme.txt"),
            )
        )
        val result = MediaScanner(listDir = { tree[it] ?: emptyList() }).scan("d1")
        // 只有 readme.txt 算跳过，附件不算
        assertEquals(1, result.skippedNonMedia)
    }

    @Test
    fun `子目录视频配对自己目录的附件`() = runBlocking {
        val tree = mapOf(
            "root" to listOf(
                entry("d_movie", "电影A", true),
            ),
            "d_movie" to listOf(
                entry("v1", "电影A.mkv"),
                entry("p1", "poster.jpg"),
                entry("n1", "电影A.nfo"),
            ),
        )
        val result = MediaScanner(listDir = { tree[it] ?: emptyList() }).scan("root")
        assertEquals(1, result.files.size)
        val f = result.files[0]
        assertEquals("电影A/电影A.mkv", f.relativePath)
        assertNotNull(f.poster)
        assertNotNull(f.nfo)
    }

    @Test
    fun `无附件时不应报错`() = runBlocking {
        val tree = mapOf(
            "d1" to listOf(entry("v1", "裸文件.mkv"))
        )
        val result = MediaScanner(listDir = { tree[it] ?: emptyList() }).scan("d1")
        assertEquals(1, result.files.size)
        assertEquals(0, result.matchedArtifacts)
        assertNull(result.files[0].nfo)
        assertNull(result.files[0].poster)
    }
}
