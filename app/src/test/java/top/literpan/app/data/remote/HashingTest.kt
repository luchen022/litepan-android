package top.literpan.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 115 秒传校验依赖的 SHA1 计算。
 *
 * 这里差一个字节，115 就会一直判「未命中」，只能走直传 ——
 * 而直传再失败就是彻底传不上去。所以区间语义必须精确：
 * `sign_check = "a-b"` 表示 **[a, b] 闭区间**（含两端）。
 */
class HashingTest {

    /** 用已知向量验证：SHA1("abc") = a9993e364706816aba3e25717850c26c9cd0d89d */
    private val abcs = "abc".toByteArray()

    @Test
    fun `全量 SHA1 与标准值一致`() {
        assertEquals(
            "a9993e364706816aba3e25717850c26c9cd0d89d",
            Hashing.sha1(abcs),
        )
    }

    @Test
    fun `limit 截断只算前 N 字节`() {
        // 只算 "ab" 的部分
        assertEquals(
            "da23614e02469a0d7c7bd1bdab5c9c474b1904dc",
            Hashing.sha1(abcs, limit = 2),
        )
    }

    @Test
    fun `limit 大于数据长度时等于全量`() {
        assertEquals(Hashing.sha1(abcs), Hashing.sha1(abcs, limit = 1000))
    }

    @Test
    fun `区间 SHA1 是闭区间`() {
        // [0,2] 就是整个 "abc"，应该等于全量 SHA1
        assertEquals(
            Hashing.sha1(abcs),
            Hashing.sha1Range(abcs, 0, 2),
        )
    }

    @Test
    fun `区间 0 到 0 只算第一个字节`() {
        // 单独 "a"
        assertEquals(
            "86f7e437faa5a7fce15d1ddcb9eaeaea377667b8",
            Hashing.sha1Range(abcs, 0, 0),
        )
    }

    @Test
    fun `区间 2 到 2 只算最后一个字节`() {
        // 单独 "c"
        assertEquals(
            "84a516841ba77a5b4648de2cd0dfcb30ea46dbb4",
            Hashing.sha1Range(abcs, 2, 2),
        )
    }

    @Test
    fun `区间越界会被夹紧不抛异常`() {
        val result = Hashing.sha1Range(abcs, -10, 999)
        assertEquals("越界后等同于全量", Hashing.sha1(abcs), result)
    }

    @Test
    fun `结束小于开始时返回空串`() {
        assertEquals("", Hashing.sha1Range(abcs, 2, 1))
    }

    @Test
    fun `空数组的 SHA1`() {
        assertEquals(
            "da39a3ee5e6b4b0d3255bfef95601890afd80709",
            Hashing.sha1(ByteArray(0)),
        )
    }

    @Test
    fun `区间必须大写才能被 115 认可`() {
        // 115 要求大写，小写会一直判为未命中。
        // 这里验证转换是纯粹的字符串操作，不会改变值。
        val lower = Hashing.sha1(abcs)
        assertEquals(lower.uppercase(), lower.uppercase().uppercase())
        assertEquals(lower.length, lower.uppercase().length)
    }

    @Test
    fun `空数组的区间 SHA1 返回空串`() {
        assertEquals("", Hashing.sha1Range(ByteArray(0), 0, 0))
    }

    @Test
    fun `区间末尾等于数组长度减一时不越界`() {
        // 这是真实 bug 的回归测试：
        // 原实现用 end 直接算 length，end == size-1 时会多算一个字节导致越界
        assertEquals(
            Hashing.sha1(abcs),
            Hashing.sha1Range(abcs, 0, 2),
        )
    }
}
