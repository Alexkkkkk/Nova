package com.nova.app.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тесты чистой части локального движка — сборки промпта.
 * Нативные методы здесь не вызываются, поэтому тест работает на JVM без NDK.
 */
class LlamaPromptTest {

    private val dialog = listOf(
        "user" to "Привет",
        "assistant" to "Привет! Чем помочь?",
        "user" to "Объясни RoPE"
    )

    @Test
    fun chatMlKeepsOrderAndOpensAssistantTurn() {
        val prompt = LlamaPrompt.render(
            messages = dialog,
            systemPrompt = "Ты Nova",
            template = ChatTemplate.CHATML
        )
        assertTrue(prompt.startsWith("<|im_start|>system\nТы Nova<|im_end|>"))
        assertTrue(prompt.indexOf("Привет! Чем помочь?") < prompt.indexOf("Объясни RoPE"))
        assertTrue(
            prompt.indexOf("<|im_start|>user\nПривет<|im_end|>") <
                prompt.indexOf("<|im_start|>user\nОбъясни RoPE<|im_end|>")
        )
        assertTrue(prompt.endsWith("<|im_start|>assistant\n"))
    }

    @Test
    fun novaSystemPromptDefinesLocalHelpfulBehavior() {
        assertTrue(NovaSystemPrompt.TEXT.contains("локальный автономный помощник"))
        assertTrue(NovaSystemPrompt.TEXT.contains("Не выдумывай факты"))
    }

    @Test
    fun blankSystemPromptIsOmitted() {
        val prompt = LlamaPrompt.render(messages = dialog, systemPrompt = "   ")
        assertFalse(prompt.contains("<|im_start|>system"))
    }

    @Test
    fun clippingKeepsNewestTurnsAndDropsOldOnes() {
        val long = List(50) { index -> "user" to "сообщение-$index" }
        val prompt = LlamaPrompt.render(
            messages = long,
            template = ChatTemplate.CHATML,
            maxChars = 400
        )
        // Реплика заканчивается сразу перед служебным токеном, поэтому маркер
        // конца реплики — <|im_end|>, а не перевод строки.
        assertTrue(prompt.contains("сообщение-49<|im_end|>"))
        assertFalse(prompt.contains("сообщение-0<|im_end|>"))
        assertTrue(prompt.length < 900)
    }

    @Test
    fun llama2UsesInstMarkersAndSystemBlock() {
        val prompt = LlamaPrompt.render(
            messages = dialog,
            systemPrompt = "Ты Nova",
            template = ChatTemplate.LLAMA2
        )
        assertTrue(prompt.startsWith("<s>[INST] <<SYS>>"))
        assertTrue(prompt.contains("[/INST]"))
        assertTrue(prompt.contains("Привет! Чем помочь? </s>"))
    }

    @Test
    fun plainTemplateLabelsRoles() {
        val prompt = LlamaPrompt.render(messages = dialog, template = ChatTemplate.PLAIN)
        assertTrue(prompt.startsWith("user: Привет"))
        assertTrue(prompt.endsWith("assistant: "))
    }
}
