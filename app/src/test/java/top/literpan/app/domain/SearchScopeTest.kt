package top.literpan.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 搜索范围（SearchScope）的开关逻辑。
 *
 * 这几个字段决定 SQL 的 WHERE 条件走哪些分支，
 * 错一个就搜不到东西或者搜出不该有的结果。
 */
class SearchScopeTest {

    @Test
    fun `默认全开`() {
        val scope = SearchScope.ALL
        assertTrue(scope.title)
        assertTrue(scope.fileName)
        assertTrue(scope.plot)
        assertTrue(scope.actor)
        assertTrue(scope.genre)
        assertEquals(5, scope.enabledCount)
        assertTrue(scope.hasAny)
    }

    @Test
    fun `切换单个字段不影响其他`() {
        val scope = SearchScope.ALL.toggle(SearchScope.Field.TITLE)
        assertFalse("标题应被关掉", scope.title)
        assertTrue("文件名不受影响", scope.fileName)
        assertTrue("演员不受影响", scope.actor)
        assertEquals(4, scope.enabledCount)
    }

    @Test
    fun `连续切换两次恢复原状`() {
        val scope = SearchScope.ALL
            .toggle(SearchScope.Field.ACTOR)
            .toggle(SearchScope.Field.ACTOR)
        assertEquals(SearchScope.ALL, scope)
    }

    @Test
    fun `每个字段都能独立开关`() {
        SearchScope.Field.entries.forEach { field ->
            val allOff = SearchScope(
                title = false,
                fileName = false,
                plot = false,
                actor = false,
                genre = false,
            )
            val oneOn = allOff.toggle(field)
            assertEquals("只开 ${field.label} 时应恰好有 1 个字段开启", 1, oneOn.enabledCount)
            assertTrue("${field.label} 应被打开", oneOn.isOn(field))
            assertTrue("有字段开启时 hasAny 应为 true", oneOn.hasAny)
        }
    }

    @Test
    fun `全部关闭时 hasAny 为 false`() {
        val none = SearchScope(
            title = false,
            fileName = false,
            plot = false,
            actor = false,
            genre = false,
        )
        assertFalse(none.hasAny)
        assertEquals(0, none.enabledCount)
    }

    @Test
    fun `isOn 与字段值一致`() {
        val scope = SearchScope(
            title = true,
            fileName = false,
            plot = true,
            actor = false,
            genre = true,
        )
        assertTrue(scope.isOn(SearchScope.Field.TITLE))
        assertFalse(scope.isOn(SearchScope.Field.FILE_NAME))
        assertTrue(scope.isOn(SearchScope.Field.PLOT))
        assertFalse(scope.isOn(SearchScope.Field.ACTOR))
        assertTrue(scope.isOn(SearchScope.Field.GENRE))
    }

    @Test
    fun `只搜演员时其他字段都不参与`() {
        val onlyActor = SearchScope(
            title = false,
            fileName = false,
            plot = false,
            actor = true,
            genre = false,
        )
        assertTrue(onlyActor.hasAny)
        assertEquals(1, onlyActor.enabledCount)
        assertTrue(onlyActor.isOn(SearchScope.Field.ACTOR))
        assertFalse(onlyActor.isOn(SearchScope.Field.TITLE))
    }

    @Test
    fun `枚举包含五个字段`() {
        assertEquals(5, SearchScope.Field.entries.size)
        assertEquals(
            listOf("标题", "文件名", "简介", "演员", "类型"),
            SearchScope.Field.entries.map { it.label },
        )
    }
}
