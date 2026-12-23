package com.nova.app.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File

/** Persisted privacy-first policy for autonomous learning. */
data class SelfDevelopmentSettings(
    val requireWifi: Boolean = true,
    val trustedSourcesOnly: Boolean = true,
    val automaticTraining: Boolean = true,
    val backgroundOnlyWhileCharging: Boolean = true,
    val requireApprovalForPersonalDataAndCode: Boolean = true
)

/**
 * Хранит только локальные настройки и GitHub/AI-учётные данные в
 * EncryptedSharedPreferences (AES-256).
 */
class SettingsRepository private constructor(context: Context) {

    private val prefs = openPreferences(context).also {
        // Удаляем ключи старого удалённого API, но не трогаем новый namespaced
        // cloud_teacher_* формат. Это предотвращает случайное восстановление
        // прежней конфигурации без явного повторного согласия пользователя.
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

    /** Cloud keys are isolated by provider ID and encrypted at rest. */
    fun cloudTeacherApiKey(providerId: String): String {
        require(providerId in CLOUD_PROVIDER_IDS) { "Неизвестный AI-провайдер" }
        return prefs.getString("$KEY_CLOUD_TEACHER_PREFIX$providerId", "") ?: ""
    }

    fun setCloudTeacherApiKey(providerId: String, apiKey: String) {
        require(providerId in CLOUD_PROVIDER_IDS) { "Неизвестный AI-провайдер" }
        require(apiKey.length <= 512) { "API-ключ слишком длинный" }
        prefs.edit().putString("$KEY_CLOUD_TEACHER_PREFIX$providerId", apiKey.trim()).apply()
    }

    fun clearCloudTeacherApiKey(providerId: String) {
        require(providerId in CLOUD_PROVIDER_IDS) { "Неизвестный AI-провайдер" }
        prefs.edit().remove("$KEY_CLOUD_TEACHER_PREFIX$providerId").apply()
    }

    fun hasCloudTeacherApiKey(providerId: String): Boolean =
        cloudTeacherApiKey(providerId).isNotBlank()

    var selfDevelopmentSettings: SelfDevelopmentSettings
        get() = SelfDevelopmentSettings(
            requireWifi = prefs.getBoolean("selfdev_require_wifi", true),
            trustedSourcesOnly = prefs.getBoolean("selfdev_trusted_sources", true),
            automaticTraining = prefs.getBoolean("selfdev_auto_training", true),
            backgroundOnlyWhileCharging = prefs.getBoolean("selfdev_charging_only", true),
            requireApprovalForPersonalDataAndCode = prefs.getBoolean("selfdev_require_approval", true)
        )
        set(value) {
            prefs.edit()
                .putBoolean("selfdev_require_wifi", value.requireWifi)
                .putBoolean("selfdev_trusted_sources", value.trustedSourcesOnly)
                .putBoolean("selfdev_auto_training", value.automaticTraining)
                .putBoolean("selfdev_charging_only", value.backgroundOnlyWhileCharging)
                .putBoolean("selfdev_require_approval", value.requireApprovalForPersonalDataAndCode)
                .apply()
        }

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
        private const val KEY_CLOUD_TEACHER_PREFIX = "cloud_teacher_api_key_"
        private val CLOUD_PROVIDER_IDS = setOf(
            "openai", "gemini", "anthropic", "deepseek", "qwen", "grok", "mistral"
        )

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
