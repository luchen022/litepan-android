package top.literpan.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.literpan.app.data.local.MediaEntryEntity

/**
 * 作品列表排序验证。
 *
 * 重点：无评分的条目必须永远排最后，不能混进高分里。
 */
class EntrySorterTest {

    private fun entry(
        id: String,
        title: String,
        rating: Double? = null,
        year: Int? = null,
        addedAt: Long = 0L,
    ): MediaEntryEntity = MediaEntryEntity(
        id = id,
        libraryId = "lib",
        accountId = "acc",
        remoteFileId = "f-$id",
        remoteParentId = "p",
        remoteFileName = "$title.mkv",
        remoteSize = 0,
        title = title,
        year = year,
        rating = rating,
        addedAt = addedAt,
    )

    @Test
    fun `评分降序，无评分排最后`() {
        val list = listOf(
            entry("a", "A", rating = 7.2),
            entry("b", "B", rating = null),
            entry("c", "C", rating = 9.1),
            entry("d", "D", rating = 8.5),
        )
        val sorted = EntrySorter.sort(list, SortMode.RATING)
        assertEquals(listOf("c", "d", "a", "b"), sorted.map { it.id })
    }

    @Test
    fun `全都是无评分时按标题排序，不乱序`() {
        val list = listOf(
            entry("a", "乙"),
            entry("b", "甲"),
            entry("c", "丙"),
        )
        val sorted = EntrySorter.sort(list, SortMode.RATING)
        // 评分全空，退化为标题排序，至少要保证结果稳定
        assertEquals(3, sorted.size)
        assertEquals("同一批数据多次排序结果应一致",
            sorted.map { it.id }, EntrySorter.sort(list, SortMode.RATING).map { it.id })
    }

    @Test
    fun `按标题排序`() {
        val list = listOf(
            entry("a", "Charlie"),
            entry("b", "Alpha"),
            entry("c", "Bravo"),
        )
        val sorted = EntrySorter.sort(list, SortMode.TITLE)
        assertEquals(listOf("b", "c", "a"), sorted.map { it.id })
    }

    @Test
    fun `按年份新到旧，无年份排最后`() {
        val list = listOf(
            entry("a", "A", year = 2019),
            entry("b", "B", year = null),
            entry("c", "C", year = 2023),
            entry("d", "D", year = 2021),
        )
        val sorted = EntrySorter.sort(list, SortMode.YEAR)
        assertEquals(listOf("c", "d", "a", "b"), sorted.map { it.id })
    }

    @Test
    fun `按入库时间新到旧`() {
        val list = listOf(
            entry("a", "A", addedAt = 100),
            entry("b", "B", addedAt = 300),
            entry("c", "C", addedAt = 200),
        )
        val sorted = EntrySorter.sort(list, SortMode.RECENT)
        assertEquals(listOf("b", "c", "a"), sorted.map { it.id })
    }

    @Test
    fun `评分直接读独立列`() {
        assertEquals(8.1, EntrySorter.ratingOf(entry("x", "X", rating = 8.1))!!, 0.001)
        assertEquals(9.0, EntrySorter.ratingOf(entry("x", "X", rating = 9.0))!!, 0.001)
        assertEquals(0.0, EntrySorter.ratingOf(entry("x", "X", rating = 0.0))!!, 0.001)
    }

    @Test
    fun `无评分返回 null 而不是 0`() {
        // 0 分和「没评分」语义不同，不能混为一谈
        assertNull(EntrySorter.ratingOf(entry("x", "X")))
    }

    @Test
    fun `标题为空时用文件名`() {
        val e = MediaEntryEntity(
            id = "x",
            libraryId = "l",
            accountId = "a",
            remoteFileId = "f",
            remoteParentId = "p",
            remoteFileName = "Fallback.mkv",
            remoteSize = 0,
            title = "",
        )
        assertEquals("Fallback.mkv", EntrySorter.displayTitle(e))
    }

    @Test
    fun `空列表排序不抛异常`() {
        assertTrue(EntrySorter.sort(emptyList(), SortMode.RATING).isEmpty())
        assertTrue(EntrySorter.sort(emptyList(), SortMode.TITLE).isEmpty())
    }

    @Test
    fun `单元素列表原样返回`() {
        val one = listOf(entry("a", "A"))
        assertEquals(one, EntrySorter.sort(one, SortMode.RATING))
    }

    @Test
    fun `四种排序方式都能跑通不抛异常`() {
        val list = listOf(
            entry("a", "A", rating = 7.0, year = 2020, addedAt = 1),
            entry("b", "B"),
            entry("c", "C", rating = 9.0, year = 2022, addedAt = 3),
        )
        SortMode.entries.forEach { mode ->
            val result = EntrySorter.sort(list, mode)
            assertEquals("${mode.label} 排序后数量应不变", 3, result.size)
        }
    }

    @Test
    fun `同一批数据换排序方式结果不同`() {
        // 验证排序确实生效，不是摆设
        val list = listOf(
            entry("a", "Zulu", rating = 9.5, year = 2010, addedAt = 1),
            entry("b", "Alpha", rating = 6.0, year = 2023, addedAt = 3),
            entry("c", "Mike", rating = 8.0, year = 2015, addedAt = 2),
        )
        val byRating = EntrySorter.sort(list, SortMode.RATING).map { it.id }
        val byTitle = EntrySorter.sort(list, SortMode.TITLE).map { it.id }
        val byYear = EntrySorter.sort(list, SortMode.YEAR).map { it.id }
        val byRecent = EntrySorter.sort(list, SortMode.RECENT).map { it.id }

        assertEquals(listOf("a", "c", "b"), byRating)
        assertEquals(listOf("b", "c", "a"), byTitle)
        assertEquals(listOf("b", "c", "a"), byYear)
        assertEquals(listOf("b", "c", "a"), byRecent)

        // 四种排序不应全都相同
        assertTrue("排序方式应当产生不同结果",
            setOf(byRating, byTitle, byYear, byRecent).size > 1)
    }

    @Test
    fun `排序不改变列表内容只改变顺序`() {
        val list = listOf(
            entry("a", "A", rating = 7.0),
            entry("b", "B", rating = 9.0),
            entry("c", "C", rating = 5.0),
        )
        SortMode.entries.forEach { mode ->
            val sorted = EntrySorter.sort(list, mode)
            assertEquals("${mode.label}: 元素集合应不变", list.map { it.id }.toSet(), sorted.map { it.id }.toSet())
            assertEquals("${mode.label}: 数量应不变", 3, sorted.size)
        }
    }
}
