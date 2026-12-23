package com.nova.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.DisposableEffect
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
import com.nova.app.viewmodel.AgentTaskStatus
import com.nova.app.viewmodel.ChatViewModel
import com.nova.app.viewmodel.UiMessage
import io.noties.markwon.Markwon
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovaApp(
    vm: ChatViewModel,
    onCheckForUpdates: () -> Unit,
    onPickLocalModel: () -> Unit,
    onOpenModelCatalog: () -> Unit,
    versionName: String
) {
    val conversations by vm.conversations.collectAsState()
    val messages by vm.messages.collectAsState()
    val streaming by vm.streaming.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val currentId by vm.currentConversationId.collectAsState()
    val agentTasks by vm.agentTasks.collectAsState()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }
    var showDebug by remember { mutableStateOf(false) }
    var showGitHub by remember { mutableStateOf(false) }
    var showConnectors by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    var selectedText by remember { mutableStateOf<String?>(null) }
    var usageMessage by remember { mutableStateOf<UiMessage?>(null) }
    val tts = remember(context) { TextToSpeech(context.applicationContext, TextToSpeech.OnInitListener { }) }
    DisposableEffect(tts) {
        onDispose {
            tts.stop()
            tts.shutdown()
        }
    }
    val handleAction: (UiMessage, MessageAction) -> Unit = { msg, action ->
        when (action) {
            MessageAction.COPY -> copyToClipboard(context, msg.content)
            MessageAction.SELECT -> selectedText = msg.content
            MessageAction.RETRY -> vm.regenerate(msg.id)
            MessageAction.LIKE -> vm.setMessageFeedback(msg.id, if (msg.feedback == 1) 0 else 1)
            MessageAction.DISLIKE -> vm.setMessageFeedback(msg.id, if (msg.feedback == -1) 0 else -1)
            MessageAction.READ_ALOUD -> speakOutLoud(tts, context, msg.content)
            MessageAction.SHARE -> shareText(context, msg.content)
            MessageAction.USAGE -> usageMessage = msg
        }
    }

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
                        IconButton(onClick = { showConnectors = true }) {
                            Icon(
                                painterResource(R.drawable.ic_link),
                                contentDescription = "Коннекторы"
                            )
                        }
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
                                Spacer(Modifier.height(18.dp))
                                Text(
                                    text = "Nova ищет в интернете перед каждым обычным ответом: текст сообщения отправляется DuckDuckGo, модель работает локально.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(12.dp))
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
                    items(messages, key = { it.id }) { msg ->
                        MessageBubble(
                            msg = msg,
                            onAction = { action -> handleAction(msg, action) }
                        )
                    }
                    streaming?.let { partial ->
                        item {
                            MessageBubble(
                                msg = UiMessage(-1, "assistant", partial),
                                isStreaming = true
                            )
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

                AgentTaskStrip(tasks = agentTasks, onCancel = vm::cancelAgentTask)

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
                        placeholder = { Text("Напишите Nova… поиск включён автоматически /run команда") },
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
            onPickLocalModel = onPickLocalModel,
            onOpenModelCatalog = onOpenModelCatalog,
            onOpenGitHub = {
                showSettings = false
                showGitHub = true
            },
            onCheckForUpdates = {
                showSettings = false
                onCheckForUpdates()
            },
            onOpenDebug = {
                showSettings = false
                showDebug = true
            },
            versionName = versionName
        )
    }
    if (showDebug) {
        DebugDialog(
            vm = vm,
            versionName = versionName,
            onDismiss = { showDebug = false }
        )
    }
    if (showGitHub) {
        GitHubPublishDialog(vm = vm, onDismiss = { showGitHub = false })
    }
    if (showConnectors) {
        ConnectorsSheet(
            vm = vm,
            onDismiss = { showConnectors = false },
            onOpenGitHub = {
                showConnectors = false
                showGitHub = true
            },
            onOpenColab = {
                showConnectors = false
                runCatching {
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse(
                                "https://colab.research.google.com/github/Alexkkkkk/Nova/blob/main/" +
                                    "training/Nova_Qwen2_5_LoRA_Colab.ipynb"
                            )
                        )
                    )
                }
            }
        )
    }
    selectedText?.let { text ->
        AlertDialog(
            onDismissRequest = { selectedText = null },
            title = { Text("Выбрать текст") },
            text = {
                SelectionContainer(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(text)
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedText = null }) { Text("Готово") }
            }
        )
    }
    usageMessage?.let { msg ->
        val snapshot by vm.runtimeSnapshot.collectAsState()
        AlertDialog(
            onDismissRequest = { usageMessage = null },
            title = { Text("Расход за этот раунд") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Символов в ответе: ${msg.content.length}")
                    Text("Оценка токенов: ~${msg.tokensEstimate}")
                    if (msg.latencyMs > 0) Text("Время ответа: ${formatDuration(msg.latencyMs)}")
                    Text("Рантайм: ${snapshot.backend ?: "встроенный автономный слой Nova"}")
                    Text(
                        "Токены оцениваются приближённо (символы / 4): встроенный счётчик llama.cpp " +
                            "в интерфейс пока не выведен. Внешних запросов нет, расход не тарифицируется.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { usageMessage = null }) { Text("Закрыть") }
            }
        )
    }
}

