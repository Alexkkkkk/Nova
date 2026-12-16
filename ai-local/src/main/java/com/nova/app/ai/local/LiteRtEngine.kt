package com.nova.app.ai.local

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.Closeable

/**
 * Движок на LiteRT-LM (GPU/NPU).
 *
 * API повторяет официальный сэмпл Google (Engine / EngineConfig / Backend /
 * ConversationConfig / sendMessageStream). ВАЖНО: в актуальном API потоковый
 * метод — sendMessageStream(), возвращающий Flow<String>; метод sendMessageAsync
 * из ранних превью в стабильной версии не используется.
 */
class LiteRtEngine(
    private val systemInstruction: String = "Ты — Nova, локальный ассистент. Отвечай кратко и по делу."
) : Closeable {

    private var engine: Engine? = null
    private var conversation: Conversation? = null

    val isLoaded: Boolean get() = conversation != null

    suspend fun load(modelPath: String, useGpu: Boolean = true): Boolean =
        withContext(Dispatchers.IO) {
            closeQuietly()
            runCatching {
                val config = EngineConfig(
                    modelPath = modelPath,
                    backend = if (useGpu) Backend.GPU() else Backend.CPU()
                )
                val created = Engine(config)
                created.initialize()
                engine = created
                conversation = created.createConversation(
                    ConversationConfig(systemInstruction = Contents.of(systemInstruction))
                )
                true
            }.getOrElse {
                closeQuietly()
                false
            }
        }

    fun stream(prompt: String): Flow<String> = flow {
        val active = conversation ?: error("LiteRT-LM не инициализирован")
        active.sendMessageStream(prompt).collect { chunk ->
            if (chunk.isNotEmpty()) emit(chunk)
        }
    }.flowOn(Dispatchers.Default)

    override fun close() = closeQuietly()

    private fun closeQuietly() {
        runCatching { conversation?.close() }
        conversation = null
        runCatching { engine?.close() }
        engine = null
    }
}
