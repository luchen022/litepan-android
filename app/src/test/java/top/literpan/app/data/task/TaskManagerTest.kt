package top.literpan.app.data.task

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务队列的状态流转验证。
 *
 * 重点：串行执行、进度上报、失败捕获、取消生效。
 */
class TaskManagerTest {

    private fun newManager() = TaskManager(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    private fun TaskManager.awaitFinished(
        taskId: String,
        timeoutMs: Long = 3000,
    ): TaskState = runBlocking {
        withTimeout(timeoutMs) {
            var result: TaskState? = null
            while (result == null) {
                val t = tasks.value.firstOrNull { it.id == taskId }
                if (t != null && t.isFinished) result = t else delay(20)
            }
            result!!
        }
    }

    @Test
    fun `任务成功后状态为 SUCCESS 且带回结果`() {
        val m = newManager()
        val id = m.start(TaskKind.SCAN, "扫描测试") { "完成，找到 3 个" }
        val done = m.awaitFinished(id)

        assertEquals(TaskStatus.SUCCESS, done.status)
        assertEquals("完成，找到 3 个", done.result)
        assertTrue("结束时间应被写入", done.finishedAt != null)
    }

    @Test
    fun `任务抛异常时状态为 FAILED 并记录错误`() {
        val m = newManager()
        val id = m.start(TaskKind.IMPORT, "入库测试") {
            throw IllegalStateException("网络错误")
        }
        val done = m.awaitFinished(id)

        assertEquals(TaskStatus.FAILED, done.status)
        assertEquals("网络错误", done.error)
    }

    @Test
    fun `进度上报能被记录`() {
        val m = newManager()
        val id = m.start(TaskKind.SCAN, "进度测试") {
            val reporter = this
            reporter.setTotal(10)
            reporter.progress(3, "处理第 3 个")
            delay(60)
            "ok"
        }
        val mid = runBlocking {
            delay(40)
            m.tasks.value.first { it.id == id }
        }
        assertEquals(10, mid.total)
        assertEquals(3, mid.current)
        assertEquals("处理第 3 个", mid.detail)
        m.awaitFinished(id)
    }

    @Test
    fun `进度比例计算正确`() {
        val t = TaskState(
            id = "x",
            kind = TaskKind.SCAN,
            title = "t",
            status = TaskStatus.RUNNING,
            current = 3,
            total = 10,
        )
        assertEquals(0.3f, t.progressFraction!!, 0.001f)
        assertEquals(null, t.copy(total = 0).progressFraction)
    }

    @Test
    fun `多个任务串行执行而不是并发`() = runBlocking {
        val m = newManager()
        val order = mutableListOf<String>()
        val lock = Any()

        fun record(s: String) = synchronized(lock) { order += s }

        val id1 = m.start(TaskKind.SCAN, "任务1") {
            record("1-start"); delay(80); record("1-end"); "1"
        }
        val id2 = m.start(TaskKind.SCAN, "任务2") {
            record("2-start"); delay(40); record("2-end"); "2"
        }

        m.awaitFinished(id1)
        m.awaitFinished(id2)

        // 串行：任务2 必须在任务1 结束后才开始
        assertEquals(listOf("1-start", "1-end", "2-start", "2-end"), order)
    }

    @Test
    fun `取消排队中的任务应变为 CANCELLED`() {
        val m = newManager()
        // 先占住 worker，让第二个任务排不上
        val slow = m.start(TaskKind.SCAN, "慢任务") { delay(200); "done" }
        val queued = m.start(TaskKind.SCAN, "排队任务") { "不该执行" }

        m.cancel(queued)
        val t = m.tasks.value.first { it.id == queued }
        assertEquals(TaskStatus.CANCELLED, t.status)

        m.awaitFinished(slow)
    }

    @Test
    fun `清除已完成任务后列表不再包含它们`() {
        val m = newManager()
        val id = m.start(TaskKind.SCAN, "临时任务") { "ok" }
        m.awaitFinished(id)
        m.clearFinished()
        assertTrue(m.tasks.value.none { it.id == id })
    }

    @Test
    fun `暂停后状态为 PAUSED，继续后回到 RUNNING 并完成`() = runBlocking {
        val m = newManager()
        val id = m.start(TaskKind.SCAN, "可暂停任务") {
            // 模拟长任务：每轮都过一个 checkpoint
            repeat(20) {
                checkpoint()
                delay(30)
            }
            "done"
        }
        delay(50)
        assertEquals(TaskStatus.RUNNING, m.tasks.value.first { it.id == id }.status)

        m.pause(id)
        assertEquals(TaskStatus.PAUSED, m.tasks.value.first { it.id == id }.status)

        // 暂停期间不应完成
        delay(120)
        assertEquals(TaskStatus.PAUSED, m.tasks.value.first { it.id == id }.status)

        m.resume(id)
        val done = m.awaitFinished(id)
        assertEquals(TaskStatus.SUCCESS, done.status)
    }

    @Test
    fun `失败任务可重试并最终成功`() = runBlocking {
        val m = newManager()
        var attempts = 0
        val id = m.start(TaskKind.SCAN, "会失败的任务") {
            attempts++
            if (attempts == 1) throw IllegalStateException("第一次失败")
            "第二次成功"
        }
        val first = m.awaitFinished(id)
        assertEquals(TaskStatus.FAILED, first.status)
        assertTrue("失败任务应可重试", first.retryable)

        m.retry(id)
        val second = m.awaitFinished(id)
        assertEquals(TaskStatus.SUCCESS, second.status)
        assertEquals("第二次成功", second.result)
    }

    @Test
    fun `排队中的任务不能被暂停`() {
        val m = newManager()
        val slow = m.start(TaskKind.SCAN, "慢") { delay(150); "ok" }
        val queued = m.start(TaskKind.SCAN, "排队") { "ok" }

        m.pause(queued)
        assertEquals(
            "排队中的任务暂停无效，仍是 QUEUED",
            TaskStatus.QUEUED,
            m.tasks.value.first { it.id == queued }.status,
        )
        runBlocking { m.awaitFinished(slow) }
    }

    @Test
    fun `remove 删除单条记录`() {
        val m = newManager()
        val id = m.start(TaskKind.SCAN, "t") { "ok" }
        m.awaitFinished(id)
        m.remove(id)
        assertTrue(m.tasks.value.none { it.id == id })
    }
}
