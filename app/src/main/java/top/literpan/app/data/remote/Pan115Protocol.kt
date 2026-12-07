package top.literpan.app.data.remote

/**
 * 115 Open API 协议常量。数值与路径来自 LitePan 实测源码：
 * drivers/115_Open/transport.go:19-48
 */
object Pan115Protocol {
    const val BASE_URL = "https://proapi.115.com"
    const val PASSPORT_REFRESH_URL = "https://passportapi.115.com/open/refreshToken"

    const val PATH_LIST = "/open/ufile/files"
    const val PATH_FILE_INFO = "/open/folder/get_info"
    const val PATH_DOWNLOAD = "/open/ufile/downurl"
    const val PATH_DELETE = "/open/ufile/delete"
    const val PATH_MOVE = "/open/ufile/move"
    const val PATH_COPY = "/open/ufile/copy"
    const val PATH_RENAME = "/open/ufile/update"
    const val PATH_MKDIR = "/open/folder/add"
    const val PATH_USER_INFO = "/open/user/info"

    // ---- 上传
    /** 上传初始化：提交 SHA1 做秒传判定 */
    const val PATH_UPLOAD_INIT = "/open/upload/init"
    /** 取 OSS STS 上传凭证 */
    const val PATH_UPLOAD_TOKEN = "/open/upload/get_token"

    /** 列目录分页：第一页 300，第二页 600，之后 1000（transport.go:40-42） */
    const val PAGE_FIRST = 300
    const val PAGE_SECOND = 600
    const val PAGE_FOLLOW = 1000

    /** API 最小请求间隔，避免 115 风控（transport.go:39） */
    const val MIN_INTERVAL_MS = 800L

    /** 直链有效期按 5 分钟计（transport.go:45） */
    const val DOWNLOAD_LINK_TTL_MS = 5 * 60 * 1000L

    /** 播放并发上限（transport.go:44） */
    const val PLAY_CONCURRENCY = 2

    /** 换链重试上限（playback/streamer.go:35 的 refreshLeft = 2） */
    const val MAX_LINK_REFRESH = 2

    /** 错误码（115 返回的 code 是 Long，这里也用 Long 避免比较时类型不匹配） */
    const val CODE_RATE_LIMITED: Long = 406L
    const val CODE_NOT_FOUND: Long = 430004L

    /** 刷新令牌：致命错误码，需重新授权（auth.go:13-18） */
    val REFRESH_FATAL_CODES = setOf(40140115L, 40140116L, 40140119L, 40140120L)

    /** 刷新令牌：可重试错误码（auth.go:20-23） */
    val REFRESH_RETRYABLE_CODES = setOf(40140117L, 40140121L)

    /** OAuth 官方服务（公网可直连，无需求 LitePan 实例） */
    const val OAUTH_BASE_URL = "https://oauth.litepan.top"
    const val OAUTH_DRIVER_NAME = "115网盘Open"
}
