package com.nova.app.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File

/**
 * Хранит настройки и API-ключ в EncryptedSharedPreferences (AES-256).
 * Ключ никогда не попадает в код, логи или репозиторий.
 */
class SettingsRepository private constructor(context: Context) {

    private val prefs = openPreferences(context)

    var baseUrl: String
        get() = prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
        set(value) = prefs.edit().putString(KEY_BASE_URL, value).apply()

    var model: String
        get() = prefs.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(value) = prefs.edit().putString(KEY_MODEL, value).apply()

    var apiKey: String
        get() = prefs.getString(KEY_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_API_KEY, value).apply()

    val hasApiKey: Boolean get() = apiKey.isNotBlank()

    /** Fine-grained GitHub token; stored only in EncryptedSharedPreferences. */
    var githubToken: String
        get() = prefs.getString(KEY_GITHUB_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GITHUB_TOKEN, value).apply()

    var githubLogin: String
        get() = prefs.getString(KEY_GITHUB_LOGIN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GITHUB_LOGIN, value).apply()

    val hasGitHubToken: Boolean get() = githubToken.isNotBlank()

    fun clearGitHubCredentials() {
        prefs.edit()
            .remove(KEY_GITHUB_TOKEN)
            .remove(KEY_GITHUB_LOGIN)
            .apply()
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.deepseek.com/v1"
        const val DEFAULT_MODEL = "deepseek-chat"

        private const val KEY_BASE_URL = "base_url"
        private const val KEY_MODEL = "model"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_GITHUB_TOKEN = "github_token"
        private const val KEY_GITHUB_LOGIN = "github_login"

        @Volatile
        private var instance: SettingsRepository? = null

        private fun openPreferences(context: Context) = try {
            createPreferences(context)
        } catch (_: Exception) {
            // Android Keystore data can become unreadable after an OS restore or
            // key invalidation. Reset only encrypted settings so the UI can start;
            // the Room database with chat history is intentionally left untouched.
            val sharedPrefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
            sharedPrefsDir.listFiles()
                ?.filter { it.name.startsWith("nova_settings") }
                ?.forEach { it.delete() }
            createPreferences(context)
        }

        private fun createPreferences(context: Context) = EncryptedSharedPreferences.create(
            context,
            "nova_settings",
            MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
    }
}
