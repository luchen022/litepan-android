package top.literpan.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.literpan.app.data.local.AppDatabase
import top.literpan.app.data.local.EntryActorEntity
import top.literpan.app.data.local.EntryGenreEntity
import top.literpan.app.data.local.MediaEntryEntity

/**
 * 旧数据迁移：把 actorsJson / metaJson 里塞的字段拆成结构化数据。
 *
 * 数据库迁移（v4 -> v5）只加表加列，不做数据搬迁 —— SQL 里解析 JSON 不可靠。
 * 真正的搬迁在这里用 Kotlin 做，**幂等**：跑多少次结果都一样，
 * 中途失败下次启动会重来。
 *
 * 完成后会把两列清空，作为「已迁移」的标记，
 * 也让 `entriesWithLegacyJson` 下次查不到数据。
 */
class LegacyMetaMigrator(private val db: AppDatabase) {

    /**
     * @return 迁移的条目数
     */
    suspend fun migrate(): Int = withContext(Dispatchers.IO) {
        val dao = db.libraryDao()
        val candidates = runCatching { dao.entriesWithLegacyJson() }.getOrDefault(emptyList())
        var migrated = 0

        candidates.forEach { entry ->
            runCatching {
                val meta = MetaJsonCodec.parse(entry.metaJson)
                val actors = MetaJsonCodec.parseActors(entry.actorsJson)

                // 1) 额外字段拆进独立列
                val updated = entry.copy(
                    originalTitle = meta["originalTitle"].orEmpty(),
                    rating = parseRating(meta["rating"]),
                    runtimeMinutes = parseRuntime(meta["runtime"]),
                    director = meta["director"].orEmpty(),
                    premiered = meta["premiered"].orEmpty(),
                    studio = meta["studio"].orEmpty(),
                    num = meta["num"].orEmpty(),
                    countryCode = meta["countryCode"].orEmpty(),
                    mpaa = meta["mpaa"].orEmpty(),
                    trailer = meta["trailer"].orEmpty(),
                    seriesName = meta["series"].orEmpty(),
                    setName = meta["set"].orEmpty(),
                    tagline = meta["tagline"].orEmpty(),
                    // 迁移完清空，作为幂等标记
                    actorsJson = "[]",
                    metaJson = "{}",
                )
                dao.upsertEntry(updated)

                // 2) 演员进关联表
                if (actors.isNotEmpty()) {
                    dao.deleteActorsOf(entry.id)
                    dao.upsertActors(
                        actors.mapIndexed { index, a ->
                            EntryActorEntity(
                                entryId = entry.id,
                                name = a.name,
                                role = a.role,
                                thumb = a.thumb,
                                order = index,
                            )
                        }
                    )
                }

                // 3) 类型拆成单行
                val genres = meta["genre"].orEmpty()
                    .split('/', '、', ',', '|')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                if (genres.isNotEmpty()) {
                    dao.deleteGenresOf(entry.id)
                    dao.upsertGenres(
                        genres.distinct().map { EntryGenreEntity(entry.id, it) }
                    )
                }

                migrated++
            }
        }
        migrated
    }

    /**
     * 评分字符串 -> Double。
     * 兼容 "8.1"、"8"、"7.5分"、"9.0/10"；解析不出来返回 null。
     */
    private fun parseRating(raw: String?): Double? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val numeric = Regex("[-+]?[0-9]*\\.?[0-9]+").find(text)?.value ?: return null
        return numeric.toDoubleOrNull()
    }

    /**
     * 时长 -> 分钟数。
     * NFO 里 runtime 通常是分钟（"120"），偶尔是 "2h" 这类写法，尽力解析。
     */
    private fun parseRuntime(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        // 纯数字直接当分钟
        text.toIntOrNull()?.let { return it }
        // "1h 52m" / "112 min" 之类
        val hours = Regex("([0-9]+)\\s*h", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toIntOrNull()
        val mins = Regex("([0-9]+)\\s*m", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toIntOrNull()
        if (hours != null || mins != null) {
            return (hours ?: 0) * 60 + (mins ?: 0)
        }
        return Regex("[0-9]+").find(text)?.value?.toIntOrNull()
    }
}
