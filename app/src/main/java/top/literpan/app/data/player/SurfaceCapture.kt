package top.literpan.app.data.player

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * 从正在播放的画面上抓一帧。
 *
 * 视频已经在屏幕上渲染了，直接读那块像素即可，不需要网络请求，也不需要重新解码。
 *
 * ## 关键：必须找到「真正在渲染的那一层」
 *
 * PlayerView 是 FrameLayout，里面套 exo_content_frame，再里面才是
 * SurfaceView / TextureView。直接对 PlayerView 调 PixelCopy 抓不到东西
 * （它自己没有 surface），调 draw() 只能画出一片黑。
 * 所以先递归找到真正负责渲染的那个 View。
 *
 * ## 必须有超时
 *
 * PixelCopy 的回调在某些情况下不会触发（surface 还没就绪、播放器正在切源）。
 * 没有超时的话协程会永远挂着，用户看到的就是「正在截取」卡死不动。
 */
object SurfaceCapture {

    /** 抓帧超时。超过就当失败，不让 UI 无限等待 */
    private const val TIMEOUT_MS = 4000L

    /**
     * 抓取视频画面。
     *
     * @param root 通常是 PlayerView
     * @return 抓到的位图；拿不到（含超时）返回 null
     */
    suspend fun capture(root: View): Bitmap? = withTimeoutOrNull(TIMEOUT_MS) {
        val target = findRenderTarget(root) ?: return@withTimeoutOrNull null
        when (target) {
            is TextureView -> runCatching { target.bitmap }.getOrNull()
            is SurfaceView -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                pixelCopyFromSurfaceView(target)
            } else {
                fallbackDraw(target)
            }
            else -> null
        }
    }

    /**
     * 在视图树里找真正渲染视频的那一层。
     *
     * 优先 TextureView（可直接读位图），其次 SurfaceView（用 PixelCopy）。
     */
    private fun findRenderTarget(view: View): View? {
        if (view is TextureView || view is SurfaceView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findRenderTarget(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    /** PixelCopy 是异步的，转成 suspend。取消时释放 bitmap，避免泄漏 */
    private suspend fun pixelCopyFromSurfaceView(view: SurfaceView): Bitmap? =
        suspendCancellableCoroutine { cont ->
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

            // 超时被取消时把 bitmap 回收掉，否则这块内存就漏了
            cont.invokeOnCancellation { runCatching { bitmap.recycle() } }

            runCatching {
                PixelCopy.request(
                    view,
                    bitmap,
                    { result ->
                        if (cont.isActive) {
                            if (result == PixelCopy.SUCCESS) {
                                cont.resume(bitmap)
                            } else {
                                runCatching { bitmap.recycle() }
                                cont.resume(null)
                            }
                        } else {
                            // 已经超时取消，回调迟到，直接丢掉
                            runCatching { bitmap.recycle() }
                        }
                    },
                    Handler(Looper.getMainLooper()),
                )
            }.onFailure {
                runCatching { bitmap.recycle() }
                if (cont.isActive) cont.resume(null)
            }
        }

    /** 老系统兜底：直接画到 bitmap */
    private fun fallbackDraw(view: View): Bitmap? = runCatching {
        val bmp = Bitmap.createBitmap(
            view.width.coerceAtLeast(1),
            view.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        view.draw(android.graphics.Canvas(bmp))
        bmp
    }.getOrNull()
}
