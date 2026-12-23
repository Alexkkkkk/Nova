package com.nova.app.ai

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Local-only orchestration layers. These layers never send chat data to an AI provider.
 * They coordinate deterministic maintenance around the on-device model and memory.
 */
enum class AiLayerKind(val title: String) {
    UPDATE("Обновления"),
    OPTIMIZATION("Оптимизация"),
    SYNCHRONIZATION("Синхронизация"),
    MODEL_RUNTIME("Локальная модель"),
    HEALTH_CHECK("Проверка работоспособности")
}

data class AiLayerStatus(
    val kind: AiLayerKind,
    val enabled: Boolean = true,
    val status: String = "готов",
    val detail: String = ""
)

class AiLayerCoordinator(context: Context) {
    private val app = context.applicationContext
    private val syncDir = File(app.filesDir, "ai-sync")
    private val _states = MutableStateFlow(initialStates())
    val states: StateFlow<List<AiLayerStatus>> = _states.asStateFlow()

    fun markUpdate(status: String, detail: String = "") = set(AiLayerKind.UPDATE, status, detail)

    fun optimize(): InferenceParams {
        val params = ThermalScheduler(app).current()
        set(
            AiLayerKind.OPTIMIZATION,
            "активен",
            "${params.threads} потоков · context ${params.contextTokens} · до ${params.maxTokens} токенов"
        )
        return params
    }

    fun synchronizeLocalState() {
        syncDir.mkdirs()
        File(syncDir, "state.txt").writeText(
            "version=1\nupdatedAt=${System.currentTimeMillis()}\n",
            Charsets.UTF_8
        )
        set(AiLayerKind.SYNCHRONIZATION, "синхронизирован", "локальный manifest сохранён")
    }

    fun refreshModelStatus(hasModel: Boolean) {
        set(
            AiLayerKind.MODEL_RUNTIME,
            if (hasModel) "готова" else "не запущена",
            if (hasModel) "нативный runtime загрузил модель" else "генерация недоступна: нативная модель не загружена"
        )
    }

    fun runHealthCheck(modelPath: String, runtimeReady: Boolean): Boolean {
        val model = File(modelPath)
        val modelValid = model.isFile && model.length() > 1_048_576L && when (model.extension.lowercase()) {
            "gguf" -> runCatching {
                model.inputStream().use { input ->
                    val magic = ByteArray(4)
                    input.read(magic) == 4 && magic.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))
                }
            }.getOrDefault(false)
            // LiteRT-LM containers do not use the GGUF magic. Their successful
            // native load is checked independently by the runtimeReady condition.
            "litertlm" -> true
            else -> false
        }
        val storageReady = app.filesDir.isDirectory && app.filesDir.usableSpace > 100L * 1024L * 1024L
        val syncReady = syncDir.isDirectory || syncDir.mkdirs()
        val checks = listOf(
            "model" to modelValid,
            "runtime" to runtimeReady,
            "storage" to storageReady,
            "sync" to syncReady,
        )
        val failed = checks.filterNot { it.second }.map { it.first }
        val passed = failed.isEmpty()
        set(
            AiLayerKind.HEALTH_CHECK,
            if (passed) "исправно" else "требует внимания",
            if (passed) "4/4 системные проверки пройдены" else "не пройдено: ${failed.joinToString() }"
        )
        return passed
    }

    private fun set(kind: AiLayerKind, status: String, detail: String) {
        _states.value = _states.value.map {
            if (it.kind == kind) it.copy(status = status, detail = detail) else it
        }
    }

    private fun initialStates(): List<AiLayerStatus> = AiLayerKind.entries.map { kind ->
        AiLayerStatus(kind = kind, detail = when (kind) {
            AiLayerKind.UPDATE -> "проверка GitHub Releases по запросу пользователя"
            AiLayerKind.OPTIMIZATION -> "память, температура и потоки устройства"
            AiLayerKind.SYNCHRONIZATION -> "локальное состояние без отправки чатов"
            AiLayerKind.MODEL_RUNTIME -> "фактическое состояние нативной модели"
            AiLayerKind.HEALTH_CHECK -> "модель, runtime, память и хранилище"
        })
    }
}
