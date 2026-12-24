package com.nova.app.ui

import android.app.ActivityManager
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.nova.app.ai.LocalAiState
import com.nova.app.ai.RuntimeSnapshot
import com.nova.app.RuntimeDiagnostics
import kotlinx.coroutines.delay
import com.nova.app.viewmodel.ChatViewModel
import java.io.File

@Composable
fun DebugDialog(
    vm: ChatViewModel,
    versionName: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val modelPath by vm.localModelPath.collectAsState()
    val runtime by vm.runtimeSnapshot.collectAsState()
    val aiState by vm.localAiState.collectAsState()
    val diagnostics by RuntimeDiagnostics.observe(context).collectAsState()
    val events by RuntimeDiagnostics.observeEvents().collectAsState()
    val errors by RuntimeDiagnostics.observeErrors(context).collectAsState()
    val latestEvent = events.lastOrNull()
    val latestGenerationEvent = events.lastOrNull { it.stage.startsWith("generate:") }
    val expectedGenerationEvent = when {
        runtime.backend.equals("Llamatik", ignoreCase = true) -> "generate:llamatik-complete"
        runtime.backend?.startsWith("LiteRT", ignoreCase = true) == true -> "generate:litert-complete"
        runtime.backend?.contains("JNI", ignoreCase = true) == true -> "generate:jni-complete"
        else -> "generate:<backend>-complete"
    }
    val generationStatus = when {
        latestGenerationEvent == null ->
            "В этом процессе генерация ещё не зафиксирована; после тестового запроса ожидается $expectedGenerationEvent."
        latestGenerationEvent.stage == "generate:response-saved" ->
            "Ответ сформирован и сохранён. ${latestGenerationEvent.detail}"
        latestGenerationEvent.stage.endsWith("-complete") ->
            "Поток генерации завершён: ${latestGenerationEvent.stage} — ${latestGenerationEvent.detail}"
        latestGenerationEvent.stage.endsWith("-first-chunk") ->
            "Первый фрагмент получен; завершение ещё не зафиксировано. Последнее событие: ${latestGenerationEvent.stage}."
        latestGenerationEvent.stage.endsWith("-failed") || latestGenerationEvent.stage.endsWith("-empty") ->
            "Генерация завершилась без успешного ответа: ${latestGenerationEvent.stage} — ${latestGenerationEvent.detail}"
        latestGenerationEvent.stage.endsWith("-cancelled") || latestGenerationEvent.stage == "generate:timeout" ->
            "Генерация отменена или превысила тайм-аут: ${latestGenerationEvent.stage} — ${latestGenerationEvent.detail}"
        else ->
            "Завершение генерации пока не подтверждено. Последний этап: ${latestGenerationEvent.stage}. Ожидается $expectedGenerationEvent."
    }
    LaunchedEffect(Unit) {
        while (true) {
            RuntimeDiagnostics.refresh(context)
            delay(1_000L)
        }
    }
    val report = rememberDebugReport(context, versionName, modelPath, runtime, aiState, diagnostics, events, errors, locale)
    val runtimeDescription = if (runtime.native && runtime.backend != null) {
        "Нативный backend загружен: ${runtime.backend}. Это подтверждает загрузку модели/контекста, но не генерацию токенов."
    } else {
        "Нативная модель не запущена: генерация недоступна до загрузки совместимой модели."
    }
    val copyText = buildString {
        appendLine("Nova v$versionName — Debug / диагностика")
        appendLine(runtimeDescription)
        appendLine("Статус генерации: $generationStatus")
        appendLine("Слой последнего события: ${latestEvent?.layer ?: "RUNTIME"}")
        appendLine()
        append(report)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Debug / диагностика") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Live-мониторинг включён · обновление памяти/PSS каждую секунду. $runtimeDescription",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "● LIVE · слой последнего события: ${latestEvent?.layer ?: "RUNTIME"}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    generationStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    latestEvent?.let { "${it.stage}: ${it.detail}" }
                        ?: "Ожидание первого runtime-события",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Слои: APP · MEMORY · MODEL · JNI · GENERATION · IMPORT · UPDATE · RUNTIME",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Накопленная история ошибок/fallback (может включать прошлые версии; последние 100): ${errors.size}",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (errors.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                )
                if (errors.isEmpty()) {
                    Text("Зафиксированных ошибок нет.", style = MaterialTheme.typography.bodySmall)
                } else {
                    errors.asReversed().forEach { error ->
                        Text(
                            "${java.text.SimpleDateFormat("HH:mm:ss.SSS", locale).format(java.util.Date(error.time))} [${error.layer}] ${error.stage}: ${error.detail}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                Text(
                    report,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                if (clipboard != null) {
                    clipboard.setPrimaryClip(
                        android.content.ClipData.newPlainText("Nova diagnostics", copyText)
                    )
                    Toast.makeText(context, "Диагностика скопирована", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Не удалось получить буфер обмена", Toast.LENGTH_SHORT).show()
                }
            }) {
                Text("Скопировать")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        }
    )
}

@Composable
private fun rememberDebugReport(
    context: Context,
    versionName: String,
    modelPath: String,
    runtime: RuntimeSnapshot,
    aiState: LocalAiState,
    diagnostics: RuntimeDiagnostics.Snapshot,
    events: List<RuntimeDiagnostics.Event>,
    errors: List<RuntimeDiagnostics.Event>,
    locale: java.util.Locale
): String {
    val activityManager = context.getSystemService(ActivityManager::class.java)
    val memoryInfo = ActivityManager.MemoryInfo()
    activityManager?.getMemoryInfo(memoryInfo)
    val processMemory = Debug.MemoryInfo()
    Debug.getMemoryInfo(processMemory)
    val modelFile = modelPath.takeIf { it.isNotBlank() }?.let(::File)
    val state = when (aiState) {
        LocalAiState.Idle -> "idle"
        LocalAiState.Initializing -> "initializing"
        is LocalAiState.Downloading -> "downloading ${(aiState.progress * 100).toInt()}%"
        is LocalAiState.Ready -> "ready: ${aiState.model.displayName}"
        is LocalAiState.Error -> "error: ${aiState.message}"
    }
    val modelLine = when {
        modelFile == null -> "model: none"
        modelFile.isFile -> "model: ${modelFile.name} (${Formatter.formatFileSize(context, modelFile.length())})"
        else -> "model: missing (${modelFile.absolutePath})"
    }
    return buildString {
        appendLine("Nova v$versionName")
        appendLine("package: ${context.packageName}")
        appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("abis: ${Build.SUPPORTED_ABIS.joinToString()}")
        appendLine("runtime state: $state")
        appendLine("native: ${runtime.native}")
        appendLine("backend: ${runtime.backend ?: "none"}")
        appendLine(modelLine)
        runtime.model?.let { model ->
            appendLine("model profile: ${model.id}, quant=${model.quantName}")
            appendLine("context: ${runtime.inference?.contextTokens ?: "n/a"} tokens")
            runtime.inference?.let { inference ->
                appendLine("inference: profile=${inference.deviceProfile}, threads=${inference.threads}, batch=${inference.batchSize}, maxTokens=${inference.maxTokens}, thermalStatus=${inference.thermalStatus}, thermalHeadroom=${inference.thermalHeadroom ?: "unavailable"}")
            }
            if (runtime.backend.equals("Llamatik", ignoreCase = true)) {
                appendLine("MTP active: ${runtime.mtpEnabled}")
            }
            runtime.memory?.let { memory ->
                appendLine("memory decision: allow=${memory.allow}, available=${memory.availableMb} MB, required=${memory.requiredMb} MB")
                appendLine("memory reason: ${memory.reason}")
            }
        }
        appendLine("process PSS: ${processMemory.totalPss} kB")
        appendLine("device available: ${Formatter.formatFileSize(context, memoryInfo.availMem)}")
        appendLine("low memory: ${memoryInfo.lowMemory}")
        appendLine("live stage: ${diagnostics.stage}")
        appendLine("live PSS: ${diagnostics.processPssKb} kB")
        appendLine("live available: ${diagnostics.availableMb} MB")
        appendLine()
        appendLine("live layers / event timeline:")
        events.takeLast(20).forEach { event ->
            appendLine("${event.time} [${event.layer}] ${event.stage}: ${event.detail}")
        }
        appendLine()
        appendLine("persisted errors / fallback history (cumulative; may include prior app versions; latest ${errors.size}):")
        errors.forEach { event ->
            val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", locale)
                .format(java.util.Date(event.time))
            appendLine("$time [${event.layer}] ${event.stage}: ${event.detail}")
        }
        appendLine()
        appendLine(RuntimeDiagnostics.format(context))
    }
}
