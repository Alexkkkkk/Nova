package com.nova.app.ai

import android.util.Log
import com.nova.app.ai.opt.InferenceProfile
import com.nova.app.ai.opt.SafetyGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.File

/**
 * Локальный движок на llama.cpp (GGUF) через JNI.
 *
 * Реализует тот же контракт [AiEngine], что и [LocalAiEngine]; поэтому подменяется
 * одной строкой в месте создания движка, без изменений в UI, ViewModel и сети.
 *
 * Правила деградации:
 *  - нативная библиотека не загрузилась  → откат на [fallback];
 *  - файл модели не найден               → откат на [fallback];
 *  - ошибка внутри nativeInit/nativeGenerate → откат на [fallback].
 * Причина последнего отката доступна через [lastFallbackReason], а полная сводка — [describe].
 * Приложение никогда не падает из-за отсутствия библиотеки или модели.
 * Параметры threads/contextTokens/maxTokens задаются [LocalModelRuntime] после
 * проверки MemoryGuard и ThermalScheduler, поэтому JNI-путь не обходит адаптацию.
 *
 * Нативная часть находится в `app/src/main/cpp/` и собирается по умолчанию
 * (`nova.enableNative=true`); stub-режим включается только явно через
 * `-Pnova.enableNative=false` (см. `docs/llamacpp-engine.md`).
 */
