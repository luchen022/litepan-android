package top.literpan.app.domain

import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/**
 * NFO 解析与生成。
 *
 * 现实中各种刮削工具产出的 NFO 差异极大，而且**经常不是合法 XML**
 * （未闭合的 `<tag>`、重复属性、CDATA 混排都很常见）。
 * 因此这里采用双通道：
 *
 * 1. **XML 通道**：标准解析，能拿到嵌套结构（actor/set）。中途出错也保留
 *    已经读到的字段 —— 不能因为一个标签没闭合就把整份文件丢掉。
 * 2. **正则通道**：用正则再扫一遍原文，补齐 XML 没读到的字段。
 *    这一步同时解决「文档不是合法 XML」「字段名不认识」两类问题。
 *
 * 支持字段兼容 TMM / Emby / Kodi / 常见的 jav scraper 输出。
 */
object NfoParser {

    /**
     * XmlPullParser 的创建方式。
     *
     * 生产环境用 `android.util.Xml.newPullParser()`（Android 框架保证可用）；
     * 单元测试里 android.util.Xml 是空实现（Stub!），会由测试代码替换成
     * `XmlPullParserFactory.newInstance().newPullParser()`。
     *
     * 之前直接写 `XmlPullParserFactory.newInstance()` 是为了让单测跑起来，
     * 但 release 包经过 R8 混淆后该工厂可能找不到实现类 —— 这是闪退隐患。
     */
    var parserFactory: () -> XmlPullParser = {
        android.util.Xml.newPullParser()
    }

    /** 解析 NFO 文本。 */
    fun parse(text: String): NfoData {
        val cleaned = text.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) throw NfoParseException("NFO 内容为空")

        val acc = Acc()

        // 1) XML 通道。包在 runCatching 里：格式坏了也要保留已读到的字段
        runCatching { xmlPass(cleaned, acc) }

        // 2) 正则通道，只填空缺，不覆盖 XML 已读到的值
        loosePass(cleaned, acc)

        val hasAnything = acc.title.isNotBlank() ||
            acc.plot.isNotBlank() ||
            acc.outline.isNotBlank() ||
            acc.tmdbId.isNotBlank() ||
            acc.actors.isNotEmpty()
        if (!hasAnything) {
            throw NfoParseException("没有解析出任何可用字段（title / plot / actor 均为空）")
        }

        val type = when (acc.root?.lowercase()) {
            "tvshow", "tvseries", "episodedetails" -> "tv"
            else -> "movie"
        }

        // plot 优先级：plot > outline > originalplot
        val plot = acc.plot.ifBlank { acc.outline }.ifBlank { acc.originalPlot }

        val extra = buildMap {
            if (acc.originalTitle.isNotBlank() && acc.originalTitle != acc.title) {
                put("originalTitle", acc.originalTitle)
            }
            if (acc.tagline.isNotBlank()) put("tagline", acc.tagline)
            if (acc.runtime.isNotBlank()) put("runtime", acc.runtime)
            if (acc.director.isNotBlank()) put("director", acc.director)
            if (acc.genres.isNotEmpty()) put("genre", acc.genres.joinToString("/"))
            if (acc.rating.isNotBlank()) put("rating", acc.rating)
            if (acc.premiered.isNotBlank()) put("premiered", acc.premiered)
            if (acc.studio.isNotBlank()) put("studio", acc.studio)
            if (acc.num.isNotBlank()) put("num", acc.num)
            if (acc.countryCode.isNotBlank()) put("countryCode", acc.countryCode)
            if (acc.mpaa.isNotBlank()) put("mpaa", acc.mpaa)
            if (acc.trailer.isNotBlank()) put("trailer", acc.trailer)
            if (acc.setName.isNotBlank()) put("set", acc.setName)
            if (acc.series.isNotBlank()) put("series", acc.series)
        }

