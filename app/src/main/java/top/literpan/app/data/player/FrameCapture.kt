package top.literpan.app.data.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.literpan.app.domain.PosterCrop
import java.io.File

/**
 * 从视频里截取一帧，裁成海报。
 *
 * 用 [MediaMetadataRetriever] 而不是从 PlayerView 抓屏，理由：
 * 1. 抓屏拿到的是**屏幕显示的画面**（含上下黑边、可能的缩放），裁出来是脏的
 * 2. PlayerView 默认用 SurfaceView，像素读不出来；换 TextureView 又会掉性能
 * 3. MediaMetadataRetriever 能按时间点精确取帧，拿到的是**原始分辨率**的视频帧
 *
 * 代价：多开一个解码器，抓一帧约 100~500ms。用户是暂停后手动触发，可以接受。
 */
class FrameCapture {

    /**
     * 抓取指定时间点的一帧，输出两种海报。
     *
     * @param videoUrl 视频地址。走本地代理也可以
     * @param positionMs 要抓的时间点（通常是当前播放位置）
     * @param outputDir 输出目录
     * @param baseName 文件名主干（通常用视频文件名，输出 `名字-poster.jpg` / `名字-fanart.jpg`）
     * @return 生成的两个文件；失败返回 null
     */
    suspend fun capturePosters(
        context: Context,
        videoUrl: String,
        positionMs: Long,
        outputDir: File,
        baseName: String,
    ): Pair<File, File>? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(videoUrl))

            // 优先用精确时间点；部分编码不支持 seek，退到最近的关键帧
            val raw = retriever.getFrameAtTime(
                positionMs * 1000, // 微秒
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            ) ?: retriever.frameAtTime ?: return@withContext null

            outputDir.mkdirs()

            val portrait = cropAndSave(raw, PosterCrop.Style.PORTRAIT, outputDir, baseName)
            val landscape = cropAndSave(raw, PosterCrop.Style.LANDSCAPE, outputDir, baseName)
            raw.recycle()

            if (portrait != null && landscape != null) {
                portrait to landscape
            } else {
                null
            }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * 裁成指定比例并保存为 JPEG。
     *
     * 质量用 92 —— 海报是主要视觉元素，压太狠细节会糊；
     * 但也不用 100，文件会大一圈而肉眼无差。
     */
    private fun cropAndSave(
        src: Bitmap,
        style: PosterCrop.Style,
        dir: File,
        baseName: String,
    ): File? {
        return try {
            val rect = PosterCrop.centerCrop(src.width, src.height, style)
            if (rect.width <= 0 || rect.height <= 0) return null

            val cropped = Bitmap.createBitmap(
                src,
                rect.left,
                rect.top,
                rect.width,
                rect.height,
            )
            val out = File(dir, PosterCrop.fileName(baseName, style))
            out.outputStream().use { stream ->
                cropped.compress(Bitmap.CompressFormat.JPEG, 92, stream)
            }
            if (cropped !== src) cropped.recycle()
            out
        } catch (e: Exception) {
            null
        }
    }
}
