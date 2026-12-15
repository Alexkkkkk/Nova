package com.nova.app.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тесты офлайн-движка: кириллические приветствия и команды самообучения.
 * Выполняется на JVM без NDK и сети.
 */
class LocalAiEngineTest {

    private val engine = LocalAiEngine()

    private fun ask(message: String): String =
        engine.generate(listOf("user" to message))

    @Test
    fun cyrillicGreetingMatches() {
        // Регрессия: \b без UNICODE_CHARACTER_CLASS никогда не совпадал с кириллицей.
        assertTrue(ask("Привет").contains("Nova"))
        assertTrue(ask("здравствуй").contains("автономном"))
    }

    @Test
    fun selfLearningCommandExplainsOfflineTraining() {
        val answer = ask("Начни само обучение")
        assertTrue(answer.contains("офлайн"))
        assertTrue(answer.contains("training.train"))
    }

    @Test
    fun trainLayerCommandExplainsGgufPath() {
        val answer = ask("Обучи свой аи слой")
        assertTrue(answer.contains("GGUF"))
        assertTrue(answer.contains("finetune_qwen"))
    }

    @Test
    fun serviceCommandIsExplainedNotExecuted() {
        val answer = ask("Начни самообслуживания")
        assertTrue(answer.contains("Режима"))
    }

    @Test
    fun latinGreetingStillMatches() {
        assertTrue(ask("hello").contains("Nova"))
    }

    @Test
    fun plainQuestionDoesNotMatchGreeting() {
        assertFalse(ask("как устроен план обучения").contains("автономном режиме прямо"))
    }
}
