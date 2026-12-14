package com.nova.app.network

import org.json.JSONObject

/**
 * Разбор ответов OpenAI-совместимого API без привязки к сети — чистые функции,
 * которые проверяются обычными JVM-тестами.
 *
 * Отдельно закрывает известную ловушку `org.json`: `optString("content")` для
 * `"content": null` возвращает строку `"null"`, поэтому первый чанк стрима
 * (`{"delta":{"role":"assistant"}}`) добавлял в ответ литерал «null».
 */
object ChatProtocol {

    /** Текст дельты из строки SSE. null — строка не несёт контента. */
    fun deltaContent(line: String): String? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("data:")) return null
        val payload = trimmed.removePrefix("data:").trim()
        if (payload.isEmpty() || payload == "[DONE]") return null
        val delta = try {
            JSONObject(payload).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
        } catch (_: Exception) {
            null
        } ?: return null
        return content(delta)
    }

    /** Текст полного ответа (stream = false): choices[0].message.content. */
    fun fullContent(json: String): String? {
        val root = parse(json) ?: return null
        val choice = root.optJSONArray("choices")?.optJSONObject(0) ?: return null
        choice.optJSONObject("message")?.let { return content(it) }
        if (!choice.isNull("text")) return choice.optString("text").takeIf { it.isNotEmpty() }
        return null
    }

    /** Сообщение об ошибке из тела ответа: error.message, detail или message. */
    fun errorMessage(json: String): String? {
        val root = parse(json) ?: return null
        root.optJSONObject("error")?.let { error ->
            if (!error.isNull("message")) {
                error.optString("message").takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        if (!root.isNull("detail")) {
            val detail = root.optString("detail")
            if (detail.isNotBlank()) return detail
        }
        if (!root.isNull("message")) {
            root.optString("message").takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    /** Имя первой модели из /models — для диагностики, что реально загружено. */
    fun firstModelId(json: String): String? {
        val root = parse(json) ?: return null
        val first = root.optJSONArray("data")?.optJSONObject(0) ?: return null
        if (first.isNull("id")) return null
        return first.optString("id").takeIf { it.isNotBlank() }
    }

    private fun content(node: JSONObject): String? {
        if (node.isNull("content")) return null
        return node.optString("content").takeIf { it.isNotEmpty() }
    }

    private fun parse(json: String): JSONObject? = try {
        if (json.isBlank()) null else JSONObject(json)
    } catch (_: Exception) {
        null
    }
}
