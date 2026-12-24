package com.nova.app.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebSearchIntentTest {
    @Test
    fun slashSearchExtractsQuery() {
        assertEquals(
            "latest Android security bulletin",
            WebSearchIntent.queryFor("/search latest Android security bulletin")
        )
    }

    @Test
    fun naturalLanguageSearchRequiresAndExtractsExplicitIntent() {
        assertEquals(
            "новости Kotlin",
            WebSearchIntent.queryFor("Найди в интернете: новости Kotlin")
        )
        assertEquals(
            "последние новости Android",
            WebSearchIntent.queryFor("Поищи в интернете — последние новости Android")
        )
        assertEquals(
            "новости о Qwen",
            WebSearchIntent.queryFor("Посмотри информацию в интернете: новости о Qwen")
        )
        assertEquals(
            "последние обновления Android",
            WebSearchIntent.queryFor("Найди информацию в интернете: последние обновления Android")
        )
        assertEquals(
            "новые функции Qwen",
            WebSearchIntent.queryFor("Можешь поискать в интернете: новые функции Qwen")
        )
        assertEquals(
            "Qwen",
            WebSearchIntent.queryFor("Посмотреть информацию в интернете о Qwen")
        )
    }

    @Test
    fun ordinaryChatDoesNotTriggerNetworkSearch() {
        assertNull(WebSearchIntent.queryFor("Объясни, как работает Kotlin coroutines"))
        assertNull(WebSearchIntent.queryFor("Что такое поиск в интернете?"))
        assertNull(WebSearchIntent.queryFor("Рекомендую посмотреть информацию в интернете, если нужны источники."))
        assertNull(WebSearchIntent.queryFor("Рекомендую посмотреть информацию в интернете"))
    }

    @Test
    fun negatedSearchRequestDoesNotTriggerNetworkSearch() {
        assertNull(WebSearchIntent.queryFor("Не ищи в интернете, просто объясни Kotlin coroutines"))
        assertNull(WebSearchIntent.queryFor("Don't search the web; answer from general knowledge"))
    }

    @Test
    fun incompleteExplicitSearchDoesNotTriggerNetworkSearch() {
        assertNull(WebSearchIntent.queryFor("Найди в интернете"))
        assertNull(WebSearchIntent.queryFor("/search"))
    }

    @Test
    fun emptyMessageDoesNotTriggerSearch() {
        assertNull(WebSearchIntent.queryFor("   "))
    }

    @Test
    fun longExplicitQueriesAreBoundedToSearchProviderLimit() {
        assertEquals(240, WebSearchIntent.queryFor("/search " + "a".repeat(300))?.length)
        assertEquals(240, WebSearchIntent.queryFor("Найди в интернете: " + "a".repeat(300))?.length)
    }
}


class WebSearchProviderParserTest {
    @Test
    fun parsesBingRssItemsAndDecodesEntities() {
        val client = WebSearchClient()
        val xml = """<?xml version="1.0"?><rss><channel>
            <item><title>Новости Казахстана &amp; региона</title>
            <link>https://example.com/news</link>
            <description><![CDATA[Свежая информация о событиях]]></description></item>
        </channel></rss>"""
        val results = client.parseBingRss(xml)
        assertEquals(1, results.size)
        assertEquals("Новости Казахстана & региона", results[0].title)
        assertEquals("https://example.com/news", results[0].url)
        assertEquals("Свежая информация о событиях", results[0].snippet)
    }

    @Test
    fun ignoresInvalidRssLinks() {
        val results = WebSearchClient().parseBingRss(
            """<rss><channel><item><title>Bad</title><link>javascript:alert(1)</link>
            <description>ignored</description></item></channel></rss>"""
        )
        assertEquals(0, results.size)
    }

    @Test
    fun parsesDuckDuckGoResultLinks() {
        val html = """<div class="result"><a class="result__a" href="https://example.com/a">Example result</a>
            <a class="result__snippet">Useful snippet</a></div>"""
        val results = WebSearchClient().parseDuckDuckGo(html)
        assertEquals(1, results.size)
        assertEquals("Example result", results[0].title)
        assertEquals("https://example.com/a", results[0].url)
        assertEquals("Useful snippet", results[0].snippet)
    }
}
