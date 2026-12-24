package com.nova.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationContextTest {
    @Test
    fun keepsLatestTwoUserTurnsAndAddsOlderExtractiveSummary() {
        val history = listOf(
            "user" to "Я делаю приложение Nova для Android.",
            "assistant" to "Можно улучшить память и поиск.",
            "user" to "Модель работает на Snapdragon 680.",
            "assistant" to "Будем экономить контекст.",
            "user" to "Почему первый токен медленный?",
            "assistant" to "Нужно измерить prefill.",
            "user" to "Сделай поиск в интернете."
        )

        val compacted = ConversationContext.compact(history)

        assertEquals("system", compacted.first().first)
        assertTrue(compacted.first().second.contains("приложение Nova"))
        assertEquals(
            listOf("user", "assistant", "user"),
            compacted.drop(1).map { it.first }
        )
        assertEquals("Сделай поиск в интернете.", compacted.last().second)
    }

    @Test
    fun shortHistoryRemainsUnchanged() {
        val history = listOf("user" to "Привет", "assistant" to "Привет!")
        assertEquals(history, ConversationContext.compact(history))
    }

    @Test
    fun summaryRespectsItsTokenBudget() {
        val history = buildList {
            repeat(8) { index ->
                add("user" to "Пользовательский вопрос $index. " + "подробности ".repeat(30))
                add("assistant" to "Ответ $index. " + "объяснение ".repeat(30))
            }
            add("user" to "Последний вопрос")
        }

        val compacted = ConversationContext.compact(history, summaryTokenBudget = 24)
        assertTrue(TokenEstimator.estimate(compacted.first().second) <= 24)
        assertEquals("Последний вопрос", compacted.last().second)
    }
}
