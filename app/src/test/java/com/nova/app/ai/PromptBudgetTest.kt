package com.nova.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Бюджет prompt локального рантайма.
 *
 * Регрессия, которую сторожат эти тесты: prompt уходил за contextTokens = 2048,
 * натив отвечал ошибкой декодирования или падал внутри JNI, а в чате оставались
 * сообщения пользователя без ответов.
 */
class PromptBudgetTest {

    private fun total(history: List<Pair<String, String>>): Int =
        history.sumOf { TokenEstimator.estimate(it.second) }

    @Test
    fun shortHistoryIsReturnedUnchanged() {
        val input = listOf("user" to "Привет", "assistant" to "Привет! Чем помочь?")

        val output = PromptBudget.fitHistory(input)

        assertEquals(input, output)
        assertEquals(2, output.size)
    }

    @Test
    fun longHistoryFitsBudgetAndKeepsLastQuestion() {
        val input = buildList {
            repeat(80) { index ->
                add("user" to "Вопрос номер $index про локальную модель и её контекст.")
                add("assistant" to "Ответ номер $index: локальная модель работает без сети.")
            }
        } + ("user" to "Финальный вопрос: почему приложение вылетает?")

        val output = PromptBudget.fitHistory(input)

        assertTrue(
            "итог ${total(output)} обязан влезать в бюджет ${PromptBudget.PROMPT_TOKEN_BUDGET}",
            total(output) <= PromptBudget.PROMPT_TOKEN_BUDGET
        )
        assertTrue("история должна быть урезана: ${output.size} из ${input.size}", output.size < input.size)
        assertEquals("последняя реплика обязана сохраниться", input.last(), output.last())
    }

    @Test
    fun everyKeptMessageFitsBudget() {
        val input = List(30) { index -> "user" to "Строка $index. ".repeat(200) }

        val output = PromptBudget.fitHistory(input)

        assertTrue("получено ${total(output)} токенов", total(output) <= PromptBudget.PROMPT_TOKEN_BUDGET)
        assertTrue("хотя бы одна реплика должна остаться", output.isNotEmpty())
    }

    @Test
    fun singleHugeMessageIsTruncatedWithMarker() {
        val huge = "слово ".repeat(5_000)

        val output = PromptBudget.fitHistory(listOf("user" to huge))

        assertEquals(1, output.size)
        val text = output.single().second
        val tokens = TokenEstimator.estimate(text)
        assertTrue("обрезанный текст занимает $tokens токенов", tokens <= PromptBudget.PROMPT_TOKEN_BUDGET)
        assertTrue(
            "маркер обрезки обязателен",
            text.contains("контекст обрезан до бюджета ${PromptBudget.PROMPT_TOKEN_BUDGET} токенов")
        )
        assertTrue("начало текста обязано сохраниться", huge.startsWith(text.substringBefore("\n[контекст")))
    }

    @Test
    fun fitKeepsTextWithinBudgetUntouched() {
        val text = "Короткий текст без обрезки."

        assertEquals(text, PromptBudget.fit(text, PromptBudget.PROMPT_TOKEN_BUDGET))
    }

    @Test
    fun fitReturnsEmptyWhenBudgetIsSmallerThanMarker() {
        assertEquals("", PromptBudget.fit("любой текст", 2))
        assertEquals("", PromptBudget.fit("любой текст", 0))
    }

    @Test
    fun githubContextBudgetFitsReadmeSizedText() {
        val readme = "README репозитория. ".repeat(4_000)

        val capped = PromptBudget.fit(readme, PromptBudget.GITHUB_CONTEXT_TOKEN_BUDGET)

        val tokens = TokenEstimator.estimate(capped)
        assertTrue("подмешиваемый контекст занимает $tokens токенов", tokens <= PromptBudget.GITHUB_CONTEXT_TOKEN_BUDGET)
        assertTrue(
            "контекст ссылки обязан быть меньше общего бюджета prompt",
            PromptBudget.GITHUB_CONTEXT_TOKEN_BUDGET < PromptBudget.PROMPT_TOKEN_BUDGET
        )
    }
}
