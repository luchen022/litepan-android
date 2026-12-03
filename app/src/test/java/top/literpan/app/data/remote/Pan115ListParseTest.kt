package top.literpan.app.data.remote

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 验证 115 目录列表的响应解析。
 *
 * 这里用固定的 JSON 字符串跑真实解析，防止再次把 count/data 层级搞错。
 * 样例结构依据 LitePan drivers/115_Open/models.go:12-15 与
 * transport.go:130-136（整个响应体 Unmarshal 进 listPageResp{Count, Data}）。
 */
class Pan115ListParseTest {

    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()

    @Test
    fun `count 与 data 是同级的顶层字段`() {
        val json = """
            {
              "state": true,
              "count": 2,
              "data": [
                {
                  "fid": "3070000000000000001",
                  "fn": "电影",
                  "fc": "0",
                  "pid": "0",
                  "aid": "1"
                },
                {
                  "fid": "3070000000000000002",
                  "fn": "测试影片.mp4",
                  "fc": "1",
                  "pc": "abcde",
                  "fs": "12345678",
                  "sha1": "AABBCC",
                  "pid": "0",
                  "aid": "1"
                }
              ]
            }
        """.trimIndent()

        val page = moshi.adapter(ListPageResponse::class.java).fromJson(json)
        assertEquals(2L, page?.count)
        assertEquals(2, page?.data?.size)

        val dir = page!!.data!![0]
        assertEquals("3070000000000000001", dir.entryId)
        assertEquals("电影", dir.entryName)
        assertTrue("fc=0 应识别为目录", dir.isDirectory)

        val file = page.data!![1]
        assertEquals("测试影片.mp4", file.entryName)
        assertTrue("fc=1 应识别为文件", !file.isDirectory)
        assertEquals(12345678L, file.entrySize)
        assertEquals("abcde", file.entryPickCode)
        assertEquals("AABBCC", file.entrySha1)
    }

    @Test
    fun `空目录返回 count 为 0 且 data 为空数组`() {
        val json = """{"state":true,"count":0,"data":[]}"""
        val page = moshi.adapter(ListPageResponse::class.java).fromJson(json)
        assertEquals(0L, page?.count)
        assertEquals(0, page?.data?.size)
    }

    @Test
    fun `data 缺失时不崩`() {
        val json = """{"state":true,"count":0}"""
        val page = moshi.adapter(ListPageResponse::class.java).fromJson(json)
        assertEquals(0L, page?.count)
        assertEquals(null, page?.data)
    }

    @Test
    fun `回收站条目应被识别`() {
        val json = """
            {
              "state": true,
              "count": 1,
              "data": [
                {"fid": "1", "fn": "x.mp4", "fc": "1", "aid": "7"}
              ]
            }
        """.trimIndent()
        val page = moshi.adapter(ListPageResponse::class.java).fromJson(json)
        assertTrue(page!!.data!![0].isTrashed)
    }

    @Test
    fun `file_category 为 0 时判为目录`() {
        val json = """
            {
              "state": true,
              "count": 1,
              "data": [
                {"fid": "9", "fn": "子目录", "file_category": "0"}
              ]
            }
        """.trimIndent()
        val page = moshi.adapter(ListPageResponse::class.java).fromJson(json)
        assertTrue(page!!.data!![0].isDirectory)
    }

    /**
     * 回归测试：下划线字段必须能解析。
     * 曾经因为 Pan115FileEntry 缺 @Json 注解，file_id / file_name / file_category
     * 全部解析成 null，导致目录永远显示为空。
     */
    @Test
    fun `下划线命名的字段必须正确解析`() {
        val json = """
            {
              "state": true,
              "count": 1,
              "data": [
                {
                  "file_id": "3070000000000000009",
                  "file_name": "另一种形态的目录",
                  "file_category": "0",
                  "parent_id": "0",
                  "size_byte": "0"
                }
              ]
            }
        """.trimIndent()
        val page = moshi.adapter(ListPageResponse::class.java).fromJson(json)
        val item = page!!.data!![0]
        assertEquals("3070000000000000009", item.entryId)
        assertEquals("另一种形态的目录", item.entryName)
        assertTrue(item.isDirectory)
    }

    @Test
    fun `pick_code 与 size_byte 下划线字段`() {
        val json = """
            {
              "state": true,
              "count": 1,
              "data": [
                {
                  "file_id": "1",
                  "file_name": "a.mkv",
                  "file_category": "1",
                  "pick_code": "xyz789",
                  "size_byte": "987654321"
                }
              ]
            }
        """.trimIndent()
        val page = moshi.adapter(ListPageResponse::class.java).fromJson(json)
        val item = page!!.data!![0]
        assertEquals("xyz789", item.entryPickCode)
        assertEquals(987654321L, item.entrySize)
        assertTrue(!item.isDirectory)
    }
}
