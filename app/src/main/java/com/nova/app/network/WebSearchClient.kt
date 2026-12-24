package com.nova.app.network

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class WebSearchResult(val title: String, val url: String, val snippet: String)

/**
 * Explicit web search with a second provider. Only the user's search query is
 * sent externally; ordinary chat history and credentials stay on-device.
 */
class WebSearchClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .callTimeout(9, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    @Volatile var lastProvider: String = "none"
        private set

    fun search(query: String): List<WebSearchResult> {
        val clean = query.trim().take(MAX_QUERY_CHARS)
        require(clean.isNotBlank()) { "Введите поисковый запрос" }
        val failures = mutableListOf<String>()

        try {
            val results = searchDuckDuckGo(clean)
            if (results.isNotEmpty()) { lastProvider = "duckduckgo"; return results }
            failures += "DuckDuckGo: пустая выдача"
        } catch (error: Exception) {
            if (error is java.util.concurrent.CancellationException) throw error
            failures += "DuckDuckGo: " + (error.message ?: error.javaClass.simpleName)
        }

        try {
            val results = searchBingRss(clean)
            if (results.isNotEmpty()) { lastProvider = "bing-rss"; return results }
            failures += "Bing RSS: пустая выдача"
        } catch (error: Exception) {
            if (error is java.util.concurrent.CancellationException) throw error
            failures += "Bing RSS: " + (error.message ?: error.javaClass.simpleName)
        }
        lastProvider = "failed"
        throw java.io.IOException("Поисковые службы не вернули результаты: " + failures.joinToString("; "))
    }

    private fun searchDuckDuckGo(query: String): List<WebSearchResult> {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val request = Request.Builder()
            .url("https://html.duckduckgo.com/html/?q=$encoded")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html")
            .get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("HTTP " + response.code)
            val html = response.body?.string().orEmpty()
            if (html.length > MAX_RESPONSE_CHARS) throw java.io.IOException("Ответ слишком большой")
            val results = parseDuckDuckGo(html)
            if (results.isEmpty() && (html.contains("captcha", true) ||
                    html.contains("anomaly", true) || html.contains("challenge", true))
            ) throw java.io.IOException("поисковик ограничил автоматический запрос")
            return results
        }
    }

    private fun searchBingRss(query: String): List<WebSearchResult> {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val request = Request.Builder()
            .url("https://www.bing.com/search?format=rss&q=$encoded")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/rss+xml, application/xml, text/xml")
            .get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("HTTP " + response.code)
            val xml = response.body?.string().orEmpty()
            if (xml.length > MAX_RESPONSE_CHARS) throw java.io.IOException("Ответ слишком большой")
            return parseBingRss(xml)
        }
    }

    internal fun parseDuckDuckGo(html: String): List<WebSearchResult> {
        val results = ANCHOR.findAll(html).mapNotNull { match ->
            val attrs = match.groupValues[1]
            if (!hasClass(attrs, "result__a")) return@mapNotNull null
            val href = HREF.find(attrs)?.groupValues?.get(1) ?: return@mapNotNull null
            val title = cleanHtml(match.groupValues[2])
            val url = unwrapDuckDuckGoUrl(decodeHtml(href))
            if (title.isBlank() || !isHttpUrl(url)) null else title to url
        }.toList()
        val snippets = ANCHOR.findAll(html).mapNotNull { match ->
            if (hasClass(match.groupValues[1], "result__snippet"))
                cleanHtml(match.groupValues[2]).takeIf { it.isNotBlank() }
            else null
        }.toList()
        return results.distinctBy { it.second }.take(MAX_RESULTS).mapIndexed { index, item ->
            WebSearchResult(item.first.take(MAX_TITLE_CHARS), item.second,
                snippets.getOrNull(index).orEmpty().take(MAX_SNIPPET_CHARS))
        }
    }

    internal fun parseBingRss(xml: String): List<WebSearchResult> =
        RSS_ITEM.findAll(xml).mapNotNull { match ->
            val item = match.groupValues[1]
            val title = xmlText(RSS_TITLE.find(item)?.groupValues?.get(1).orEmpty())
            val url = xmlText(RSS_LINK.find(item)?.groupValues?.get(1).orEmpty())
            val snippet = xmlText(RSS_DESCRIPTION.find(item)?.groupValues?.get(1).orEmpty())
            if (title.isBlank() || !isHttpUrl(url)) null
            else WebSearchResult(title.take(MAX_TITLE_CHARS), url, snippet.take(MAX_SNIPPET_CHARS))
        }.distinctBy { it.url }.take(MAX_RESULTS).toList()

    private fun hasClass(attributes: String, name: String): Boolean =
        CLASS.find(attributes)?.groupValues?.get(1)?.split(Regex("\\s+"))?.contains(name) == true

    private fun unwrapDuckDuckGoUrl(raw: String): String = runCatching {
        val normalized = when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> "https://duckduckgo.com$raw"
            else -> raw
        }
        val uri = URI(normalized)
        if (uri.host?.endsWith("duckduckgo.com") == true) {
            uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("uddg=") }
                ?.substringAfter("uddg=")
                ?.let { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }.orEmpty()
        } else normalized
    }.getOrDefault(raw)

    private fun isHttpUrl(value: String): Boolean =
        value.startsWith("https://", true) || value.startsWith("http://", true)

    private fun cleanHtml(value: String): String =
        decodeHtml(value.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?s)<[^>]+>"), " "))
            .replace(Regex("\\s+"), " ").trim()

    private fun xmlText(value: String): String {
        val text = value.trim().removePrefix("<![CDATA[").removeSuffix("]]>")
        return decodeHtml(text.replace(Regex("(?s)<[^>]+>"), " "))
            .replace(Regex("\\s+"), " ").trim()
    }

    private fun decodeHtml(value: String): String {
        var result = value.replace("&amp;", "&", true).replace("&quot;", "\"", true)
            .replace("&#39;", "'", true).replace("&apos;", "'", true)
            .replace("&lt;", "<", true).replace("&gt;", ">", true)
            .replace("&nbsp;", " ", true)
        result = NUMERIC_ENTITY.replace(result) { match ->
            runCatching {
                val token = match.groupValues[1]
                val codePoint = if (token.startsWith("#x", true)) token.drop(2).toInt(16)
                    else token.drop(1).toInt()
                String(Character.toChars(codePoint))
            }.getOrDefault(match.value)
        }
        return result
    }

    companion object {
        private const val MAX_QUERY_CHARS = 240
        private const val MAX_RESPONSE_CHARS = 1_500_000
        private const val MAX_RESULTS = 5
        private const val MAX_TITLE_CHARS = 180
        private const val MAX_SNIPPET_CHARS = 420
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
        private val ANCHOR = Regex("(?is)<a\\b([^>]*)>(.*?)</a>")
        private val CLASS = Regex("(?i)class\\s*=\\s*[\"']([^\"']*)[\"']")
        private val HREF = Regex("(?i)href\\s*=\\s*[\"']([^\"']+)[\"']")
        private val NUMERIC_ENTITY = Regex("&#(x[0-9a-f]+|[0-9]+);", RegexOption.IGNORE_CASE)
        private val RSS_ITEM = Regex("(?is)<item\\b[^>]*>(.*?)</item>")
        private val RSS_TITLE = Regex("(?is)<title\\b[^>]*>(.*?)</title>")
        private val RSS_LINK = Regex("(?is)<link\\b[^>]*>(.*?)</link>")
        private val RSS_DESCRIPTION = Regex("(?is)<description\\b[^>]*>(.*?)</description>")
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
            return clean.substringAfter(' ').trim().take(MAX_QUERY_CHARS).takeIf { it.isNotBlank() }
        }
        val lower = clean.lowercase()
        if (negatedPhrases.any(lower::contains)) return null
        val phrase = explicitPhrases.firstOrNull(lower::contains) ?: return null
        val index = lower.indexOf(phrase)
        val before = clean.substring(0, index).trim()
        if (before.isNotBlank()) return null
        val after = clean.substring(index + phrase.length).trim()
        val query = if (after.isNotBlank()) after else before
        val normalized = query.replace(Regex("(?iu)^(?:о|об|про|по поводу|на тему)\\s+"), "")
            .trim().trimStart(':', '-', ' ', ',', '—')
        return normalized.take(MAX_QUERY_CHARS).takeIf { it.isNotBlank() }
    }

    private const val MAX_QUERY_CHARS = 240
}
