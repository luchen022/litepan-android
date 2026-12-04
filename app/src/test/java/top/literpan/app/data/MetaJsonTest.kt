package top.literpan.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * metaJson / actorsJson 解析的回归测试。
 *
 * 事故背景（v1.1.5 闪退）：
 * 用 `Regex("\"(.+?)\":\"(.+?)\"(?=,|})")` 解析 JSON，
 * 其中的裸 `}` 在 **Android ICU 正则引擎**下编译失败，
 * 抛 PatternSyntaxException 直接打崩主线程。
 * 而 **JVM 的 java.util.regex 接受这种写法** —— 所以单元测试全绿，
 * 真机必炸。这是「测试环境通过 ≠ 生产可用」的典型案例。
 *
 * 结论：**JSON 解析绝不能用正则**。本测试锁定这一点。
 */
class MetaJsonTest {

    @Test
    fun `空值返回空 Map`() {
        assertEquals(emptyMap<String, String>(), parseMetaJson(""))
        assertEquals(emptyMap<String, String>(), parseMetaJson("   "))
        assertEquals(emptyMap<String, String>(), parseMetaJson("{}"))
    }

    @Test
    fun `普通字段能解析`() {
        val json = """{"rating":"8.1","runtime":"120","director":"XC"}"""
        val map = parseMetaJson(json)
        assertEquals("8.1", map["rating"])
        assertEquals("120", map["runtime"])
        assertEquals("XC", map["director"])
    }

    @Test
    fun `值里含引号也能正确解析`() {
        // 这正是正则方案会翻车的地方：值里出现转义引号
        val json = """{"tagline":"他说\"你好\"然后就走了","num":"SSNI-674"}"""
        val map = parseMetaJson(json)
        assertEquals("他说\"你好\"然后就走了", map["tagline"])
        assertEquals("SSNI-674", map["num"])
    }

    @Test
    fun `值里含反斜杠和换行能解析`() {
        val json = """{"path":"C:\\Users\\test","plot":"第一行\n第二行"}"""
        val map = parseMetaJson(json)
        assertEquals("C:\\Users\\test", map["path"])
        assertTrue(map["plot"]!!.contains("\n"))
    }

    @Test
    fun `值里含右花括号不会误判边界`() {
        // 旧正则用 (?=,|}) 找键值对边界，值里出现 } 会导致错位或崩溃
        val json = """{"plot":"if (x) { return } else { }","num":"A-1"}"""
        val map = parseMetaJson(json)
        assertEquals("A-1", map["num"])
        assertTrue(map["plot"]!!.contains("}"))
    }

    @Test
    fun `中文与特殊符号能解析`() {
        val json = """{"genre":"动作/剧情","studio":"S1 NO.1 STYLE","title":"测试【中文】"}"""
        val map = parseMetaJson(json)
        assertEquals("动作/剧情", map["genre"])
        assertEquals("S1 NO.1 STYLE", map["studio"])
        assertEquals("测试【中文】", map["title"])
    }

    @Test
    fun `畸形 JSON 不抛异常而是返回空`() {
        val broken = """{"a":"b" """
        val map = parseMetaJson(broken)
        assertEquals("畸形输入不应抛异常", emptyMap<String, String>(), map)
    }

    @Test
    fun `往返转换保持一致`() {
        val source = mapOf(
            "rating" to "8.1",
            "plot" to "含\"引号\"与{花括号}",
            "genre" to "动作/剧情",
        )
        // 通过写入再读出验证转义正确
        val json = MetaJsonCodec.toJson(source)
        val back = parseMetaJson(json)
        assertEquals(source, back)
    }

    // ------------------------------------------------------------ actorsJson

    @Test
    fun `空演员返回空列表`() {
        assertEquals(emptyList<ActorEntry>(), parseActorsJson(""))
        assertEquals(emptyList<ActorEntry>(), parseActorsJson("[]"))
    }

    @Test
    fun `演员能解析出 name role thumb`() {
        val json = """[{"name":"张三","role":"主角","thumb":"https://x/y.jpg"}]"""
        val list = parseActorsJson(json)
        assertEquals(1, list.size)
        assertEquals("张三", list[0].name)
        assertEquals("主角", list[0].role)
        assertEquals("https://x/y.jpg", list[0].thumb)
    }

    @Test
    fun `多个演员能全部解析`() {
        val json = """[
            {"name":"张三","role":"主角","thumb":""},
            {"name":"李四","role":"配角","thumb":""},
            {"name":"王五","role":"路人","thumb":""}
        ]""".trimIndent()
        val list = parseActorsJson(json)
        assertEquals(3, list.size)
        assertEquals("王五", list[2].name)
    }

    @Test
    fun `演员名含转义引号能解析`() {
        val json = """[{"name":"绰号\"小刀\"","role":"主角","thumb":""}]"""
        val list = parseActorsJson(json)
        assertEquals("绰号\"小刀\"", list[0].name)
    }

    @Test
    fun `无 name 的演员条目被跳过`() {
        val json = """[{"role":"路人","thumb":""},{"name":"有名字","role":"主角"}]"""
        val list = parseActorsJson(json)
        assertEquals("应跳过无名条目", 1, list.size)
        assertEquals("有名字", list[0].name)
    }

    @Test
    fun `完整 NFO 产出的 metaJson 能往返`() {
        // 复刻 NfoParser 实际写入的字段组合
        val extra = mapOf(
            "rating" to "8.1",
            "runtime" to "120",
            "director" to "XC",
            "genre" to "动作/剧情",
            "premiered" to "2020-01-18",
            "studio" to "S1 NO.1 STYLE",
            "num" to "SSNI-674",
            "originalTitle" to "原标题",
            "mpaa" to "XX",
            "countryCode" to "JP",
        )
        val json = MetaJsonCodec.toJson(extra)
        val back = parseMetaJson(json)
        assertEquals("评分不能丢", "8.1", back["rating"])
        assertEquals("分级不能丢", "XX", back["mpaa"])
        assertEquals("时长", "120", back["runtime"])
        assertEquals("导演", "XC", back["director"])
        assertEquals("类型", "动作/剧情", back["genre"])
        assertEquals(extra, back)
    }

    @Test
    fun `NfoParser actorsJson 能被 parseActorsJson 正确读出`() {
        // 端到端：NfoParser 写什么，这里必须能读什么
        val parsed = top.literpan.app.domain.NfoData(
            mediaType = "movie",
            title = "t",
            year = 2020,
            plot = "p",
            tmdbId = null,
            actors = listOf(
                top.literpan.app.domain.NfoActor("张三", "主角", 0, "https://x/1.jpg"),
                top.literpan.app.domain.NfoActor("李四", "配角", 1, ""),
            ),
        )
        val actors = parseActorsJson(parsed.actorsJson)
        assertEquals(2, actors.size)
        assertEquals("张三", actors[0].name)
        assertEquals("主角", actors[0].role)
        assertEquals("https://x/1.jpg", actors[0].thumb)
        assertEquals("李四", actors[1].name)
    }
}
