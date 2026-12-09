package top.literpan.app.ui.library

import top.literpan.app.data.local.EntryGenreEntity

/**
 * 编辑对话框里的纯文本转换。
 *
 * 抽到独立文件的原因：不依赖 Compose，可以在 JVM 单测里直接测。
 * 放在 LibraryDialogs.kt 里的话，整个文件都会拖进 Compose 依赖，
 * 单测 classpath 上没有它，编译就过不去。
 */

/**
 * 类型实体 → 输入框文本。
 *
 * **必须取 `it.genre`。** 直接 joinToString 拿到的是
 * `EntryGenreEntity(entryId=..., genre=剧情)` 这种 toString，
 * 用户重新打开编辑框会看到一串「EntryGenre...」而不是「剧情」。
 */
internal fun formatGenres(rows: List<EntryGenreEntity>): String =
    rows.joinToString(", ") { it.genre }

/** 演员列表 → 文本。角色为空时只写名字 */
internal fun formatActorsText(list: List<Pair<String, String>>): String =
    list.joinToString("\n") { (name, role) ->
        if (role.isBlank()) name else "$name|$role"
    }

/** 文本 → 演员列表。一行一个，"名字|角色" 竖线后是角色 */
internal fun parseActorsText(text: String): List<Pair<String, String>> =
    text.lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { line ->
            if (line.contains("|")) {
                line.substringBefore("|").trim() to line.substringAfter("|").trim()
            } else {
                line to ""
            }
        }

/** 类型输入框文本 → 类型列表。支持中英文逗号和顿号 */
internal fun parseGenresText(text: String): List<String> =
    text.split(",", "，", "、")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
