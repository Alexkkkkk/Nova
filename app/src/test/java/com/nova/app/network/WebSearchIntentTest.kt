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
    fun ordinaryChatDoesNotTriggerNetworkSearch() {
        assertNull(WebSearchIntent.queryFor("Объясни, как работает Kotlin coroutines"))
    }

    @Test
    fun emptySlashSearchDoesNotTriggerSearch() {
        assertNull(WebSearchIntent.queryFor("/search"))
    }
}
