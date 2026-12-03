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
