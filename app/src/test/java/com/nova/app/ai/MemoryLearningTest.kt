package com.nova.app.ai

import com.nova.app.ai.memory.MemoryConsolidator
import com.nova.app.ai.memory.MemoryExtractor
import com.nova.app.ai.memory.MemoryRetriever
import com.nova.app.data.db.MemoryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryLearningTest {
    @Test
    fun extractsHighConfidencePreferenceAsPendingSuggestion() {
        val suggestion = MemoryExtractor.extract("Я предпочитаю короткие ответы на русском языке.")
        assertNotNull(suggestion)
        assertEquals("Я предпочитаю короткие ответы на русском языке", suggestion?.fact)
        assertTrue((suggestion?.confidence ?: 0.0) >= 0.8)
    }

    @Test
    fun extractsEnglishLongTermPreference() {
        assertNotNull(MemoryExtractor.extract("I prefer concise explanations with practical examples."))
    }

    @Test
    fun doesNotSuggestSecretsOrEphemeralCommands() {
        assertNull(MemoryExtractor.extract("Я использую API key для доступа к серверу."))
        assertNull(MemoryExtractor.extract("/run rm -rf /"))
        assertNull(MemoryExtractor.extract("Я предпочитаю пароль abc123 для всего."))
    }

    @Test
    fun normalizesEquivalentFactsForDeduplication() {
        assertEquals(
            MemoryConsolidator.normalize("Я предпочитаю короткие ответы!"),
            MemoryConsolidator.normalize("я предпочитаю короткие ответы")
        )
        assertFalse(MemoryConsolidator.clean("Мой password это abc123") != null)
    }

    @Test
    fun retrievalRanksFactsRelevantToLatestQuestionAndRespectsBudget() {
        val now = System.currentTimeMillis()
        val facts = listOf(
            MemoryEntity(fact = "Я предпочитаю ответы на русском языке", createdAt = now, updatedAt = now),
            MemoryEntity(fact = "Я работаю над Android приложением Nova", createdAt = now, updatedAt = now),
            MemoryEntity(fact = "Люблю пешие прогулки", createdAt = now, updatedAt = now)
        )
        val selected = MemoryRetriever.select(facts, "Помоги исправить Android приложение", maxFacts = 2, maxTokens = 80)
        assertEquals("Я работаю над Android приложением Nova", selected.first())
        assertTrue(selected.size <= 2)
    }

    @Test
    fun retrievalReturnsNothingWhenBudgetIsZero() {
        val now = System.currentTimeMillis()
        val facts = listOf(MemoryEntity(fact = "Люблю Kotlin", createdAt = now, updatedAt = now))
        assertTrue(MemoryRetriever.select(facts, "Kotlin", maxTokens = 0).isEmpty())
    }
}