enum class MessageAction { COPY, SELECT, RETRY, LIKE, DISLIKE, READ_ALOUD, SHARE, USAGE }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    msg: UiMessage,
    onAction: (MessageAction) -> Unit = {},
    isStreaming: Boolean = false
) {
    val isUser = msg.role == "user"
    var menuOpen by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Box {
            Column(
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        color = if (isUser) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { menuOpen = true }
                    )
                    .padding(horizontal = 14.dp, vertical = 11.dp)
            ) {
                if (isUser) {
                    Text(msg.content)
                } else if (isStreaming) {
                    StreamingMarkdownText(msg.content)
                } else {
                    MarkdownText(msg.content)
                }
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                MessageMenuItem("Копировать", R.drawable.ic_copy) {
                    menuOpen = false
                    onAction(MessageAction.COPY)
                }
                MessageMenuItem("Выбрать текст", R.drawable.ic_select_text) {
                    menuOpen = false
                    onAction(MessageAction.SELECT)
                }
                if (!isUser) {
                    MessageMenuItem("Повторить", R.drawable.ic_retry) {
                        menuOpen = false
                        onAction(MessageAction.RETRY)
                    }
                }
                MessageMenuItem(
                    if (msg.feedback == 1) "Нравится ✓" else "Нравится",
                    R.drawable.ic_thumb_up
                ) {
                    menuOpen = false
                    onAction(MessageAction.LIKE)
                }
                MessageMenuItem(
                    if (msg.feedback == -1) "Не нравится ✓" else "Не нравится",
                    R.drawable.ic_thumb_down
                ) {
                    menuOpen = false
                    onAction(MessageAction.DISLIKE)
                }
                MessageMenuItem("Читать вслух", R.drawable.ic_volume) {
                    menuOpen = false
                    onAction(MessageAction.READ_ALOUD)
                }
                MessageMenuItem("Поделиться", R.drawable.ic_share) {
                    menuOpen = false
                    onAction(MessageAction.SHARE)
                }
                if (!isUser && msg.id > 0) {
                    MessageMenuItem("Расход за этот раунд", R.drawable.ic_usage) {
                        menuOpen = false
                        onAction(MessageAction.USAGE)
                    }
                }
            }
        }
        if (!isUser && msg.id > 0) {
            Row(
                modifier = Modifier.padding(start = 2.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MessageActionButton(R.drawable.ic_copy, "Копировать ответ") {
                    onAction(MessageAction.COPY)
                }
                MessageActionButton(
                    icon = R.drawable.ic_thumb_up,
                    description = "Нравится",
                    tint = if (msg.feedback == 1) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                ) { onAction(MessageAction.LIKE) }
                MessageActionButton(
                    icon = R.drawable.ic_thumb_down,
                    description = "Не нравится",
                    tint = if (msg.feedback == -1) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                ) { onAction(MessageAction.DISLIKE) }
                if (msg.tokensEstimate > 0) {
                    Text(
                        text = "~${msg.tokensEstimate} ток.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StreamingMarkdownText(markdown: String) {
    val transition = rememberInfiniteTransition(label = "streaming-cursor")
    val cursorAlpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 500),
            repeatMode = RepeatMode.Reverse
        ),
        label = "streaming-cursor-alpha"
    )
    Column {
        if (markdown.isNotBlank()) MarkdownText(markdown)
        Text(
            text = "▌",
            color = MaterialTheme.colorScheme.primary.copy(alpha = cursorAlpha),
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

@Composable
private fun MessageMenuItem(label: String, @DrawableRes icon: Int, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        onClick = onClick
    )
}

@Composable
private fun MessageActionButton(
    @DrawableRes icon: Int,
    description: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, modifier = Modifier.size(34.dp)) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(17.dp)
        )
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Nova", text))
    Toast.makeText(context, "Скопировано в буфер обмена", Toast.LENGTH_SHORT).show()
}

private fun shareText(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(intent, "Поделиться текстом")
    runCatching { context.startActivity(chooser) }
        .onFailure {
            Toast.makeText(context, "Не удалось открыть меню «Поделиться»", Toast.LENGTH_SHORT).show()
        }
}

private fun speakOutLoud(tts: TextToSpeech, context: Context, text: String) {
    val clean = text.trim()
    if (clean.isEmpty()) return
    val result = runCatching { tts.setLanguage(Locale("ru", "RU")) }
        .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
    if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
        tts.setLanguage(Locale.getDefault())
    }
    val status = tts.speak(clean.take(3900), TextToSpeech.QUEUE_FLUSH, null, "nova-utterance")
    if (status != TextToSpeech.SUCCESS) {
        Toast.makeText(context, "Синтез речи недоступен на этом устройстве", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun AgentTaskStrip(
    tasks: List<com.nova.app.viewmodel.AgentTask>,
    onCancel: () -> Unit
) {
    val latest = tasks.lastOrNull() ?: return
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 190.dp)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (latest.status == AgentTaskStatus.WORKING) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Working", style = MaterialTheme.typography.titleSmall)
                } else {
                    Text(
                        when (latest.status) {
                            AgentTaskStatus.DONE -> "Готово"
                            AgentTaskStatus.FAILED -> "Ошибка"
                            AgentTaskStatus.CANCELLED -> "Остановлено"
                            AgentTaskStatus.WORKING -> "Working"
                        },
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                Spacer(Modifier.weight(1f))
                if (latest.status == AgentTaskStatus.WORKING) {
                    TextButton(onClick = onCancel) { Text("Остановить") }
                }
            }
            Text("Ran command", style = MaterialTheme.typography.labelMedium)
            Text(latest.command, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            if (latest.output.isNotBlank()) {
                Text(
                    latest.output.takeLast(2400),
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

private fun formatDuration(milliseconds: Long): String {
    val seconds = milliseconds / 1000.0
    return if (seconds >= 60.0) {
        "${(seconds / 60.0).toInt()} мин ${(seconds % 60.0).toInt()} с"
    } else {
        String.format(Locale.US, "%.1f с", seconds)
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
    onPickLocalModel: () -> Unit,
    onOpenModelCatalog: () -> Unit,
    onOpenGitHub: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onOpenDebug: () -> Unit,
    versionName: String
) {
    val currentTheme by vm.themeMode.collectAsState()
    val localModelPath by vm.localModelPath.collectAsState()
    val githubState by vm.githubState.collectAsState()
    val memories by vm.memories.collectAsState()
    val memoryCandidates by vm.memoryCandidates.collectAsState()
    val aiLayers by vm.aiLayers.collectAsState()
    val runtimeSnapshot by vm.runtimeSnapshot.collectAsState()
    val optimizationState by vm.optimizationState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmClearMemory by remember { mutableStateOf(false) }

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
                    "Облачные учителя подключаются отдельно. API-ключи хранятся в зашифрованном Android Keystore-хранилище. " +
                        "Сами по себе ключи не включают отправку истории чатов: передача данных должна запускаться отдельным действием.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val cloudSettings = remember(context) { com.nova.app.data.SettingsRepository.get(context) }
                Text("Облачные AI-провайдеры", style = MaterialTheme.typography.titleSmall)
                listOf(
                    "openai" to "OpenAI",
                    "gemini" to "Google Gemini",
                    "anthropic" to "Anthropic Claude",
                    "deepseek" to "DeepSeek",
                    "qwen" to "Qwen",
                    "grok" to "xAI Grok",
                    "mistral" to "Mistral"
                ).forEach { (providerId, title) ->
                    CloudProviderCredentialRow(providerId, title, cloudSettings)
                }
                Text(
                    "Собственный AI-слой",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    vm.localModelDescription(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Локальные AI-слои",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                aiLayers.forEach { layer ->
                    Text(
                        "${layer.kind.title}: ${layer.status} — ${layer.detail}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "Оптимизация локального inference",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Профиль: ${runtimeSnapshot.optimizationProfile} · " +
                        "backend: ${runtimeSnapshot.backend ?: "не запущен"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Потоки: ${runtimeSnapshot.inference?.threads ?: "—"} · " +
                        "batch: ${runtimeSnapshot.inference?.batchSize ?: "—"} · " +
                        "context: ${runtimeSnapshot.inference?.contextTokens ?: "—"} · " +
                        "PSS: ${runtimeSnapshot.pssKb.takeIf { it > 0 }?.let { "$it KB" } ?: "—"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = vm::applyMemorySaver,
                    enabled = !optimizationState.running && runtimeSnapshot.model != null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (optimizationState.running) "Применяю профиль…" else "Снизить потребление памяти")
                }
                optimizationState.message?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                optimizationState.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                FilledTonalButton(
                    onClick = onOpenModelCatalog,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Открыть каталог моделей")
                }
                FilledTonalButton(
                    onClick = onPickLocalModel,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (localModelPath.isBlank()) "Импортировать GGUF-модель" else "Заменить GGUF-модель")
                }
                if (localModelPath.isNotBlank()) {
                    TextButton(
                        onClick = vm::clearLocalModel,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Отключить локальную модель") }
                }
                Text(
                    "Самообучение",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val selfDevelopmentPolicy = remember(context) {
                    com.nova.app.data.SettingsRepository.get(context).selfDevelopmentSettings
                }
                Text(
                    "Политика: Wi-Fi only · доверенные публичные источники · фоновая работа только при зарядке · подтверждение личных данных и изменений кода включено.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    if (selfDevelopmentPolicy.automaticTraining)
                        "Автообучение: автоматическая локальная подготовка JSONL только из ответов с вашей оценкой 👍. LoRA-обучение весов выполняется на ПК/Colab; Android не запускает его."
                    else "Автоматическая подготовка обучающих данных выключена.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Память хранится только на устройстве. Команда «Запомни: ...» добавляет факт сразу; " +
                        "устойчивые предпочтения Nova предлагает сохранить на подтверждение.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Nova предлагает запомнить важные предпочтения и долгосрочные сведения. " +
                        "Ничего из предложений не попадёт в память без вашего подтверждения.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (memoryCandidates.isNotEmpty()) {
                    Text("Ожидают подтверждения: ${memoryCandidates.size}", style = MaterialTheme.typography.titleSmall)
                    memoryCandidates.forEach { candidate ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(candidate.fact, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Уверенность эвристики: ${(candidate.confidence * 100).toInt()}% · требуется ваше решение",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { vm.approveMemoryCandidate(candidate.id) }) {
                                        Text("Запомнить")
                                    }
                                    TextButton(onClick = { vm.rejectMemoryCandidate(candidate.id) }) {
                                        Text("Не запоминать")
                                    }
                                }
                            }
                        }
                    }
                }
                Text("Сохранено фактов: ${memories.size}", style = MaterialTheme.typography.bodySmall)
                memories.forEach { memory ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            memory.fact,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall
                        )
                        TextButton(onClick = { vm.deleteMemory(memory.id) }) {
                            Text("Удалить")
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = { confirmClearMemory = true },
                        enabled = memories.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) { Text("Очистить память") }
                    TextButton(
                        onClick = {
                            scope.launch {
                                val jsonl = vm.exportTrainingJsonl()
                                if (jsonl.isBlank()) {
                                    Toast.makeText(context, "Нет сообщений для обучения", Toast.LENGTH_SHORT).show()
                                } else {
                                    shareText(context, jsonl)
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Экспорт в Colab") }
                }
                Text(
                    "Экспорт создаёт JSONL из истории чатов. Перед отправкой в Colab проверьте, " +
                        "что в нём нет личных данных.",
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
                TextButton(
                    onClick = onOpenDebug,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Открыть debug-диагностику")
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onDismiss()
            }) { Text("Сохранить") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
    if (confirmClearMemory) {
        AlertDialog(
            onDismissRequest = { confirmClearMemory = false },
            title = { Text("Очистить локальную память?") },
            text = { Text("Nova забудет все сохранённые факты на этом устройстве.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearMemory()
                    confirmClearMemory = false
                }) { Text("Очистить") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearMemory = false }) { Text("Отмена") }
            }
        )
    }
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
                Text("GitHub · код и crash-отчёты", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Nova отправляет файл и обезличенный crash-отчёт напрямую в GitHub API. " +
                        "Токен не передаётся модели или стороннему серверу; содержимое чатов не отправляется.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (state.connectedLogin == null) {
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("GitHub fine-grained token") },
                        supportingText = {
                            Text("Разрешения токена: Contents · Read and write и Issues · Read and write")
                        },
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


@Composable
private fun CloudProviderCredentialRow(
    providerId: String,
    title: String,
    settings: com.nova.app.data.SettingsRepository
) {
    var apiKey by remember(providerId) { mutableStateOf("") }
    var saved by remember(providerId) { mutableStateOf(settings.hasCloudTeacherApiKey(providerId)) }
    var testing by remember(providerId) { mutableStateOf(false) }
    var testResult by remember(providerId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it.take(512) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            placeholder = { Text(if (saved) "Ключ сохранён · введите новый для замены" else "API-ключ") },
            label = { Text("Секретный ключ") }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            if (saved) {
                TextButton(onClick = {
                    settings.clearCloudTeacherApiKey(providerId)
                    apiKey = ""
                    saved = false
                }) { Text("Удалить ключ") }
            }
            TextButton(
                enabled = apiKey.isNotBlank(),
                onClick = {
                    settings.setCloudTeacherApiKey(providerId, apiKey)
                    apiKey = ""
                    saved = true
                    testResult = null
                }
            ) { Text("Сохранить ключ") }
            if (saved) {
                TextButton(
                    enabled = !testing,
                    onClick = {
                        scope.launch {
                            testing = true
                            testResult = runCatching {
                                val provider = com.nova.app.network.CloudTeacherProvider.fromId(providerId)
                                    ?: error("Неизвестный провайдер")
                                withContext(Dispatchers.IO) {
                                    com.nova.app.network.CloudTeacherClient().complete(
                                        provider = provider,
                                        apiKey = settings.cloudTeacherApiKey(providerId),
                                        messages = listOf(
                                            com.nova.app.network.TeacherMessage(
                                                "user",
                                                "Ответь одним словом: OK"
                                            )
                                        ),
                                        maxOutputTokens = 16
                                    )
                                }
                            }.fold(
                                onSuccess = { "Подключение работает: " + it.take(80) },
                                onFailure = { "Ошибка подключения: " + (it.message ?: "неизвестная ошибка") }
                            )
                            testing = false
                        }
                    }
                ) { Text(if (testing) "Проверка…" else "Проверить ключ") }
            }
        }
        Text(
            if (saved) "Ключ сохранён локально в зашифрованном виде" else "Не подключён",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        testResult?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (it.startsWith("Подключение")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }
    }
}
