package top.literpan.app.data.remote

import kotlinx.coroutines.delay
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** 115 业务错误 */
class Pan115Exception(
    val code: Long,
    override val message: String,
    val isAuthExpired: Boolean = false,
    val isRateLimited: Boolean = false,
    val isNotFound: Boolean = false,
) : IOException(message)

/** 需要重新授权 */
class AuthExpiredException(message: String = "访问令牌已失效，请重新授权") : IOException(message)

/** 可重试的网络/服务错误 */
class RetryableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * 按账号串行化的请求间隔门，对齐 LitePan 的 WaitRequestInterval（internal/driver/delay.go:61-83）。
 * 115 有风控，请求过密会返回 406。
 */
class RequestThrottle(initialIntervalMs: Long = Pan115Protocol.MIN_INTERVAL_MS) {
    private val last = AtomicLong(0L)

    /** 当前最小请求间隔，可在设置页调整 */
    @Volatile
    var minIntervalMs: Long = initialIntervalMs

    suspend fun acquire() {
        val minIntervalMs = this.minIntervalMs
        if (minIntervalMs <= 0) return
        val now = System.currentTimeMillis()
        val previous = last.get()
        val wait = minIntervalMs - (now - previous)
        if (previous != 0L && wait > 0) {
            delay(wait)
        }
        last.set(System.currentTimeMillis())
    }
}
