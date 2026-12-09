package top.literpan.app.data.remote

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 小文件上传（本场景下海报截图都在几百 KB）。
 *
 * 完整链路：
 * 1. 算 SHA1（全量）+ preid（前 128KB 的 SHA1）
 * 2. `upload/init` 判定秒传
 * 3. 命中二次校验（status 6/7/8）时按 sign_check 区间算局部 SHA1，再 init 一次
 * 4. 未命中 → `get_token` 拿 STS 凭证 → 直传 OSS（必须带 callback）
 *
 * **只做单请求上传**，不做分片。截图文件几百 KB，分片是纯浪费。
 * 真要传大文件需要另写一套，别复用这个。
 */
class SmallFileUploader(
    private val api: Pan115Api,
    /** 诊断日志出口。release 包看不到 logcat，冲突处理这类细节必须留痕 */
    private val logSink: ((String) -> Unit)? = null,
) {

    /** 同名文件的处理策略 */
    enum class ConflictPolicy { OVERWRITE, KEEP_BOTH, SKIP }

    private companion object {
        const val TAG = "PosterUpload"
        /** 二次认证状态码：700 验证失败 / 701 需要签名 / 702 签名失败 */
        val SECOND_AUTH_CODES = listOf(700L, 701L, 702L)
    }

    /** 上传结果 */
    sealed interface Result {
        /** 成功。viaInstant=true 表示命中秒传；skipped=true 表示因已存在而跳过 */
        data class Success(
            val viaInstant: Boolean,
            val skipped: Boolean = false,
        ) : Result

        /** 失败，附原因 */
        data class Failure(val reason: String) : Result
    }

    /**
     * 上传一个文件到指定目录。
     *
     * @param targetDirId 目标网盘目录 id
     * @param fileName 上传后的文件名
     * @param file 本地文件
     */
    suspend fun upload(
        targetDirId: String,
        fileName: String,
        file: File,
        /**
         * 同名文件已存在时怎么处理。
         *
         * - [ConflictPolicy.OVERWRITE]：先删旧的再传（默认，和 LitePan 一致）
         * - [ConflictPolicy.KEEP_BOTH]：改名成 `xxx (1).jpg` 再传
         * - [ConflictPolicy.SKIP]：已存在就跳过
         */
        conflict: ConflictPolicy = ConflictPolicy.OVERWRITE,
    ): Result = withContext(Dispatchers.IO) {
        try {
            if (!file.exists() || file.length() == 0L) {
                return@withContext Result.Failure("文件不存在或为空")
            }
            val bytes = file.readBytes()
            val fullSha1 = sha1(bytes)
            val preid = sha1(bytes, limit = 128 * 1024)
            android.util.Log.d(TAG, "上传 $fileName，${bytes.size} 字节，sha1=$fullSha1")

            // ---- 0. 冲突处理
            // 115 不会自动覆盖：同名文件直接上传会**并排出现两个**。
            // 必须先查目录、删掉旧的，才能达到「覆盖」的效果。
            var finalName = fileName
            val existing = findExisting(targetDirId, fileName)
            if (existing != null) {
                logSink?.invoke(
                    "已存在同名文件 $fileName（id=${existing.first}），策略=$conflict"
                )
                when (conflict) {
                    ConflictPolicy.SKIP -> return@withContext Result.Success(
                        viaInstant = true,
                        skipped = true,
                    )

                    ConflictPolicy.KEEP_BOTH -> {
                        finalName = keepBothName(targetDirId, fileName)
                        logSink?.invoke("改名后上传：$finalName")
                    }

                    ConflictPolicy.OVERWRITE -> {
                        runCatching { api.deleteFiles(listOf(existing.first)) }
                            .onFailure {
                                logSink?.invoke(
                                    "删除旧文件失败：${it.message}（继续上传，可能产生重复）"
                                )
                            }
                    }
                }
            }

            // ---- 1. 初始化
            var init = api.uploadInit(
                target = targetDirId,
                fileName = finalName,
                size = bytes.size.toLong(),
                sha1 = fullSha1,
                preid = preid,
            ) ?: return@withContext Result.Failure("upload/init 无响应")

            android.util.Log.d(
                TAG,
                "init 返回 status=${init.status} code=${init.code} " +
                    "bucket=${init.bucket} object=${init.objectKey} " +
                    "signCheck=${init.signCheck} signKey=${init.signKey?.take(12)}",
            )

            // 命中秒传，直接完成
            if (init.status == 2) {
                android.util.Log.d(TAG, "命中秒传，无需传字节")
                return@withContext Result.Success(viaInstant = true)
            }

            // ---- 2. 二次认证
            // 关键：二次认证的判据是**外层 code**（700/701/702），不是 status。
            // status 只有 1（非秒传）和 2（秒传）两个值。
            if (init.code in SECOND_AUTH_CODES) {
                android.util.Log.d(TAG, "需要二次认证，code=${init.code}")
                val signCheck = init.signCheck
                val signKey = init.signKey
                if (signCheck.isNullOrBlank() || signKey.isNullOrBlank()) {
                    return@withContext Result.Failure(
                        "需要二次认证但缺少 sign_check / sign_key（code=${init.code}）"
                    )
                }
                val range = parseSignRange(signCheck)
                    ?: return@withContext Result.Failure("sign_check 格式异常：$signCheck")
                val signVal = sha1Range(bytes, range.first, range.second)
                android.util.Log.d(
                    TAG,
                    "二次认证区间 ${range.first}-${range.second}，signVal=$signVal",
                )
                init = api.uploadInit(
                    target = targetDirId,
                    fileName = finalName,
                    size = bytes.size.toLong(),
                    sha1 = fullSha1,
                    preid = preid,
                    signKey = signKey,
                    signVal = signVal,
                ) ?: return@withContext Result.Failure("二次认证 init 无响应")

                android.util.Log.d(
                    TAG,
                    "二次认证后 status=${init.status} code=${init.code}",
                )

                if (init.status == 2) {
                    return@withContext Result.Success(viaInstant = true)
                }
                if (init.code != null && init.code != 0L && init.status != 1) {
                    return@withContext Result.Failure(
                        "二次认证后仍有错误（code=${init.code}）"
                    )
                }
            }

            // ---- 3. 取 STS 凭证
            val token = api.uploadToken()
                ?: return@withContext Result.Failure("get_token 无响应，可能账号未开通上传")
            android.util.Log.d(
                TAG,
                "STS endpoint=${token.endpoint} keyId=${token.accessKeyId?.take(8)}",
            )

            // bucket/object 来自 init 响应，不是 get_token
            if (init.bucket.isNullOrBlank() || init.objectKey.isNullOrBlank()) {
                return@withContext Result.Failure(
                    "upload/init 未返回 bucket / object，无法直传"
                )
            }

            // fileSha1 用于替换 callback 里的 ${sha1} 占位符
            val ok = api.uploadToOss(
                token = token,
                init = init,
                fileBytes = bytes,
                fileSha1 = fullSha1.uppercase(),
            )
            android.util.Log.d(TAG, "OSS 直传结果：$ok")
            if (!ok) {
                return@withContext Result.Failure(
                    "OSS 直传失败（签名不匹配或凭证过期）"
                )
            }
            Result.Success(viaInstant = false)
        } catch (e: Exception) {
            android.util.Log.e(TAG, "上传异常", e)
            Result.Failure(e.message ?: "上传异常")
        }
    }

    /**
     * 在目标目录里找同名文件，返回 (fileId, 实际文件名)。
     *
     * 115 的列表接口按页返回，这里只查第一页（limit 较大）——
     * 海报/NFO 所在目录通常不会塞几百个文件。查不到就当不存在。
     */
    private suspend fun findExisting(
        targetDirId: String,
        fileName: String,
    ): Pair<String, String>? = runCatching {
        val page = api.listFiles(cid = targetDirId, limit = 200, offset = 0, showDir = false)
        val target = fileName.lowercase()
        val match = page.data.firstOrNull { item ->
            (item.fileName ?: item.fn)?.lowercase() == target
        } ?: return@runCatching null
        val id = match.fileId ?: match.fid ?: return@runCatching null
        id to (match.fileName ?: match.fn ?: fileName)
    }.getOrNull()

    /**
     * 生成一个不冲突的新名字：`xxx (1).jpg` / `xxx (2).jpg` ...
     *
     * 和 LitePan `KeepBothName` 的行为一致。
     */
    private suspend fun keepBothName(targetDirId: String, fileName: String): String =
        runCatching {
            val existingNames = api
                .listFiles(cid = targetDirId, limit = 200, offset = 0, showDir = false)
                .data
                .mapNotNull { it.fileName ?: it.fn }
                .toSet()

            if (fileName !in existingNames) return@runCatching fileName

            val dot = fileName.lastIndexOf('.')
            val base = if (dot > 0) fileName.substring(0, dot) else fileName
            val ext = if (dot > 0) fileName.substring(dot) else ""
            var i = 1
            while (i < 1000) {
                val candidate = "$base ($i)$ext"
                if (candidate !in existingNames) return@runCatching candidate
                i++
            }
            fileName
        }.getOrDefault(fileName)

    /** 解析 "2392148-2392298" 这种区间，返回 [start, end]（含两端） */
    private fun parseSignRange(spec: String): Pair<Long, Long>? {
        val parts = spec.split("-")
        if (parts.size != 2) return null
        val start = parts[0].trim().toLongOrNull() ?: return null
        val end = parts[1].trim().toLongOrNull() ?: return null
        if (start < 0 || end < start) return null
        return start to end
    }

    /** 全量或前 N 字节的 SHA1（小写，调用方负责 uppercase） */
    internal fun sha1(bytes: ByteArray, limit: Int = -1): String = Hashing.sha1(bytes, limit)

    /** 指定字节区间的 SHA1（含两端），用于二次校验 */
    internal fun sha1Range(bytes: ByteArray, start: Long, end: Long): String =
        Hashing.sha1Range(bytes, start, end)
}

/** SHA1 计算。抽出来单独放，便于单元测试。 */
object Hashing {

    /** 全量或前 limit 字节的 SHA1（小写，调用方负责 uppercase） */
    fun sha1(bytes: ByteArray, limit: Int = -1): String {
        val digest = MessageDigest.getInstance("SHA-1")
        val len = if (limit > 0) minOf(limit, bytes.size) else bytes.size
        digest.update(bytes, 0, len)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * 指定字节区间的 SHA1（**闭区间**，含两端）。
     *
     * 115 的 `sign_check` 形如 "2392148-2392298"，两端都要算。
     * 区间要按**最后一个字节的下标**处理：
     * `end = size - 1` 才是末尾，否则 length 会多 1 直接越界。
     */
    fun sha1Range(bytes: ByteArray, start: Long, end: Long): String {
        if (bytes.isEmpty()) return ""
        val lastIndex = bytes.size - 1L
        val s = start.coerceIn(0L, lastIndex).toInt()
        val e = end.coerceIn(0L, lastIndex).toInt()
        if (e < s) return ""
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update(bytes, s, e - s + 1)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
