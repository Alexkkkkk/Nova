package com.nova.app.ai.local

import android.util.Log
import com.llamatik.core.platform.GenStream
import com.llamatik.core.platform.LlamaBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Параметры загрузки/сэмплинга Llamatik. */
data class LoadParams(
    val contextLength: Int = 1024,
    val threads: Int = 4,
    val batchSize: Int = 128,
    val maxTokens: Int = 192,
    val temperature: Float = 0.7f,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val repeatPenalty: Float = 1.1f,
    val useMmap: Boolean = true,
    // Keep this off for the CPU baseline: support is backend/build dependent and
    // the target Snapdragon 680 uses the prebuilt CPU-oriented Llamatik artifact.
    val flashAttention: Boolean = false,
    // MTP must be benchmarked separately from the memory/repack decision. It can
    // change both startup memory and decode timing on low-end CPUs.
    val enableMtp: Boolean = false,
    val draftLen: Int = 2
)

/**
 * Движок на Llamatik (llama.cpp).
 *
 * Используется публичный API LlamaBridge:
 * updateGenerateParams / initGenerateModel / applyChatTemplate / generateContinueStream /
 * generateWithContextStream / initMtp / sessionSave / sessionLoad / sessionReset /
 * nativeCancelGenerate / shutdown.
 *
 * Стриминг собран на лямбда-перегрузке generateWithContextStream: она не требует
 * реализовывать GenStream, поэтому не зависит от точных имён его методов.
 */
class LlamatikEngine {

    @Volatile
    private var loaded = false

    @Volatile
    private var mtpActive = false

    val isLoaded: Boolean get() = loaded
    val mtpEnabled: Boolean get() = mtpActive

    /** True when the last chat turn invoked the continuation API; actual KV reuse is not exposed. */
    @Volatile
    var lastGenerationInvokedContinuationApi: Boolean = false
        private set

    /** Причина последней неудачной загрузки — для точного сообщения в UI. */
    @Volatile
    var lastError: String? = null
        private set

    suspend fun load(modelPath: String, params: LoadParams = LoadParams()): Boolean =
        withContext(Dispatchers.IO) {
            lastError = null
            loaded = false
            mtpActive = false
            // Параметры, влияющие на загрузку (contextLength, numThreads, useMmap,
            // flashAttention, batchSize), должны быть применены ДО initGenerateModel.
            val configured = runCatching {
                LlamaBridge.updateGenerateParams(
                    temperature = params.temperature,
                    maxTokens = params.maxTokens,
                    topP = params.topP,
                    topK = params.topK,
                    repeatPenalty = params.repeatPenalty,
                    contextLength = params.contextLength,
                    numThreads = params.threads,
                    useMmap = params.useMmap,
                    flashAttention = params.flashAttention,
                    batchSize = params.batchSize
                )
            }
            configured.onFailure {
                lastError = "updateGenerateParams: ${describeFailure(it)}"
            }
            if (configured.isFailure) {
                runCatching { LlamaBridge.shutdown() }
                return@withContext false
            }

            val init = runCatching { LlamaBridge.initGenerateModel(modelPath) }
            init.onFailure { lastError = "initGenerateModel: ${describeFailure(it)}" }
            val ok = init.getOrDefault(false)
            if (!ok && lastError == null) lastError = "initGenerateModel вернул false"
            loaded = ok
            if (ok) {
                // A newly loaded model must not inherit the previous model/chat's
                // process-global KV state.
                runCatching { LlamaBridge.sessionReset() }
            }

            if (ok && params.enableMtp) {
                // initMtp вызывается строго после initGenerateModel: нужен готовый trunk-контекст.
                mtpActive = runCatching { LlamaBridge.initMtp(modelPath, params.draftLen) }
                    .getOrDefault(false)
            }
            ok
        }

    fun stream(system: String, context: String = "", user: String): Flow<String> = callbackFlow {
        if (!loaded) {
            close(IllegalStateException("Модель Llamatik не загружена"))
            return@callbackFlow
        }
        var firstDelta = true
        LlamaBridge.generateWithContextStream(
            system = system,
            context = context,
            user = user,
            onDelta = { delta ->
                if (delta.isNotEmpty()) {
                    if (firstDelta) {
                        firstDelta = false
                        // Log shape only, never user/model text: this distinguishes
                        // an empty/EOS-like response from a delayed normal response.
                        Log.i(
                            "NovaLlamatik",
                            "first delta: chars=${delta.length}, codePoints=${delta.codePointCount(0, delta.length)}"
                        )
                    }
                    trySend(delta)
                }
            },
            onDone = { close() },
            onError = { message -> close(IllegalStateException(message)) }
        )
        awaitClose { runCatching { LlamaBridge.nativeCancelGenerate() } }
    }.flowOn(Dispatchers.Default)

