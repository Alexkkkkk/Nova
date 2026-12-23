package com.nova.app.network

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Supported optional cloud teachers. No provider is enabled by default. */
enum class CloudTeacherProvider(
    val id: String,
    val title: String,
    val defaultModel: String,
    val endpoint: String,
    val protocol: Protocol
) {
    OPENAI("openai", "OpenAI", "gpt-4.1-mini", "https://api.openai.com/v1/chat/completions", Protocol.OPENAI),
    GEMINI("gemini", "Google Gemini", "gemini-2.5-flash", "https://generativelanguage.googleapis.com/v1beta", Protocol.GEMINI),
    ANTHROPIC("anthropic", "Anthropic Claude", "claude-sonnet-4-5", "https://api.anthropic.com/v1/messages", Protocol.ANTHROPIC),
    DEEPSEEK("deepseek", "DeepSeek", "deepseek-chat", "https://api.deepseek.com/chat/completions", Protocol.OPENAI),
    QWEN("qwen", "Qwen", "qwen-plus", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions", Protocol.OPENAI),
    GROK("grok", "xAI Grok", "grok-3-mini", "https://api.x.ai/v1/chat/completions", Protocol.OPENAI),
    MISTRAL("mistral", "Mistral", "mistral-small-latest", "https://api.mistral.ai/v1/chat/completions", Protocol.OPENAI);

    enum class Protocol { OPENAI, GEMINI, ANTHROPIC }

    companion object {
        fun fromId(id: String): CloudTeacherProvider? = entries.firstOrNull { it.id == id }
    }
}

/** A deliberately explicit request. Callers must obtain user consent before passing chat data. */
data class TeacherMessage(val role: String, val content: String)

/**
 * Optional cloud inference adapter. It never reads chat history or credentials itself,
 * never logs request bodies/keys, and only sends the messages supplied by the caller.
 */
class CloudTeacherClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()
) {
    fun complete(
        provider: CloudTeacherProvider,
        apiKey: String,
        messages: List<TeacherMessage>,
        model: String = provider.defaultModel,
        maxOutputTokens: Int = 1024
    ): String {
        require(apiKey.isNotBlank()) { "API-ключ провайдера не задан" }
        require(model.isNotBlank() && model.length <= 120) { "Некорректное имя модели" }
        require(messages.isNotEmpty()) { "Пустой запрос" }
        require(messages.size <= 64) { "Слишком много сообщений в запросе" }
        require(maxOutputTokens in 1..8192) { "Некорректный лимит генерации" }
        require(messages.all { it.role in setOf("system", "user", "assistant") && it.content.length <= 32_000 }) {
            "Некорректная история запроса"
        }

        val request = when (provider.protocol) {
            CloudTeacherProvider.Protocol.OPENAI -> openAiRequest(provider, apiKey, messages, model, maxOutputTokens)
            CloudTeacherProvider.Protocol.GEMINI -> geminiRequest(provider, apiKey, messages, model, maxOutputTokens)
            CloudTeacherProvider.Protocol.ANTHROPIC -> anthropicRequest(apiKey, messages, model, maxOutputTokens)
        }
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                // Do not surface response bodies: some gateways echo request metadata.
                throw IOException("Провайдер ${provider.title} вернул HTTP ${response.code}")
            }
            return try {
                extractText(provider.protocol, JSONObject(body)).also {
                    if (it.isBlank()) throw IOException("Провайдер ${provider.title} вернул пустой ответ")
                }
            } catch (error: IOException) {
                throw error
            } catch (error: Exception) {
                throw IOException("Не удалось разобрать ответ ${provider.title}", error)
            }
        }
    }

    private fun openAiRequest(
        provider: CloudTeacherProvider,
        key: String,
        messages: List<TeacherMessage>,
        model: String,
        maxTokens: Int
    ): Request {
        val payload = JSONObject()
            .put("model", model)
            .put("messages", JSONArray().apply {
                messages.forEach { put(JSONObject().put("role", it.role).put("content", it.content)) }
            })
            .put("max_tokens", maxTokens)
        return Request.Builder()
            .url(provider.endpoint)
            .header("Authorization", "Bearer ${key.trim()}")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(JSON))
            .build()
    }

    internal fun geminiRequest(
        provider: CloudTeacherProvider,
        key: String,
        messages: List<TeacherMessage>,
        model: String,
        maxTokens: Int
    ): Request {
        val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val payload = JSONObject()
            .put("contents", JSONArray().apply {
                messages.filter { it.role != "system" }.forEach {
                    put(JSONObject()
                        .put("role", if (it.role == "assistant") "model" else "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", it.content))))
                }
            })
            .put("generationConfig", JSONObject().put("maxOutputTokens", maxTokens))
        if (system.isNotBlank()) {
            payload.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        }
        val url = "${provider.endpoint}/models/${model}:generateContent"
        return Request.Builder()
            .url(url)
            // Keep credentials out of URLs, which are commonly copied into proxy/access logs.
            .header("x-goog-api-key", key.trim())
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON))
            .build()
    }

    private fun anthropicRequest(
        key: String,
        messages: List<TeacherMessage>,
        model: String,
        maxTokens: Int
    ): Request {
        val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val payload = JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("messages", JSONArray().apply {
                messages.filter { it.role != "system" }.forEach {
                    put(JSONObject()
                        .put("role", if (it.role == "assistant") "assistant" else "user")
                        .put("content", it.content))
                }
            })
        if (system.isNotBlank()) payload.put("system", system)
        return Request.Builder()
            .url(CloudTeacherProvider.ANTHROPIC.endpoint)
            .header("x-api-key", key.trim())
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON))
            .build()
    }

    private fun extractText(protocol: CloudTeacherProvider.Protocol, json: JSONObject): String =
        when (protocol) {
            CloudTeacherProvider.Protocol.OPENAI ->
                json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
            CloudTeacherProvider.Protocol.GEMINI ->
                json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")
                    ?.optJSONArray("parts")?.let { parts ->
                        (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text") }
                            .filter { it.isNotBlank() }.joinToString("")
                    }.orEmpty()
            CloudTeacherProvider.Protocol.ANTHROPIC ->
                json.optJSONArray("content")?.let { parts ->
                    (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text") }
                        .filter { it.isNotBlank() }.joinToString("")
                }.orEmpty()
        }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
