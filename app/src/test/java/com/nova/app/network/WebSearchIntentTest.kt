package com.nova.app.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebSearchIntentTest {
    @Test
    fun slashSearchExtractsQuery() {
        assertEquals("latest Android security bulletin", WebSearchIntent.queryFor("/search latest Android security bulletin"))
    }

    @Test
    fun naturalLanguageSearchExtractsQuery() {
        assertEquals("новости Kotlin", WebSearchIntent.queryFor("Найди в интернете: новости Kotlin"))
    }

    @Test
    fun ordinaryChatAlwaysTriggersSearch() {
        assertEquals("Объясни, как работает Kotlin coroutines", WebSearchIntent.queryFor("Объясни, как работает Kotlin coroutines"))
    }

    @Test
    fun emptyMessageDoesNotTriggerSearch() {
        assertNull(WebSearchIntent.queryFor("   "))
    }

    @Test
    fun emptySlashSearchDoesNotTriggerSearch() {
        assertNull(WebSearchIntent.queryFor("/search"))
    }

    @Test
    fun longMessagesAreBoundedToSearchProviderLimit() {
        assertEquals(240, WebSearchIntent.queryFor("a".repeat(300))?.length)
    }
}
