package com.nova.app.ai.local

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.Closeable

/**
 * Фасад над двумя рантаймами: Llamatik (GGUF) и LiteRT-LM (.litertlm).
 * Ровно одна модель активна в момент времени — обе держат нативные аллокации.
 */
class UnifiedEngine(
    private val context: Context,
    private val systemPrompt: String = "Ты — Nova, локальный ассистент. Отвечай кратко и по делу."
) : Closeable {

    private var llamatik: LlamatikEngine? = null
    private var litert: LiteRtEngine? = null
    private var active: ModelSpec? = null

    val current: ModelSpec? get() = active

    suspend fun load(spec: ModelSpec, useGpu: Boolean = true): Boolean {
        closeActive()
        val file = ModelManager(context).modelFile(spec)
        if (!file.isFile) return false

        return when (spec.engineType) {
            EngineType.LLAMATIK -> {
                val thermal = ThermalScheduler(context).current()
                val engine = LlamatikEngine()
                val ok = engine.load(
                    modelPath = file.absolutePath,
                    params = LoadParams(
                        contextLength = minOf(spec.contextLength, thermal.contextTokens),
                        threads = thermal.threads,
                        batchSize = thermal.batchSize,
                        maxTokens = thermal.maxTokens
                    )
                )
                if (ok) { llamatik = engine; active = spec } else engine.close()
                ok
            }
            EngineType.LITERT -> {
                val engine = LiteRtEngine(systemPrompt)
                val ok = engine.load(file.absolutePath, useGpu = useGpu)
                if (ok) { litert = engine; active = spec } else engine.close()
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
