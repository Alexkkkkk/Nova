package com.nova.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nova.app.ai.LocalAiState
import com.nova.app.ai.ModelCatalog
import com.nova.app.ai.ModelDiagnosticResult
import com.nova.app.viewmodel.ChatViewModel

@Composable
fun LocalModelDialog(vm: ChatViewModel, onDismiss: () -> Unit, onImport: () -> Unit) {
    val state by vm.localAiState.collectAsState()
    val snapshot by vm.runtimeSnapshot.collectAsState()
    val diagnostics by vm.modelDiagnostics.collectAsState()
    AlertDialog(
        onDismissRequest = { if (!diagnostics.running) onDismiss() },
        title = { Text("Локальные модели") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Модель скачивается один раз и работает без сети после загрузки.", style = MaterialTheme.typography.bodySmall)
                ModelCatalog.models.forEach { spec ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(spec.displayName, style = MaterialTheme.typography.titleSmall)
                        Text("${spec.sizeBytes / 1_000_000} МБ · контекст ${spec.contextLength}", style = MaterialTheme.typography.bodySmall)
                        val memory = snapshot.memory?.takeIf { snapshot.model?.id == spec.id }
                        memory?.let { Text("RAM: требуется ~${it.requiredMb} МБ, доступно ${it.availableMb} МБ", style = MaterialTheme.typography.bodySmall) }
                        Button(
                            onClick = { vm.startLocalModel(spec) },
                            enabled = !diagnostics.running && state !is LocalAiState.Downloading && state !is LocalAiState.Initializing,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Скачать и загрузить") }
                    }
                }

                Text("Диагностика AI-слоя", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Последовательно проверяет каждую модель: файл, память, native backend и короткую генерацию. " +
                        "Отсутствующие модели будут скачаны; тест может занять много времени и места.",
                    style = MaterialTheme.typography.bodySmall
                )
                Button(
                    onClick = vm::runModelDiagnostics,
                    enabled = !diagnostics.running && state !is LocalAiState.Downloading && state !is LocalAiState.Initializing,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Проверить все модели") }
                if (diagnostics.running) {
                    val fraction = if (diagnostics.total == 0) 0f else diagnostics.completed.toFloat() / diagnostics.total
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "${diagnostics.completed}/${diagnostics.total}: ${diagnostics.currentModelId ?: "—"} · ${diagnostics.currentStage}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = vm::stopModelDiagnostics, modifier = Modifier.fillMaxWidth()) { Text("Остановить диагностику") }
                }
                diagnostics.finishedMessage?.let {
                    Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
                diagnostics.results.forEach { result ->
                    DiagnosticResultView(result)
                }

                when (val current = state) {
                    is LocalAiState.Downloading -> {
                        Text("Загрузка: ${(current.progress * 100).toInt()}%")
                        LinearProgressIndicator(progress = { current.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    LocalAiState.Initializing -> {
                        CircularProgressIndicator()
                        Text("Проверяем память и запускаем движок…")
                    }
                    is LocalAiState.Ready -> Text("Готово: ${current.model.displayName}", color = MaterialTheme.colorScheme.primary)
                    is LocalAiState.Error -> Text("Ошибка: ${current.message}", color = MaterialTheme.colorScheme.error)
                    LocalAiState.Idle -> Unit
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !diagnostics.running) { Text("Закрыть") }
        },
        dismissButton = { TextButton(onClick = onImport, enabled = !diagnostics.running) { Text("Импортировать GGUF") } }
    )
}

@Composable
private fun DiagnosticResultView(result: ModelDiagnosticResult) {
    val color = when (result.status) {
        ModelDiagnosticResult.Status.PASS -> MaterialTheme.colorScheme.primary
        ModelDiagnosticResult.Status.TIMEOUT,
        ModelDiagnosticResult.Status.FAIL -> MaterialTheme.colorScheme.error
        ModelDiagnosticResult.Status.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val timings = buildString {
        if (result.loadMs > 0) append("загрузка ${result.loadMs} мс")
        if (result.firstChunkMs >= 0) {
            if (isNotEmpty()) append(" · ")
            append("первый ответ ${result.firstChunkMs} мс")
        }
        if (result.outputChars > 0) {
            if (isNotEmpty()) append(" · ")
            append("символов ${result.outputChars}")
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            "${statusTitle(result.status)} · ${result.modelName}",
            color = color,
            style = MaterialTheme.typography.labelLarge
        )
        Text("Этап: ${result.stage}. ${result.reason}", style = MaterialTheme.typography.bodySmall)
        if (timings.isNotEmpty()) Text(timings, style = MaterialTheme.typography.bodySmall)
        val config = buildString {
            result.backend?.let { append("backend=$it") }
            result.threads?.let { if (isNotEmpty()) append(" · "); append("threads=$it") }
            result.batchSize?.let { if (isNotEmpty()) append(" · "); append("batch=$it") }
            result.contextTokens?.let { if (isNotEmpty()) append(" · "); append("context=$it") }
            if (result.pssKb > 0) { if (isNotEmpty()) append(" · "); append("PSS=${result.pssKb} KB") }
        }
        if (config.isNotEmpty()) Text(config, style = MaterialTheme.typography.bodySmall)
        if (result.availableMb != null && result.requiredMb != null) {
            Text("RAM: ${result.availableMb} МБ доступно / ${result.requiredMb} МБ требуется", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun statusTitle(status: ModelDiagnosticResult.Status): String = when (status) {
    ModelDiagnosticResult.Status.PASS -> "РАБОТАЕТ"
    ModelDiagnosticResult.Status.FAIL -> "ОШИБКА"
    ModelDiagnosticResult.Status.TIMEOUT -> "ТАЙМ-АУТ"
    ModelDiagnosticResult.Status.SKIPPED -> "ПРОПУЩЕНО"
}
