package top.literpan.app.data.task

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

/** 任务类型 */
enum class TaskKind(val label: String) {
    SCAN("扫描文件夹"),
    IMPORT("入库视频"),
    REFRESH_DIR("刷新目录"),
    REFRESH_RECURSIVE("递归刷新"),
}

enum class TaskStatus { QUEUED, RUNNING, PAUSED, SUCCESS, FAILED, CANCELLED }

/**
 * 一个后台任务的状态快照。
 *
 * total 为 0 表示进度未知（转菊花），否则按 current/total 显示进度条。
 */
data class TaskState(
    val id: String,
    val kind: TaskKind,
    val title: String,
    val status: TaskStatus,
    val current: Int = 0,
    val total: Int = 0,
    /** 一行细节：正在处理的文件名、已扫描目录数等 */
    val detail: String = "",
    val result: String = "",
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
    /** 失败是否可重试（重试需保留原始任务参数） */
    val retryable: Boolean = false,
) {
    val isFinished: Boolean
        get() = status == TaskStatus.SUCCESS ||
            status == TaskStatus.FAILED ||
            status == TaskStatus.CANCELLED

    val isActive: Boolean
        get() = status == TaskStatus.QUEUED ||
            status == TaskStatus.RUNNING ||
            status == TaskStatus.PAUSED

    val progressFraction: Float?
        get() = if (total > 0) (current.toFloat() / total).coerceIn(0f, 1f) else null
}

/** 任务内部用来上报进度、检查取消 */
class TaskReporter internal constructor(
    private val manager: TaskManager,
    private val taskId: String,
) {
    fun setTotal(total: Int) = manager.updateProgress(taskId, total = total)

    fun progress(current: Int, detail: String? = null) =
        manager.updateProgress(taskId, current = current, detail = detail)

    fun detail(text: String) = manager.updateProgress(taskId, detail = text)

    /** 在循环里调用：用户取消则抛出异常；任务暂停则在此挂起等待恢复 */
    suspend fun checkpoint() {
        manager.checkCancelled(taskId)
        manager.awaitResume(taskId)
    }

    /** 仅检查取消（不阻塞），用于不便挂起的位置 */
    fun checkCancelled() = manager.checkCancelled(taskId)
}

/**
 * 全局任务管理器。
 *
 * 设计要点：
 * - **串行执行**（并发度 1）：115 接口有节流与风控，并发请求只会更容易被限流，
 *   排队反而更快更稳。
 * - 任务脱离界面生命周期：切 Tab、退出面板都不影响后台继续跑。
 * - 支持取消：取消标记写入任务状态，worker 在每次循环检查并抛出取消异常。
 */
