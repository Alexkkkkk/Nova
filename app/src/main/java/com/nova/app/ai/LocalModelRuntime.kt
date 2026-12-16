package com.nova.app.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.Closeable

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
    val native: Boolean = false
)

class LocalModelRuntime(private val context: Context) : Closeable {
    private val manager = ModelManager(context)
    private val _state = MutableStateFlow<LocalAiState>(LocalAiState.Idle)
    val state: StateFlow<LocalAiState> = _state.asStateFlow()
    private val _snapshot = MutableStateFlow(RuntimeSnapshot())
    val snapshot: StateFlow<RuntimeSnapshot> = _snapshot.asStateFlow()
    private var engine: LlamaCppEngine? = null
    private var current: ModelSpec? = null

    suspend fun initialize(spec: ModelSpec) = withContext(Dispatchers.IO) {
        try {
            _state.value = LocalAiState.Downloading(0f)
            val file = if (manager.isDownloaded(spec)) manager.modelFile(spec)
            else manager.download(spec) { _state.value = LocalAiState.Downloading(it) }
            val thermal = ThermalScheduler(context).current()
            val memory = MemoryGuard.decide(context, spec, thermal.contextTokens)
            if (!memory.allow) error(memory.reason)
            _state.value = LocalAiState.Initializing
            engine?.close()
            engine = LlamaCppEngine(
                modelPath = file.absolutePath,
                threads = thermal.threads,
                contextTokens = thermal.contextTokens,
                maxTokens = thermal.maxTokens
            )
            current = spec
            _snapshot.value = RuntimeSnapshot(spec, memory, thermal, engine?.nativeAvailable == true)
            _state.value = LocalAiState.Ready(spec)
        } catch (t: Throwable) {
            _state.value = LocalAiState.Error(t.message ?: "Не удалось загрузить модель")
            throw t
        }
    }

    fun generate(messages: List<Pair<String, String>>) = flow {
        val active = engine ?: error("Локальная модель не инициализирована")
        emit(active.generate(messages))
    }.flowOn(Dispatchers.Default)

    fun generateSync(messages: List<Pair<String, String>>): String =
        (engine ?: error("Локальная модель не инициализирована")).generate(messages)

    fun currentModel(): ModelSpec? = current

    override fun close() {
        engine?.close()
        engine = null
        current = null
        _snapshot.value = RuntimeSnapshot()
        _state.value = LocalAiState.Idle
    }
}
