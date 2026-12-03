package top.literpan.app.domain

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.StringReader

/**
 * NFO 解析与生成。
 *
 * 结构对齐 LitePan internal/strmscrape/nfo.go:12-27：
 *   <movie> 或 <tvshow>
 *     <title> <year> <tmdbid> <plot>
 *     <actor><name><role><order><thumb></actor>
 *
 * 只用 NFO 的数据，不做任何推断。
 */
object NfoParser {

    /** 解析 NFO 文本。根节点必须是 movie 或 tvshow。 */
    fun parse(text: String): NfoData {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(text))

        var root: String? = null
        var title = ""
        var yearText = ""
        var tmdbId = ""
        var plot = ""
        val actors = mutableListOf<NfoActor>()

        var inActor = false
        var actorName = ""
        var actorRole = ""
        var actorOrder = 0
        var actorThumb = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val name = parser.name.lowercase()
                    if (root == null) root = name
                    when (name) {
                        "actor" -> {
                            inActor = true
                            actorName = ""; actorRole = ""; actorOrder = 0; actorThumb = ""
                        }
                        "name" -> if (inActor) actorName = parser.nextText().trim()
                        "role" -> if (inActor) actorRole = parser.nextText().trim()
                        "order" -> if (inActor) actorOrder = parser.nextText().trim().toIntOrNull() ?: 0
                        "thumb" -> if (inActor) actorThumb = parser.nextText().trim()
                        "title" -> if (!inActor) title = parser.nextText().trim()
                        "year" -> if (!inActor) yearText = parser.nextText().trim()
                        "tmdbid" -> if (!inActor) tmdbId = parser.nextText().trim()
                        "plot" -> if (!inActor) plot = parser.nextText().trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("actor", ignoreCase = true)) {
                        inActor = false
                        if (actorName.isNotBlank()) {
                            actors += NfoActor(
                                name = actorName,
                                role = actorRole,
                                order = actorOrder,
                                thumb = actorThumb,
                            )
                        }
                    }
                }
            }
            event = parser.next()
        }

        val normalizedRoot = root?.lowercase()
        if (normalizedRoot != "movie" && normalizedRoot != "tvshow") {
            throw NfoParseException("NFO 根节点必须是 movie 或 tvshow，实际为 ${root ?: "空"}")
        }

        val mediaType = if (normalizedRoot == "tvshow") {
            "tv"
        } else {
            "movie"
        }
        return NfoData(
            mediaType = mediaType,
            title = title,
            year = yearText.toIntOrNull(),
            plot = plot,
            tmdbId = tmdbId.ifBlank { null },
            actors = actors,
        )
    }

    /** 生成标准 NFO 文本。手动填写走这条，保证与上传 NFO 的数据形态一致。 */
    fun build(
        title: String,
        year: Int?,
        mediaType: String,
        plot: String,
        actors: List<Pair<String, String>>,
    ): String {
        val root = if (mediaType == "tv") "tvshow" else "movie"
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<$root>\n")
        sb.append("  <title>").append(escape(title)).append("</title>\n")
        if (year != null) sb.append("  <year>").append(year).append("</year>\n")
        if (plot.isNotBlank()) sb.append("  <plot>").append(escape(plot)).append("</plot>\n")
        actors.forEachIndexed { index, (name, role) ->
            if (name.isBlank()) return@forEachIndexed
            sb.append("  <actor>\n")
            sb.append("    <name>").append(escape(name)).append("</name>\n")
            if (role.isNotBlank()) sb.append("    <role>").append(escape(role)).append("</role>\n")
            sb.append("    <order>").append(index).append("</order>\n")
            sb.append("  </actor>\n")
        }
        sb.append("</$root>\n")
        return sb.toString()
    }

    private fun escape(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}

class NfoParseException(message: String) : Exception(message)

data class NfoActor(
    val name: String,
    val role: String,
    val order: Int,
    val thumb: String,
)

data class NfoData(
    val mediaType: String,
    val title: String,
    val year: Int?,
    val plot: String,
    val tmdbId: String?,
    val actors: List<NfoActor>,
) {
    val actorsJson: String
        get() = actors.joinToString(
            prefix = "[", postfix = "]", separator = ","
        ) { a ->
            """{"name":"${a.name.replace("\"", "\\\"")}","role":"${a.role.replace("\"", "\\\"")}"}"""
        }
}
