package com.nova.app.ai.local

import com.llamatik.core.platform.LlamaBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/** Параметры загрузки/сэмплинга Llamatik. */
data class LoadParams(
    val contextLength: Int = 1024,
    val threads: Int = 4,
    val batchSize: Int = 128,
    val maxTokens: Int = 256,
    val temperature: Float = 0.7f,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val repeatPenalty: Float = 1.1f,
    val useMmap: Boolean = true,
    val flashAttention: Boolean = true,
    val enableMtp: Boolean = true,
    val draftLen: Int = 3
)

/**
 * Движок на Llamatik (llama.cpp).
 *
 * Используется только публичный API LlamaBridge, зафиксированный в README проекта:
 * updateGenerateParams / initGenerateModel / initMtp / generateWithContextStream /
 * sessionSave / sessionLoad / sessionReset / nativeCancelGenerate / shutdown.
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

    /** Причина последней неудачной загрузки — для точного сообщения в UI. */
    @Volatile
    var lastError: String? = null
        private set

    suspend fun load(modelPath: String, params: LoadParams = LoadParams()): Boolean =
        withContext(Dispatchers.IO) {
            // Параметры, влияющие на загрузку (contextLength, numThreads, useMmap,
            // flashAttention, batchSize), должны быть применены ДО initGenerateModel.
            runCatching {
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

            val init = runCatching { LlamaBridge.initGenerateModel(modelPath) }
            init.onFailure { lastError = "initGenerateModel: ${describeFailure(it)}" }
            val ok = init.getOrDefault(false)
            loaded = ok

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
        LlamaBridge.generateWithContextStream(
            system = system,
            context = context,
            user = user,
            onDelta = { delta -> if (delta.isNotEmpty()) trySend(delta) },
            onDone = { close() },
            onError = { message -> close(IllegalStateException(message)) }
        )
        awaitClose { runCatching { LlamaBridge.nativeCancelGenerate() } }
    }.flowOn(Dispatchers.Default)

    fun embed(text: String): FloatArray? = runCatching { LlamaBridge.embed(text) }.getOrNull()

    fun resetSession(): Boolean = runCatching { LlamaBridge.sessionReset() }.getOrDefault(false)
    fun saveSession(path: String): Boolean = runCatching { LlamaBridge.sessionSave(path) }.getOrDefault(false)
    fun loadSession(path: String): Boolean = runCatching { LlamaBridge.sessionLoad(path) }.getOrDefault(false)

    fun close() {
        if (mtpActive) runCatching { LlamaBridge.shutdownMtp() }
        mtpActive = false
        loaded = false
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
