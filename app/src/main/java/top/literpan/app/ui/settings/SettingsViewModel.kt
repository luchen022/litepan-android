package top.literpan.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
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
}
