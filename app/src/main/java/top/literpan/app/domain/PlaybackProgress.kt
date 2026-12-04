package top.literpan.app.domain

/**
 * 播放进度判定。
 *
 * 决定「点播放时要不要问用户继续看」—— 这块边界条件最容易出 bug：
 * 只看 5 秒就退出不该问，快看完了也不该问。
 */
object PlaybackProgress {

    /** 少于这个位置认为「基本没看」，不提示继续 */
    const val MIN_RESUME_MS = 10_000L

    /** 剩余少于这个时长认为「已经看完」，不提示继续 */
    const val END_THRESHOLD_MS = 60_000L

    /** 播放位置超过总时长的这个比例，视为看完 */
    private const val END_RATIO = 0.97

    /**
     * 是否应该提示「继续播放」。
     *
     * @param positionMs 上次退出位置
     * @param durationMs 总时长（0 表示未知）
     * @param playedToEnd 已标记为看完
     */
    fun shouldResume(
        positionMs: Long,
        durationMs: Long,
        playedToEnd: Boolean,
    ): Boolean {
        if (playedToEnd) return false
        if (positionMs < MIN_RESUME_MS) return false

        if (durationMs > 0) {
            // 快播完了，不如从头看
            if (durationMs - positionMs < END_THRESHOLD_MS) return false
            if (positionMs.toDouble() / durationMs >= END_RATIO) return false
        }
        return true
    }

    /** 播放到这个位置算不算「看完了」 */
    fun isFinished(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0) return false
        if (durationMs - positionMs < END_THRESHOLD_MS) return true
        return positionMs.toDouble() / durationMs >= END_RATIO
    }

    /**
     * 进度百分比（0..1）。用于进度条。
     * 时长未知时返回 0，不要瞎猜。
     */
    fun ratio(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0) return 0f
        return (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0).toFloat()
    }

    /** 把毫秒格式化成 "1:23:45" 或 "23:45"，用于提示文案 */
    fun format(positionMs: Long): String {
        if (positionMs <= 0) return "00:00"
        val totalSeconds = positionMs / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) {
            "%d:%02d:%02d".format(h, m, s)
        } else {
            "%02d:%02d".format(m, s)
        }
    }
}
