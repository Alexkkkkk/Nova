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
    fun snapdragon680UsesConservativePromptBudget() {
        assertEquals(256, PromptBudget.forDeviceProfile("snapdragon-680"))
        assertEquals(PromptBudget.PROMPT_TOKEN_BUDGET, PromptBudget.forDeviceProfile("generic"))
    }

    @Test
    fun shortHistoryIsReturnedUnchanged() {
        val input = listOf("user" to "Привет", "assistant" to "Привет! Чем помочь?")

        val output = PromptBudget.fitHistory(input)

        assertEquals(input, output)
        assertEquals(2, output.size)
    }

    @Test
    fun consecutiveDuplicateUserMessagesAreCompactedForInference() {
        val input = listOf(
            "user" to "Сколько будет 2+2",
            "user" to "Сколько будет 2+2 ",
            "user" to "Сколько будет 2+2"
        )

        val output = PromptBudget.fitHistory(input)

        assertEquals(1, output.size)
        assertEquals(input.last(), output.single())
    }

    @Test
    fun duplicateQuestionAfterAssistantReplyRemainsASeparateTurn() {
        val input = listOf(
            "user" to "Сколько будет 2+2",
            "assistant" to "2+2 равно 4.",
            "user" to "Сколько будет 2+2"
        )

        assertEquals(input, PromptBudget.fitHistory(input))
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
    fun customBudgetKeepsLatestQuestionAndDropsOlderHistory() {
        val input = listOf(
            "user" to "Старая история. ".repeat(20),
            "assistant" to "Старый ответ. ".repeat(20),
            "user" to "Почему так медленно?"
        )

        val output = PromptBudget.fitHistory(input, budget = 10)

        assertTrue("результат ${total(output)} превысил бюджет 10", total(output) <= 10)
        assertEquals("последняя реплика обязана сохраниться", input.last(), output.last())
        assertTrue("старые реплики должны быть отброшены", output.size < input.size)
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
    fun fitPreservesPrefixWhenBudgetIsSmallerThanMarker() {
        val text = "любой текст"
        val fitted = PromptBudget.fit(text, 2)

        assertTrue(fitted.isNotEmpty())
        assertTrue(text.startsWith(fitted))
        assertTrue(TokenEstimator.estimate(fitted) <= 2)
        assertEquals("", PromptBudget.fit("любой текст", 0))
    }

    @Test
    fun tinyBudgetKeepsLatestQuestionAndNeverAddsEmptyOlderMessages() {
        val output = PromptBudget.fitHistory(
            listOf("system" to "Старый контекст ".repeat(100), "user" to "Почему?"),
            budget = 1
        )

        assertEquals(1, output.size)
        assertEquals("user", output.single().first)
        assertTrue(output.single().second.isNotBlank())
        assertTrue(total(output) <= 1)
    }

    @Test
    fun reservesSystemContextBeforeOlderAssistantWhenBudgetIsTight() {
        val output = PromptBudget.fitHistory(
            listOf(
                "system" to "Старый контекст ".repeat(100),
                "user" to "Почему это работает?",
                "assistant" to "Потому что тестовый ответ короткий."
            ),
            budget = 20
        )

        assertEquals(listOf("system", "user"), output.map { it.first })
        assertTrue(total(output) <= 20)
    }

    @Test
    fun keepsRecentAssistantWhenThereIsNoSystemContext() {
        val input = listOf(
            "user" to "Почему это работает?",
            "assistant" to "Потому что тестовый ответ короткий."
        )

        assertEquals(input, PromptBudget.fitHistory(input, budget = 20))
    }

    @Test
    fun keepsSystemContextAndLatestUserQuestionWithinBudget() {
        val input = listOf(
            "system" to "Найденные источники: https://example.org и важные факты.",
            "user" to "Найди в интернете новости о Qwen."
        )

        val output = PromptBudget.fitHistory(input, budget = 24)

        assertEquals(listOf("system", "user"), output.map { it.first })
        assertEquals(input.last().second, output.last().second)
        assertTrue(total(output) <= 24)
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
