package top.literpan.app.data.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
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

    private companion object {
        /** 与访问 115 时用的一致，否则直链 403 */
        const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    }

    /** 取视频流专用：不设读超时（长视频会中途断开），但要能及时失败 */
    private val okHttpClient = okhttp3.OkHttpClient.Builder()
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    sealed interface Result {
        data class Success(
            val portrait: File,
            val landscape: File,
            val sourceWidth: Int,
            val sourceHeight: Int,
        ) : Result

        data class Failure(val reason: String) : Result
    }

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
        /** 取流用的 User-Agent。115 直链必须带正确的 UA */
        userAgent: String = "",
    ): Result = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        // 自己实现的 HttpMediaDataSource：系统 HTTP 栈带不上自定义请求头，
        // 115 直链缺 UA/Referer 会 403，这就是之前「无法读取视频源」的原因。
        var dataSource: HttpMediaDataSource? = null
        try {
            try {
                dataSource = HttpMediaDataSource(
                    client = okHttpClient,
                    url = videoUrl,
                    userAgent = userAgent.ifBlank { DEFAULT_UA },
                )
                retriever.setDataSource(dataSource)
            } catch (e: Exception) {
                return@withContext Result.Failure(
                    "无法读取视频源（${e.javaClass.simpleName}）：${e.message?.take(80)}"
                )
            }

            // 依次尝试三种取帧策略，越往后越宽松：
            // 1. OPTION_CLOSEST       —— 精确到指定时间点（可能慢，要解多帧）
            // 2. OPTION_CLOSEST_SYNC  —— 最近的关键帧（快，但可能偏几秒）
            // 3. getFrameAtTime()     —— 不给时间，任何一帧都行
            // 之前只试了 CLOSEST_SYNC 一种，遇到元数据异常的视频就直接返回 null。
            val usec = positionMs * 1000
            val raw = retriever.getFrameAtTime(usec, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: retriever.getFrameAtTime(usec, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(usec)
                ?: retriever.getFrameAtTime()
                ?: retriever.frameAtTime
                ?: return@withContext Result.Failure(
                    "视频已读取，但取不到画面帧（编码可能不受支持）"
                )

            outputDir.mkdirs()

            val portrait = cropAndSave(raw, PosterCrop.Style.PORTRAIT, outputDir, baseName)
            val landscape = cropAndSave(raw, PosterCrop.Style.LANDSCAPE, outputDir, baseName)
            val srcW = raw.width
            val srcH = raw.height
            raw.recycle()

            if (portrait != null && landscape != null) {
                Result.Success(portrait, landscape, srcW, srcH)
            } else {
                Result.Failure("裁剪或保存失败（源图 ${srcW}×${srcH}）")
            }
        } catch (e: Exception) {
            Result.Failure("截取异常（${e.javaClass.simpleName}）：${e.message?.take(80)}")
        } finally {
            runCatching { retriever.release() }
            runCatching { dataSource?.close() }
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
