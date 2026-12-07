package top.literpan.app.domain

/**
 * 海报截图的裁剪换算。
 *
 * 用户从视频里截一帧，要同时得到两种版式：
 * - **竖版 2:3** —— 网格列表用
 * - **横版 16:9** —— 详情页背景、横向列表用
 *
 * 一张原始帧（可能是 16:9 的片子、也可能是 2.35:1 的宽银幕）
 * 要分别裁出这两种比例，裁剪区域必须**居中且不越界**。
 */
object PosterCrop {

    /** 目标版式 */
    enum class Style(val widthRatio: Int, val heightRatio: Int, val suffix: String) {
        /** 竖版海报 2:3，文件名后缀 poster */
        PORTRAIT(2, 3, "poster"),

        /** 横版 16:9，文件名后缀 fanart */
        LANDSCAPE(16, 9, "fanart"),
    }

    /**
     * 裁剪矩形。
     *
     * @param left / top 起点像素
     * @param width / height 裁剪尺寸（像素）
     */
    data class Rect(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
    ) {
        val right: Int get() = left + width
        val bottom: Int get() = top + height
    }

    /**
     * 计算居中裁剪区域。
     *
     * 逻辑：先算目标比例下能放下的最大尺寸，再居中。
     *
     * 例：源 1920×1080（16:9）要裁 2:3 竖版
     *  → 高度用满 1080，宽度 = 1080 * 2/3 = 720
     *  → left = (1920-720)/2 = 600
     *
     * 例：源 1920×1080 要裁 16:9 横版
     *  → 比例一致，整张不裁
     */
    fun centerCrop(srcWidth: Int, srcHeight: Int, style: Style): Rect {
        if (srcWidth <= 0 || srcHeight <= 0) {
            return Rect(0, 0, 0, 0)
        }
        val targetRatio = style.widthRatio.toDouble() / style.heightRatio.toDouble()
        val srcRatio = srcWidth.toDouble() / srcHeight.toDouble()

        val cropWidth: Int
        val cropHeight: Int
        if (srcRatio > targetRatio) {
            // 源太宽 → 高度用满，宽度收窄
            cropHeight = srcHeight
            cropWidth = (srcHeight * targetRatio).toInt()
        } else {
            // 源太高 → 宽度用满，高度收窄
            cropWidth = srcWidth
            cropHeight = (srcWidth / targetRatio).toInt()
        }

        val left = (srcWidth - cropWidth) / 2
        val top = (srcHeight - cropHeight) / 2
        return Rect(
            left = left.coerceAtLeast(0),
            top = top.coerceAtLeast(0),
            width = cropWidth.coerceAtLeast(1),
            height = cropHeight.coerceAtLeast(1),
        )
    }

    /**
     * 截图的文件名。
     *
     * 和视频同名，加 `-poster` / `-fanart` 后缀 —— 这样刮削器能识别，
     * 也和你项目现有的 poster.jpg / fanart.jpg 命名习惯对得上。
     *
     * @param videoName 视频文件名（含扩展名）
     */
    fun fileName(videoName: String, style: Style): String {
        val base = videoName.substringBeforeLast('.', videoName)
        return "$base-${style.suffix}.jpg"
    }

    /**
     * 更规范的命名：直接输出 poster.jpg / fanart.jpg。
     *
     * 同目录只有一个视频时用这个 —— 和现有刮削约定完全一致，
     * 入库时 `NfoParser` 能直接配对到。
     */
    fun canonicalName(style: Style): String = "${style.suffix}.jpg"
}
