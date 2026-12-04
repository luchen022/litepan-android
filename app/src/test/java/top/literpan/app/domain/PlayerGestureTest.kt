package top.literpan.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放器手势的映射换算。
 *
 * 这块最容易调错：方向搞反、比例算错，用户会觉得手势「飘」。
 */
class PlayerGestureTest {

    private val width = 1080f
    private val height = 1920f

    @Test
    fun `屏幕左侧是亮度区`() {
        assertEquals(PlayerGesture.Zone.BRIGHTNESS, PlayerGesture.zoneOf(100f, width))
        assertEquals(PlayerGesture.Zone.BRIGHTNESS, PlayerGesture.zoneOf(350f, width))
    }

    @Test
    fun `屏幕中间是进度区`() {
        assertEquals(PlayerGesture.Zone.SEEK, PlayerGesture.zoneOf(540f, width))
        assertEquals(PlayerGesture.Zone.SEEK, PlayerGesture.zoneOf(400f, width))
        assertEquals(PlayerGesture.Zone.SEEK, PlayerGesture.zoneOf(700f, width))
    }

    @Test
    fun `屏幕右侧是音量区`() {
        assertEquals(PlayerGesture.Zone.VOLUME, PlayerGesture.zoneOf(900f, width))
        assertEquals(PlayerGesture.Zone.VOLUME, PlayerGesture.zoneOf(1000f, width))
    }

    @Test
    fun `宽度为 0 时退化为进度区不崩`() {
        assertEquals(PlayerGesture.Zone.SEEK, PlayerGesture.zoneOf(100f, 0f))
    }

    @Test
    fun `向上滑动提高亮度`() {
        // Compose 坐标里向上是负值
        val delta = PlayerGesture.brightnessDelta(-height / 2, height)
        assertEquals(0.5f, delta, 0.001f)
    }

    @Test
    fun `向下滑动降低亮度`() {
        val delta = PlayerGesture.brightnessDelta(height / 2, height)
        assertEquals(-0.5f, delta, 0.001f)
    }

    @Test
    fun `向上滑动提高音量`() {
        val delta = PlayerGesture.volumeDelta(-height / 2, height, maxVolume = 15)
        assertEquals(7, delta)
    }

    @Test
    fun `向下滑动降低音量`() {
        val delta = PlayerGesture.volumeDelta(height / 2, height, maxVolume = 15)
        assertEquals(-7, delta)
    }

    @Test
    fun `向右拖动前进`() {
        val delta = PlayerGesture.seekDelta(width / 4, width, durationMs = 3600_000L)
        assertEquals(900_000L, delta)
    }

    @Test
    fun `向左拖动后退`() {
        val delta = PlayerGesture.seekDelta(-width / 4, width, durationMs = 3600_000L)
        assertEquals(-900_000L, delta)
    }

    @Test
    fun `时长未知时进度增量为 0`() {
        assertEquals(0L, PlayerGesture.seekDelta(width / 4, width, 0L))
    }

    @Test
    fun `亮度夹紧到合法区间`() {
        assertEquals(1.0f, PlayerGesture.clampBrightness(2.0f), 0.001f)
        // 下限不为 0，留一点避免全黑看不见
        assertTrue(PlayerGesture.clampBrightness(-1f) > 0f)
        assertEquals(0.5f, PlayerGesture.clampBrightness(0.5f), 0.001f)
    }

    @Test
    fun `音量夹紧到合法区间`() {
        assertEquals(15, PlayerGesture.clampVolume(20, 15))
        assertEquals(0, PlayerGesture.clampVolume(-3, 15))
        assertEquals(7, PlayerGesture.clampVolume(7, 15))
    }

    @Test
    fun `进度夹紧到合法区间`() {
        assertEquals(3600_000L, PlayerGesture.clampSeek(5000_000L, 3600_000L))
        assertEquals(0L, PlayerGesture.clampSeek(-100L, 3600_000L))
    }

    @Test
    fun `水平滑动判定`() {
        assertTrue(PlayerGesture.isHorizontalGesture(dx = 100f, dy = 20f))
        assertFalse(PlayerGesture.isHorizontalGesture(dx = 20f, dy = 100f))
        // 位移太小不算
        assertFalse(PlayerGesture.isHorizontalGesture(dx = 10f, dy = 5f))
    }

    @Test
    fun `垂直滑动判定`() {
        assertTrue(PlayerGesture.isVerticalGesture(dx = 20f, dy = 100f))
        assertFalse(PlayerGesture.isVerticalGesture(dx = 100f, dy = 20f))
    }
}
