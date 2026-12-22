@file:OptIn(com.google.ai.edge.litertlm.ExperimentalApi::class)

package com.nova.app.ai.local

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.Closeable

/**
 * Движок на LiteRT-LM (.litertlm, GPU/NPU).
 *
 * Сигнатуры сверены с upstream LiteRT-LM v0.21.0:
 *  - EngineConfig(modelPath, backend, ...)             — cacheDir опционален;
 *  - Engine(config).initialize();
 *  - Engine.createConversation(ConversationConfig(systemInstruction = Contents.of(...)));
 *  - Conversation.sendMessageStream(String, MessageCallback) — колбэки onMessage/onDone/onError;
 *  - Conversation.renderMessageIntoString(Message, Map)     — текст сообщения;
 *  - Conversation.cancelProcess() / close().
 * sendMessageAsync в upstream 0.21.0 deprecated; используем sendMessageStream.
 * Последнее сообщение потока может быть пустым маркером конца хода — его не рендерим.
 */
class LiteRtEngine(
    private val systemInstruction: String = "Ты — Nova, локальный ассистент. Отвечай кратко и по делу."
) : Closeable {

    private var engine: Engine? = null
    private var conversation: Conversation? = null

    /** true — поднялся GPU-бэкенд, false — CPU. */
    var usingGpu: Boolean = false
        private set

    /** Причина перехода на CPU; null означает, что fallback не происходил. */
    var fallbackReason: String? = null
        private set

    private var lastInitError: String? = null

    val isLoaded: Boolean get() = conversation != null

    suspend fun load(modelPath: String, useGpu: Boolean = true): Boolean =
        withContext(Dispatchers.IO) {
            closeQuietly()
            fallbackReason = null
            lastInitError = null
            if (!useGpu) return@withContext create(modelPath, gpu = false)
            if (create(modelPath, gpu = true)) return@withContext true

            fallbackReason = lastInitError ?: "GPU initialization failed"
            create(modelPath, gpu = false)
        }

    private fun create(modelPath: String, gpu: Boolean): Boolean {
        closeQuietly()
        return runCatching {
            val config = EngineConfig(
                modelPath = modelPath,
                backend = if (gpu) Backend.GPU() else Backend.CPU()
            )
            val created = Engine(config)
            created.initialize()
            val conv = created.createConversation(
                ConversationConfig(systemInstruction = Contents.of(systemInstruction))
            )
            engine = created
            conversation = conv
            usingGpu = gpu
            true
        }.getOrElse { error ->
            lastInitError = "${error.javaClass.simpleName}: ${error.message ?: "no details"}"
            closeQuietly()
            false
        }
    }

    /**
     * Стриминг ответа.
     *
     * LiteRT-LM может отдавать как дельты, так и накопленный текст сообщения,
     * поэтому уже выданный префикс отрезается: в UI всегда уходит только приращение.
     */
    fun stream(prompt: String): Flow<String> = callbackFlow {
        val active = conversation
        if (active == null) {
            close(IllegalStateException("LiteRT-LM не инициализирован"))
            return@callbackFlow
        }

        var emitted = 0
        active.sendMessageStream(
            prompt,
            object : MessageCallback {
                override fun onMessage(message: Message) {
                    if (message.contents.contents.isEmpty()) return
                    val text = runCatching {
                        active.renderMessageIntoString(message, emptyMap())
                    }.getOrNull().orEmpty()
                    if (text.isEmpty()) return

                    val delta = when {
                        text.length >= emitted && text.startsWith(prefix = previousSlice) -> text.substring(emitted)
                        else -> text
                    }
                    if (delta.isEmpty()) return
                    emitted = if (text.length >= emitted) text.length else emitted + delta.length
                    previousSlice = if (text.length >= emitted) text else previousSlice + text
                    trySend(delta)
                }

                override fun onDone() {
                    close()
                }

                override fun onError(error: Throwable) {
                    close(error)
                }
            }
        )

        awaitClose { runCatching { active.cancelProcess() } }
    }.flowOn(Dispatchers.Default)

    private var previousSlice: String = ""

    override fun close() = closeQuietly()

    private fun closeQuietly() {
        runCatching { conversation?.close() }
        conversation = null
        runCatching { engine?.close() }
        engine = null
        usingGpu = false
        previousSlice = ""
    }
}
