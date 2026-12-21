package com.nova.app.ai

import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withTimeout
import java.util.Locale

/** Result of testing one catalog model on the current device. */
data class ModelDiagnosticResult(
    val modelId: String,
    val modelName: String,
    val status: Status,
    val stage: String,
    val reason: String,
    val downloadMs: Long = 0,
    val loadMs: Long = 0,
    val firstChunkMs: Long = -1,
    val elapsedMs: Long = 0,
    val outputChars: Int = 0,
    val backend: String? = null,
    val threads: Int? = null,
    val batchSize: Int? = null,
    val contextTokens: Int? = null,
    val pssKb: Long = 0,
    val availableMb: Long? = null,
    val requiredMb: Long? = null
) {
    enum class Status { PASS, FAIL, TIMEOUT, SKIPPED }
}

data class ModelDiagnosticsProgress(
    val running: Boolean = false,
    val currentModelId: String? = null,
    val currentStage: String = "",
    val completed: Int = 0,
    val total: Int = 0,
    val results: List<ModelDiagnosticResult> = emptyList(),
    val finishedMessage: String? = null
)

/**
 * Runs one model at a time. A model is considered working only when it loads and
 * emits non-empty output for a deterministic smoke prompt. Failures are reduced
 * to a stage and a causal message so the UI can explain what needs fixing.
 */
