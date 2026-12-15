package com.nova.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nova.app.ai.AiEngine
import com.nova.app.ai.LocalAiEngine
import com.nova.app.data.SettingsRepository
import com.nova.app.data.ThemeRepository
import com.nova.app.data.db.ConversationEntity
import com.nova.app.data.db.MessageEntity
import com.nova.app.data.db.NovaDatabase
import com.nova.app.network.ChatEndpoint
import com.nova.app.network.GitHubClient
import com.nova.app.network.OpenAiClient
import com.nova.app.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class GitHubUiState(
    val connectedLogin: String? = null,
    val connecting: Boolean = false,
    val publishing: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

data class UiMessage(
    val id: Long,
    val role: String,
    val content: String
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(app: Application) : AndroidViewModel(app) {

    private val dao = NovaDatabase.get(app).chatDao()
    private val settings = SettingsRepository.get(app)
    private val client = OpenAiClient()
    private val githubClient = GitHubClient()
    private val localEngine: AiEngine = LocalAiEngine()
    private val themeRepository = ThemeRepository.get(app)

    val conversations: StateFlow<List<ConversationEntity>> = dao.observeConversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _currentConversationId = MutableStateFlow<Long?>(null)
    val currentConversationId: StateFlow<Long?> = _currentConversationId

    val messages: StateFlow<List<UiMessage>> = _currentConversationId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList())
            else dao.observeMessages(id).map { list ->
                list.map { UiMessage(it.id, it.role, it.content) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _streaming = MutableStateFlow<String?>(null)
    val streaming: StateFlow<String?> = _streaming

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    val themeMode: StateFlow<ThemeMode> = themeRepository.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.SYSTEM)

    private val _githubState = MutableStateFlow(
        GitHubUiState(connectedLogin = settings.githubLogin.takeIf { settings.hasGitHubToken })
    )
    val githubState: StateFlow<GitHubUiState> = _githubState

    fun currentBaseUrl(): String = settings.baseUrl
    fun currentModel(): String = settings.model
    fun hasApiKey(): Boolean = settings.hasApiKey

    /** True when the user explicitly selected a non-default endpoint, including a local Kimi server. */
    fun usesConfiguredEndpoint(): Boolean =
        settings.hasApiKey || settings.baseUrl != SettingsRepository.DEFAULT_BASE_URL

    fun connectGitHub(token: String) {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            _githubState.value = _githubState.value.copy(error = "Введите GitHub fine-grained token")
            return
        }
        if (_githubState.value.connecting) return
        _githubState.value = _githubState.value.copy(connecting = true, message = null, error = null)
        viewModelScope.launch {
            try {
                val user = withContext(Dispatchers.IO) { githubClient.verifyToken(cleanToken) }
                settings.githubToken = cleanToken
                settings.githubLogin = user.login
                _githubState.value = GitHubUiState(connectedLogin = user.login)
            } catch (error: Exception) {
                _githubState.value = _githubState.value.copy(
                    connecting = false,
                    error = error.message ?: "Не удалось подключиться к GitHub"
                )
            }
        }
    }

    fun disconnectGitHub() {
        settings.clearGitHubCredentials()
        _githubState.value = GitHubUiState(message = "GitHub отключён; сохранённый токен удалён с устройства")
    }

    fun publishGitHubFile(
        repository: String,
        path: String,
        content: String,
        commitMessage: String,
        branch: String
    ) {
        val token = settings.githubToken
        if (token.isBlank()) {
            _githubState.value = _githubState.value.copy(error = "Сначала подключите GitHub")
            return
        }
        if (_githubState.value.publishing) return
        val parts = repository.trim().split('/')
        if (parts.size != 2 || parts.any { it.isBlank() }) {
            _githubState.value = _githubState.value.copy(error = "Репозиторий укажите в формате owner/repo")
            return
        }

        _githubState.value = _githubState.value.copy(publishing = true, message = null, error = null)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    githubClient.commitFile(
                        token = token,
                        owner = parts[0],
                        repository = parts[1],
                        path = path,
                        content = content,
                        commitMessage = commitMessage,
                        branch = branch
                    )
                }
                val url = result.fileUrl?.let { " Файл: $it" }.orEmpty()
                _githubState.value = _githubState.value.copy(
                    publishing = false,
                    message = "Коммит отправлен (${result.commitSha.take(12)}).$url",
                    error = null
                )
            } catch (error: Exception) {
                _githubState.value = _githubState.value.copy(
                    publishing = false,
                    error = error.message ?: "Не удалось отправить файл на GitHub"
                )
            }
        }
    }

    fun saveSettings(baseUrl: String, model: String, apiKey: String) {
        if (baseUrl.isNotBlank()) settings.baseUrl = ChatEndpoint.normalizeBaseUrl(baseUrl)
        if (model.isNotBlank()) settings.model = model.trim()
        if (apiKey.isNotBlank()) settings.apiKey = apiKey.trim()
    }

    fun newConversation() {
        _currentConversationId.value = null
        _error.value = null
    }

    fun openConversation(id: Long) {
        _currentConversationId.value = id
        _error.value = null
    }

    fun deleteConversation(conversation: ConversationEntity) {
        viewModelScope.launch {
            dao.deleteConversation(conversation)
            if (_currentConversationId.value == conversation.id) _currentConversationId.value = null
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { themeRepository.setThemeMode(mode) }
    }

    fun showError(message: String) {
        _error.value = message
    }

    fun send(text: String) {
        val content = text.trim()
        if (content.isEmpty() || _busy.value) return
        viewModelScope.launch {
            var convId = _currentConversationId.value
            if (convId == null) {
                convId = dao.insertConversation(
                    ConversationEntity(
                        title = content.take(40),
                        createdAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis()
                    )
                )
                _currentConversationId.value = convId
            }
            val cid: Long = convId
            val now = System.currentTimeMillis()
            dao.insertMessage(
                MessageEntity(conversationId = cid, role = "user", content = content, createdAt = now)
            )
            dao.touch(cid, now)

            val history: List<Pair<String, String>> = dao.getMessages(cid).map { it.role to it.content }

            _busy.value = true
            _error.value = null
            val sb = StringBuilder()
            _streaming.value = ""
            if (usesConfiguredEndpoint()) {
                // Порядок деградации: SSE-стрим → тот же запрос без стриминга →
                // диагностика /v1/models → локальный ответ. Причина всегда в баннере.
                var failure = withContext(Dispatchers.IO) { requestReply(history, sb, stream = true) }
                if (sb.isEmpty() && failure != null) {
                    failure = withContext(Dispatchers.IO) { requestReply(history, sb, stream = false) }
                }
                if (sb.isEmpty() && failure != null) {
                    val models = withContext(Dispatchers.IO) {
                        client.probeModels(settings.baseUrl, settings.apiKey)
                    }
                    failure = if (!models.isNullOrBlank()) {
                        "$failure · но /v1/models отвечает, на сервере модель: $models"
                    } else {
                        "$failure · /v1/models тоже не ответил"
                    }
                    // Сервер недоступен/ответил ошибкой — отвечаем локально,
                    // чтобы пользователь всегда получил реакцию. Ответ помечается,
                    // чтобы rule-based заглушку нельзя было принять за ответ модели.
                    val localReply = withContext(Dispatchers.Default) { localEngine.generate(history) }
                    sb.append("[Автономный режим — сервер недоступен]\n\n").append(localReply)
                    _streaming.value = sb.toString()
                }
                if (failure != null) _error.value = failure
            } else {
                val localReply = withContext(Dispatchers.Default) {
                    localEngine.generate(history)
                }
                sb.append(localReply)
                _streaming.value = sb.toString()
            }
            if (sb.isNotEmpty()) {
                dao.insertMessage(
                    MessageEntity(
                        conversationId = cid,
                        role = "assistant",
                        content = sb.toString(),
                        createdAt = System.currentTimeMillis()
                    )
                )
                dao.touch(cid, System.currentTimeMillis())
            }
            _streaming.value = null
            _busy.value = false
        }
    }

    /**
     * Один запрос к OpenAI-совместимому API. Возвращает текст ошибки или null при успехе.
     * Найденный ответ дописывается в [sb]; во время стриминга обновляется [_streaming].
     */
    private fun requestReply(
        history: List<Pair<String, String>>,
        sb: StringBuilder,
        stream: Boolean
    ): String? {
        val produced = StringBuilder()
        return try {
            val full = client.chat(
                baseUrl = settings.baseUrl,
                apiKey = settings.apiKey,
                model = settings.model,
                messages = history,
                stream = stream,
                onDelta = { delta ->
                    produced.append(delta)
                    _streaming.value = sb.toString() + produced.toString()
                }
            )
            if (produced.isEmpty() && full.isNotEmpty()) produced.append(full)
            if (produced.isNotEmpty()) {
                sb.append(produced)
                _streaming.value = sb.toString()
            }
            null
        } catch (error: Throwable) {
            if (produced.isNotEmpty()) {
                sb.append(produced)
                _streaming.value = sb.toString()
            }
            error.message ?: error.javaClass.simpleName
        }
    }
}
