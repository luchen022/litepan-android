package top.literpan.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import top.literpan.app.data.AccountRepository
import top.literpan.app.data.DirectoryRepository
import top.literpan.app.data.LibraryRepository
import top.literpan.app.data.local.AppDatabase
import top.literpan.app.data.local.CredentialStore
import top.literpan.app.data.player.PlaybackController
import top.literpan.app.data.remote.OAuthClient
import top.literpan.app.data.settings.SettingsStore
import top.literpan.app.data.task.LibraryTaskService
import top.literpan.app.data.task.TaskManager

class LiterpanApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // 尽早安装：release 包出事时靠这个记录日志
        top.literpan.app.data.CrashLogger.install(this)
        // ANR 兜底：系统因卡死杀进程时没有 exception，只能靠心跳检测留痕
        top.literpan.app.data.CrashLogger.installAnrWatchdog(this)
        container = AppContainer(this)
        // 启动时修复旧版本遗留的"伪空目录"，让它们下次进入自动重拉
        container.repairEmptyDirsOnStart()
    }
}

/** 手写依赖容器，避免引入额外的 DI 框架。 */
class AppContainer(app: Application) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 应用上下文。导出/导入等需要拼文件路径的地方用 */
    val appContext: android.content.Context = app.applicationContext

    val database: AppDatabase = AppDatabase.get(app)
    val credentialStore: CredentialStore = CredentialStore(app)
    val settingsStore: SettingsStore = SettingsStore(app)
    val oauthClient: OAuthClient = OAuthClient()

    /** 全局请求节流器，设置页可调整间隔 */
    val requestThrottle: top.literpan.app.data.remote.RequestThrottle =
        top.literpan.app.data.remote.RequestThrottle()
    val accountRepository: AccountRepository = AccountRepository(
        context = app,
        db = database,
        credentialStore = credentialStore,
        oauthClient = oauthClient,
        settings = settingsStore,
        throttle = requestThrottle,
    )
    val directoryRepository: DirectoryRepository = DirectoryRepository(database, accountRepository)
    val libraryRepository: LibraryRepository = LibraryRepository(app, database, accountRepository)
    val playbackController: PlaybackController = PlaybackController(accountRepository, libraryRepository)

    /** 配置与数据整包导入导出（不请求云端） */
    val backupService: top.literpan.app.data.backup.BackupService =
        top.literpan.app.data.backup.BackupService(app, credentialStore)

    /** 全局后台任务：排队执行、有进度、可取消 */
    val taskManager: TaskManager = TaskManager(appScope)

    val libraryTaskService: LibraryTaskService = LibraryTaskService(
        tasks = taskManager,
        dirRepo = directoryRepository,
        libraryRepo = libraryRepository,
        accounts = accountRepository,
    )

    fun repairEmptyDirsOnStart() {
        appScope.launch {
            runCatching { directoryRepository.repairEmptyDirs() }
            // 旧版本只认 NFO，只有海报的条目状态停在 none，这里一次性纠正
            runCatching { libraryRepository.repairMetaState() }
            // 旧数据迁移：把 actorsJson / metaJson 拆进关联表。
            // 必须排在 reparse 之前 —— 否则重解析会先写结构化数据，
            // 迁移器再跑就查不到 legacy JSON 了（虽然无害，但会白跑一趟）。
            runCatching { top.literpan.app.data.LegacyMetaMigrator(database).migrate() }
            // 本地已有 NFO 但结构化字段为空的，用新解析器重读一遍（无需重新下载）
            runCatching { libraryRepository.reparseLocalNfos() }
            // 把用户设置的请求间隔应用到节流器
            runCatching {
                settingsStore.requestIntervalMs.collect { ms ->
                    requestThrottle.minIntervalMs = ms
                }
            }
        }
    }
}
