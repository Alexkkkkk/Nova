package com.nova.app.ai

import android.content.Context
import com.nova.app.RuntimeDiagnostics
import com.nova.app.ai.local.EngineType
import com.nova.app.ai.local.UnifiedEngine
import com.nova.app.ai.opt.InferenceProfile
import com.nova.app.ai.opt.MemoryMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicLong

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
    val backend: String? = null,
    val mtpEnabled: Boolean = false,
    val optimizationProfile: String = "SAFE_BASELINE",
    val pssKb: Long = 0,
    val backendFallbackReason: String? = null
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
    private val loadMutex = Mutex()
    /** Один native context не должен одновременно грузиться и генерировать. */
    private val operationMutex = Mutex()
    private val operationIds = AtomicLong(0)

    /** Запасной JNI-движок приложения (llama.cpp из app/src/main/cpp),
     *  используется, если библиотека Llamatik не поднялась. */
    private var fallbackEngine: LlamaCppEngine? = null

    /** Готов ли хоть один нативный рантайм. */
    fun isReady(): Boolean = engine.isReady || fallbackEngine != null

    /**
     * Serializes a model-file replacement with initialization and inference.
     * The caller may safely close/unlink a model only while this block holds the
     * same operation lock used by generation.
     */
    suspend fun <T> withModelReplacement(block: suspend () -> T): T =
        operationMutex.withLock {
            // Lock out generation/initialization, but do not retire the active
            // runtime yet. The caller stages and validates the replacement first,
            // then closes engines immediately before mutating a mapped model file.
            block()
        }

    suspend fun initialize(spec: ModelSpec, profile: InferenceProfile? = null) = operationMutex.withLock {
        val operationId = operationIds.incrementAndGet()
        RuntimeDiagnostics.mark(
            context,
            "initialize:enter",
            "operation=$operationId; profile=${profile?.let { "threads=${it.threads}/${it.prefillThreads},batch=${it.batch},context=${it.context}" } ?: "SAFE_BASELINE"}; current=${current?.id ?: "none"}; ready=${isReady()}",
            spec.fileName
        )
        loadMutex.withLock {
        if (profile == null && current == spec && isReady()) {
            RuntimeDiagnostics.mark(context, "initialize:reused", "operation=$operationId; requested model is already ready", spec.fileName)
            return@withLock
        }
        // Keep the currently working runtime alive until the replacement has
        // passed the memory preflight. A rejected replacement must not leave the
        // UI in Error while generation can still use the previous native model.
        withContext(Dispatchers.IO) {
        try {
            RuntimeDiagnostics.mark(context, "initialize:start", "starting model initialization", spec.fileName)
            _state.value = LocalAiState.Downloading(0f)
            val bundled = File(context.filesDir, "models/nova-model.gguf")
            // Релизный APK уже содержит Qwen2.5-1.5B Q4_K_M. Не скачиваем вторую копию
            // и не требуем интернет для первого запуска автономного слоя.
            val file = if (spec.id == "qwen25-15b-q4km" && ModelFileIntegrity.isBundledModel(bundled)) {
                RuntimeDiagnostics.mark(context, "initialize:model-ready", "using bundled GGUF", bundled.absolutePath)
                _state.value = LocalAiState.Downloading(1f)
                bundled
            } else if (manager.isDownloaded(spec)) {
                RuntimeDiagnostics.mark(context, "initialize:model-ready", "using downloaded model", manager.modelFile(spec).absolutePath)
                manager.modelFile(spec)
            } else {
                RuntimeDiagnostics.mark(context, "initialize:download", "downloading model", spec.fileName)
                manager.download(spec) { _state.value = LocalAiState.Downloading(it) }
            }

            val thermal = ThermalScheduler(context).current()
            val requestedContext = profile?.context ?: thermal.contextTokens
            val memoryFit = MemoryGuard.evaluate(context, spec, requestedContext)
            RuntimeDiagnostics.mark(
                context,
                "initialize:memory-check",
                memoryFit.diagnosticDetail(),
                file.absolutePath,
                memoryFit.selectedContext ?: requestedContext
            )
            val safeContext = memoryFit.selectedContext
                ?: error(
                    "Модель не помещается даже при context=128: " +
                        "safe=${memoryFit.availability.safeAvailableBytes / 1_000_000} МБ; " +
                        "нужно не менее ${memoryFit.minimumRequiredBytes / 1_000_000} МБ"
                )
            // Use the exact availability snapshot that selected safeContext;
            // do not take a second, potentially different system-memory sample.
            val memory = MemoryGuard.decide(
                memoryFit.availability.safeAvailableBytes,
                MemoryGuard.budget(spec, safeContext)
            )
            _state.value = LocalAiState.Initializing
            // Для LiteRT-LM бюджет считается по фактическому размеру файла: KV-кэш
            // и веса уже упакованы внутри .litertlm.
            if (spec.engine == EngineType.LLAMATIK && !memory.allow) error(memory.reason)

            // Keep both previously published runtimes alive until a candidate
            // backend has initialized successfully. UnifiedEngine performs its own
            // staged swap; the JNI fallback is retired only after the new backend commits.
            RuntimeDiagnostics.mark(context, "initialize:llamatik-load", "opening native model", file.absolutePath, safeContext)
            val ok = try {
                engine.loadFile(
                    file.absolutePath,
                    spec.toLocalSpec(),
                    // LiteRT-LM models should attempt GPU first; LiteRtEngine.load() falls back to CPU.
                    // GGUF/Llamatik ignores this flag and must use its own native backend policy.
                    useGpu = spec.engine == EngineType.LITERT,
                    contextTokensOverride = safeContext,
                    threadsOverride = profile?.threads ?: thermal.threads,
                    maxTokensOverride = thermal.maxTokens,
                    batchSizeOverride = profile?.batch ?: thermal.batchSize
                )
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                RuntimeDiagnostics.mark(
                    context,
                    "initialize:llamatik-exception",
                    error.message ?: error.javaClass.simpleName,
                    file.absolutePath,
                    safeContext
                )
                false
            }
            if (!ok && spec.engine == EngineType.LLAMATIK) {
                // Запасной путь: собственный JNI-движок приложения (llama.cpp из cpp/),
                // он не зависит от библиотеки Llamatik и уже собран в APK.
                val native = LlamaCppEngine(
                    modelPath = file.absolutePath,
                    threads = profile?.threads ?: thermal.threads,
                    contextTokens = safeContext,
                    batchSize = profile?.batch ?: thermal.batchSize,
                    maxTokens = thermal.maxTokens,
                    fallback = LocalAiEngine(),
                    prefillThreads = profile?.prefillThreads ?: thermal.prefillThreads
                )
                RuntimeDiagnostics.mark(context, "initialize:jni-load", engine.lastLoadError ?: "trying JNI fallback", file.absolutePath, safeContext)
                if (native.nativeAvailable && native.probe()) {
                    if (profile != null) {
                        val profileApplied = native.applyProfile(profile.copy(context = safeContext))
                        val memoryProfileApplied = profileApplied &&
                            native.applyMemoryProfile(profile.copy(context = safeContext))
                        if (!profileApplied || !memoryProfileApplied) {
                            val reason = native.lastFallbackReason ?: "JNI не применил optimization profile"
                            native.close()
                            error(reason)
                        }
                    }
                    // The JNI candidate is now ready; retire the previous
                    // UnifiedEngine runtime and any previous JNI fallback only now.
                    engine.close()
                    fallbackEngine?.close()
                    fallbackEngine = native
                    current = spec
                    val effectiveInference = thermal.copy(
                        threads = profile?.threads ?: thermal.threads,
                        prefillThreads = profile?.prefillThreads ?: thermal.prefillThreads,
                        batchSize = profile?.batch ?: thermal.batchSize,
                        contextTokens = safeContext
                    )
                    _snapshot.value = RuntimeSnapshot(
                        model = spec,
                        memory = memory,
                        inference = effectiveInference,
                        native = true,
                        backend = "llama.cpp (JNI)",
                        optimizationProfile = if (profile == null) "SAFE_BASELINE" else "MEMORY_SAVER",
                        pssKb = MemoryMetrics.currentPssKb(context)
                    )
                    _state.value = LocalAiState.Ready(spec)
                    RuntimeDiagnostics.mark(context, "ready:jni", "llama.cpp JNI ready; profile=${thermal.deviceProfile}; threads=${effectiveInference.threads}/${effectiveInference.prefillThreads}; batch=${effectiveInference.batchSize}", file.absolutePath, safeContext)
                    return@withContext
                }
                RuntimeDiagnostics.mark(context, "initialize:jni-failed", native.lastFallbackReason ?: "nativeInit failed", file.absolutePath, safeContext)
                native.close()
                error(engine.lastLoadError ?: "Рантайм не запустился: проверьте ABI, файл модели и свободную память")
            }
            if (!ok) {
                // A .litertlm file must never be sent to the GGUF-only JNI loader.
                error(engine.lastLoadError ?: "LiteRT backend не смог загрузить модель; GGUF fallback неприменим")
            }

            fallbackEngine?.close()
            fallbackEngine = null
            current = spec
            val effectiveInference = thermal.copy(
                threads = profile?.threads ?: thermal.threads,
                prefillThreads = profile?.prefillThreads ?: thermal.prefillThreads,
                batchSize = profile?.batch ?: thermal.batchSize,
                contextTokens = safeContext
            )
            val appliedProfile = when {
                profile == null -> "SAFE_BASELINE"
                engine.backendName.equals("Llamatik", ignoreCase = true) -> "CONTEXT_REDUCED_ONLY"
                else -> "MEMORY_SAVER"
            }
            _snapshot.value = RuntimeSnapshot(
                model = spec,
                memory = memory,
                inference = effectiveInference,
                native = true,
                backend = engine.backendName,
                mtpEnabled = engine.mtpEnabled,
                optimizationProfile = appliedProfile,
                backendFallbackReason = engine.backendFallbackReason,
                pssKb = MemoryMetrics.currentPssKb(context)
            )
            _state.value = LocalAiState.Ready(spec)
            RuntimeDiagnostics.mark(
                context,
                "ready:${engine.backendName ?: "native"}",
                "native runtime ready; profile=${thermal.deviceProfile}; optimizationProfile=$appliedProfile; threads=${effectiveInference.threads}; prefillThreadsActual=${if (engine.backendName.equals("Llamatik", ignoreCase = true)) "same-as-decode" else "backend-managed"}; batch=${effectiveInference.batchSize}; maxTokens=${effectiveInference.maxTokens}; context=${effectiveInference.contextTokens}; thermalStatus=${thermal.thermalStatus}; thermalHeadroom=${thermal.thermalHeadroom ?: "unavailable"}; mtpActive=${engine.mtpEnabled}; backendFallbackReason=${engine.backendFallbackReason ?: "none"}; kvCache=runtime-default; kvCacheTypes=not-exposed-by-llamatik-adapter; mmap=true; flashAttention=false",
                file.absolutePath,
                safeContext
            )
        } catch (t: Throwable) {
            val activeModel = current
            if (activeModel != null && isReady()) {
                // A failed memory preflight does not invalidate the already
                // loaded native runtime. Keep state/snapshot consistent with
                // the engine that generate() will continue to use.
                RuntimeDiagnostics.mark(
                    context,
                    "initialize:retained",
                    "replacement initialization failed; previous runtime remains ready: ${t.message ?: t.javaClass.simpleName}",
                    activeModel.fileName
                )
                _state.value = LocalAiState.Ready(activeModel)
            } else {
                RuntimeDiagnostics.mark(context, "initialize:failed", t.message ?: t.javaClass.simpleName, spec.fileName)
                _state.value = LocalAiState.Error(t.message ?: "Не удалось загрузить модель")
            }
            throw t
        }
        }
        }
    }

    /** Стриминг ответа по истории диалога. */
    fun generate(messages: List<Pair<String, String>>): Flow<String> {
        val operationId = operationIds.incrementAndGet()
        val enteredAt = System.currentTimeMillis()
        val fallback = fallbackEngine
        if (fallback != null) {
            val startedAt = System.currentTimeMillis()
            var emittedChars = 0
            var estimatedOutputTokens = 0
            val outputText = StringBuilder()
            var firstChunkAt: Long? = null
            RuntimeDiagnostics.mark(context, "generate:jni-start", "starting JNI token generation", current?.fileName ?: "")
            return guardedGeneration(operationId, enteredAt, fallback.generateStream(messages)
            .onEach {
                outputText.append(it)
                emittedChars += it.length
                if (firstChunkAt == null) {
                    firstChunkAt = System.currentTimeMillis()
                    RuntimeDiagnostics.mark(
                        context,
                        "generate:jni-first-chunk",
                        "first output chunk after ${firstChunkAt!! - startedAt}ms",
                        current?.fileName ?: ""
                    )
                }
            }
            .onCompletion { cause ->
                if (cause == null) {
                    estimatedOutputTokens = TokenEstimator.estimate(outputText.toString())
                    val completedAt = System.currentTimeMillis()
                    val firstMs = firstChunkAt?.minus(startedAt) ?: -1
                    val decodeMs = firstChunkAt?.let { completedAt - it } ?: 0L
                    val decodeTps = if (decodeMs > 0) {
                        "%.2f".format(java.util.Locale.US, estimatedOutputTokens * 1000.0 / decodeMs)
                    } else "n/a"
                    RuntimeDiagnostics.mark(
                        context,
                        "generate:jni-complete",
                        "JNI stream completed; chars=$emittedChars; estimatedOutputTokens=$estimatedOutputTokens; firstChunkMs=$firstMs; estimatedDecodeTps=$decodeTps; elapsedMs=${completedAt - startedAt}",
                        current?.fileName ?: ""
                    )
                }
            }
            .catch { error ->
                if (error !is kotlinx.coroutines.CancellationException) {
                    val reason = fallback.lastFallbackReason ?: error.message ?: error.javaClass.simpleName
                    RuntimeDiagnostics.mark(context, "generate:jni-failed", reason, current?.fileName ?: "")
                    // Do not report the failed JNI instance as ready or retry it on
                    // every subsequent message. ChatViewModel will show an explicit
                    // fallback notice and use its deterministic engine for this turn.
                    if (fallbackEngine === fallback) {
                        fallbackEngine = null
                        fallback.close()
                    }
                }
                throw error
            }
            .flowOn(Dispatchers.Default))
        }
        if (!engine.isReady) return flow { error("Локальная модель не инициализирована") }

        val backendName = engine.backendName ?: "native"
        val inference = _snapshot.value.inference
        val inferenceInfo = inference?.let {
                val prefillThreadsActual = when (backendName) {
                    "llama.cpp (JNI)" -> it.prefillThreads.toString()
                    "Llamatik" -> "same-as-decode"
                    else -> "backend-managed"
                }
                "profile=${it.deviceProfile}; threads=${it.threads}; prefillThreadsActual=$prefillThreadsActual; batch=${it.batchSize}; maxTokens=${it.maxTokens}; context=${it.contextTokens}; thermalStatus=${it.thermalStatus}; thermalHeadroom=${it.thermalHeadroom ?: "unavailable"}; mtpActive=${engine.mtpEnabled}; kvCache=backend-managed; continuationApiInvokedLastTurn=${engine.kvContinuationApiUsedLastTurn}; kvCacheTypes=not-exposed-by-llamatik-adapter; mmap=true; flashAttention=false"
        } ?: "inference settings unavailable"
        val backendKey = when {
            backendName.equals("Llamatik", ignoreCase = true) -> "llamatik"
            backendName.startsWith("LiteRT", ignoreCase = true) -> "litert"
            else -> "native"
        }
        var startedAt = 0L
        var emittedChars = 0
        var estimatedOutputTokens = 0
        val outputText = StringBuilder()
        var firstChunkAt: Long? = null
        return guardedGeneration(operationId, enteredAt, engine.streamChat(messages)
            .onStart {
                startedAt = System.currentTimeMillis()
                emittedChars = 0
                estimatedOutputTokens = 0
                firstChunkAt = null
                RuntimeDiagnostics.mark(
                    context,
                    "generate:$backendKey-start",
                    "starting token generation; backend=$backendName; $inferenceInfo",
                    current?.fileName ?: ""
                )
            }
            .onEach { chunk ->
                outputText.append(chunk)
                emittedChars += chunk.length
                if (firstChunkAt == null && chunk.isNotEmpty()) {
                    firstChunkAt = System.currentTimeMillis()
                    RuntimeDiagnostics.mark(
                        context,
                        "generate:$backendKey-first-chunk",
                        "first output chunk after ${firstChunkAt!! - startedAt}ms; backend=$backendName",
                        current?.fileName ?: ""
                    )
                }
            }
            .onCompletion { cause ->
                when {
                    cause == null && emittedChars > 0 -> {
                        estimatedOutputTokens = TokenEstimator.estimate(outputText.toString())
                        val completedAt = System.currentTimeMillis()
                        val firstMs = firstChunkAt?.minus(startedAt) ?: -1
                        val decodeMs = firstChunkAt?.let { completedAt - it } ?: 0L
                        val decodeTps = if (decodeMs > 0) {
                            "%.2f".format(java.util.Locale.US, estimatedOutputTokens * 1000.0 / decodeMs)
                        } else "n/a"
                        RuntimeDiagnostics.mark(
                            context,
                            "generate:$backendKey-complete",
                            "stream completed; backend=$backendName; kvContinuationApi=${engine.kvContinuationApiUsedLastTurn}; chars=$emittedChars; estimatedOutputTokens=$estimatedOutputTokens; firstChunkMs=$firstMs; estimatedDecodeTps=$decodeTps; elapsedMs=${completedAt - startedAt}",
                            current?.fileName ?: ""
                        )
                    }
                    cause == null -> RuntimeDiagnostics.mark(
                        context,
                        "generate:$backendKey-empty",
                        "stream completed without output; backend=$backendName",
                        current?.fileName ?: ""
                    )
                    cause is kotlinx.coroutines.CancellationException -> RuntimeDiagnostics.mark(
                        context,
                        "generate:$backendKey-cancelled",
                        "generation cancelled; backend=$backendName; chars=$emittedChars",
                        current?.fileName ?: ""
                    )
                    else -> RuntimeDiagnostics.mark(
                        context,
                        "generate:$backendKey-failed",
                        "${cause.javaClass.simpleName}: ${cause.message ?: "generation failed"}; backend=$backendName; chars=$emittedChars",
                        current?.fileName ?: ""
                    )
                }
            }
            .flowOn(Dispatchers.Default))
    }

    /** Удерживает mutex на всём холодном Flow и показывает время ожидания контекста. */
    private fun guardedGeneration(operationId: Long, enteredAt: Long, source: Flow<String>): Flow<String> = flow {
        val lockWaitStarted = System.currentTimeMillis()
        operationMutex.withLock {
            val waitedMs = System.currentTimeMillis() - lockWaitStarted
            RuntimeDiagnostics.mark(
                context,
                "generate:lock-acquired",
                "operation=$operationId; waitedMs=$waitedMs; sinceDispatchMs=${System.currentTimeMillis() - enteredAt}",
                current?.fileName ?: ""
            )
            emitAll(source)
            RuntimeDiagnostics.mark(
                context,
                "generate:lock-released",
                "operation=$operationId; elapsedMs=${System.currentTimeMillis() - enteredAt}",
                current?.fileName ?: ""
            )
        }
    }

    fun generateSync(messages: List<Pair<String, String>>): String {
        val fallback = fallbackEngine
        if (fallback != null) return fallback.generate(messages)
        return if (!engine.isReady) error("Локальная модель не инициализирована")
        else engine.streamChat(messages).blockingCollect()
    }

    fun currentModel(): ModelSpec? = current

    suspend fun applyMemorySaver(): Boolean {
        val spec = current ?: return false
        initialize(spec, InferenceProfile.MEMORY_SAVER)
        return isReady() && _snapshot.value.optimizationProfile in setOf("MEMORY_SAVER", "CONTEXT_REDUCED_ONLY")
    }

    override fun close() {
        engine.close()
        fallbackEngine?.close()
        fallbackEngine = null
        current = null
        _snapshot.value = RuntimeSnapshot()
        _state.value = LocalAiState.Idle
    }
}
