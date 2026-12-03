package top.literpan.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.literpan.app.data.local.DirEntryEntity
import top.literpan.app.domain.MediaFormats

/**
 * 缓存目录条目 → 扫描器条目的字段映射验证。
 *
 * 扫描与选择器共用 `listDirCached`，靠这个映射保证「缓存里的数据」
 * 和「网络直取的原始数据」对扫描器是等价的。
 */
class DirEntryMappingTest {

    private fun entity(
        id: String = "f1",
        name: String = "电影.mkv",
        isDir: Boolean = false,
        size: Long = 100,
        pickCode: String? = "pc1",
    ) = DirEntryEntity(
        accountId = "acc",
        parentId = "root",
        itemId = id,
        name = name,
        isDir = isDir,
        size = size,
        pickCode = pickCode,
        sha1 = null,
        thumb = null,
        modifiedAt = 0,
        sortIndex = 0,
    )

    @Test
    fun `映射后 id 与名称不丢失`() {
        val scan = entity().toScanEntry()
        assertEquals("f1", scan.id)
        assertEquals("电影.mkv", scan.name)
    }

    @Test
    fun `目录标记与大小正确传递`() {
        val dir = entity(id = "d1", name = "子目录", isDir = true, size = 0).toScanEntry()
        assertTrue(dir.isDir)

        val file = entity(id = "f1", name = "a.mp4", isDir = false, size = 1024).toScanEntry()
        assertFalse(file.isDir)
        assertEquals(1024L, file.size)
    }

    @Test
    fun `pickCode 为 null 时映射为空字符串而不是崩溃`() {
        val scan = entity(pickCode = null).toScanEntry()
        assertEquals("", scan.pickCode)
    }

    @Test
    fun `映射后仍能被扫描规则正确分类`() {
        val video = entity(name = "电影.mkv").toScanEntry()
        val nfo = entity(id = "n1", name = "电影.nfo").toScanEntry()
        val poster = entity(id = "p1", name = "poster.jpg").toScanEntry()
        val text = entity(id = "t1", name = "readme.txt").toScanEntry()
        val sub = entity(id = "s1", name = "Subs", isDir = true).toScanEntry()

        assertTrue(MediaFormats.isMedia(video.name))
        assertFalse("nfo 不是媒体", MediaFormats.isMedia(nfo.name))
        assertFalse("图片不是媒体", MediaFormats.isMedia(poster.name))
        assertFalse(MediaFormats.isMedia(text.name))
        assertTrue("Subs 应被排除", MediaFormats.shouldSkipDir(sub.name))
    }
}
