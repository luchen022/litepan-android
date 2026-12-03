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
        container = AppContainer(this)
        // 启动时修复旧版本遗留的"伪空目录"，让它们下次进入自动重拉
        container.repairEmptyDirsOnStart()
    }
}

/** 手写依赖容器，避免引入额外的 DI 框架。 */
class AppContainer(app: Application) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: AppDatabase = AppDatabase.get(app)
    val credentialStore: CredentialStore = CredentialStore(app)
    val settingsStore: SettingsStore = SettingsStore(app)
    val oauthClient: OAuthClient = OAuthClient()
    val accountRepository: AccountRepository = AccountRepository(
        context = app,
        db = database,
        credentialStore = credentialStore,
        oauthClient = oauthClient,
        settings = settingsStore,
    )
    val directoryRepository: DirectoryRepository = DirectoryRepository(database, accountRepository)
    val libraryRepository: LibraryRepository = LibraryRepository(app, database, accountRepository)
    val playbackController: PlaybackController = PlaybackController(accountRepository, libraryRepository)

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
        }
    }
}
