package top.literpan.app.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import top.literpan.app.data.local.EntryGenreEntity

/**
 * 类型实体 → 编辑框文本的转换。
 *
 * 这里曾经出过 bug：直接把 `List<EntryGenreEntity>` 交给 joinToString，
 * 拿到的是对象 toString（`EntryGenreEntity(entryId=..., genre=剧情)`），
 * 用户重新打开编辑框看到的是「EntryGenre...」而不是「剧情」。
 *
 * 测试锁死这个行为，防止再犯。
 */
class FormatGenresTest {

    private fun row(genre: String) = EntryGenreEntity(entryId = "e1", genre = genre)

    @Test
    fun singleGenreOutputsPlainName() {
        assertEquals("剧情", formatGenres(listOf(row("剧情"))))
    }

    @Test
    fun multipleGenresJoinedByComma() {
        assertEquals(
            "剧情, 科幻, 动作",
            formatGenres(listOf(row("剧情"), row("科幻"), row("动作"))),
        )
    }

    @Test
    fun emptyListOutputsEmptyString() {
        assertEquals("", formatGenres(emptyList()))
    }

    @Test
    fun outputContainsNoEntityClassName() {
        val text = formatGenres(listOf(row("剧情"), row("科幻")))
        // 核心：绝不能出现 EntryGenreEntity 这种 toString 残留
        assertFalse(text.contains("EntryGenre"))
        assertFalse(text.contains("entryId"))
    }
}
