package com.nova.app.network

/**
 * Приведение адреса сервера к корректному URL OpenAI-совместимого API.
 *
 * Пользователь вводит адрес как удобно: `http://10.0.2.2:8000`,
 * `http://10.0.2.2:8000/v1`, иногда сразу полный путь `/v1/chat/completions`.
 * Раньше клиент всегда дописывал только `/chat/completions`, поэтому для
 * `http://10.0.2.2:8000` запрос уходил на несуществующий путь, сервер закрывал
 * соединение, и наружу выходило `unexpected end of stream`.
 *
 * Правила:
 *  - схема `http://` добавляется, если её не указали;
 *  - если путь пустой, подставляется `/v1` (llama.cpp server, vLLM, LM Studio);
 *  - если путь задан явно, он сохраняется как есть (`/openai`, `/api/v1`, ...);
 *  - полный путь `/chat/completions` или `/models` не дублируется.
 */
object ChatEndpoint {

    private const val CHAT_PATH = "/chat/completions"
    private const val MODELS_PATH = "/models"
    private const val VERSION_PATH = "/v1"

    private val HAS_SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.\\-]*://")
    private val ORIGIN_AND_PATH = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*://[^/]+)(.*)$")

    fun chatCompletionsUrl(baseUrl: String): String = resolve(baseUrl, CHAT_PATH)

    fun modelsUrl(baseUrl: String): String = resolve(baseUrl, MODELS_PATH)

    /** Нормализованный base URL для хранения в настройках (без завершающих слэшей). */
    fun normalizeBaseUrl(baseUrl: String): String = absolute(baseUrl)?.trimEnd('/') ?: baseUrl.trim()

    private fun resolve(baseUrl: String, suffix: String): String {
        val absolute = absolute(baseUrl) ?: return ""
        val trimmed = absolute.trimEnd('/')
        if (trimmed.endsWith(suffix)) return trimmed
        val match = ORIGIN_AND_PATH.find(trimmed) ?: return trimmed + suffix
        val origin = match.groupValues[1]
        val path = match.groupValues[2].trimEnd('/')
        if (path.isEmpty()) return origin + VERSION_PATH + suffix
        return origin + path + suffix
    }

    private fun absolute(baseUrl: String): String? {
        val trimmed = baseUrl.trim()
        if (trimmed.isEmpty()) return null
        return if (HAS_SCHEME.containsMatchIn(trimmed)) trimmed else "http://$trimmed"
    }
}
