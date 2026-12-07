package top.literpan.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 海报裁剪换算。
 *
 * 这里错了用户看到的就是被压扁或带黑边的海报，而且很难自己发现。
 */
class PosterCropTest {

    @Test
    fun `16比9 视频裁竖版 2比3 取中间竖条`() {
        // 1920×1080 → 高度用满，宽度 = 1080 * 2/3 = 720
        val rect = PosterCrop.centerCrop(1920, 1080, PosterCrop.Style.PORTRAIT)
        assertEquals(720, rect.width)
        assertEquals(1080, rect.height)
        assertEquals("应居中", 600, rect.left)
        assertEquals(0, rect.top)
    }

    @Test
    fun `16比9 视频裁横版 16比9 不用裁`() {
        val rect = PosterCrop.centerCrop(1920, 1080, PosterCrop.Style.LANDSCAPE)
        assertEquals(1920, rect.width)
        assertEquals(1080, rect.height)
        assertEquals(0, rect.left)
        assertEquals(0, rect.top)
    }

    @Test
    fun `宽银幕 2点35比1 裁横版会切掉两侧`() {
        // 2048×870（约 2.35:1）→ 目标 16:9，高度用满，宽度 = 870 * 16/9 ≈ 1546
        val rect = PosterCrop.centerCrop(2048, 870, PosterCrop.Style.LANDSCAPE)
        assertTrue("宽度应小于源宽", rect.width < 2048)
        assertEquals(870, rect.height)
        assertTrue("right 不应越界", rect.right <= 2048)
    }

    @Test
    fun `竖版片源裁横版会切掉上下`() {
        // 1080×1920 竖屏视频 → 目标 16:9，宽度用满，高度 = 1080 * 9/16 ≈ 607
        val rect = PosterCrop.centerCrop(1080, 1920, PosterCrop.Style.LANDSCAPE)
        assertEquals(1080, rect.width)
        assertTrue(rect.height < 1920)
        assertTrue(rect.bottom <= 1920)
    }

    @Test
    fun `裁剪结果比例正确`() {
        val p = PosterCrop.centerCrop(1920, 1080, PosterCrop.Style.PORTRAIT)
        val ratio = p.width.toDouble() / p.height
        assertEquals("竖版应接近 2:3", 2.0 / 3.0, ratio, 0.01)

        val l = PosterCrop.centerCrop(1000, 1000, PosterCrop.Style.LANDSCAPE)
        val lr = l.width.toDouble() / l.height
        assertEquals("横版应接近 16:9", 16.0 / 9.0, lr, 0.01)
    }

    @Test
    fun `方形源裁两种比例都不越界`() {
        val src = 1000
        for (style in PosterCrop.Style.entries) {
            val r = PosterCrop.centerCrop(src, src, style)
            assertTrue("$style left 越界", r.left >= 0)
            assertTrue("$style top 越界", r.top >= 0)
            assertTrue("$style right 越界", r.right <= src)
            assertTrue("$style bottom 越界", r.bottom <= src)
        }
    }

    @Test
    fun `尺寸为 0 时返回空矩形不崩`() {
        val r = PosterCrop.centerCrop(0, 0, PosterCrop.Style.PORTRAIT)
        assertEquals(0, r.width)
        assertEquals(0, r.height)
    }

    @Test
    fun `文件名带版式后缀`() {
        assertEquals(
            "movie-poster.jpg",
            PosterCrop.fileName("movie.mkv", PosterCrop.Style.PORTRAIT),
        )
        assertEquals(
            "movie-fanart.jpg",
            PosterCrop.fileName("movie.mkv", PosterCrop.Style.LANDSCAPE),
        )
    }

    @Test
    fun `文件名无扩展名时也能处理`() {
        assertEquals(
            "video-poster.jpg",
            PosterCrop.fileName("video", PosterCrop.Style.PORTRAIT),
        )
    }

    @Test
    fun `文件名含多个点只切最后一个`() {
        // "S01E01.1080p.mkv" → 主干应保留 "S01E01.1080p"
        assertEquals(
            "S01E01.1080p-poster.jpg",
            PosterCrop.fileName("S01E01.1080p.mkv", PosterCrop.Style.PORTRAIT),
        )
    }

    @Test
    fun `规范名与现有刮削约定一致`() {
        assertEquals("poster.jpg", PosterCrop.canonicalName(PosterCrop.Style.PORTRAIT))
        assertEquals("fanart.jpg", PosterCrop.canonicalName(PosterCrop.Style.LANDSCAPE))
    }
}
