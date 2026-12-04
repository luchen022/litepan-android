package top.literpan.app.domain

/**
 * 播放器全屏手势的计算逻辑。
 *
 * 只做「位移 → 数值变化」的换算，不碰 Android 的 Window / AudioManager。
 * 抽出来是为了能单元测试 —— 手势调节的映射关系最容易调错。
 *
 * 分区约定（竖屏/横屏通用，按屏幕宽度三分）：
 * ```
 *  左 1/3        中间 1/3        右 1/3
 *  上下滑动      左右滑动        上下滑动
 *  → 亮度        → 进度          → 音量
 * ```
 */
object PlayerGesture {

    /** 手势作用的区域 */
    enum class Zone { BRIGHTNESS, SEEK, VOLUME }

    /** 根据落点横坐标判断区域 */
    fun zoneOf(x: Float, screenWidth: Float): Zone {
        if (screenWidth <= 0f) return Zone.SEEK
        return when {
            x < screenWidth / 3f -> Zone.BRIGHTNESS
            x > screenWidth * 2f / 3f -> Zone.VOLUME
            else -> Zone.SEEK
        }
    }

    /**
     * 亮度变化量。
     *
     * 整屏高度滑完 = 100% 亮度变化，这样滑动手感接近系统的亮度条。
     *
     * @param dy 垂直位移（向上为负，Compose 坐标系）
     * @param screenHeight 屏幕高度
     */
    fun brightnessDelta(dy: Float, screenHeight: Float): Float {
        if (screenHeight <= 0f) return 0f
        return -dy / screenHeight
    }

    /**
     * 音量变化量，按平台音量档位换算。
     *
     * @param dy 垂直位移（向上为负）
     * @param screenHeight 屏幕高度
     * @param maxVolume 系统最大音量档位
     */
    fun volumeDelta(
        dy: Float,
        screenHeight: Float,
        maxVolume: Int,
    ): Int {
        if (screenHeight <= 0f || maxVolume <= 0) return 0
        val ratio = -dy / screenHeight
        return (ratio * maxVolume).toInt()
    }

    /**
     * 进度变化量（毫秒）。
     *
     * 整个屏幕宽度滑完 = 视频总时长的变化。这样长片可以快速定位，
     * 短片也不会一下跳过太多。
     *
     * @param dx 水平位移（向右为正）
     * @param screenWidth 屏幕宽度
     * @param durationMs 视频总时长
     */
    fun seekDelta(
        dx: Float,
        screenWidth: Float,
        durationMs: Long,
    ): Long {
        if (screenWidth <= 0f || durationMs <= 0) return 0L
        return (dx / screenWidth * durationMs).toLong()
    }

    /** 把亮度夹到 0..1 */
    fun clampBrightness(value: Float): Float = value.coerceIn(0.01f, 1.0f)

    /** 把音量夹到 0..max */
    fun clampVolume(value: Int, maxVolume: Int): Int = value.coerceIn(0, maxVolume.coerceAtLeast(0))

    /** 把进度夹到 0..duration */
    fun clampSeek(value: Long, durationMs: Long): Long =
        value.coerceIn(0L, durationMs.coerceAtLeast(0L))

    /**
     * 是否算「有效滑动」。
     *
     * 桌面滑动方向判断用：主方向位移超过阈值才认，防止斜着滑时两个区都触发。
     */
    fun isHorizontalGesture(dx: Float, dy: Float, threshold: Float = 24f): Boolean =
        kotlin.math.abs(dx) > kotlin.math.abs(dy) && kotlin.math.abs(dx) > threshold

    fun isVerticalGesture(dx: Float, dy: Float, threshold: Float = 24f): Boolean =
        kotlin.math.abs(dy) > kotlin.math.abs(dx) && kotlin.math.abs(dy) > threshold
}
