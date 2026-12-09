package top.literpan.app.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

/**
 * 115 目录/文件条目。
 *
 * **每个字段都必须显式声明 @Json 名**，因为 115 返回的是下划线风格
 * （file_id / file_name / file_category / size_byte），
 * Moshi 默认按属性名匹配，驼峰属性不写注解会永远解析不到。
 *
 * 字段来源 drivers/115_Open/models.go:18-50。
 */
@JsonClass(generateAdapter = false)
data class Pan115FileEntry(
    @Json(name = "fid") val fid: String? = null,
    @Json(name = "file_id") val fileId: String? = null,
    @Json(name = "fn") val fn: String? = null,
    @Json(name = "file_name") val fileName: String? = null,
    @Json(name = "fc") val fc: String? = null,
    @Json(name = "file_category") val fileCategory: String? = null,
    @Json(name = "aid") val aid: String? = null,
    @Json(name = "pid") val pid: String? = null,
    @Json(name = "cid") val cid: String? = null,
    @Json(name = "parent_id") val parentId: String? = null,
    @Json(name = "pc") val pc: String? = null,
    @Json(name = "pick_code") val pickCode: String? = null,
    @Json(name = "pickcode") val pickcode: String? = null,
    @Json(name = "code") val code: String? = null,
    @Json(name = "sha1") val sha1: String? = null,
    @Json(name = "size_byte") val sizeByte: String? = null,
    @Json(name = "s") val s: String? = null,
    @Json(name = "fs") val fs: String? = null,
    @Json(name = "size") val size: String? = null,
    @Json(name = "thumb") val thumb: String? = null,
    @Json(name = "thumbnail") val thumbnail: String? = null,
    @Json(name = "upt") val upt: String? = null,
    @Json(name = "t") val t: String? = null,
    @Json(name = "uet") val uetime: String? = null,
    @Json(name = "utime") val utime: String? = null,
    @Json(name = "ptime") val ptime: String? = null,
    @Json(name = "uppt") val uppt: String? = null,
) {
    val entryId: String
        get() = fid?.trim().orEmpty().ifBlank { fileId?.trim().orEmpty() }

    val entryName: String
        get() = fn?.trim().orEmpty().ifBlank { fileName?.trim().orEmpty() }

    /**
     * 是否目录。fc / file_category 为 "0" 表示目录。
     * 优先用 file_category，缺失时回退 fc。
     */
    val isDirectory: Boolean
        get() {
            val category = fileCategory?.trim().orEmpty()
            if (category.isNotEmpty()) return category == "0"
            return fc?.trim() == "0"
        }

    val entrySize: Long
        get() = listOf(fs, sizeByte, s, size)
            .mapNotNull { it?.trim()?.toLongOrNull() }
            .firstOrNull { it > 0 } ?: 0L

    val entryPickCode: String
        get() = listOf(pc, pickCode, pickcode, code)
            .mapNotNull { it?.trim() }
            .firstOrNull { it.isNotEmpty() }.orEmpty()

    val entrySha1: String
        get() = sha1?.trim().orEmpty()

    val entryThumb: String
        get() = thumb?.trim().orEmpty().ifBlank { thumbnail?.trim().orEmpty() }

    val entryModifiedAt: Long
        get() = listOf(upt, t, uetime, uppt)
            .mapNotNull { it?.trim()?.toLongOrNull() }
            .firstOrNull { it > 0 } ?: 0L

    /** aid 为 7 / 120 表示回收站内容（models.go:188-195） */
    val isTrashed: Boolean
        get() = aid?.trim() in setOf("7", "120")
}

data class Pan115ListPage(
    val count: Long = 0,
    val data: List<Pan115FileEntry> = emptyList(),
)

data class Pan115DownloadInfo(
    val url: String,
    val size: Long = 0,
    val fileName: String = "",
)

data class Pan115UserInfo(
    val userId: Long = 0,
    val userName: String = "",
    val usedBytes: Long = 0,
    val totalBytes: Long = 0,
    val vipName: String = "",
)

// ---------------------------------------------------------------- 上传

/**
 * 上传初始化响应。
 *
 * 字段来源 OpenList drivers/115_open/driver.go 的 Put 实现：
 * `resp.Bucket` / `resp.Object` / `resp.Callback.Value.Callback` / `resp.SignCheck` / `resp.SignKey`
 *
 * **注意 bucket 和 object 在这里，不在 get_token 的响应里** —— 这是最容易搞错的地方。
 */
@JsonClass(generateAdapter = false)
data class Pan115UploadInit(
    /**
     * 上传状态。**只有两个值**：
     * 1 = 非秒传（要传字节），2 = 命中秒传。
     *
     * 注意：二次认证不是看 status，而是看外层 code（700/701/702）。
     */
    @Json(name = "status") val status: Int? = null,
    /** 外层状态码。700 = 二次验证失败，701 = 需要认证签名，702 = 签名认证失败 */
    @Json(name = "code") val code: Long? = null,
    /** 来自 init 响应里的 pick_code，续传要用 */
    @Json(name = "pick_code") val pickCode: String? = null,
    @Json(name = "file_id") val fileId: String? = null,
    @Json(name = "bucket") val bucket: String? = null,
    @Json(name = "object") val objectKey: String? = null,
    /** 二次校验的字节区间，形如 "2392148-2392298" */
    @Json(name = "sign_check") val signCheck: String? = null,
    @Json(name = "sign_key") val signKey: String? = null,
    /**
     * 回调信息。结构不固定，可能是：
     * - 一个字符串
     * - `{callback, callback_var}` 对象
     * - `{value: {callback, callback_var}}` 嵌套
     *
     * 所以这里保留原始 JSON 字符串，由调用方按实际情况解析。
     * 之前按固定结构解析是错的。
     */
    @Json(name = "callback") val callbackRaw: Any? = null,
    /** 回调参数。**独立字段**，不在 callback 对象里 */
    @Json(name = "callback_var") val callbackVar: String? = null,
)

@JsonClass(generateAdapter = false)
data class Pan115UploadCallbackInner(
    @Json(name = "callback") val callback: String? = null,
    @Json(name = "callback_var") val callbackVar: String? = null,
    @Json(name = "value") val value: Pan115UploadCallbackInner? = null,
)

/**
 * OSS STS 临时凭证。
 *
 * 来自 OpenList `sdk.UploadGetTokenResp`：
 * Endpoint / AccessKeyId / AccessKeySecret / SecurityToken。
 */
@JsonClass(generateAdapter = false)
data class Pan115UploadToken(
    @Json(name = "endpoint") val endpoint: String? = null,
    @Json(name = "access_key_id") val accessKeyId: String? = null,
    @Json(name = "access_key_secret") val accessKeySecret: String? = null,
    @Json(name = "security_token") val securityToken: String? = null,
)
