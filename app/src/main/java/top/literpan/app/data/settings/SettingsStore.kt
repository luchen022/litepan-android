package top.literpan.app.data.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "literpan_settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class PlayerMode { INTERNAL, EXTERNAL }

class SettingsStore(private val context: Context) {

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        when (prefs[KEY_THEME]) {
            "light" -> ThemeMode.LIGHT
            "dark" -> ThemeMode.DARK
            else -> ThemeMode.SYSTEM
        }
    }

    val playerMode: Flow<PlayerMode> = context.dataStore.data.map { prefs ->
        if (prefs[KEY_PLAYER] == "external") PlayerMode.EXTERNAL else PlayerMode.INTERNAL
    }

    val userAgent: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[KEY_UA] ?: DEFAULT_UA
    }

    val gridColumns: Flow<Int> = context.dataStore.data.map { prefs ->
        prefs[KEY_COLUMNS]?.toIntOrNull() ?: 3
    }

    /** 请求间隔（毫秒）。0 表示不限制 —— 但 115 有风控，不建议设太小。 */
    val requestIntervalMs: Flow<Long> = context.dataStore.data.map { prefs ->
        prefs[KEY_INTERVAL]?.toLongOrNull() ?: DEFAULT_INTERVAL_MS
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[KEY_THEME] = mode.name.lowercase() }
    }

    suspend fun setPlayerMode(mode: PlayerMode) {
        context.dataStore.edit { it[KEY_PLAYER] = mode.name.lowercase() }
    }

    suspend fun setUserAgent(ua: String) {
        context.dataStore.edit { it[KEY_UA] = ua.trim().ifBlank { DEFAULT_UA } }
    }

    suspend fun resetUserAgent() {
        context.dataStore.edit { it.remove(KEY_UA) }
    }

    suspend fun setGridColumns(columns: Int) {
        context.dataStore.edit { it[KEY_COLUMNS] = columns.coerceIn(2, 4).toString() }
    }

    suspend fun setRequestIntervalMs(ms: Long) {
        context.dataStore.edit {
            it[KEY_INTERVAL] = ms.coerceIn(0L, 5000L).toString()
        }
    }

    companion object {
        private val KEY_THEME = stringPreferencesKey("theme_mode")
        private val KEY_PLAYER = stringPreferencesKey("player_mode")
        private val KEY_UA = stringPreferencesKey("user_agent")
        private val KEY_COLUMNS = stringPreferencesKey("grid_columns")
        private val KEY_INTERVAL = stringPreferencesKey("request_interval_ms")

        /** 默认请求间隔，与 115 官方客户端接近，能避开大部分风控 */
        const val DEFAULT_INTERVAL_MS = 800L

        /**
         * 默认 UA。必须是浏览器 UA，不能用 ExoPlayer 默认 UA，
         * 否则 115 的直链接口会拒绝。downurl 请求与代理转发共用同一常量。
         */
        const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
