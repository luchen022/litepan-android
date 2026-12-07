package top.literpan.app.data.player

import android.graphics.Bitmap
import top.literpan.app.domain.PosterCrop

/** 按 PosterCrop 算出的区域裁剪位图 */
object Crop {

    /**
     * 把源图裁成指定版式。
     *
     * 裁剪区域来自 [PosterCrop.centerCrop]，居中不越界。
     */
    fun crop(src: Bitmap, style: PosterCrop.Style): Bitmap? = runCatching {
        val rect = PosterCrop.centerCrop(src.width, src.height, style)
        if (rect.width <= 0 || rect.height <= 0) return null
        Bitmap.createBitmap(src, rect.left, rect.top, rect.width, rect.height)
    }.getOrNull()
}
