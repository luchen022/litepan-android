package top.literpan.app.data.local

import android.content.Context
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * 凭证存储。access_token / refresh_token 必须加密，不能进普通 SharedPreferences。
 * 每个账号一份，key 用 accountId 前缀隔离。
 */
class CredentialStore(context: Context) {

    private val prefs by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "literpan_credentials",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun save(accountId: String, accessToken: String, refreshToken: String) {
        prefs.edit()
            .putString(keyAccess(accountId), accessToken)
            .putString(keyRefresh(accountId), refreshToken)
            .apply()
    }

    fun saveAccessToken(accountId: String, accessToken: String) {
        prefs.edit().putString(keyAccess(accountId), accessToken).apply()
    }

    fun accessToken(accountId: String): String? = prefs.getString(keyAccess(accountId), null)

    fun refreshToken(accountId: String): String? = prefs.getString(keyRefresh(accountId), null)

    fun hasCredentials(accountId: String): Boolean =
        !accessToken(accountId).isNullOrBlank() || !refreshToken(accountId).isNullOrBlank()

    fun clear(accountId: String) {
        prefs.edit()
            .remove(keyAccess(accountId))
            .remove(keyRefresh(accountId))
            .apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    private fun keyAccess(id: String) = "at_$id"
    private fun keyRefresh(id: String) = "rt_$id"

    companion object {
        private const val TAG = "CredentialStore"

        fun safeLogHasCredential(store: CredentialStore, accountId: String) {
            Log.d(TAG, "account=$accountId hasCredential=${store.hasCredentials(accountId)}")
        }
    }
}