class TaskManager(
    private val scope: CoroutineScope,
    private val maxConcurrent: Int = 1,
) {
    private val _tasks = MutableStateFlow<List<TaskState>>(emptyList())
    val tasks: StateFlow<List<TaskState>> = _tasks.asStateFlow()

    private val _runningCount = MutableStateFlow(0)
    val runningCount: StateFlow<Int> = _runningCount.asStateFlow()

    private val queue = Channel<String>(Channel.UNLIMITED)
    private val pendingBlocks = mutableMapOf<String, suspend TaskReporter.() -> String>()
    private val cancelFlags = mutableSetOf<String>()
    /** 暂停中的任务 id 及其恢复信号 */
    private val pauseSignals = mutableMapOf<String, CompletableDeferred<Unit>>()
    /** 保存任务原始 block，供「失败重试」重新执行 */
    private val retryBlocks = mutableMapOf<String, suspend TaskReporter.() -> String>()
    private val jobs = mutableMapOf<String, Job>()
    private val lock = Any()

    init {
        repeat(maxConcurrent) {
            scope.launch { workerLoop() }
        }
    }

    /**
     * 提交一个任务。
     *
     * @param block 任务主体，拿 [TaskReporter] 上报进度；抛异常即视为失败
     * @return 任务 id
     */
    fun start(
        kind: TaskKind,
        title: String,
        block: suspend TaskReporter.() -> String,
    ): String {
        val id = UUID.randomUUID().toString()
        val task = TaskState(
            id = id,
            kind = kind,
            title = title,
            status = TaskStatus.QUEUED,
        )
        synchronized(lock) {
            _tasks.value = _tasks.value + task.copy(retryable = true)
            pendingBlocks[id] = block
            retryBlocks[id] = block
        }
        queue.trySend(id)
        return id
    }

    private suspend fun workerLoop() {
        for (id in queue) {
            val task = _tasks.value.firstOrNull { it.id == id } ?: continue
            if (task.status == TaskStatus.CANCELLED) continue
            val block = synchronized(lock) { pendingBlocks.remove(id) } ?: continue

            _runningCount.value = _runningCount.value + 1
            update(id) { it.copy(status = TaskStatus.RUNNING) }

            // 用 coroutineScope 内的子协程执行，使 cancel() 能通过 Job 打断
            val job = scope.launch {
                try {
                    val reporter = TaskReporter(this@TaskManager, id)
                    val result = block(reporter)
                    update(id) {
                        it.copy(
                            status = TaskStatus.SUCCESS,
                            result = result,
                            detail = "",
                            finishedAt = System.currentTimeMillis(),
                        )
                    }
                } catch (e: CancellationException) {
                    update(id) {
                        it.copy(
                            status = TaskStatus.CANCELLED,
                            result = "已取消",
                            finishedAt = System.currentTimeMillis(),
                        )
                    }
                    throw e
                } catch (e: Exception) {
                    update(id) {
                        it.copy(
                            status = TaskStatus.FAILED,
                            error = e.message ?: e.javaClass.simpleName,
                            finishedAt = System.currentTimeMillis(),
                        )
                    }
                } finally {
                    synchronized(lock) {
                        cancelFlags.remove(id)
                        pendingBlocks.remove(id)
                    }
                }
            }
            synchronized(lock) { jobs[id] = job }
            job.join()
            synchronized(lock) { jobs.remove(id) }
            _runningCount.value = (_runningCount.value - 1).coerceAtLeast(0)
        }
    }

    /** 暂停正在运行的任务。任务会在下一个 checkpoint 处挂起。 */
    fun pause(taskId: String) {
        synchronized(lock) {
            val t = _tasks.value.firstOrNull { it.id == taskId } ?: return
            // 只对正在运行的任务生效；排队中的任务等它跑起来再暂停
            if (t.status != TaskStatus.RUNNING) return
            pauseSignals[taskId] = CompletableDeferred()
        }
        update(taskId) { it.copy(status = TaskStatus.PAUSED, detail = "已暂停") }
    }

    /** 继续已暂停的任务 */
    fun resume(taskId: String) {
        val signal = synchronized(lock) { pauseSignals.remove(taskId) }
        signal?.complete(Unit)
        update(taskId) { t ->
            if (t.status == TaskStatus.PAUSED) {
                t.copy(status = TaskStatus.RUNNING, detail = "继续执行…")
            } else {
                t
            }
        }
    }

    /** 任务在 checkpoint 处等待恢复 */
    internal suspend fun awaitResume(taskId: String) {
        val signal = synchronized(lock) { pauseSignals[taskId] } ?: return
        signal.await()
    }

    /**
     * 重试失败/取消的任务。用原始 block 重新入队。
     */
    fun retry(taskId: String) {
        val block = synchronized(lock) { retryBlocks[taskId] } ?: return
        val t = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (!t.isFinished) return

        synchronized(lock) {
            cancelFlags.remove(taskId)
            pendingBlocks[taskId] = block
            _tasks.value = _tasks.value.map {
                if (it.id == taskId) {
                    it.copy(
                        status = TaskStatus.QUEUED,
                        current = 0,
                        total = 0,
                        detail = "",
                        result = "",
                        error = null,
                        finishedAt = null,
                    )
                } else it
            }
        }
        queue.trySend(taskId)
    }

    fun cancel(taskId: String) {
        val signal = synchronized(lock) {
            cancelFlags.add(taskId)
            pauseSignals.remove(taskId)
        }
        // 唤醒被暂停挂起的任务，让它有机会抛出取消
        signal?.cancel()
        jobs[taskId]?.cancel()
        update(taskId) { t ->
            if (t.status == TaskStatus.QUEUED) {
                t.copy(status = TaskStatus.CANCELLED, finishedAt = System.currentTimeMillis())
            } else {
                t
            }
        }
    }

    /** 取消所有未完成任务 */
    fun cancelAll() {
        _tasks.value.filter { !it.isFinished }.forEach { cancel(it.id) }
    }

    /** 移除一条已结束的任务记录 */
    fun remove(taskId: String) {
        synchronized(lock) {
            _tasks.value = _tasks.value.filterNot { it.id == taskId }
            retryBlocks.remove(taskId)
        }
    }

    fun clearFinished() {
        synchronized(lock) {
            val keep = _tasks.value.filterNot { it.isFinished }
            val removedIds = _tasks.value.filter { it.isFinished }.map { it.id }.toSet()
            removedIds.forEach { retryBlocks.remove(it) }
            _tasks.value = keep
        }
    }

    internal fun updateProgress(taskId: String, current: Int? = null, total: Int? = null, detail: String? = null) {
        update(taskId) { t ->
            t.copy(
                current = current ?: t.current,
                total = total ?: t.total,
                detail = detail ?: t.detail,
            )
        }
    }

    internal fun checkCancelled(taskId: String) {
        val cancelled = synchronized(lock) { taskId in cancelFlags }
        if (cancelled) throw CancellationException("任务已取消")
    }

    private fun update(taskId: String, transform: (TaskState) -> TaskState) {
        synchronized(lock) {
            _tasks.value = _tasks.value.map { if (it.id == taskId) transform(it) else it }
        }
    }
}
