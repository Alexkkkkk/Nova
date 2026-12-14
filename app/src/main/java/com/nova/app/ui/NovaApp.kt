package com.nova.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.TextView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nova.app.R
import com.nova.app.data.db.ConversationEntity
import com.nova.app.ui.theme.ThemeMode
import com.nova.app.viewmodel.ChatViewModel
import com.nova.app.viewmodel.UiMessage
import io.noties.markwon.Markwon
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovaApp(vm: ChatViewModel, onCheckForUpdates: () -> Unit, versionName: String) {
    val conversations by vm.conversations.collectAsState()
    val messages by vm.messages.collectAsState()
    val streaming by vm.streaming.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val currentId by vm.currentConversationId.collectAsState()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }
    var showGitHub by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
        if (!spoken.isNullOrBlank()) input = spoken
    }

    val sendMessage: () -> Unit = {
        val message = input.trim()
        if (message.isNotEmpty() && !busy) {
            vm.send(message)
            input = ""
        }
    }
    val startVoiceInput: () -> Unit = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Говорите…")
        }
        try {
            voiceLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            vm.showError(
                "Голосовой ввод недоступен: на устройстве нет приложения распознавания речи"
            )
        }
    }

    LaunchedEffect(messages.size, streaming) {
        val count = messages.size + if (streaming != null) 1 else 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Text(
                    "История чатов",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(16.dp)
                )
                TextButton(onClick = {
                    vm.newConversation()
                    scope.launch { drawerState.close() }
                }) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Новый чат")
                }
                LazyColumn {
                    items(conversations, key = { it.id }) { conv ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = {
                                    vm.openConversation(conv.id)
                                    scope.launch { drawerState.close() }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    conv.title,
                                    maxLines = 1,
                                    color = if (conv.id == currentId)
                                        MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(onClick = { vm.deleteConversation(conv) }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_delete),
                                    contentDescription = "Удалить чат",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(0xFF18244B), Color(0xFF3533A6))
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.nova_mark),
                                    contentDescription = null,
                                    modifier = Modifier.size(29.dp)
                                )
                            }
                            Text(
                                text = "Nova v$versionName",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.2.sp
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_menu),
                                contentDescription = "Открыть историю чатов"
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { showSettings = true }) {
                            Icon(
                                painterResource(R.drawable.ic_settings),
                                contentDescription = "Настройки"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                error?.let { msg ->
                    Text(
                        msg,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .padding(8.dp)
                    )
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (messages.isEmpty() && streaming == null) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillParentMaxSize()
                                    .padding(horizontal = 12.dp, vertical = 20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(88.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.radialGradient(
                                                listOf(
                                                    Color(0xFF39309A),
                                                    Color(0xFF20264B),
                                                    MaterialTheme.colorScheme.surface
                                                )
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.nova_mark),
                                        contentDescription = null,
                                        modifier = Modifier.size(62.dp)
                                    )
                                }
                                Spacer(Modifier.height(24.dp))
                                Text(
                                    text = "Что обсудим?",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "Спросите Nova о чём угодно — от новых идей до сложных задач.",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                if (!vm.usesConfiguredEndpoint()) {
                                    Spacer(Modifier.height(22.dp))
                                    FilledTonalButton(onClick = { showSettings = true }) {
                                        Icon(
                                            painterResource(R.drawable.ic_settings),
                                            contentDescription = null
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text("Настроить внешний провайдер")
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = "Автономный режим активен — API-ключ не требуется",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                } else {
                                    Spacer(Modifier.height(18.dp))
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        SuggestionChip(
                                            onClick = { input = "Помоги придумать идею для проекта" },
                                            label = { Text("Найти идею") }
                                        )
                                        SuggestionChip(
                                            onClick = { input = "Объясни сложную тему простыми словами" },
                                            label = { Text("Объяснить тему") }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    items(messages, key = { it.id }) { msg ->
                        MessageBubble(msg)
                    }
                    streaming?.let { partial ->
                        item {
                            MessageBubble(UiMessage(-1, "assistant", partial))
                        }
                    }
                    if (busy && streaming == null) {
                        item {
                            Text(
                                "Nova печатает…",
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Напишите Nova…") },
                        trailingIcon = {
                            IconButton(onClick = startVoiceInput) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_mic),
                                    contentDescription = "Голосовой ввод",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f),
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.24f),
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                        ),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Send
                        ),
                        keyboardActions = KeyboardActions(onSend = { sendMessage() }),
                        maxLines = 5
                    )
                    Spacer(Modifier.width(10.dp))
                    FilledIconButton(
                        onClick = { sendMessage() },
                        enabled = !busy && input.isNotBlank(),
                        modifier = Modifier.size(52.dp)
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_send),
                            contentDescription = "Отправить"
                        )
                    }
                }
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            vm = vm,
            onDismiss = { showSettings = false },
            onOpenGitHub = {
                showSettings = false
                showGitHub = true
            },
            onCheckForUpdates = {
                showSettings = false
                onCheckForUpdates()
            },
            versionName = versionName
        )
    }
    if (showGitHub) {
        GitHubPublishDialog(vm = vm, onDismiss = { showGitHub = false })
    }
}

