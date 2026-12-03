package top.literpan.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NFO 解析容错验证。
 *
 * 不同刮削工具输出的 NFO 差异很大。用户的真实场景是「有 nfo 但界面没信息」，
 * 说明之前强制要求根节点为 movie/tvshow 过于严格，把合法文件拒掉了。
 */
class NfoToleranceTest {

    companion object {
        /**
         * JVM 单测里 android.util.Xml 是空实现（Stub!），
         * 换成 JDK 的 XmlPullParserFactory 才能解析。
         */
        @JvmStatic
        @org.junit.BeforeClass
        fun setupParser() {
            NfoParser.parserFactory = {
                org.xmlpull.v1.XmlPullParserFactory.newInstance()
                    .apply { isNamespaceAware = false }
                    .newPullParser()
            }
        }
    }

    @Test
    fun `标准 movie 根节点`() {
        val nfo = """
            <?xml version="1.0" encoding="UTF-8"?>
            <movie>
              <title>星际穿越</title>
              <year>2014</year>
              <plot>穿越虫洞寻找新家园</plot>
              <tmdbid>157336</tmdbid>
            </movie>
        """.trimIndent()
        val d = NfoParser.parse(nfo)
        assertEquals("星际穿越", d.title)
        assertEquals(2014, d.year)
        assertEquals("穿越虫洞寻找新家园", d.plot)
        assertEquals("movie", d.mediaType)
    }

    @Test
    fun `tvshow 根节点判为剧集`() {
        val nfo = """
            <tvshow>
              <title>某剧</title>
              <plot>剧情</plot>
            </tvshow>
        """.trimIndent()
        val d = NfoParser.parse(nfo)
        assertEquals("tv", d.mediaType)
        assertEquals("某剧", d.title)
    }

    @Test
    fun `带 BOM 的 NFO 能解析`() {
        val nfo = "\uFEFF<movie><title>带BOM</title><plot>简介</plot></movie>"
        val d = NfoParser.parse(nfo)
        assertEquals("带BOM", d.title)
    }

    @Test
    fun `非标准根节点但字段齐全也能解析`() {
        // tinyMediaManager 等工具可能输出 movieinfo / video 等根节点
        val nfo = """
            <movieinfo>
              <title>非标准根</title>
              <plot>也能读出来</plot>
            </movieinfo>
        """.trimIndent()
        val d = NfoParser.parse(nfo)
        assertEquals("非标准根", d.title)
        assertEquals("也能读出来", d.plot)
    }

    @Test
    fun `没有根节点直接给字段也能解析`() {
        val nfo = """
            <title>裸字段</title>
            <plot>没有标准根节点</plot>
        """.trimIndent()
        val d = NfoParser.parse(nfo)
        assertEquals("裸字段", d.title)
    }

    @Test
    fun `演员信息能解析且含头像`() {
        val nfo = """
            <movie>
              <title>有演员</title>
              <actor>
                <name>张三</name>
                <role>主角</role>
                <order>0</order>
                <thumb>https://example.com/a.jpg</thumb>
              </actor>
              <actor>
                <name>李四</name>
                <role>配角</role>
                <order>1</order>
              </actor>
            </movie>
        """.trimIndent()
        val d = NfoParser.parse(nfo)
        assertEquals(2, d.actors.size)
        assertEquals("张三", d.actors[0].name)
        assertEquals("主角", d.actors[0].role)
        assertTrue("应带上头像地址", d.actors[0].thumb.contains("a.jpg"))
        assertEquals("李四", d.actors[1].name)
    }

    @Test
    fun `actorsJson 含 name role thumb 三个字段`() {
        val d = NfoData(
            mediaType = "movie",
            title = "t",
            year = null,
            plot = "",
            tmdbId = null,
            actors = listOf(NfoActor("张三", "主角", 0, "https://x/y.jpg")),
        )
        val json = d.actorsJson
        assertTrue(json.contains("\"name\":\"张三\""))
        assertTrue(json.contains("\"role\":\"主角\""))
        assertTrue(json.contains("\"thumb\":\"https://x/y.jpg\""))
    }