class LlamaCppEngine(
    private val modelPath: String?,
    private val systemPrompt: String? = NovaSystemPrompt.TEXT,
    private val template: ChatTemplate = ChatTemplate.CHATML,
    private val threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
    private val contextTokens: Int = 1_024,
    private val batchSize: Int = 128,
    private val maxTokens: Int = 256,
    private val temperature: Float = 0.65f,
    private val topK: Int = 40,
    private val topP: Float = 0.95f,
    private val fallback: AiEngine = LocalAiEngine(),
    private val libraryLoader: () -> Unit = { System.loadLibrary(LIBRARY_NAME) },
    private val prefillThreads: Int = threads
) : AiEngine, Closeable {

    private val lock = Any()

    /** Указатель на нативную сессию (`Session*` в C++). 0 — сессия ещё не создана. */
    private var handle: Long = 0L

    @Volatile
    private var generationHandle: Long = 0L

    var lastFallbackReason: String? = null
        private set

    /**
     * Загрузка библиотеки выполняется один раз и никогда не бросает исключение наружу:
     * отсутствие `.so` — штатная ситуация для сборки без NDK.
     */
    private val libraryLoadError: String? by lazy {
        try {
            libraryLoader()
            null
        } catch (t: Throwable) {
            Log.w(TAG, "Не удалось загрузить $LIBRARY_NAME, работаем без нативного слоя", t)
            t.message ?: t.javaClass.simpleName
        }
    }

    private val modelFile: File? = modelPath
        ?.takeIf { it.isNotBlank() }
        ?.let(::File)
        ?.takeIf { it.isFile }

    /** true, если библиотека загружена и файл модели существует. */
    val nativeAvailable: Boolean
        get() = libraryLoadError == null && modelFile != null

    override fun generate(messages: List<Pair<String, String>>): String {
        lastFallbackReason = null
        if (messages.isEmpty()) return fallback.generate(messages)

        val file = modelFile
        if (libraryLoadError != null || file == null) {
            lastFallbackReason = when {
                libraryLoadError != null -> "нативная библиотека недоступна: $libraryLoadError"
                else -> "файл модели не найден: ${modelPath ?: "путь не задан"}"
            }
            return fallback.generate(messages)
        }

        val prompt = LlamaPrompt.render(
            messages = messages,
            systemPrompt = systemPrompt,
            template = template
        )

        return synchronized(lock) {
            try {
                val sessionHandle = ensureHandle(file)
                nativeGenerate(
                    sessionHandle,
                    prompt,
                    maxTokens,
                    temperature,
                    topK,
                    topP,
                    null
                ).also { output ->
                    if (output.isBlank()) {
                        throw IllegalStateException("llama.cpp завершил генерацию без токенов")
                    }
                }
            } catch (t: Throwable) {
                lastFallbackReason = t.message ?: t.javaClass.simpleName
                Log.w(TAG, "Нативная генерация не удалась, откат к локальному слою", t)
                if (handle != 0L) {
                    runCatching { nativeFree(handle) }
                    handle = 0L
                }
                fallback.generate(messages)
            }
        }
    }

    /** Поток токенов JNI; отмена coroutine останавливает native-цикл на следующем шаге. */
    fun generateStream(messages: List<Pair<String, String>>): Flow<String> = channelFlow {
        lastFallbackReason = null
        val file = modelFile
        if (messages.isEmpty()) return@channelFlow
        if (libraryLoadError != null || file == null) {
            val reason = libraryLoadError?.let { "нативная библиотека недоступна: $it" }
                ?: "файл модели не найден: ${modelPath ?: "путь не задан"}"
            lastFallbackReason = reason
            throw IllegalStateException(reason)
        }
        val prompt = LlamaPrompt.render(messages, systemPrompt, template)
        val producer = this@channelFlow
        val nativeJob = launch(Dispatchers.Default) {
            var failure: Throwable? = null
            try {
                synchronized(lock) {
                    val sessionHandle = ensureHandle(file)
                    generationHandle = sessionHandle
                    try {
                        val streamed = java.util.concurrent.atomic.AtomicBoolean(false)
                        val result = nativeGenerate(
                            sessionHandle, prompt, maxTokens, temperature, topK, topP,
                            TokenCallback { token ->
                                if (token.isNotEmpty()) {
                                    streamed.set(true)
                                    producer.trySend(token)
                                }
                            }
                        )
                        // Some builds/backends may return a valid final string without
                        // invoking the callback. Preserve that result instead of hanging
                        // until ChatViewModel's 180-second timeout.
                        if (!streamed.get()) {
                            if (result.isBlank()) {
                                throw IllegalStateException("llama.cpp завершил генерацию без токенов")
                            }
                            producer.trySend(result)
                        }
                    } finally {
                        generationHandle = 0L
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                failure = cancel
            } catch (t: Throwable) {
                lastFallbackReason = t.message ?: t.javaClass.simpleName
                Log.w(TAG, "Потоковая JNI-генерация не удалась", t)
                failure = t
            } finally {
                generationHandle = 0L
                // Closing the producer is essential: awaitClose below is only for
                // cancellation cleanup, not a wait for a separate callback to finish.
                producer.close(failure)
            }
        }
        awaitClose {
            generationHandle.takeIf { it != 0L }?.let { nativeCancel(it) }
            nativeJob.cancel()
        }
    }.flowOn(Dispatchers.Default)

    /** Короткая сводка состояния — для экрана настроек и диагностики. */
    fun describe(): String = buildString {
        append("LlamaCppEngine(model=")
        append(modelPath ?: "не задан")
        append(", template=")
        append(template.name)
        append(", threads=")
        append(threads)
        append(", batch=")
        append(batchSize)
        append(", native=")
        append(
            when {
                libraryLoadError != null -> "библиотека не загружена ($libraryLoadError)"
                modelFile == null -> "библиотека загружена, файл модели не найден"
                else -> "готов"
            }
        )
        append(')')
    }

    /** Версия llama.cpp из нативной библиотеки; в stub-сборке вернёт строку «stub». */
    fun nativeBuildInfo(): String = try {
        if (libraryLoadError != null) "недоступно" else nativeBuildInfoNative()
    } catch (t: Throwable) {
        "недоступно: ${t.message ?: t.javaClass.simpleName}"
    }

    /** Recreates only the context; model weights remain loaded. */
    fun applyProfile(profile: InferenceProfile): Boolean = synchronized(lock) {
        SafetyGuard.requireValid(profile)
        if (libraryLoadError != null || handle == 0L) return false
        runCatching {
            nativeApplyProfile(
                handle, profile.threads, profile.prefillThreads, profile.batch, profile.microBatch,
                profile.context, profile.gpuLayers, profile.flashAttention
            ) == 0
        }.onFailure { lastFallbackReason = it.message ?: it.javaClass.simpleName }
            .getOrDefault(false)
    }

    val isVulkanAvailable: Boolean
        get() = runCatching { libraryLoadError == null && nativeVulkanAvailable() }.getOrDefault(false)

    val isFlashAttentionSupported: Boolean
        get() = runCatching { libraryLoadError == null && nativeFlashAttnSupported() }.getOrDefault(false)

    /** Recreates the context with the requested KV-cache types. mmap is load-time only. */
    fun applyMemoryProfile(profile: InferenceProfile): Boolean = synchronized(lock) {
        SafetyGuard.requireSafe(profile)
        if (libraryLoadError != null || handle == 0L) return false
        runCatching {
            nativeApplyKvCache(
                handle, profile.cacheTypeK, profile.cacheTypeV,
                profile.flashAttention, profile.useMmap
            ) == 0
        }.onFailure { lastFallbackReason = it.message ?: it.javaClass.simpleName }
            .getOrDefault(false)
    }

    /** Eagerly creates the native session so UI never reports a false Ready state. */
    fun probe(): Boolean = synchronized(lock) {
        if (!nativeAvailable) return false
        runCatching {
            ensureHandle(modelFile!!)
            true
        }.onFailure {
            lastFallbackReason = it.message ?: it.javaClass.simpleName
            Log.w(TAG, "Native session probe failed", it)
        }.onSuccess { lastFallbackReason = null }.getOrDefault(false)
    }

    override fun close() {
        synchronized(lock) {
            if (handle != 0L) {
                runCatching { nativeFree(handle) }
                handle = 0L
            }
        }
    }

    private fun ensureHandle(file: File): Long {
        if (handle != 0L) return handle
        val created = nativeInit(file.absolutePath, threads, prefillThreads, contextTokens, batchSize)
        if (created == 0L) throw IllegalStateException("nativeInit вернул 0")
        handle = created
        return created
    }

    // --- Нативные методы. Имена символов в C++ должны совпадать с этими именами:
    // Java_com_nova_app_ai_LlamaCppEngine_nativeInit, ..._nativeGenerate, ..._nativeFree,
    // ..._nativeBuildInfoNative. Переименование класса/пакета/метода ломает линковку.
    private external fun nativeInit(modelPath: String, threads: Int, prefillThreads: Int, contextTokens: Int, batchSize: Int): Long

    private external fun nativeGenerate(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        callback: Any?
    ): String

    private external fun nativeCancel(handle: Long)

    private external fun nativeFree(handle: Long)

    private external fun nativeBuildInfoNative(): String

    private external fun nativeApplyProfile(
        handle: Long, threads: Int, prefillThreads: Int, batch: Int, microBatch: Int,
        context: Int, gpuLayers: Int, flashAttention: Boolean
    ): Int

    private external fun nativeVulkanAvailable(): Boolean

    private external fun nativeFlashAttnSupported(): Boolean

    private external fun nativeApplyKvCache(
        handle: Long, cacheTypeK: String, cacheTypeV: String,
        flashAttention: Boolean, useMmap: Boolean
    ): Int

    private class TokenCallback(private val onToken: (String) -> Unit) {
        @Suppress("unused")
        fun onToken(token: String) = onToken.invoke(token)
    }

    companion object {
        private const val TAG = "LlamaCppEngine"
        const val LIBRARY_NAME = "nova_llamacpp"
    }
}
