package top.literpan.app.data.player

import android.graphics.Bitmap
import android.graphics.Color
import top.literpan.app.domain.PosterCrop

/**
 * 截图裁剪。
 *
 * 有个必须处理的坑：PlayerView 用 RESIZE_MODE_FIT 渲染时，
 * 画面按比例居中，**四周会留黑边**。直接按 2:3 裁会把黑边一起裁进去，
 * 出来的海报上下两条黑杠，很难看。
 *
 * 所以裁之前先「剥掉黑边」，找到真实画面的矩形再裁。
 */
object Crop {

    /** 判定「这行/列是黑边」的阈值：亮度低于这个值就算黑 */
    private const val BLACK_THRESHOLD = 18

    /** 最多剥掉的比例，防止把暗场景的整部片子当成黑边剥光 */
    private const val MAX_TRIM_RATIO = 0.18f

    /**
     * 裁成指定版式。
     *
     * 先剥黑边，再居中裁到目标比例。
     */
    fun crop(src: Bitmap, style: PosterCrop.Style): Bitmap? = runCatching {
        val content = trimBlackBorders(src) ?: src
        val rect = PosterCrop.centerCrop(content.width, content.height, style)
        if (rect.width <= 0 || rect.height <= 0) return null

        val out = Bitmap.createBitmap(content, rect.left, rect.top, rect.width, rect.height)
        if (content !== src) content.recycle()
        out
    }.getOrNull()

    /**
     * 剥掉纯黑边框，返回中间的真实画面。
     *
     * 从四边逐行/逐列扫描，整行整列都接近纯黑才算黑边。
     * 限制最大剥离比例 —— 暗色调的电影开场整片偏黑，
     * 没有上限会一路剥到只剩中间一小块。
     */
    private fun trimBlackBorders(src: Bitmap): Bitmap? {
        val w = src.width
        val h = src.height
        if (w < 8 || h < 8) return null

        val maxTrimY = (h * MAX_TRIM_RATIO).toInt()
        val maxTrimX = (w * MAX_TRIM_RATIO).toInt()

        var top = 0
        while (top < maxTrimY && isBlackRow(src, top)) top++

        var bottom = h - 1
        while (bottom > h - 1 - maxTrimY && isBlackRow(src, bottom)) bottom--

        var left = 0
        while (left < maxTrimX && isBlackColumn(src, left)) left++

        var right = w - 1
        while (right > w - 1 - maxTrimX && isBlackColumn(src, right)) right--

        val nw = right - left + 1
        val nh = bottom - top + 1
        // 剥完太小说明判断失误，放弃剥边用原图
        if (nw < w * 0.5f || nh < h * 0.5f) return null

        // 没剥掉任何东西就不用新建
        if (left == 0 && top == 0 && nw == w && nh == h) return null

        return runCatching {
            Bitmap.createBitmap(src, left, top, nw, nh)
        }.getOrNull()
    }

    /** 这一行是否整行接近纯黑 */
    private fun isBlackRow(bmp: Bitmap, y: Int): Boolean {
        val step = (bmp.width / 24).coerceAtLeast(1)
        var x = 0
        while (x < bmp.width) {
            if (isBright(bmp.getPixel(x, y))) return false
            x += step
        }
        return true
    }

    /** 这一列是否整列接近纯黑 */
    private fun isBlackColumn(bmp: Bitmap, x: Int): Boolean {
        val step = (bmp.height / 24).coerceAtLeast(1)
        var y = 0
        while (y < bmp.height) {
            if (isBright(bmp.getPixel(x, y))) return false
            y += step
        }
        return true
    }

    private fun isBright(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        // 任一通道超过阈值就算「有内容」，避免把暗红/暗蓝当黑
        return r > BLACK_THRESHOLD || g > BLACK_THRESHOLD || b > BLACK_THRESHOLD
    }
}