@Composable
fun MessageBubble(msg: UiMessage) {
    val isUser = msg.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .background(
                    color = if (isUser) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(18.dp)
                )
                .padding(horizontal = 14.dp, vertical = 11.dp)
        ) {
            if (isUser) {
                Text(msg.content)
            } else {
                MarkdownText(msg.content)
            }
        }
    }
}

@Composable
fun MarkdownText(markdown: String) {
    val context = LocalContext.current
    val markwon = remember { Markwon.builder(context).build() }
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant
    AndroidView(
        factory = { ctx ->
            TextView(ctx).apply {
                textSize = 15f
                setTextColor(textColor.toArgb())
            }
        },
        update = { tv ->
            tv.setTextColor(textColor.toArgb())
            markwon.setMarkdown(tv, markdown)
        }
    )
}

@Composable
fun SettingsDialog(
    vm: ChatViewModel,
    onDismiss: () -> Unit,
    onOpenGitHub: () -> Unit,
    onCheckForUpdates: () -> Unit,
    versionName: String
) {
    val currentTheme by vm.themeMode.collectAsState()
    val githubState by vm.githubState.collectAsState()
    var baseUrl by remember { mutableStateOf(vm.currentBaseUrl()) }
    var model by remember { mutableStateOf(vm.currentModel()) }
    var apiKey by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Настройки") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Nova v$versionName",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Тема",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = currentTheme == mode,
                            onClick = {
                                vm.setThemeMode(mode)
                            },
                            label = {
                                Text(
                                    maxLines = 1,
                                    text = when (mode) {
                                        ThemeMode.SYSTEM -> "Системная"
                                        ThemeMode.LIGHT -> "Светлая"
                                        ThemeMode.DARK -> "Тёмная"
                                    }
                                )
                            }
                        )
                    }
                }
                Text(
                    "Без API-ключа Nova работает в автономном режиме на устройстве. " +
                        "Ключ внешнего провайдера — необязательная настройка и хранится " +
                        "в шифрованном хранилище (AES-256).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Base URL") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Модель") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (vm.hasApiKey()) "Новый API-ключ (уже задан)" else "API-ключ (необязательно)") },
                    singleLine = true
                )
                FilledTonalButton(
                    onClick = {
                        baseUrl = "http://10.0.2.2:8000/v1"
                        model = "kimi-k3"
                        apiKey = ""
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Профиль локального Kimi K3")
                }
                Text(
                    "Профиль работает с вашим локальным сервером vLLM/SGLang; APK не скачивает веса K3 и не отправляет запросы Moonshot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = onOpenGitHub,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(githubState.connectedLogin?.let { "GitHub · @$it · код" } ?: "GitHub · подключить и отправить код")
                }
                TextButton(
                    onClick = onCheckForUpdates,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Проверить обновления")
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                vm.saveSettings(baseUrl, model, apiKey)
                onDismiss()
            }) { Text("Сохранить") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

@Composable
fun GitHubPublishDialog(vm: ChatViewModel, onDismiss: () -> Unit) {
    val state by vm.githubState.collectAsState()
    val messages by vm.messages.collectAsState()
    val latestAssistantReply = messages.lastOrNull { it.role == "assistant" }?.content.orEmpty()
    var token by remember { mutableStateOf("") }
    var repository by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("src/main.kt") }
    var branch by remember { mutableStateOf("") }
    var commitMessage by remember { mutableStateOf("Add code from Nova") }
    var code by remember { mutableStateOf("") }
    var confirmPublish by remember { mutableStateOf(false) }

    LaunchedEffect(state.connectedLogin) {
        if (state.connectedLogin != null) token = ""
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxHeight(0.92f)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("GitHub · публикация кода", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Nova отправляет файл напрямую в GitHub API. Токен не передаётся модели или стороннему серверу.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (state.connectedLogin == null) {
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("GitHub fine-grained token") },
                        supportingText = { Text("Разрешение токена: Contents · Read and write для выбранного репозитория") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true
                    )
                    Button(
                        onClick = { vm.connectGitHub(token) },
                        enabled = token.isNotBlank() && !state.connecting
                    ) {
                        if (state.connecting) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (state.connecting) "Проверяем токен…" else "Проверить и подключить")
                    }
                } else {
                    Text("Подключено как @${state.connectedLogin}")
                    TextButton(onClick = { vm.disconnectGitHub() }) {
                        Text("Отключить и удалить токен с устройства")
                    }
                }

                OutlinedTextField(
                    value = repository,
                    onValueChange = { repository = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Репозиторий: owner/repo") },
                    placeholder = { Text("Alexkkkkk/Nova") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = branch,
                    onValueChange = { branch = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Ветка (необязательно; по умолчанию default branch)") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Путь к файлу в репозитории") },
                    placeholder = { Text("src/main.kt") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = commitMessage,
                    onValueChange = { commitMessage = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Сообщение коммита") },
                    singleLine = true
                )
                TextButton(
                    onClick = { code = codeFromAssistantReply(latestAssistantReply) },
                    enabled = latestAssistantReply.isNotBlank()
                ) {
                    Text("Вставить последний ответ Nova в редактор")
                }
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Содержимое файла") },
                    placeholder = { Text("Вставьте или напишите код…") },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrect = false,
                        keyboardType = KeyboardType.Text
                    ),
                    minLines = 8,
                    maxLines = 16
                )

                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                if (state.publishing) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Отправляем commit в GitHub…")
                    }
                }

                Button(
                    onClick = { confirmPublish = true },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.connectedLogin != null && !state.publishing &&
                        repository.isNotBlank() && path.isNotBlank() &&
                        commitMessage.isNotBlank() && code.isNotBlank()
                ) { Text("Проверить и отправить код") }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text("Закрыть")
                }
            }
        }
    }

    if (confirmPublish) {
        val branchText = branch.trim().ifEmpty { "default branch репозитория" }
        AlertDialog(
            onDismissRequest = { confirmPublish = false },
            title = { Text("Подтвердить GitHub commit") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Репозиторий: ${repository.trim()}")
                    Text("Ветка: $branchText")
                    Text("Файл: ${path.trim()}")
                    Text("Коммит: ${commitMessage.trim()}")
                    Text("Размер содержимого: ${code.toByteArray(Charsets.UTF_8).size} байт")
                    Text("Подтвердите отправку именно этого файла; существующий файл будет обновлён.")
                    Text(
                        code.take(700) + if (code.length > 700) "\n… (продолжение доступно в поле кода)" else "",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    confirmPublish = false
                    vm.publishGitHubFile(repository, path, code, commitMessage, branch)
                }) { Text("Отправить commit") }
            },
            dismissButton = {
                TextButton(onClick = { confirmPublish = false }) { Text("Назад") }
            }
        )
    }
}

private fun codeFromAssistantReply(reply: String): String {
    val blocks = Regex("(?s)```[^\\n]*\\n(.*?)\\n```").findAll(reply.trim()).toList()
    return if (blocks.size == 1) blocks.single().groupValues[1] else reply
}
