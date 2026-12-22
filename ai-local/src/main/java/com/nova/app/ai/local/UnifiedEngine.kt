package com.nova.app.ai.local

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.Closeable
import java.io.File

/**
 * Фасад над двумя рантаймами: LiteRT-LM (.litertlm) и Llamatik (.gguf).
 * Ровно одна модель активна: оба рантайма держат нативные аллокации.
 */
class UnifiedEngine(
    private val context: Context,
    private val systemPrompt: String = "Ты — Nova, локальный ассистент. Отвечай кратко и по делу."
) : Closeable {

    private var llamatik: LlamatikEngine? = null
    private var litert: LiteRtEngine? = null
    private var active: ModelSpec? = null

    /** Последняя причина отказа загрузки, пригодная для UI и CrashReporter. */
    var lastLoadError: String? = null
        private set

    val current: ModelSpec? get() = active

    /** Что реально крутится: "LiteRT-LM (GPU)", "LiteRT-LM (CPU)", "Llamatik", null. */
    val backendName: String?
        get() = when {
            litert != null -> if (litert!!.usingGpu) "LiteRT-LM (GPU)" else "LiteRT-LM (CPU)"
            llamatik != null -> "Llamatik"
            else -> null
        }

    /** GPU→CPU fallback reason for diagnostics; null when the requested backend stayed active. */
    val backendFallbackReason: String? get() = litert?.fallbackReason

    val mtpEnabled: Boolean get() = llamatik?.mtpEnabled == true

    /** Загружает модель из каталога приложения (filesDir/models/<fileName>). */
    suspend fun load(spec: ModelSpec, useGpu: Boolean = true): Boolean {
        val file = ModelManager(context).modelFile(spec)
        if (!file.isFile) {
            lastLoadError = "Файл модели не найден: ${file.absolutePath}"
            return false
        }
        return loadFile(file.absolutePath, spec, useGpu)
    }

    /** Загружает модель по абсолютному пути (в том числе импортированный GGUF). */
    suspend fun loadFile(
        path: String,
        spec: ModelSpec,
        useGpu: Boolean = true,
        contextTokensOverride: Int? = null,
        threadsOverride: Int? = null,
        maxTokensOverride: Int? = null,
        batchSizeOverride: Int? = null
    ): Boolean {
        lastLoadError = null
        val file = File(path)
        if (!file.isFile) {
            lastLoadError = "Файл модели не найден: $path"
            return false
        }
        if (active?.engineType == EngineType.LLAMATIK && spec.engineType == EngineType.LLAMATIK) {
            // LlamaBridge is a process-global singleton, so staging a second GGUF
            // instance would mutate the currently running model before commit.
            // Reject instead of risking loss of the active model on a bad replacement.
            lastLoadError = "Безопасная замена GGUF пока недоступна: активный Llamatik использует общий native bridge. Текущая модель сохранена."
            return false
        }

        return when (spec.engineType) {
            EngineType.LLAMATIK -> {
                val thermal = ThermalScheduler(context).current()
                val contextTokens = contextTokensOverride ?: thermal.contextTokens
                val repack = MemoryGuard.decide(
                    context = context,
                    modelSizeBytes = file.length(),
                    kvBytes = spec.kvBytes(minOf(spec.contextLength, contextTokens)),
                    quantIsRepackEligible = MemoryGuard.isRepackEligible(spec.quantName)
                )
                if (repack.requiredMb > repack.availableMb) {
                    lastLoadError = "Недостаточно RAM для GGUF: требуется около ${repack.requiredMb} МБ, доступно ${repack.availableMb} МБ"
                    return false
                }
                val engine = LlamatikEngine()
                val ok = engine.load(
                    modelPath = path,
                    params = LoadParams(
                        contextLength = minOf(spec.contextLength, contextTokens),
                        threads = threadsOverride ?: thermal.threads,
                        batchSize = batchSizeOverride ?: thermal.batchSize,
                        maxTokens = maxTokensOverride ?: thermal.maxTokens,
                        // repack удваивает mmap-образ — при нехватке памяти отключаем.
                        useMmap = true,
                        // Keep MTP out of the baseline. Its effect must be measured
                        // independently from the memory/repack decision.
                        enableMtp = false
                    )
                )
                if (ok) {
                    // Commit the candidate only after it is fully initialized.
                    // Keep the previous runtime alive if validation or loading fails.
                    val previousLlamatik = llamatik
                    val previousLiteRt = litert
                    llamatik = engine
                    litert = null
                    active = spec
                    previousLlamatik?.close()
                    previousLiteRt?.close()
                } else {
                    lastLoadError = "Llamatik не смог загрузить GGUF: ${engine.lastError ?: "нативная библиотека не загрузилась (ABI) или недостаточно RAM"}"
                    engine.close()
                }
                ok
            }
            EngineType.LITERT -> {
                val engine = LiteRtEngine(systemPrompt)
                val ok = engine.load(path, useGpu = useGpu)
                if (ok) {
                    // Swap only after GPU/CPU initialization has completed.
                    val previousLlamatik = llamatik
                    val previousLiteRt = litert
                    litert = engine
                    llamatik = null
                    active = spec
                    previousLlamatik?.close()
                    previousLiteRt?.close()
                } else {
                    lastLoadError = "LiteRT-LM не смог открыть модель: GPU и CPU backend недоступны или не хватает RAM"
                    engine.close()
                }
                ok
            }
        }
    }

    fun stream(userPrompt: String, contextBlock: String = ""): Flow<String> {
        val spec = active ?: return flow { error("Движок не инициализирован") }
        return when (spec.engineType) {
            EngineType.LLAMATIK -> (llamatik ?: error("Llamatik не инициализирован"))
                .stream(system = systemPrompt, context = contextBlock, user = userPrompt)
            EngineType.LITERT -> (litert ?: error("LiteRT-LM не инициализирован")).stream(userPrompt)
        }
    }

    val isReady: Boolean get() = active != null

    /**
     * Стриминг по истории диалога.
     *  - LiteRT-LM ведёт контекст сам (Conversation), поэтому передаём только реплику;
     *  - Llamatik stateless, поэтому предыдущие реплики уходят в contextBlock.
     */
    fun streamChat(history: List<Pair<String, String>>): Flow<String> {
        val last = history.lastOrNull { it.first == "user" }?.second?.trim().orEmpty()
        if (last.isEmpty()) return flow { }
        val litertEngine = litert
        if (litertEngine != null) return litertEngine.stream(last)
        val llamatikEngine = llamatik ?: return flow { error("Движок не инициализирован") }
        val context = history.dropLast(1)
            .filter { it.second.isNotBlank() }
            .joinToString(separator = "\n") { (role, text) -> "$role: ${text.trim()}" }
        return llamatikEngine.stream(system = systemPrompt, context = context, user = last)
    }

    fun embed(text: String): FloatArray? = llamatik?.embed(text)

    fun resetSession(): Boolean = llamatik?.resetSession() ?: false
    fun saveSession(path: String): Boolean = llamatik?.saveSession(path) ?: false
    fun loadSession(path: String): Boolean = llamatik?.loadSession(path) ?: false

    override fun close() = closeActive()

    private fun closeActive() {
        llamatik?.close(); llamatik = null
        litert?.close(); litert = null
        active = null
    }
}