class ModelDiagnosticsRunner(
    private val runtime: LocalModelRuntime
) {
    suspend fun runAll(
        models: List<ModelSpec>,
        onProgress: (ModelDiagnosticsProgress) -> Unit
    ): List<ModelDiagnosticResult> {
        val results = mutableListOf<ModelDiagnosticResult>()
        onProgress(ModelDiagnosticsProgress(running = true, total = models.size))
        models.forEachIndexed { index, spec ->
            val result = runOne(spec) { stage ->
                onProgress(
                    ModelDiagnosticsProgress(
                        running = true,
                        currentModelId = spec.id,
                        currentStage = stage,
                        completed = index,
                        total = models.size,
                        results = results.toList()
                    )
                )
            }
            results += result
            onProgress(
                ModelDiagnosticsProgress(
                    running = true,
                    currentModelId = if (index + 1 < models.size) models[index + 1].id else null,
                    currentStage = if (index + 1 < models.size) "подготовка" else "завершение",
                    completed = index + 1,
                    total = models.size,
                    results = results.toList()
                )
            )
        }
        runCatching { runtime.close() }
        onProgress(
            ModelDiagnosticsProgress(
                running = false,
                completed = models.size,
                total = models.size,
                results = results.toList(),
                finishedMessage = summary(results)
            )
        )
        return results
    }

    private suspend fun runOne(spec: ModelSpec, stage: (String) -> Unit): ModelDiagnosticResult {
        val started = System.currentTimeMillis()
        var loadStarted = 0L
        var loadMs = 0L
        var firstChunkMs = -1L
        var outputChars = 0
        return try {
            stage("загрузка файла / проверка размера")
            loadStarted = System.currentTimeMillis()
            val loaded = withTimeout(15 * 60 * 1000L) {
                runtime.initialize(spec)
                runtime.isReady()
            }
            loadMs = System.currentTimeMillis() - loadStarted
            if (!loaded) {
                return failure(spec, "load", runtimeFailure(spec), started, loadMs)
            }

            val snapshot = runtime.snapshot.value
            stage("smoke-тест: короткий ответ")
            val generationStarted = System.currentTimeMillis()
            withTimeout(90_000L) {
                runtime.generate(listOf("user" to "Ответь только: OK")).collect { chunk ->
                    if (chunk.isNotEmpty()) {
                        if (firstChunkMs < 0) firstChunkMs = System.currentTimeMillis() - generationStarted
                        outputChars += chunk.length
                    }
                }
            }
            if (outputChars == 0) {
                return failure(spec, "generation", "движок завершил поток без непустого ответа", started, loadMs, firstChunkMs, outputChars)
            }

            stage("quality-тест: содержательный ответ")
            var qualityChars = 0
            withTimeout(90_000L) {
                runtime.generate(listOf("user" to "Объясни одним коротким предложением, зачем нужен кеш данных.")).collect { chunk ->
                    if (chunk.isNotEmpty()) qualityChars += chunk.length
                }
            }
            outputChars += qualityChars
            val elapsed = System.currentTimeMillis() - started
            if (qualityChars < 8) {
                failure(spec, "quality", "ответ слишком короткий (${qualityChars} символов): возможен EOS/chat-template баг", started, loadMs, firstChunkMs, outputChars)
            } else {
                ModelDiagnosticResult(
                    modelId = spec.id,
                    modelName = spec.displayName,
                    status = ModelDiagnosticResult.Status.PASS,
                    stage = "готово",
                    reason = "OK: получен непустой ответ",
                    downloadMs = 0,
                    loadMs = loadMs,
                    firstChunkMs = firstChunkMs,
                    elapsedMs = elapsed,
                    outputChars = outputChars,
                    backend = snapshot.backend,
                    threads = snapshot.inference?.threads,
                    batchSize = snapshot.inference?.batchSize,
                    contextTokens = snapshot.inference?.contextTokens,
                    pssKb = snapshot.pssKb,
                    availableMb = snapshot.memory?.availableMb,
                    requiredMb = snapshot.memory?.requiredMb
                )
            }
        } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
            val stageName = if (firstChunkMs < 0) "generation" else "generation-completion"
            failure(spec, stageName, "тайм-аут: превышен лимит диагностики", started, loadMs, firstChunkMs, outputChars, ModelDiagnosticResult.Status.TIMEOUT)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            // A user cancellation must stop the whole diagnostics run, not be
            // converted into a failed model result followed by more model loads.
            throw cancel
        } catch (error: Throwable) {
            failure(spec, "runtime", rootCause(error), started, loadMs, firstChunkMs, outputChars)
        } finally {
            runCatching { runtime.close() }
        }
    }

    private fun failure(
        spec: ModelSpec,
        stage: String,
        reason: String,
        started: Long,
        loadMs: Long,
        firstChunkMs: Long = -1,
        outputChars: Int = 0,
        status: ModelDiagnosticResult.Status = ModelDiagnosticResult.Status.FAIL
    ) = ModelDiagnosticResult(
        modelId = spec.id,
        modelName = spec.displayName,
        status = status,
        stage = stage,
        reason = reason,
        loadMs = loadMs,
        firstChunkMs = firstChunkMs,
        elapsedMs = System.currentTimeMillis() - started,
        outputChars = outputChars,
        backend = runtime.snapshot.value.backend,
        threads = runtime.snapshot.value.inference?.threads,
        batchSize = runtime.snapshot.value.inference?.batchSize,
        contextTokens = runtime.snapshot.value.inference?.contextTokens,
        pssKb = runtime.snapshot.value.pssKb,
        availableMb = runtime.snapshot.value.memory?.availableMb,
        requiredMb = runtime.snapshot.value.memory?.requiredMb
    )

    private fun runtimeFailure(spec: ModelSpec): String = when (val state = runtime.state.value) {
        is LocalAiState.Error -> state.message
        else -> "модель не загрузилась; проверьте файл ${spec.fileName}, ABI, RAM и native backend"
    }

    private fun rootCause(error: Throwable): String =
        generateSequence(error) { it.cause }
            .take(4)
            .joinToString(" ← ") { cause ->
                "${cause.javaClass.simpleName}: ${cause.message ?: "без сообщения"}"
            }

    private fun summary(results: List<ModelDiagnosticResult>): String {
        val passed = results.count { it.status == ModelDiagnosticResult.Status.PASS }
        val failed = results.size - passed
        return String.format(Locale.US, "Готово: работает %d из %d, проблемных %d", passed, results.size, failed)
    }
}
