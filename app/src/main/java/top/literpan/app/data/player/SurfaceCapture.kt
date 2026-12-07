package top.literpan.app.data.player

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 从正在播放的画面上抓一帧。
 *
 * 视频已经在屏幕上渲染了，直接读那块像素就行 ——
 * 不需要再发任何网络请求，也不需要重新解码。
 *
 * 两种渲染方式都支持：
 * - SurfaceView（PlayerView 默认）→ PixelCopy
 * - TextureView → getBitmap()
 */
object SurfaceCapture {

    /**
     * 抓取 [view] 当前显示的画面。
     *
     * @param view PlayerView 或它内部的 SurfaceView / TextureView
     * @return 抓到的位图；失败返回 null
     */
    suspend fun capture(view: View): Bitmap? {
        // TextureView 可以直接读位图，最快
        if (view is TextureView) {
            return runCatching { view.bitmap }.getOrNull()
        }

        // SurfaceView 用 PixelCopy：拿的是 compositor 输出，图像最准
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && view is SurfaceView) {
            return pixelCopyFromSurfaceView(view)
        }

        // 兜底：普通 View 走 drawing cache
        return runCatching {
            val bmp = Bitmap.createBitmap(
                view.width.coerceAtLeast(1),
                view.height.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            val canvas = android.graphics.Canvas(bmp)
            view.draw(canvas)
            bmp
        }.getOrNull()
    }

    /** PixelCopy 是异步的，转成 suspend */
    private suspend fun pixelCopyFromSurfaceView(view: SurfaceView): Bitmap? =
        suspendCancellableCoroutine { cont ->
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            PixelCopy.request(
                view,
                bitmap,
                { result ->
                    if (result == PixelCopy.SUCCESS) {
                        cont.resume(bitmap)
                    } else {
                        bitmap.recycle()
                        cont.resume(null)
                    }
                },
                Handler(Looper.getMainLooper()),
            )
        }
}
