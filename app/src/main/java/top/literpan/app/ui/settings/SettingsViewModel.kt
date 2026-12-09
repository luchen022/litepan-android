package top.literpan.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.literpan.app.data.backup.BackupService
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import top.literpan.app.AppContainer
import top.literpan.app.data.AccountRepository
import top.literpan.app.data.DirStats
import top.literpan.app.data.local.AccountEntity
import top.literpan.app.data.local.LibraryEntity
import top.literpan.app.data.settings.PlayerMode
import top.literpan.app.data.settings.SettingsStore
import top.literpan.app.data.settings.ThemeMode

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    private val appContext: android.content.Context = container.appContext

    private val accounts: AccountRepository = container.accountRepository
    private val settings: SettingsStore = container.settingsStore
    private val dirRepo = container.directoryRepository
    private val libRepo = container.libraryRepository

    val accountList: StateFlow<List<AccountEntity>> =
        accounts.observeAccounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val libraryList: StateFlow<List<LibraryEntity>> =
        libRepo.observeLibraries().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val themeMode: StateFlow<ThemeMode> =
        settings.themeMode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.SYSTEM)

    val playerMode: StateFlow<PlayerMode> =
        settings.playerMode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlayerMode.INTERNAL)

    /** 请求间隔（毫秒） */
    val requestIntervalMs: StateFlow<Long> =
        settings.requestIntervalMs.stateIn(
            viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsStore.DEFAULT_INTERVAL_MS
        )

    val userAgent: StateFlow<String> =
        settings.userAgent.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsStore.DEFAULT_UA)

    private val _perAccountStats = MutableStateFlow<Map<String, DirStats>>(emptyMap())
    val perAccountStats: StateFlow<Map<String, DirStats>> = _perAccountStats.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init {
        refreshStats()
    }

    fun refreshStats() {
        viewModelScope.launch {
            val map = mutableMapOf<String, DirStats>()
            accounts.accounts().forEach { acc ->
                map[acc.id] = dirRepo.stats(acc.id)
            }
            _perAccountStats.value = map
        }
    }

    fun setTheme(mode: ThemeMode) {
        viewModelScope.launch { settings.setThemeMode(mode) }
    }

    /** 设置请求间隔并立即作用到节流器 */
    fun setRequestInterval(ms: Long) {
        viewModelScope.launch {
            settings.setRequestIntervalMs(ms)
            container.requestThrottle.minIntervalMs = ms
            _message.value = if (ms <= 0L) {
                "已关闭请求间隔（不推荐，容易被 115 限流）"
            } else {
                "请求间隔已设为 ${ms}ms"
            }
        }
    }

    fun setPlayerMode(mode: PlayerMode) {
        viewModelScope.launch { settings.setPlayerMode(mode) }
    }

    fun resetUserAgent() {
        viewModelScope.launch {
            settings.resetUserAgent()
            _message.value = "已恢复默认 UA"
        }
    }

    fun setDefaultAccount(accountId: String) {
        viewModelScope.launch {
            accounts.setDefault(accountId)
            _message.value = "已设为默认账号"
        }
    }

    fun deleteAccount(accountId: String) {
        viewModelScope.launch {
            _busy.value = true
            accounts.deleteAccount(accountId)
            refreshStats()
            _busy.value = false
            _message.value = "账号已删除"
        }
    }

    fun clearDirData(accountId: String) {
        viewModelScope.launch {
            _busy.value = true
            dirRepo.clearByAccount(accountId)
            refreshStats()
            _busy.value = false
            _message.value = "该账号的目录数据已清空"
        }
    }

    fun deleteLibrary(libraryId: String) {
        viewModelScope.launch {
            _busy.value = true
            libRepo.deleteLibrary(libraryId)
            _busy.value = false
            _message.value = "影视库已删除"
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    /** OAuth 授权成功后建账号 */
    fun onOAuthSuccess(accessToken: String, refreshToken: String, name: String) {
        viewModelScope.launch {
            _busy.value = true
            runCatching {
                accounts.createAccount(
                    name = name.ifBlank { "115 账号" },
                    tokens = top.literpan.app.data.remote.OAuthTokens(accessToken, refreshToken),
                )
            }.onSuccess {
                refreshStats()
                _message.value = "账号已添加"
            }.onFailure {
                _message.value = "添加账号失败：${it.message}"
            }
            _busy.value = false
        }
    }

    // ---------------------------------------------------------------- 备份

    /**
     * 导出到用户选定的位置。
     *
     * SAF 给的是 URI，BackupService 要操作文件，所以先写到缓存目录再拷过去。
     * 顺便也就避开了「直接往 DocumentProvider 写 zip 流」的兼容性问题。
     */
    suspend fun exportBackup(
        targetUri: android.net.Uri,
        includeCredentials: Boolean,
    ): String = withContext(Dispatchers.IO) {
        val temp = java.io.File(appContext.cacheDir, "literpan_export.zip")
        runCatching { temp.delete() }

        val accounts = accountList.value.map { it.id to it.displayName }
        val result = container.backupService.export(
            targetZip = temp,
            accounts = accounts,
            includeCredentials = includeCredentials,
        )

        when (result) {
            is BackupService.ExportResult.Failure -> "导出失败：${result.reason}"

            is BackupService.ExportResult.Success -> {
                val copied = runCatching {
                    appContext.contentResolver.openOutputStream(targetUri)?.use { out ->
                        temp.inputStream().use { it.copyTo(out) }
                    } != null
                }.getOrDefault(false)
                runCatching { temp.delete() }

                if (copied) {
                    "已导出：${result.entryCount} 个条目、${result.fileCount} 个文件" +
                        "、${result.accountCount} 个账号"
                } else {
                    "导出失败：无法写入所选位置"
                }
            }
        }
    }

    /**
     * 从备份恢复。
     *
     * **会覆盖现有数据**，调用方必须先让用户确认。
     * 恢复后必须重启 App —— 容器里的仓库都持有已关闭的数据库引用。
     */
    suspend fun importBackup(
        sourceUri: android.net.Uri,
        includeCredentials: Boolean,
    ): String = withContext(Dispatchers.IO) {
        val temp = java.io.File(appContext.cacheDir, "literpan_import.zip")
        runCatching { temp.delete() }

        val downloaded = runCatching {
            appContext.contentResolver.openInputStream(sourceUri)?.use { input ->
                temp.outputStream().use { input.copyTo(it) }
            } != null
        }.getOrDefault(false)

        if (!downloaded) {
            return@withContext "导入失败：读不到所选文件"
        }

        val result = container.backupService.import(temp, includeCredentials)
        runCatching { temp.delete() }

        when (result) {
            is BackupService.ImportResult.Failure -> "导入失败：${result.reason}"
            is BackupService.ImportResult.Success ->
                "已恢复 ${result.entryCount} 个条目、${result.fileCount} 个文件。" +
                    "请退出并重新打开 App 以生效"
        }
    }
}
