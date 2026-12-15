package com.nova.app.network

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Клиент OpenAI-совместимого Chat Completions API (DeepSeek, OpenAI, OpenRouter,
 * Moonshot, а также локальные llama.cpp / vLLM / SGLang / LM Studio).
 *
 * Отличия от первой версии, из-за которых «не отвечало»:
 *  - URL собирается через [ChatEndpoint]: без пути дописывается `/v1`, поэтому
 *    запрос не уходит на несуществующий `/chat/completions` у корня сервера;
 *  - любая ошибка приходит как [Failure] с URL, HTTP-кодом и телом ответа,
 *    а не как голое `unexpected end of stream`;
 *  - чанки с `"content": null` больше не превращаются в литерал «null»;
 *  - есть повтор без стриминга (`stream = false`), если SSE-поток оборвался;
 *  - запрос ограничен `callTimeout`, чтобы индикатор занятости не висел вечно.
 */
class OpenAiClient {

    /** Ошибка обращения к API с причиной, пригодной для показа пользователю. */
    class Failure(message: String) : IOException(message)

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Отправляет историю диалога и возвращает полный текст ответа.
     * При `stream = true` текст по мере генерации отдаётся в [onDelta].
     *
     * @throws Failure если сервер недоступен, вернул ошибку или пустой ответ.
     */
    fun chat(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<Pair<String, String>>,
        stream: Boolean,
        onDelta: (String) -> Unit = {}
    ): String {
        val url = ChatEndpoint.chatCompletionsUrl(baseUrl)
        if (url.isEmpty()) {
            throw Failure("Base URL не задан: укажите адрес сервера в настройках")
        }

        val messagesArray = JSONArray()
        messages.forEach { (role, content) ->
            messagesArray.put(JSONObject().put("role", role).put("content", content))
        }
        val payload = JSONObject()
            .put("model", model)
            .put("stream", stream)
            .put("messages", messagesArray)
            .toString()

        val request = Request.Builder()
            .url(url)
            .apply {
                // Локальные серверы обычно работают без ключа — пустой Bearer
                // часть из них считает ошибкой авторизации.
                if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
            }
            .post(payload.toRequestBody(JSON))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw Failure(httpFailure(response, url))
                return if (stream) readStream(response, url, onDelta) else readFull(response, url)
            }
        } catch (failure: Failure) {
            throw failure
        } catch (error: IOException) {
            throw Failure(connectionFailure(error, url))
        }
    }

    /** Первая модель из `/v1/models` — для диагностики, что реально поднято на сервере. */
    fun probeModels(baseUrl: String, apiKey: String): String? {
        val url = ChatEndpoint.modelsUrl(baseUrl)
        if (url.isEmpty()) return null
        val request = Request.Builder()
            .url(url)
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .get()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else ChatProtocol.firstModelId(response.body.string())
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readStream(response: Response, url: String, onDelta: (String) -> Unit): String {
        val text = StringBuilder()
        var apiError: String? = null
        BufferedReader(InputStreamReader(response.body.byteStream(), Charsets.UTF_8)).use { reader ->
            while (true) {
                val line = try {
                    reader.readLine()
                } catch (error: IOException) {
                    // Обрыв после части ответа не считаем провалом: текст уже есть.
                    if (text.isEmpty()) throw Failure(streamFailure(error, url))
                    break
                } ?: break

                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data == "[DONE]") break

                val delta = ChatProtocol.deltaContent(line)
                if (delta != null) {
                    text.append(delta)
                    onDelta(delta)
                } else if (apiError == null && data.contains("\"error\"")) {
                    apiError = ChatProtocol.errorMessage(data)
                }
            }
        }
        if (text.isEmpty()) {
            throw Failure(
                apiError ?: ("Сервер закрыл поток без ответа ($url). " +
                    "Проверьте Base URL, имя модели и путь OpenAI API.")
            )
        }
        return text.toString()
    }

    private fun readFull(response: Response, url: String): String {
        val raw = response.body.string()
        val content = ChatProtocol.fullContent(raw)
        if (content.isNullOrEmpty()) {
            throw Failure(ChatProtocol.errorMessage(raw) ?: "Сервер вернул пустой ответ ($url)")
        }
        return content
    }

    private fun httpFailure(response: Response, url: String): String {
        val raw = try {
            response.body.string().take(300)
        } catch (_: Exception) {
            ""
        }
        val apiError = ChatProtocol.errorMessage(raw)
        val detail = apiError ?: raw.filter { !it.isWhitespace() }
        return buildString {
            append("HTTP ").append(response.code).append(" от ").append(url)
            if (detail.isNotEmpty()) append(": ").append(detail)
        }
    }

    private fun streamFailure(error: IOException, url: String): String =
        (error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName) +
            " · $url · поток SSE оборвался до первого токена"

    private fun connectionFailure(error: IOException, url: String): String {
        val hint = when (error) {
            is java.net.ConnectException -> "сервер не отвечает: проверьте, что он запущен и порт верный"
            is java.net.SocketTimeoutException -> "таймаут: сервер не ответил вовремя"
            is java.net.UnknownHostException -> "адрес не разрешается, проверьте хост"
            is javax.net.ssl.SSLException -> "ошибка TLS: для локального http:// нужен префикс http://"
            else -> null
        }
        val reason = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        return buildString {
            append(reason)
            if (!reason.contains(url)) append(" · ").append(url)
            if (hint != null) append(" · ").append(hint)
            // 10.0.2.2 — псевдоним хост-машины только внутри Android-эмулятора.
            // На реальном телефоне этот адрес недоступен: соединение рвётся точно
            // так же, как при выключенном сервере, что вводит в заблуждение.
            if (url.contains("10.0.2.2")) {
                append(" · 10.0.2.2 доступен только в эмуляторе: на телефоне укажите " +
                    "локальный IP компьютера (например 192.168.х.х) и запустите сервер " +
                    "на 0.0.0.0, чтобы он принимал внешние подключения")
            }
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