        return NfoData(
            mediaType = type,
            title = acc.title,
            originalTitle = acc.originalTitle,
            year = acc.year.toIntOrNull() ?: acc.premiered.take(4).toIntOrNull(),
            plot = plot,
            tmdbId = acc.tmdbId.ifBlank { null },
            actors = acc.actors,
            extra = extra,
        )
    }

    /** 生成标准 NFO 文本。手动填写走这条，保证与上传 NFO 的数据形态一致。 */
    /**
     * 生成 NFO。
     *
     * 手填信息要能覆盖 NFO 里的常见字段，否则用户只能改标题年份、
     * 演员导演类型全都没法补 —— 这是之前的实际缺陷。
     */
    fun build(
        title: String,
        year: Int?,
        mediaType: String,
        plot: String,
        actors: List<Pair<String, String>>,
        originalTitle: String = "",
        director: String = "",
        genres: List<String> = emptyList(),
        rating: Double? = null,
        runtimeMinutes: Int? = null,
        premiered: String = "",
        studio: String = "",
        countryCode: String = "",
        mpaa: String = "",
        tagline: String = "",
        setNames: List<String> = emptyList(),
        trailer: String = "",
    ): String {
        val root = if (mediaType == "tv") "tvshow" else "movie"
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<$root>\n")
        sb.append("  <title>").append(escape(title)).append("</title>\n")
        if (originalTitle.isNotBlank()) {
            sb.append("  <originaltitle>").append(escape(originalTitle)).append("</originaltitle>\n")
        }
        if (year != null) sb.append("  <year>").append(year).append("</year>\n")
        if (premiered.isNotBlank()) {
            sb.append("  <premiered>").append(escape(premiered)).append("</premiered>\n")
        }
        if (plot.isNotBlank()) sb.append("  <plot>").append(escape(plot)).append("</plot>\n")
        if (tagline.isNotBlank()) {
            sb.append("  <tagline>").append(escape(tagline)).append("</tagline>\n")
        }
        if (rating != null) {
            sb.append("  <rating>").append(rating).append("</rating>\n")
        }
        if (runtimeMinutes != null) {
            sb.append("  <runtime>").append(runtimeMinutes).append("</runtime>\n")
        }
        if (director.isNotBlank()) {
            sb.append("  <director>").append(escape(director)).append("</director>\n")
        }
        if (studio.isNotBlank()) {
            sb.append("  <studio>").append(escape(studio)).append("</studio>\n")
        }
        if (countryCode.isNotBlank()) {
            sb.append("  <countrycode>").append(escape(countryCode)).append("</countrycode>\n")
        }
        if (mpaa.isNotBlank()) {
            sb.append("  <mpaa>").append(escape(mpaa)).append("</mpaa>\n")
        }
        if (trailer.isNotBlank()) {
            sb.append("  <trailer>").append(escape(trailer)).append("</trailer>\n")
        }
        // 类型：Kodi 用多个 <genre> 并列
        genres.map { it.trim() }.filter { it.isNotEmpty() }.forEach { g ->
            sb.append("  <genre>").append(escape(g)).append("</genre>\n")
        }
        setNames.map { it.trim() }.filter { it.isNotEmpty() }.forEach { st ->
            sb.append("  <set>\n")
            sb.append("    <name>").append(escape(st)).append("</name>\n")
            sb.append("  </set>\n")
        }
        actors.forEachIndexed { index, (name, role) ->
            if (name.isBlank()) return@forEachIndexed
            // 支持 "名字|角色" 的简写：用户填一个字段就能带角色
            val n = name.substringBefore("|").trim()
            val r = if (name.contains("|")) name.substringAfter("|").trim() else role.trim()
            if (n.isBlank()) return@forEachIndexed
            sb.append("  <actor>\n")
            sb.append("    <name>").append(escape(n)).append("</name>\n")
            if (r.isNotBlank()) sb.append("    <role>").append(escape(r)).append("</role>\n")
            sb.append("    <order>").append(index).append("</order>\n")
            sb.append("  </actor>\n")
        }
        sb.append("</$root>\n")
        return sb.toString()
    }

    // ------------------------------------------------------------------ 内部

    /** 解析过程中的累加器 */
    private class Acc {
        var root: String? = null
        var title = ""
        var originalTitle = ""
        var year = ""
        var tmdbId = ""
        var plot = ""
        var outline = ""
        var originalPlot = ""
        var tagline = ""
        var runtime = ""
        var director = ""
        var rating = ""
        var premiered = ""
        var studio = ""
        var num = ""
        var countryCode = ""
        var mpaa = ""
        var trailer = ""
        var setName = ""
        var series = ""
        val genres = mutableListOf<String>()
        val actors = mutableListOf<NfoActor>()
    }

    /**
     * 标准 XML 解析。
     *
     * 只对**叶子标签**调用 nextText()，容器标签（actor/set/tag/ratings）不调用，
     * 否则会因为含子元素而抛异常。
     */
    private fun xmlPass(text: String, acc: Acc) {
        val parser: XmlPullParser = parserFactory()
        parser.setInput(StringReader(text))

        var inActor = false
        var inSet = false
        var actorName = ""
        var actorRole = ""
        var actorOrder = 0
        var actorThumb = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.lowercase()
                    if (acc.root == null) acc.root = tag
                    when (tag) {
                        "actor" -> {
                            inActor = true
                            actorName = ""; actorRole = ""; actorOrder = 0; actorThumb = ""
                        }
                        "set" -> inSet = true
                        "name" -> when {
                            inActor -> actorName = parser.safeText()
                            inSet -> acc.setName = parser.safeText()
                        }
                        "role" -> if (inActor) actorRole = parser.safeText()
                        "order" -> if (inActor) actorOrder = parser.safeText().toIntOrNull() ?: 0
                        "thumb" -> if (inActor) actorThumb = parser.safeText()
                        "title" -> if (!inActor) acc.title = parser.safeText()
                        "originaltitle" -> if (!inActor) acc.originalTitle = parser.safeText()
                        "tagline" -> acc.tagline = parser.safeText()
                        "year" -> acc.year = parser.safeText()
                        "tmdbid" -> acc.tmdbId = parser.safeText()
                        "plot" -> if (!inActor) acc.plot = parser.safeText()
                        "outline" -> if (!inActor) acc.outline = parser.safeText()
                        "originalplot" -> if (!inActor) acc.originalPlot = parser.safeText()
                        "runtime" -> acc.runtime = parser.safeText()
                        "director" -> acc.director = parser.safeText()
                        "genre" -> parser.safeText().let { if (it.isNotBlank()) acc.genres += it }
                        "rating" -> {
                            // ratings 容器里也有 <rating name=...>，只取顶层数字型评分
                            val v = parser.safeText()
                            if (v.isNotBlank() && v.toDoubleOrNull() != null && acc.rating.isBlank()) {
                                acc.rating = v
                            }
                        }
                        "premiered", "releasedate", "release" ->
                            if (acc.premiered.isBlank()) acc.premiered = parser.safeText()
                        "studio", "maker", "publisher", "label" ->
                            if (acc.studio.isBlank()) acc.studio = parser.safeText()
                        "num" -> acc.num = parser.safeText()
                        "countrycode" -> acc.countryCode = parser.safeText()
                        "mpaa", "customrating" ->
                            if (acc.mpaa.isBlank()) acc.mpaa = parser.safeText()
                        "trailer" -> acc.trailer = parser.safeText()
                        "series" -> acc.series = parser.safeText()
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.lowercase()) {
                        "actor" -> {
                            inActor = false
                            if (actorName.isNotBlank()) {
                                acc.actors += NfoActor(actorName, actorRole, actorOrder, actorThumb)
                            }
                        }
                        "set" -> inSet = false
                    }
                }
            }
            event = parser.next()
        }
    }

    /** 只对叶子标签取文本；遇到容器标签返回空，避免抛异常 */
    private fun XmlPullParser.safeText(): String = runCatching {
        decodeXmlEntities(nextText()).trim()
    }.getOrDefault("")

    /**
     * 正则通道：补齐 XML 通道没读到的字段。
     *
     * 同时兼容 CDATA 与纯文本两种写法，且不要求文档是合法 XML。
     */
    private fun loosePass(text: String, acc: Acc) {
        fun fill(current: String, vararg tags: String): String {
            if (current.isNotBlank()) return current
            for (t in tags) {
                val v = tagText(text, t)
                if (v.isNotBlank()) return v
            }
            return current
        }

        acc.title = fill(acc.title, "title")
        acc.originalTitle = fill(acc.originalTitle, "originaltitle", "sorttitle")
        acc.plot = fill(acc.plot, "plot")
        acc.outline = fill(acc.outline, "outline")
        acc.originalPlot = fill(acc.originalPlot, "originalplot")
        acc.tagline = fill(acc.tagline, "tagline")
        acc.year = fill(acc.year, "year")
        acc.tmdbId = fill(acc.tmdbId, "tmdbid")
        acc.runtime = fill(acc.runtime, "runtime")
        acc.director = fill(acc.director, "director")
        acc.rating = fill(acc.rating, "rating")
        acc.premiered = fill(acc.premiered, "premiered", "releasedate", "release")
        acc.studio = fill(acc.studio, "studio", "maker", "publisher", "label")
        acc.num = fill(acc.num, "num")
        acc.countryCode = fill(acc.countryCode, "countrycode")
        acc.mpaa = fill(acc.mpaa, "mpaa", "customrating")
        acc.trailer = fill(acc.trailer, "trailer")
        acc.series = fill(acc.series, "series")

        // set 里的 name 单独取，避免和 actor 的 name 混淆
        if (acc.setName.isBlank()) {
            val setBlock = Regex("<set>([\\s\\S]*?)</set>", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.get(1)
            if (setBlock != null) acc.setName = tagText(setBlock, "name")
        }

        if (acc.genres.isEmpty()) {
            Regex(
                "<genre>\\s*(?:<!\\[CDATA\\[([\\s\\S]*?)\\]\\]>|([\\s\\S]*?))\\s*</genre>",
                RegexOption.IGNORE_CASE,
            )
                .findAll(text)
                .map { decodeXmlEntities(it.groupValues[1].ifBlank { it.groupValues[2] }).trim() }
                .filter { it.isNotBlank() }
                .forEach { acc.genres += it }
        }

        if (acc.actors.isEmpty()) {
            Regex("<actor>([\\s\\S]*?)</actor>", RegexOption.IGNORE_CASE)
                .findAll(text)
                .forEach { m ->
                    val block = m.groupValues[1]
                    val name = tagText(block, "name")
                    if (name.isNotBlank()) {
                        acc.actors += NfoActor(
                            name = name,
                            role = tagText(block, "role"),
                            order = tagText(block, "order").toIntOrNull() ?: 0,
                            thumb = tagText(block, "thumb"),
                        )
                    }
                }
        }
    }

    /**
     * 取某个标签的文本，兼容 CDATA 与普通文本。
     *
     * 正则必须用 runCatching 包住：Android 的 ICU 引擎比 JVM 严格，
     * 某些写法在 JVM 能编译、在真机上抛 PatternSyntaxException 打崩进程。
     * 这里 tag 虽是硬编码，但多一层保险不吃亏。
     */
    private fun tagText(text: String, tag: String): String {
        val m = runCatching {
            val re = Regex(
                "<$tag>\\s*(?:<!\\[CDATA\\[([\\s\\S]*?)\\]\\]>|([\\s\\S]*?))\\s*</$tag>",
                RegexOption.IGNORE_CASE,
            )
            re.find(text)
        }.getOrNull() ?: return ""
        // 组 1 是 CDATA 内容，组 2 是普通文本；两者互斥
        val raw = m.groupValues[1].ifBlank { m.groupValues[2] }
        return decodeXmlEntities(raw).trim()
    }

    /** 解码 XML 实体，正则通道拿到的是原文，必须还原 */
    private fun decodeXmlEntities(raw: String): String {
        if ('&' !in raw) return raw
        return raw
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
            .replace(Regex("&#(\\d+);")) { m ->
                m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
            }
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
    val originalTitle: String = "",
    val year: Int?,
    val plot: String,
    val tmdbId: String?,
    val actors: List<NfoActor>,
    /** 额外字段（originalTitle/tagline/runtime/director/genre/rating/premiered/studio/num 等） */
    val extra: Map<String, String> = emptyMap(),
) {
    val actorsJson: String
        get() = actors.joinToString(prefix = "[", postfix = "]", separator = ",") { a ->
            buildString {
                append("{\"name\":\"")
                append(escapeJson(a.name))
                append("\",\"role\":\"")
                append(escapeJson(a.role))
                append("\",\"thumb\":\"")
                append(escapeJson(a.thumb))
                append("\"}")
            }
        }
}

/** JSON 字符串转义，供 actorsJson / metaJson 使用 */
fun escapeJson(raw: String): String = raw
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")
    .replace("\n", "\\n")
    .replace("\r", "\\r")
    .replace("\t", "\\t")

fun unescapeJson(raw: String): String = buildString {
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (c == '\\' && i + 1 < raw.length) {
            when (val n = raw[i + 1]) {
                'n' -> { append('\n'); i += 2 }
                'r' -> { append('\r'); i += 2 }
                't' -> { append('\t'); i += 2 }
                '"' -> { append('"'); i += 2 }
                '\\' -> { append('\\'); i += 2 }
                else -> { append(n); i += 2 }
            }
        } else {
            append(c); i++
        }
    }
}
