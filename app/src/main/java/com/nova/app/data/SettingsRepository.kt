package com.nova.app.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File

/**
 * Хранит только локальные настройки и GitHub-учётные данные в
 * EncryptedSharedPreferences (AES-256).
 */
class SettingsRepository private constructor(context: Context) {

    private val prefs = openPreferences(context).also {
        // Миграция после удаления внешних AI-провайдеров: старые значения
        // не должны оставаться даже в зашифрованном хранилище.
        it.edit()
            .remove("base_url")
            .remove("model")
            .remove("api_key")
            .apply()
    }

    /** Путь к импортированной пользователем локальной модели GGUF. */
    var localModelPath: String
        get() = prefs.getString(KEY_LOCAL_MODEL_PATH, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LOCAL_MODEL_PATH, value).apply()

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
        private const val KEY_LOCAL_MODEL_PATH = "local_model_path"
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
