package top.literpan.app.data.player

import android.util.Log
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import top.literpan.app.data.remote.Pan115Protocol
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * App 内本地代理。
 *
 * 为什么必须有它（详见 docs/requirements.md 2.3.7）：
 * 1. 115 直链 5 分钟过期，ExoPlayer 不会自己重取 → 代理负责换链重试
 * 2. 直链与 UA 绑定，必须与 downurl 请求的 UA 一致
 * 3. 需要注入 Referer / Accept-Encoding 等请求头
 *
 * 只绑 127.0.0.1，随机空闲端口，不对外暴露。
 */
class LocalProxyServer(
    private val userAgentProvider: () -> String,
    private val linkResolver: suspend (entryId: String) -> ResolvedLink?,
) {
    private data class CachedLink(val url: String, val fetchedAt: Long)

    private val tag = "LocalProxy"
    private val linkCache = mutableMapOf<String, CachedLink>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        // 流式读取不能设读超时，否则长视频会中途断开
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null
    private val running = AtomicBoolean(false)

    val port: Int get() = serverSocket?.localPort ?: 0

    fun start(): Int {
        if (running.get()) return port
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        running.set(true)
        val pool = Executors.newCachedThreadPool()
        executor = pool
        pool.execute {
            while (running.get()) {
                val conn = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                pool.execute { handle(conn) }
            }
        }
        Log.d(tag, "started on 127.0.0.1:$port")
        return port
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        executor?.shutdownNow()
        executor = null
        linkCache.clear()
        Log.d(tag, "stopped")
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 30_000
            val input = s.getInputStream()
            val output = s.getOutputStream()

            val buffer = ByteArray(8192)
            val read = input.read(buffer)
            if (read <= 0) return
            val headerText = String(buffer, 0, read, Charsets.ISO_8859_1)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val rawPath = parts[1]

            val headers = parseHeaders(lines.drop(1))
            val range = headers["range"]
            val entryId = rawPath.substringBefore('?')
                .trim('/')
                .removePrefix("stream/")
            if (entryId.isBlank()) {
                writeError(output, 400, "bad request")
                return
            }

            var attempt = 0
            while (attempt <= Pan115Protocol.MAX_LINK_REFRESH) {
                val url = obtainLink(entryId, forceRefresh = attempt > 0) ?: run {
                    writeError(output, 502, "link unavailable")
                    return
                }
                val done = proxyRequest(output, method, url, range)
                if (done) return
                attempt++
                Log.w(tag, "upstream rejected, refreshing link (attempt=$attempt)")
            }
            writeError(output, 502, "upstream rejected")
        }
    }

    /** 返回 true 表示已成功写出响应 */
    private fun proxyRequest(
        output: OutputStream,
        method: String,
        url: String,
        range: String?,
    ): Boolean {
        val isHead = method.equals("HEAD", true)
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgentProvider())
            .header("Referer", "https://115.com/")
            .header("Accept", "*/*")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Accept-Encoding", "identity")
            .header("Connection", "close")
        if (!range.isNullOrBlank()) reqBuilder.header("Range", range)

        val response: Response = try {
            client.newCall(reqBuilder.method(if (isHead) "HEAD" else "GET", null).build()).execute()
        } catch (e: Exception) {
            Log.w(tag, "upstream failed: ${e.message}")
            return false
        }

        // 上游拒绝（过期/风控）→ 交给外层换链
        if (response.code == 403 || response.code == 410 || response.code == 401) {
            response.close()
            return false
        }
        if (response.code !in 200..299 && response.code != 206) {
            response.close()
            return false
        }

        try {
            val isPartial = response.code == 206
            val sb = StringBuilder()
            sb.append("HTTP/1.1 ").append(if (isPartial) "206 Partial Content" else "200 OK").append("\r\n")
            sb.append("Content-Type: ").append(response.header("Content-Type") ?: guessContentType(url)).append("\r\n")
            sb.append("Accept-Ranges: bytes\r\n")
            val contentLength = response.header("Content-Length")
                ?: response.body?.contentLength()?.takeIf { it > 0 }?.toString()
            if (contentLength != null) sb.append("Content-Length: ").append(contentLength).append("\r\n")
            response.header("Content-Range")?.let { sb.append("Content-Range: ").append(it).append("\r\n") }
            sb.append("Connection: close\r\n\r\n")
            output.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
            output.flush()

            if (!isHead) {
                val body = response.body
                if (body != null) {
                    body.byteStream().use { stream -> pump(stream, output) }
                }
                output.flush()
            }
            return true
        } catch (e: Exception) {
            Log.w(tag, "stream error: ${e.message}")
            // 已经写过响应头，不再重试
            return true
        } finally {
            response.close()
        }
    }

    private fun pump(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (running.get()) {
            val n = try {
                input.read(buffer)
            } catch (e: Exception) {
                return
            }
            if (n <= 0) return
            try {
                output.write(buffer, 0, n)
                output.flush()
            } catch (e: Exception) {
                return
            }
        }
    }

    private fun obtainLink(entryId: String, forceRefresh: Boolean): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            linkCache[entryId]?.let { cached ->
                if (now - cached.fetchedAt < Pan115Protocol.DOWNLOAD_LINK_TTL_MS) {
                    return cached.url
                }
            }
        }
        val resolved = try {
            runBlocking { linkResolver(entryId) }
        } catch (e: Exception) {
            Log.w(tag, "resolve failed: ${e.message}")
            null
        } ?: return null
        linkCache[entryId] = CachedLink(resolved.url, now)
        return resolved.url
    }

    private fun parseHeaders(lines: List<String>): Map<String, String> {
        val out = mutableMapOf<String, String>()
        lines.forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                out[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }
        return out
    }

    private fun writeError(output: OutputStream, code: Int, message: String) {
        val body = message.toByteArray()
        val head = "HTTP/1.1 $code Error\r\nContent-Type: text/plain\r\n" +
            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        runCatching {
            output.write(head.toByteArray(Charsets.ISO_8859_1))
            output.write(body)
            output.flush()
        }
    }

    private fun guessContentType(url: String): String {
        val ext = url.substringBefore('?').substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "ts" -> "video/mp2t"
            "flv" -> "video/x-flv"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "m4a", "aac" -> "audio/mp4"
            "wav" -> "audio/wav"
            else -> "application/octet-stream"
        }
    }
}

data class ResolvedLink(val url: String, val size: Long = 0, val fileName: String = "")
