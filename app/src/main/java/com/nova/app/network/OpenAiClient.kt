package com.nova.app.network

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Минимальный клиент OpenAI-совместимого Chat Completions API со стримингом (SSE).
 * Работает с DeepSeek, OpenAI, Moonshot (Kimi), OpenRouter и любым совместимым сервером.
 */
class OpenAiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // SSE-стрим не должен обрываться по таймауту
        .build()

    fun stream(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<Pair<String, String>>,
        onDelta: (String) -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ) {
        val messagesArray = JSONArray()
        messages.forEach { (role, content) ->
            messagesArray.put(JSONObject().put("role", role).put("content", content))
        }
        val body = JSONObject()
            .put("model", model)
            .put("stream", true)
            .put("messages", messagesArray)
            .toString()

        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/chat/completions")
            .apply {
                // Локальные серверы (vLLM/SGLang/LM Studio) обычно работают без ключа —
                // не отправляем пустой Bearer, который часть серверов считает ошибкой.
                if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
            }
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = try {
                        response.body?.string()?.take(500)
                    } catch (_: Exception) {
                        ""
                    }
                    onError("HTTP ${response.code}: $err")
                    return
                }
                val stream = response.body?.byteStream()
                if (stream == null) {
                    onError("Пустой ответ сервера")
                    return
                }
                val reader = BufferedReader(InputStreamReader(stream))
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    try {
                        val delta = JSONObject(data)
                            .optJSONArray("choices")?.optJSONObject(0)
                            ?.optJSONObject("delta")?.optString("content") ?: ""
                        if (delta.isNotEmpty()) onDelta(delta)
                    } catch (_: Exception) {
                        // пропускаем некорректные строки SSE
                    }
                }
                onDone()
            }
        } catch (e: Exception) {
            onError(e.message ?: "Ошибка сети")
        }
    }
}
