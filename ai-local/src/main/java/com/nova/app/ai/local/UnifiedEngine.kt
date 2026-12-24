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
    private var activePath: String? = null
    private var activeLlamatikParams: LoadParams? = null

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
    val continuationApiInvokedLastTurn: Boolean get() = llamatik?.lastGenerationInvokedContinuationApi == true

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
        if (!file.isFile || file.length() < 4L) {
            lastLoadError = "Файл модели отсутствует или слишком мал: $path"
            return false
        }

        return when (spec.engineType) {
            EngineType.LLAMATIK -> {
                if (!hasGgufHeader(file)) {
                    lastLoadError = "Файл не имеет заголовка GGUF: $path"
                    return false
                }
                val thermal = ThermalScheduler(context).current()
                val params = LoadParams(
                    contextLength = minOf(spec.contextLength, contextTokensOverride ?: thermal.contextTokens),
                    threads = threadsOverride ?: thermal.threads,
                    batchSize = batchSizeOverride ?: thermal.batchSize,
                    maxTokens = maxTokensOverride ?: thermal.maxTokens,
                    useMmap = true,
                    enableMtp = false
                )

                // LlamaBridge is process-global. A second GGUF cannot be staged next
                // to the active one, so replace sequentially and keep enough metadata
                // to reload the old model if the candidate fails.
                val replacingLlamatik = active?.engineType == EngineType.LLAMATIK && llamatik != null
                val previousSpec = active
                val previousPath = activePath
                val previousParams = activeLlamatikParams
                if (replacingLlamatik) {
                    llamatik?.close()
                    llamatik = null
                    active = null
                    activePath = null
                    activeLlamatikParams = null
                }

                suspend fun restorePrevious(reason: String): Boolean {
                    if (!replacingLlamatik || previousSpec == null ||
                        previousPath.isNullOrBlank() || previousParams == null) {
                        lastLoadError = reason
                        return false
                    }
                    val restored = LlamatikEngine()
                    if (restored.load(previousPath, previousParams)) {
                        llamatik = restored
                        active = previousSpec
                        activePath = previousPath
                        activeLlamatikParams = previousParams
                        lastLoadError = "$reason Предыдущая модель восстановлена."
                        return false
                    }
                    val restoreError = restored.lastError ?: "ошибка повторной инициализации"
                    restored.close()
                    lastLoadError = "$reason Не удалось восстановить предыдущую модель: $restoreError"
                    return false
                }

                val repack = MemoryGuard.decide(
                    context = context,
                    modelSizeBytes = file.length(),
                    kvBytes = spec.kvBytes(minOf(spec.contextLength, params.contextLength)),
                    quantIsRepackEligible = MemoryGuard.isRepackEligible(spec.quantName)
                )
                if (repack.requiredMb > repack.availableMb) {
                    val reason = "Недостаточно RAM для GGUF: требуется около ${repack.requiredMb} МБ, доступно ${repack.availableMb} МБ"
                    if (replacingLlamatik) restorePrevious(reason) else {
                        lastLoadError = reason
                        false
                    }
                    return false
                }

                val candidate = LlamatikEngine()
                if (candidate.load(path, params)) {
                    val previousLiteRt = litert
                    llamatik = candidate
                    litert = null
                    active = spec
                    activePath = path
                    activeLlamatikParams = params
                    previousLiteRt?.close()
                    true
                } else {
                    val reason = "Llamatik не смог загрузить GGUF: ${candidate.lastError ?: "нативная библиотека не загрузилась (ABI) или недостаточно RAM"}"
                    candidate.close()
                    if (replacingLlamatik) restorePrevious(reason) else {
                        lastLoadError = reason
                        false
                    }
                }
            }
            EngineType.LITERT -> {
                val engine = LiteRtEngine(systemPrompt)
                val ok = engine.load(path, useGpu = useGpu)
                if (ok) {
                    val previousLlamatik = llamatik
                    val previousLiteRt = litert
                    litert = engine
                    llamatik = null
                    active = spec
                    activePath = path
                    activeLlamatikParams = null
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

    private fun hasGgufHeader(file: File): Boolean = runCatching {
        file.inputStream().buffered().use { input ->
            input.read() == 'G'.code && input.read() == 'G'.code &&
                input.read() == 'U'.code && input.read() == 'F'.code
        }
    }.getOrDefault(false)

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
     *  - Llamatik использует generateContinueStream + встроенный GGUF chat template,
     *    чтобы переиспользовать общий KV-prefix между ходами.
     */
    fun streamChat(history: List<Pair<String, String>>): Flow<String> {
        val last = history.lastOrNull { it.first == "user" }?.second?.trim().orEmpty()
        if (last.isEmpty()) return flow { }
        val litertEngine = litert
        if (litertEngine != null) return litertEngine.stream(last)
        val llamatikEngine = llamatik ?: return flow { error("Движок не инициализирован") }
        return llamatikEngine.streamChat(history = history, system = systemPrompt)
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
        activePath = null
        activeLlamatikParams = null
    }
}