    @Test
    fun `未闭合的 tag 标签不应让整份文件失效`() {
        // 用户真实的 NFO：<tag> 开了没关，后面又有 <genre>，
        // 这是非法 XML，之前会导致整份丢弃
        val nfo = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <movie>
              <title><![CDATA[标题]]></title>
              <originaltitle><![CDATA[原标题]]></originaltitle>
              <year>2020</year>
              <plot><![CDATA[「XXX」简介]]></plot>
              <outline><![CDATA[「XXXX」简介]]></outline>
              <runtime>120</runtime>
              <director>XC</director>
              <rating>8.1</rating>
              <premiered>2020-01-18</premiered>
              <num>SSNI-674</num>
              <studio>S1 NO.1 STYLE</studio>
              <tag>
              <genre></genre>
              <actor>
                <name>演员</name>
                <type>Actor</type>
              </actor>
            </movie>
        """.trimIndent()
        val d = NfoParser.parse(nfo)
        assertEquals("标题", d.title)
        assertEquals("原标题", d.originalTitle)
        assertEquals(2020, d.year)
        assertEquals("「XXX」简介", d.plot)
        assertEquals("8.1", d.extra["rating"])
        assertEquals("120", d.extra["runtime"])
        assertEquals("XC", d.extra["director"])
        assertEquals("SSNI-674", d.extra["num"])
        assertEquals("S1 NO.1 STYLE", d.extra["studio"])
        assertEquals("2020-01-18", d.extra["premiered"])
        assertEquals(1, d.actors.size)
        assertEquals("演员", d.actors[0].name)
    }

    @Test
    fun `plot 为空时回退到 outline`() {
        val nfo = """
            <movie>
              <title>只有 outline</title>
              <outline>这是大纲文本</outline>
            </movie>
        """.trimIndent()
        val d = NfoParser.parse(nfo)
        assertEquals("这是大纲文本", d.plot)
    }

    @Test
    fun `没有 year 时从 premiered 提取年份`() {
        val nfo = """
            <movie>
              <title>无年份</title>
              <premiered>2019-05-01</premiered>
            </movie>
        """.trimIndent()
        assertEquals(2019, NfoParser.parse(nfo).year)
    }

    @Test
    fun `CDATA 与实体混合的文本能正确解码`() {
        val nfo = """
            <movie>
              <title><![CDATA[A &amp; B]]></title>
              <plot>5 &lt; 10 &amp;&amp; ok</plot>
            </movie>
        """.trimIndent()
        val d = NfoParser.parse(nfo)
        assertEquals("A & B", d.title)
        assertTrue(d.plot.contains("<") && d.plot.contains("&"))
    }

    @Test
    fun `用户真实 NFO 的 extra 字段完整`() {
        // 与线上文件一致的完整结构
        val nfo = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <movie>
              <title><![CDATA[标题]]></title>
              <originaltitle><![CDATA[原标题]]></originaltitle>
              <sorttitle><![CDATA[原标题]]></sorttitle>
              <tagline>发行日期: 2020-01-18</tagline>
              <set><name>名字</name></set>
              <series>XXX</series>
              <studio>S1 NO.1 STYLE</studio>
              <maker>S1 NO.1 STYLE</maker>
              <year>2020</year>
              <outline><![CDATA[「XXXX」简介]]></outline>
              <plot><![CDATA[「XXX」简介]]></plot>
              <runtime>120</runtime>
              <director>XC</director>
              <actor><name>演员</name><type>Actor</type></actor>
              <publisher>S1 NO.1 STYLE</publisher>
              <label>S1 NO.1 STYLE</label>
              <tag></tag>
              <genre></genre>
              <num></num>
              <premiered>2020-01-18</premiered>
              <rating>8.1</rating>
              <ratings>
                <rating name="xx" max="5" default="true">
                  <value>4.04</value>
                  <votes/>
                </rating>
              </ratings>
            </movie>
        """.trimIndent()
        val d = NfoParser.parse(nfo)
        assertEquals("标题", d.title)
        assertEquals("原标题", d.originalTitle)
        assertEquals(2020, d.year)
        assertEquals("「XXX」简介", d.plot)
        assertEquals("8.1", d.extra["rating"])
        assertEquals("120", d.extra["runtime"])
        assertEquals("XC", d.extra["director"])
        assertEquals("S1 NO.1 STYLE", d.extra["studio"])
        assertEquals("XXX", d.extra["series"])
        assertEquals("名字", d.extra["set"])
        assertEquals("演员", d.actors.single().name)
        // ratings 里的 4.04 不应覆盖顶层 8.1
        assertEquals("8.1", d.extra["rating"])
    }

    @Test
    fun `完全无关的内容应报错而不是静默返回空`() {
        val nfo = "<html><body>这不是 NFO</body></html>"
        val result = runCatching { NfoParser.parse(nfo) }
        assertTrue("应抛异常，让上层能提示用户", result.isFailure)
    }

    @Test
    fun `空内容应报错`() {
        val result = runCatching { NfoParser.parse("   ") }
        assertTrue(result.isFailure)
    }
}
