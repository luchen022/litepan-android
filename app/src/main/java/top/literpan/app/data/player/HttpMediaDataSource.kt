package top.literpan.app.data.player

import android.media.MediaDataSource
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 用 OkHttp 拉取远程视频，供 MediaMetadataRetriever 解码。
 *
 * ## 为什么必须自己实现 MediaDataSource
 *
 * `MediaMetadataRetriever.setDataSource(context, uri)` 走的是系统内置 HTTP 栈，
 * **无法注入自定义请求头**。而 115 的直链必须有特定的 User-Agent 和 Referer，
 * 缺了就返回 403 —— 表现就是「无法读取视频源」。
 *
 * 本地代理虽然已经注入了这些头，但系统 HTTP 栈对它的响应处理也有兼容问题
 * （chunked 传输 / 特定 Content-Length 组合时会直接失败）。
 *
 * 所以这里自己实现 MediaDataSource：MediaMetadataRetriever 需要哪段数据，
 * 就用带完整请求头的 OkHttp 去取哪段。这是 Android 上处理网络视频的标准做法。
 *
 * ## 关键约束
 * - `readAt` 必须精确返回请求的字节数（除非已到文件末尾）
 * - MediaMetadataRetriever 会大量随机读，必须用 Range 请求，不能整个下载
 * - 必须支持 position 跳跃和长度查询
 */
class HttpMediaDataSource(
    private val client: OkHttpClient,
    private val url: String,
    private val userAgent: String,
    private val referer: String = "https://115.com/",
    /** 文件总长度。未知时传 -1，首次 getSize 会用 Range:0-0 探测 */
    private val knownSize: Long = -1L,
) : MediaDataSource() {

    @Volatile
    private var size: Long = knownSize

    override fun getSize(): Long {
        if (size >= 0) return size
        size = probeSize()
        return size
    }

    /**
     * 读取指定位置的字节。
     *
     * **每次调用都单独发一个 Range 请求，不复用连接。**
     * 复用看似省流量，但 MediaMetadataRetriever 的读取模式是随机跳跃的，
     * 维护「当前流覆盖哪一段」的账很容易算错，算错就返回错误数据，
     * 解码器报 formatter 错误。宁可多几次请求，也不能给错字节。
     *
     * 一次截图通常只读十几段，代价可以接受。
     */
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, readSize: Int): Int {
        if (readSize == 0) return 0
        if (position < 0) throw IOException("position 非法：$position")

        val total = getSize()
        if (total in 1 until position) return -1

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Referer", referer)
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=$position-${position + readSize - 1}")
            .build()

        val resp = try {
            client.newCall(req).execute()
        } catch (e: Exception) {
            throw IOException("连接视频失败：${e.message}")
        }

        if (!resp.isSuccessful && resp.code != 206) {
            val code = resp.code
            resp.close()
            throw IOException("HTTP $code 读取视频失败")
        }

        // 顺带更新总长度，省一次探测
        resp.header("Content-Range")?.let { cr ->
            val t = cr.substringAfter('/', "").trim().toLongOrNull()
            if (t != null && t > 0) size = t
        }

        val body = resp.body ?: run {
            resp.close()
            throw IOException("响应体为空")
        }

        return try {
            val read = body.source().read(buffer, offset, readSize)
            if (read <= 0) -1 else read
        } catch (e: Exception) {
            throw IOException("读取数据失败：${e.message}")
        } finally {
            runCatching { body.close() }
            runCatching { resp.close() }
        }
    }

    private fun probeSize(): Long {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Referer", referer)
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=0-0")
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                resp.header("Content-Range")?.substringAfter('/', "")
                    ?.trim()?.toLongOrNull() ?: -1L
            }
        } catch (e: Exception) {
            -1L
        }
    }

    override fun close() {
        // 每次 readAt 都自己关响应体，这里没有长连接要释放
    }
}
