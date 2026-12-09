package top.literpan.app.data.backup

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import top.literpan.app.data.CrashLogger
import top.literpan.app.data.local.AppDatabase
import top.literpan.app.data.local.CredentialStore
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 配置与数据的整包导入导出。
 *
 * **全程不请求云端**，只读写本地文件。
 *
 * 包内含：
 * - `manifest.json`：版本、导出时间、账号及其 token
 * - `db/literpan.db`：媒体库、目录缓存、入库条目
 * - `files/...`：每个条目目录下的 meta.nfo 和图片
 *
 * ## 为什么必须先关数据库
 *
 * Room 用 WAL 模式。运行时 `literpan.db` 文件里可能缺最近写入的数据，
 * 那些还在 `-wal` 里。直接拷主库会丢数据。
 * 所以导出前调 [AppDatabase.closeAndReset]，让 Room 把 WAL 落盘并关闭连接。
 *
 * 导入同理：覆盖文件前必须没有活着的连接。
 *
 * **代价是操作完必须重启 App** —— 容器里的仓库都持有旧的 db 引用。
 */
class BackupService(
    private val context: Context,
    private val credentials: CredentialStore,
) {


    /** 导出结果 */
    sealed interface ExportResult {
        data class Success(
            val file: File,
            val entryCount: Int,
            val fileCount: Int,
            val accountCount: Int,
        ) : ExportResult

        data class Failure(val reason: String) : ExportResult
    }

    /** 导入结果 */
    sealed interface ImportResult {
        data class Success(val entryCount: Int, val fileCount: Int) : ImportResult
        data class Failure(val reason: String) : ImportResult
    }

    /**
     * 导出到 [targetZip]。
     *
     * @param includeCredentials 是否包含账号 token。包含时调用方必须先向用户明示风险
     */
    suspend fun export(
        targetZip: File,
        accounts: List<Pair<String, String>>,
        includeCredentials: Boolean,
    ): ExportResult = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "backup_staging").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            // ---- 1. 关库，确保 WAL 已落盘
            AppDatabase.closeAndReset()

            // ---- 2. 拷数据库（连同 -wal / -shm 一起，以防万一）
            val dbFile = context.getDatabasePath("literpan.db")
            val dbOut = File(tempDir, "db").apply { mkdirs() }
            if (dbFile.exists()) {
                dbFile.copyTo(File(dbOut, "literpan.db"), overwrite = true)
            }
            listOf("-wal", "-shm").forEach { suffix ->
                val extra = File(dbFile.parentFile, dbFile.name + suffix)
                if (extra.exists()) extra.copyTo(File(dbOut, dbFile.name + suffix), true)
            }

            // ---- 3. 拷图片和 NFO
            val literpanRoot = File(context.filesDir, "literpan")
            var fileCount = 0
            if (literpanRoot.exists()) {
                literpanRoot.walkTopDown().forEach { f ->
                    if (f.isFile) {
                        val rel = f.relativeTo(literpanRoot)
                        val target = File(tempDir, "files/${rel.path}")
                        target.parentFile?.mkdirs()
                        f.copyTo(target, overwrite = true)
                        fileCount++
                    }
                }
            }

            // ---- 4. manifest
            // 用 org.json 而不是 Moshi 的反射适配器：
            // 反射驱动的 JSON 库要 kotlin-reflect，release+R8 下容易静默失效。
            // 备份是「只能成功不能失败」的操作，用不会被裁掉的方式。
            val accountsArr = JSONArray()
            accounts.forEach { (id, name) ->
                val obj = JSONObject().put("id", id).put("name", name)
                if (includeCredentials) {
                    credentials.accessToken(id)?.let { obj.put("accessToken", it) }
                    credentials.refreshToken(id)?.let { obj.put("refreshToken", it) }
                }
                accountsArr.put(obj)
            }
            val manifest = JSONObject()
                .put("format", 1)
                .put("app", "literpan-android")
                .put("exportedAt", System.currentTimeMillis())
                .put("hasCredentials", includeCredentials)
                .put("accounts", accountsArr)
            File(tempDir, "manifest.json")
                .writeText(manifest.toString(2), Charsets.UTF_8)

            // ---- 5. 打包
            targetZip.parentFile?.mkdirs()
            ZipOutputStream(targetZip.outputStream().buffered()).use { zip ->
                tempDir.walkTopDown().forEach { f ->
                    if (!f.isFile) return@forEach
                    val rel = f.relativeTo(tempDir).path.replace(File.separatorChar, '/')
                    zip.putNextEntry(ZipEntry(rel))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }

            val entryCount = countEntries(tempDir)
            CrashLogger.log(
                context, "Backup",
                "导出成功 $entryCount 个条目、$fileCount 个文件、${accounts.size} 个账号" +
                    if (includeCredentials) "（含凭证）" else "（不含凭证）",
            )

            ExportResult.Success(targetZip, entryCount, fileCount, accounts.size)
        } catch (e: Exception) {
            CrashLogger.log(context, "Backup", "导出失败：${e.message}")
            ExportResult.Failure(e.message ?: "导出失败")
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    /**
     * 从 [sourceZip] 恢复。
     *
     * 会**覆盖**现有数据库和文件。调用方必须先确认。
     */
    suspend fun import(
        sourceZip: File,
        includeCredentials: Boolean,
    ): ImportResult = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "restore_staging").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            if (!sourceZip.exists() || sourceZip.length() == 0L) {
                return@withContext ImportResult.Failure("文件不存在或为空")
            }

            // ---- 1. 解压
            ZipInputStream(sourceZip.inputStream().buffered()).use { zin ->
                var entry = zin.nextEntry
                while (entry != null) {
                    val name = entry.name
                    // 防路径穿越：拒绝绝对路径和 ..
                    if (name.contains("..") || name.startsWith("/")) {
                        return@withContext ImportResult.Failure("包内含非法路径：$name")
                    }
                    val out = File(tempDir, name)
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zin.copyTo(it) }
                    }
                    zin.closeEntry()
                    entry = zin.nextEntry
                }
            }

            // ---- 2. 校验 manifest
            val manifestFile = File(tempDir, "manifest.json")
            if (!manifestFile.exists()) {
                return@withContext ImportResult.Failure("不是有效的备份包：缺少 manifest.json")
            }
            val manifest = runCatching {
                JSONObject(manifestFile.readText())
            }.getOrNull() ?: return@withContext ImportResult.Failure("manifest.json 格式错误")

            if (!manifest.optString("app").contains("literpan")) {
                return@withContext ImportResult.Failure("不是 Literpan 的备份包")
            }

            // ---- 3. 关库
            AppDatabase.closeAndReset()

            // ---- 4. 覆盖数据库
            val dbTarget = context.getDatabasePath("literpan.db")
            dbTarget.parentFile?.mkdirs()
            // 先删掉旧的 -wal / -shm，否则新库会读到旧的日志
            listOf("", "-wal", "-shm").forEach { suffix ->
                File(dbTarget.parentFile, dbTarget.name + suffix).delete()
            }
            val dbSrc = File(tempDir, "db/literpan.db")
            if (!dbSrc.exists()) {
                return@withContext ImportResult.Failure("备份包里没有数据库文件")
            }
            dbSrc.copyTo(dbTarget, overwrite = true)

            // ---- 5. 覆盖文件（NFO 和图片）
            val filesSrc = File(tempDir, "files")
            val literpanRoot = File(context.filesDir, "literpan")
            var fileCount = 0
            if (filesSrc.exists()) {
                // 先清空旧的，避免残留条目
                runCatching { literpanRoot.deleteRecursively() }
                filesSrc.walkTopDown().forEach { f ->
                    if (!f.isFile) return@forEach
                    val rel = f.relativeTo(filesSrc)
                    val target = File(literpanRoot, rel.path)
                    target.parentFile?.mkdirs()
                    f.copyTo(target, overwrite = true)
                    fileCount++
                }
            }

            // ---- 6. 恢复凭证
            if (includeCredentials) {
                runCatching {
                    val arr = manifest.optJSONArray("accounts") ?: return@runCatching
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id")
                        if (id.isBlank()) continue
                        val at = obj.optString("accessToken")
                        val rt = obj.optString("refreshToken")
                        if (at.isNotBlank() || rt.isNotBlank()) {
                            credentials.save(id, at, rt)
                        }
                    }
                }.onFailure {
                    CrashLogger.log(context, "Backup", "凭证恢复失败：${it.message}")
                }
            }

            val entryCount = countEntries(tempDir)
            CrashLogger.log(
                context, "Backup",
                "导入成功 $entryCount 个条目、$fileCount 个文件",
            )

            ImportResult.Success(entryCount, fileCount)
        } catch (e: Exception) {
            CrashLogger.log(context, "Backup", "导入失败：${e.message}")
            ImportResult.Failure(e.message ?: "导入失败")
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    /** 数一下备份里有多少个条目目录（用于给用户一个直观的进度反馈） */
    private fun countEntries(tempDir: File): Int {
        val entriesRoot = File(tempDir, "files/libraries")
        if (!entriesRoot.exists()) return 0
        return runCatching {
            entriesRoot.walkTopDown()
                .filter { it.isDirectory && it.parentFile?.name == "entries" }
                .count()
        }.getOrDefault(0)
    }
}
