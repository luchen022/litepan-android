package top.literpan.app.domain

/**
 * 搜索范围 —— 哪些字段参与关键词匹配。
 *
 * 默认全开。用户可以只搜标题，也可以搜演员名字。
 * 关掉全部字段时搜不出东西，UI 侧要给出提示，别让用户以为卡了。
 */
data class SearchScope(
    val title: Boolean = true,
    val fileName: Boolean = true,
    val plot: Boolean = true,
    val actor: Boolean = true,
    val genre: Boolean = true,
) {
    /** 是否有任何字段被开启 */
    val hasAny: Boolean get() = title || fileName || plot || actor || genre

    /** 已开启的字段数，UI 用它显示「已选 N 项」 */
    val enabledCount: Int
        get() = listOf(title, fileName, plot, actor, genre).count { it }

    fun toggle(field: Field): SearchScope = when (field) {
        Field.TITLE -> copy(title = !title)
        Field.FILE_NAME -> copy(fileName = !fileName)
        Field.PLOT -> copy(plot = !plot)
        Field.ACTOR -> copy(actor = !actor)
        Field.GENRE -> copy(genre = !genre)
    }

    fun isOn(field: Field): Boolean = when (field) {
        Field.TITLE -> title
        Field.FILE_NAME -> fileName
        Field.PLOT -> plot
        Field.ACTOR -> actor
        Field.GENRE -> genre
    }

    companion object {
        val ALL = SearchScope()
    }

    enum class Field(val label: String) {
        TITLE("标题"),
        FILE_NAME("文件名"),
        PLOT("简介"),
        ACTOR("演员"),
        GENRE("类型"),
    }
}
