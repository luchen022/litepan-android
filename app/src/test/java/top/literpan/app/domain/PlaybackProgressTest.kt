package top.literpan.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放进度判定 —— 决定「要不要问用户继续观看」。
 *
 * 这里的边界条件最容易出 bug：看 3 秒就退不该问，
 * 快看完了也不该问（直接从头更合适）。
 */
class PlaybackProgressTest {

    private val minute = 60_000L

    @Test
    fun `播过一段且没看完时要提示继续`() {
        assertTrue(PlaybackProgress.shouldResume(
            positionMs = 10 * minute,
            durationMs = 45 * minute,
            playedToEnd = false,
        ))
    }

    @Test
    fun `刚开始就退出不提示`() {
        // 只看 5 秒，等于没看
        assertFalse(PlaybackProgress.shouldResume(
            positionMs = 5_000L,
            durationMs = 45 * minute,
            playedToEnd = false,
        ))
    }

    @Test
    fun `位置为 0 不提示`() {
        assertFalse(PlaybackProgress.shouldResume(0L, 45 * minute, false))
    }

    @Test
    fun `快播完时不提示继续`() {
        // 剩不到 1 分钟，不如从头看
        assertFalse(PlaybackProgress.shouldResume(
            positionMs = 44 * minute + 20_000L,
            durationMs = 45 * minute,
            playedToEnd = false,
        ))
    }

    @Test
    fun `已标记看完不提示`() {
        assertFalse(PlaybackProgress.shouldResume(
            positionMs = 10 * minute,
            durationMs = 45 * minute,
            playedToEnd = true,
        ))
    }

    @Test
    fun `时长未知时只要有进度就提示`() {
        // durationMs=0 表示拿不到时长，此时只按位置判断
        assertTrue(PlaybackProgress.shouldResume(
            positionMs = 3 * minute,
            durationMs = 0L,
            playedToEnd = false,
        ))
    }

    @Test
    fun `正好在阈值上算提示`() {
        // MIN_RESUME_MS = 10000
        assertTrue(PlaybackProgress.shouldResume(10_000L, 0L, false))
        assertFalse(PlaybackProgress.shouldResume(9_999L, 0L, false))
    }

    @Test
    fun `播到接近结尾算看完`() {
        assertTrue(PlaybackProgress.isFinished(
            positionMs = 45 * minute - 10_000L,
            durationMs = 45 * minute,
        ))
    }

    @Test
    fun `播到 97 百分比算看完`() {
        assertTrue(PlaybackProgress.isFinished(97 * minute, 100 * minute))
    }

    @Test
    fun `播到一半不算看完`() {
        assertFalse(PlaybackProgress.isFinished(20 * minute, 45 * minute))
    }

    @Test
    fun `时长未知时不算看完`() {
        assertFalse(PlaybackProgress.isFinished(10 * minute, 0L))
    }

    @Test
    fun `进度比例计算正确`() {
        assertEquals(0.5f, PlaybackProgress.ratio(10 * minute, 20 * minute), 0.001f)
        assertEquals(0f, PlaybackProgress.ratio(0L, 20 * minute), 0.001f)
        // 超出范围要夹紧
        assertEquals(1f, PlaybackProgress.ratio(30 * minute, 20 * minute), 0.001f)
    }

    @Test
    fun `时长未知时比例为 0`() {
        assertEquals(0f, PlaybackProgress.ratio(10 * minute, 0L), 0.001f)
    }

    @Test
    fun `时间格式化`() {
        assertEquals("00:00", PlaybackProgress.format(0L))
        assertEquals("00:05", PlaybackProgress.format(5_000L))
        assertEquals("01:30", PlaybackProgress.format(90_000L))
        assertEquals("1:00:00", PlaybackProgress.format(3_600_000L))
        assertEquals("1:23:45", PlaybackProgress.format(5_025_000L))
    }

    @Test
    fun `负位置格式化为零`() {
        assertEquals("00:00", PlaybackProgress.format(-1000L))
    }
}
