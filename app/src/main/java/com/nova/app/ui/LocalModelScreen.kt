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
import com.nova.app.viewmodel.ChatViewModel

@Composable
fun LocalModelDialog(vm: ChatViewModel, onDismiss: () -> Unit, onImport: () -> Unit) {
    val state by vm.localAiState.collectAsState()
    val snapshot by vm.runtimeSnapshot.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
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
                            enabled = state !is LocalAiState.Downloading && state !is LocalAiState.Initializing,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Скачать и загрузить") }
                    }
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
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
        dismissButton = { TextButton(onClick = onImport) { Text("Импортировать GGUF") } }
    )
}
