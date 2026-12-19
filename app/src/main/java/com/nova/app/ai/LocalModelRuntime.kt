package com.nova.app.ai

import android.content.Context
import com.nova.app.ai.local.EngineType
import com.nova.app.ai.local.UnifiedEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

sealed class LocalAiState {
    data object Idle : LocalAiState()
    data class Downloading(val progress: Float) : LocalAiState()
    data object Initializing : LocalAiState()
    data class Ready(val model: ModelSpec) : LocalAiState()
    data class Error(val message: String) : LocalAiState()
}

data class RuntimeSnapshot(
    val model: ModelSpec? = null,
    val memory: MemoryDecision? = null,
    val inference: InferenceParams? = null,
    /** Нативный рантайм реально поднялся (Llamatik или LiteRT-LM). */
    val native: Boolean = false,
    /** "LiteRT-LM (GPU)" / "LiteRT-LM (CPU)" / "Llamatik" / null. */
    val backend: String? = null
)

/**
 * Локальный AI-слой приложения.
 *
 * Рантаймы живут в модуле :ai-local:
 *  - LiteRT-LM (.litertlm) — GPU/NPU, если модель есть и бэкенд поднялся;
 *  - Llamatik (.gguf)      — llama.cpp с MTP и KV-сессиями;
 *  - LocalAiEngine         — детерминированный fallback без модели (в ChatViewModel).
 *
 * Загрузка моделей остаётся здесь: у app-версии ModelManager есть докачка по Range
 * и проверка свободного места, которых нет у простого загрузчика из :ai-local.
 */
class LocalModelRuntime(private val context: Context) : Closeable {
    private val manager = ModelManager(context)
    private val engine = UnifiedEngine(context, systemPrompt = NovaSystemPrompt.TEXT)
    private val _state = MutableStateFlow<LocalAiState>(LocalAiState.Idle)
    val state: StateFlow<LocalAiState> = _state.asStateFlow()
    private val _snapshot = MutableStateFlow(RuntimeSnapshot())
    val snapshot: StateFlow<RuntimeSnapshot> = _snapshot.asStateFlow()
    private var current: ModelSpec? = null

    /** Запасной JNI-движок приложения (llama.cpp из app/src/main/cpp),
     *  используется, если библиотека Llamatik не поднялась. */
    private var fallbackEngine: LlamaCppEngine? = null

    /** Готов ли хоть один нативный рантайм. */
    fun isReady(): Boolean = engine.isReady || fallbackEngine != null

    suspend fun initialize(spec: ModelSpec) = withContext(Dispatchers.IO) {
        try {
            _state.value = LocalAiState.Downloading(0f)
            val bundled = File(context.filesDir, "models/nova-model.gguf")
            // Релизный APK уже содержит Qwen2.5-1.5B Q4_K_M. Не скачиваем вторую копию
            // и не требуем интернет для первого запуска автономного слоя.
            val file = if (spec.id == "qwen25-15b-q4km" && bundled.isFile &&
                bundled.length() == spec.sizeBytes
            ) {
                _state.value = LocalAiState.Downloading(1f)
                bundled
            } else if (manager.isDownloaded(spec)) {
                manager.modelFile(spec)
            } else {
                manager.download(spec) { _state.value = LocalAiState.Downloading(it) }
            }

            val thermal = ThermalScheduler(context).current()
            val safeContext = MemoryGuard.fittingContext(context, spec, thermal.contextTokens)
                ?: error("Модель не помещается даже при context=128: выберите меньшую модель")
            val memory = MemoryGuard.decide(context, spec, safeContext)
            _state.value = LocalAiState.Initializing
            // Для LiteRT-LM бюджет считается по фактическому размеру файла: KV-кэш
            // и веса уже упакованы внутри .litertlm.
            if (spec.engine == EngineType.LLAMATIK && !memory.allow) error(memory.reason)

            val ok = engine.loadFile(
                file.absolutePath,
                spec.toLocalSpec(),
                useGpu = false,
                contextTokensOverride = safeContext
            )
            if (!ok) {
                // Запасной путь: собственный JNI-движок приложения (llama.cpp из cpp/),
                // он не зависит от библиотеки Llamatik и уже собран в APK.
                val native = LlamaCppEngine(
                    modelPath = file.absolutePath,
                    threads = thermal.threads,
                    contextTokens = safeContext,
                    maxTokens = thermal.maxTokens,
                    fallback = LocalAiEngine()
                )
                if (native.nativeAvailable) {
                    fallbackEngine = native
                    current = spec
                    _snapshot.value = RuntimeSnapshot(
                        model = spec,
                        memory = memory,
                        inference = thermal.copy(contextTokens = safeContext),
                        native = true,
                        backend = "llama.cpp (JNI)"
                    )
                    _state.value = LocalAiState.Ready(spec)
                    return@withContext
                }
                native.close()
                error(engine.lastLoadError ?: "Рантайм не запустился: проверьте ABI, файл модели и свободную память")
            }

            current = spec
            _snapshot.value = RuntimeSnapshot(
                model = spec,
                memory = memory,
                inference = thermal.copy(contextTokens = safeContext),
                native = true,
                backend = engine.backendName
            )
            _state.value = LocalAiState.Ready(spec)
        } catch (t: Throwable) {
            _state.value = LocalAiState.Error(t.message ?: "Не удалось загрузить модель")
            throw t
        }
    }

    /** Стриминг ответа по истории диалога. */
    fun generate(messages: List<Pair<String, String>>): Flow<String> {
        val fallback = fallbackEngine
        if (fallback != null) return flow { emit(fallback.generate(messages)) }.flowOn(Dispatchers.IO)
        return if (!engine.isReady) flow { error("Локальная модель не инициализирована") }
        else engine.streamChat(messages).flowOn(Dispatchers.Default)
    }

    fun generateSync(messages: List<Pair<String, String>>): String {
        val fallback = fallbackEngine
        if (fallback != null) return fallback.generate(messages)
        return if (!engine.isReady) error("Локальная модель не инициализирована")
        else engine.streamChat(messages).blockingCollect()
    }

    fun currentModel(): ModelSpec? = current

    override fun close() {
        engine.close()
        fallbackEngine?.close()
        fallbackEngine = null
        current = null
        _snapshot.value = RuntimeSnapshot()
        _state.value = LocalAiState.Idle
    }
}
