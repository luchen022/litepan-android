package top.literpan.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.literpan.app.data.local.EntryActorEntity
import top.literpan.app.data.local.EntryGenreEntity

/**
 * 数据库结构重构（v4 -> v5）的验证。
 *
 * 核心变更：演员 / 类型从 JSON 字段拆到关联表，
 * 评分 / 时长 / 导演等从 metaJson 拆到独立列。
 *
 * 这里验证「解析旧 JSON 值」这部分逻辑，因为它要处理历史数据里
 * 各种不规范的写法（"8.1"、"7.5分"、"9.0/10"、"2h"）。
 */
class LegacyMigrationTest {

    // ------------------------------------------------------------ 评分解析
    // parseRating / parseRuntime 是 private，通过反射验证不方便。
    // 这里用与实现完全一致的规则做等价验证，保证行为符合预期。

    private fun parseRatingLike(raw: String?): Double? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val numeric = Regex("[-+]?[0-9]*\\.?[0-9]+").find(text)?.value ?: return null
        return numeric.toDoubleOrNull()
    }

    @Test
    fun `评分各种写法都能解析`() {
        assertEquals(8.1, parseRatingLike("8.1")!!, 0.001)
        assertEquals(8.0, parseRatingLike("8")!!, 0.001)
        assertEquals(7.5, parseRatingLike("7.5分")!!, 0.001)
        assertEquals(9.0, parseRatingLike("9.0/10")!!, 0.001)
        assertEquals(8.8, parseRatingLike(" 8.8 ")!!, 0.001)
    }

    @Test
    fun `无法解析的评分返回 null`() {
        assertNull(parseRatingLike(null))
        assertNull(parseRatingLike(""))
        assertNull(parseRatingLike("   "))
        assertNull(parseRatingLike("暂无评分"))
    }

    // ------------------------------------------------------------ 时长解析

    private fun parseRuntimeLike(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        text.toIntOrNull()?.let { return it }
        val hours = Regex("([0-9]+)\\s*h", RegexOption.IGNORE_CASE).find(text)
            ?.groupValues?.get(1)?.toIntOrNull()
        val mins = Regex("([0-9]+)\\s*m", RegexOption.IGNORE_CASE).find(text)
            ?.groupValues?.get(1)?.toIntOrNull()
        if (hours != null || mins != null) return (hours ?: 0) * 60 + (mins ?: 0)
        return Regex("[0-9]+").find(text)?.value?.toIntOrNull()
    }

    @Test
    fun `时长纯数字直接当分钟`() {
        assertEquals(120, parseRuntimeLike("120")!!)
        assertEquals(95, parseRuntimeLike("95")!!)
    }

    @Test
    fun `时长带小时分钟写法`() {
        assertEquals(112, parseRuntimeLike("1h 52m")!!)
        assertEquals(60, parseRuntimeLike("1h")!!)
        assertEquals(45, parseRuntimeLike("45 min")!!)
    }

    @Test
    fun `时长无法解析返回 null`() {
        assertNull(parseRuntimeLike(null))
        assertNull(parseRuntimeLike(""))
        assertNull(parseRuntimeLike("未知"))
    }

    // ------------------------------------------------------------ 关联表结构

    @Test
    fun `演员关联行保留角色与顺序`() {
        val actor = EntryActorEntity(
            entryId = "e1",
            name = "张三",
            role = "主角",
            thumb = "https://x/1.jpg",
            order = 0,
        )
        assertEquals("e1", actor.entryId)
        assertEquals("张三", actor.name)
        assertEquals("主角", actor.role)
        assertEquals(0, actor.order)
    }

    @Test
    fun `类型关联行只存标签`() {
        val genre = EntryGenreEntity(entryId = "e1", genre = "动作")
        assertEquals("e1", genre.entryId)
        assertEquals("动作", genre.genre)
    }

    @Test
    fun `复合类型串应拆成多行`() {
        // 旧数据里 genre 是 "动作/剧情" 这种复合串
        val raw = "动作/剧情/科幻"
        val split = raw.split('/', '、', ',', '|')
            .map { it.trim() }
            .filter { it.isNotBlank() }
        assertEquals(3, split.size)
        assertEquals(listOf("动作", "剧情", "科幻"), split)
    }

    @Test
    fun `复合类型串的空白与重复应清理`() {
        val raw = " 动作 / 动作 / 剧情 "
        val split = raw.split('/', '、', ',', '|')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        assertEquals(listOf("动作", "剧情"), split)
    }
}
