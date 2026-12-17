package com.nova.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nova.app.R
import com.nova.app.connectors.ConnectorCatalog
import com.nova.app.connectors.ConnectorSpec
import com.nova.app.viewmodel.ChatViewModel

/**
 * Нижняя панель «Connectors»: добавление, управление и список коннекторов.
 *
 * Реально подключён к коду Nova только GitHub (через GitHubClient и сохранённый
 * fine-grained токен). Остальные коннекторы перечислены как в макете, но при
 * нажатии показывают, что в офлайн-сборке они не подключены.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectorsSheet(
    vm: ChatViewModel,
    onDismiss: () -> Unit,
    onOpenGitHub: () -> Unit,
    onOpenColab: () -> Unit
) {
    val github by vm.githubState.collectAsState()
    var addDialog by remember { mutableStateOf(false) }
    var manageDialog by remember { mutableStateOf(false) }
    var infoSpec by remember { mutableStateOf<ConnectorSpec?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "Connectors",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            ConnectorNavRow("Add connectors", R.drawable.ic_add) { addDialog = true }
            ConnectorNavRow("Manage connectors", R.drawable.ic_settings) { manageDialog = true }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            ConnectorCatalog.connectors.forEach { spec ->
                val connected = spec.id == ConnectorCatalog.GITHUB && github.connectedLogin != null
                ConnectorRow(
                    spec = spec,
                    connected = connected,
                    detail = if (connected) "@${github.connectedLogin}" else null,
                    onClick = {
                        when {
                            spec.id == ConnectorCatalog.COLAB -> onOpenColab()
                            spec.wired -> onOpenGitHub()
                            else -> infoSpec = spec
                        }
                    }
                )
            }
        }
    }

    if (addDialog) {
        AlertDialog(
            onDismissRequest = { addDialog = false },
            title = { Text("Add connectors") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ConnectorCatalog.connectors.forEach { spec ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(spec.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = spec.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (spec.id == ConnectorCatalog.COLAB) {
                                TextButton(onClick = {
                                    addDialog = false
                                    onOpenColab()
                                }) { Text("Открыть Colab") }
                            } else if (spec.wired) {
                                TextButton(onClick = {
                                    addDialog = false
                                    onOpenGitHub()
                                }) { Text("Подключить GitHub") }
                            } else {
                                Text(
                                    text = "Недоступно в офлайн-сборке Nova",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { addDialog = false }) { Text("Закрыть") } }
        )
    }

    if (manageDialog) {
        AlertDialog(
            onDismissRequest = { manageDialog = false },
            title = { Text("Manage connectors") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val login = github.connectedLogin
                    if (login == null) {
                        Text(
                            text = "Подключённых коннекторов пока нет. Откройте «Add connectors», " +
                                "чтобы подключить GitHub.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text("GitHub · @$login", style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = { vm.disconnectGitHub() }) {
                            Text("Отключить и удалить токен с устройства")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { manageDialog = false }) { Text("Готово") } }
        )
    }

    infoSpec?.let { spec ->
        AlertDialog(
            onDismissRequest = { infoSpec = null },
            title = { Text(spec.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(spec.description, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Nova работает локально и не отправляет содержимое чатов во внешние сервисы, " +
                            "поэтому этот коннектор не подключён в текущей сборке.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = { TextButton(onClick = { infoSpec = null }) { Text("Понятно") } }
        )
    }
}

@Composable
private fun ConnectorNavRow(label: String, icon: Int, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun ConnectorRow(
    spec: ConnectorSpec,
    connected: Boolean,
    detail: String?,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = monogram(spec.title),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(spec.title, style = MaterialTheme.typography.bodyLarge)
                if (spec.beta) {
                    Text(
                        text = "Beta",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
            detail?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Text(
            text = when {
                connected -> "Подключено"
                spec.externalUrl != null -> "Открыть"
                else -> "Connect"
            },
            style = MaterialTheme.typography.labelMedium,
            color = if (connected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

private fun monogram(title: String): String =
    title.split(' ', '-', '_')
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