    /**
     * Full-history chat path. Llamatik compares the new rendered prompt with its
     * cached token prefix, trims only the divergent tail, and pre-fills the suffix.
     * If the GGUF has no embedded chat template, retain the compatible context API.
     */
    fun streamChat(history: List<Pair<String, String>>, system: String): Flow<String> = callbackFlow {
        if (!loaded) {
            close(IllegalStateException("Модель Llamatik не загружена"))
            return@callbackFlow
        }
        val additionalSystemContext = history
            .filter { it.first == "system" && it.second.isNotBlank() }
            .joinToString("\n\n") { it.second.trim() }
        val effectiveSystem = listOf(system.trim(), additionalSystemContext)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        val messages = buildList {
            add("system" to effectiveSystem)
            history.filter { it.first != "system" && it.second.isNotBlank() }
                .forEach { add(it.first to it.second) }
        }
        val promptBuildStartedAt = System.currentTimeMillis()
        val prompt = runCatching {
            LlamaBridge.applyChatTemplate(messages, addAssistantPrefix = true)
        }.getOrNull()?.takeIf { it.isNotBlank() }
        Log.i(
            "NovaLlamatik",
            "prompt prepared: template=${prompt != null}, templateMs=${System.currentTimeMillis() - promptBuildStartedAt}, messages=${messages.size}, messageChars=${messages.sumOf { it.second.length }}, promptChars=${prompt?.length ?: -1}"
        )

        val worker = launch(Dispatchers.IO) {
            val nativeStartedAt = System.currentTimeMillis()
            var firstNativeDeltaLogged = false
            try {
                if (prompt != null) {
                    lastGenerationInvokedContinuationApi = true
                    LlamaBridge.generateContinueStream(prompt, object : GenStream {
                        override fun onDelta(text: String) {
                            if (text.isNotEmpty()) {
                                if (!firstNativeDeltaLogged) {
                                    firstNativeDeltaLogged = true
                                    Log.i("NovaLlamatik", "native first delta: afterMs=${System.currentTimeMillis() - nativeStartedAt}, chars=${text.length}")
                                }
                                trySend(text)
                            }
                        }
                        override fun onComplete(): Unit { close() }
                        override fun onError(message: String): Unit { close(IllegalStateException(message)) }
                    })
                } else {
                    lastGenerationInvokedContinuationApi = false
                    val last = history.lastOrNull { it.first == "user" }?.second.orEmpty()
                    val context = history.dropLast(1)
                        .filter { it.second.isNotBlank() && it.first != "system" }
                        .joinToString(separator = "\n") { (role, text) -> "$role: ${text.trim()}" }
                    LlamaBridge.generateWithContextStream(
                        system = effectiveSystem,
                        context = context,
                        user = last,
                        onDelta = { delta ->
                            if (delta.isNotEmpty()) {
                                if (!firstNativeDeltaLogged) {
                                    firstNativeDeltaLogged = true
                                    Log.i("NovaLlamatik", "native first delta (context API): afterMs=${System.currentTimeMillis() - nativeStartedAt}, chars=${delta.length}")
                                }
                                trySend(delta)
                            }
                        },
                        onDone = { close() },
                        onError = { message -> close(IllegalStateException(message)) }
                    )
                }
            } catch (error: Throwable) {
                lastGenerationInvokedContinuationApi = false
                close(error)
            }
        }
        awaitClose {
            runCatching { LlamaBridge.nativeCancelGenerate() }
            worker.cancel()
        }
    }.flowOn(Dispatchers.IO)

    fun embed(text: String): FloatArray? = runCatching { LlamaBridge.embed(text) }.getOrNull()

    fun resetSession(): Boolean = runCatching { LlamaBridge.sessionReset() }.getOrDefault(false)
    fun saveSession(path: String): Boolean = runCatching { LlamaBridge.sessionSave(path) }.getOrDefault(false)
    fun loadSession(path: String): Boolean = runCatching { LlamaBridge.sessionLoad(path) }.getOrDefault(false)

    fun close() {
        if (mtpActive) runCatching { LlamaBridge.shutdownMtp() }
        mtpActive = false
        loaded = false
        lastGenerationInvokedContinuationApi = false
        runCatching { LlamaBridge.shutdown() }
    }

    private fun describeFailure(error: Throwable): String {
        val causes = generateSequence(error) { it.cause }
            .take(4)
            .joinToString(" <- ") { cause ->
                "${cause.javaClass.simpleName}: ${cause.message ?: "(нет сообщения)"}"
            }
        val frames = error.stackTrace.take(3).joinToString(" <- ") { frame ->
            "${frame.className}.${frame.methodName}:${frame.lineNumber}"
        }
        return if (frames.isEmpty()) causes else "$causes [$frames]"
    }
}
