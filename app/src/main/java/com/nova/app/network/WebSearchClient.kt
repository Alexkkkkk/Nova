package com.nova.app.network

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String
)

/**
 * Explicit, privacy-conscious web search. Only an explicit command or request
 * is sent to DuckDuckGo. Ordinary chat remains on-device.
 * No account, API key, chat history, or user credentials are sent.
 */
class WebSearchClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    fun search(query: String): List<WebSearchResult> {
        val cleanQuery = query.trim().take(MAX_QUERY_CHARS)
        require(cleanQuery.isNotBlank()) { "Введите поисковый запрос" }
        val encoded = URLEncoder.encode(cleanQuery, StandardCharsets.UTF_8.name())
        val request = Request.Builder()
            .url("https://html.duckduckgo.com/html/?q=$encoded")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            .header("Accept", "text/html")
            .get()
            .build()

        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw java.io.IOException("Поиск в интернете недоступен (HTTP ${response.code})")
            }
            val html = response.body?.string().orEmpty()
            if (html.length > MAX_HTML_CHARS) {
                throw java.io.IOException("Ответ поисковой системы слишком большой")
            }
            return parseResults(html)
        }
    }

    private fun parseResults(html: String): List<WebSearchResult> {
        val anchors = ANCHOR.findAll(html).mapNotNull { match ->
            val attributes = match.groupValues[1]
            if (!CLASS_ATTRIBUTE.find(attributes)?.groupValues?.get(1).orEmpty()
                    .split(Regex("\\s+")).contains("result__a")
            ) return@mapNotNull null
            val href = ATTRIBUTE_HREF.find(attributes)?.groupValues?.get(1) ?: return@mapNotNull null
            val title = cleanHtml(match.groupValues[2])
            val url = unwrapUrl(decodeHtml(href))
            if (title.isBlank() || !url.startsWith("https://")) return@mapNotNull null
            title to url
        }.toList()

        val snippets = ANCHOR.findAll(html).mapNotNull { match ->
            val classes = CLASS_ATTRIBUTE.find(match.groupValues[1])?.groupValues?.get(1).orEmpty()
            if (!classes.split(Regex("\\s+")).contains("result__snippet")) null
            else cleanHtml(match.groupValues[2]).takeIf { it.isNotBlank() }
        }.toList()

        return anchors.distinctBy { it.second }.take(MAX_RESULTS).mapIndexed { index, pair ->
            WebSearchResult(
                title = pair.first.take(MAX_TITLE_CHARS),
                url = pair.second,
                snippet = snippets.getOrNull(index)?.take(MAX_SNIPPET_CHARS).orEmpty()
            )
        }
    }

    private fun unwrapUrl(raw: String): String = runCatching {
        val normalized = when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> "https://duckduckgo.com$raw"
            else -> raw
        }
        val uri = URI(normalized)
        if (uri.host?.endsWith("duckduckgo.com") == true) {
            val target = uri.rawQuery.orEmpty().split('&')
                .firstOrNull { it.startsWith("uddg=") }
                ?.substringAfter("uddg=")
            target?.let { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }.orEmpty()
        } else normalized
    }.getOrDefault(raw)

    private fun cleanHtml(value: String): String =
        decodeHtml(value.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?s)<[^>]+>"), " "))
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun decodeHtml(value: String): String {
        var result = value
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'", ignoreCase = true)
            .replace("&apos;", "'", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
            .replace("&nbsp;", " ", ignoreCase = true)
        result = NUMERIC_ENTITY.replace(result) { match ->
            runCatching {
                val token = match.groupValues[1]
                val codePoint = if (token.startsWith("#x", true)) {
                    token.drop(2).toInt(16)
                } else token.drop(1).toInt()
                String(Character.toChars(codePoint))
            }.getOrDefault(match.value)
        }
        return result
    }

    companion object {
        private const val MAX_QUERY_CHARS = 240
        private const val MAX_HTML_CHARS = 1_500_000
        private const val MAX_RESULTS = 5
        private const val MAX_TITLE_CHARS = 180
        private const val MAX_SNIPPET_CHARS = 420
        private val ANCHOR = Regex("(?is)<a\\b([^>]*)>(.*?)</a>")
        private val CLASS_ATTRIBUTE = Regex("(?i)class\\s*=\\s*[\"']([^\"']*)[\"']")
        private val ATTRIBUTE_HREF = Regex("(?i)href\\s*=\\s*[\"']([^\"']+)[\"']")
        private val NUMERIC_ENTITY = Regex("&#(x[0-9a-f]+|[0-9]+);", RegexOption.IGNORE_CASE)
    }
}

/** Only explicit user intent can send a query outside the device. */
object WebSearchIntent {
    private val explicitPhrases = listOf(
        "можешь поискать в интернете", "можешь найти в интернете",
        "пожалуйста найди в интернете", "посмотреть информацию в интернете",
        "найди информацию в интернете", "поищи информацию в интернете",
        "найди в интернете", "поищи в интернете",
        "проверь в интернете", "проверь информацию в интернете", "посмотри в интернете",
        "посмотри информацию в интернете", "узнай в интернете",
        "найди в сети", "поищи в сети", "проверь онлайн",
        "найди онлайн", "поищи онлайн",
        "search the web", "search online", "look up online",
        "look this up", "find online"
    )

    private val negatedPhrases = listOf(
        "не ищи в интернете", "не нужно искать в интернете",
        "не надо искать в интернете", "не ищи онлайн",
        "don't search the web", "do not search the web",
        "don't search online", "do not search online"
    )

    fun queryFor(message: String): String? {
        val clean = message.trim()
        if (clean.isBlank()) return null

        if (clean.startsWith("/search", ignoreCase = true)) {
            if (clean.equals("/search", ignoreCase = true)) return null
            if (!clean.startsWith("/search ", ignoreCase = true)) return null
            return clean.substringAfter(' ').trim()
                .take(MAX_QUERY_CHARS)
                .takeIf { it.isNotBlank() }
        }

        val lower = clean.lowercase()
        if (negatedPhrases.any(lower::contains)) return null

        val phrase = explicitPhrases.firstOrNull(lower::contains) ?: return null
        val index = lower.indexOf(phrase)
        val before = clean.substring(0, index).trim()
        // Do not treat quoted advice or recommendations as a user search command.
        // Explicit intent phrases must begin the message (or be the full matched phrase).
        if (before.isNotBlank()) return null
        val after = clean.substring(index + phrase.length).trim()
        // A polite lead-in such as "Рекомендую" is not part of the query.
        val query = if (after.isNotBlank()) after else before
        val normalized = query
            .replace(Regex("(?iu)^(?:о|об|про|по поводу|на тему)\\s+"), "")
            .trim()
            .trimStart(':', '-', ' ', ',', '—')
        return normalized.take(MAX_QUERY_CHARS).takeIf { it.isNotBlank() }
    }

    private const val MAX_QUERY_CHARS = 240
}
