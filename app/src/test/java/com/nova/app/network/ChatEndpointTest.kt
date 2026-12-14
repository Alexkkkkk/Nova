package com.nova.app.network

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Проверяет, что адрес сервера превращается в рабочий URL API.
 * Регрессия: `http://10.0.2.2:8000` раньше давал `http://10.0.2.2:8000/chat/completions`,
 * сервер отвечал на несуществующий путь и закрывал соединение.
 */
class ChatEndpointTest {

    @Test
    fun hostAndPortGetsVersionPath() {
        assertEquals(
            "http://10.0.2.2:8000/v1/chat/completions",
            ChatEndpoint.chatCompletionsUrl("http://10.0.2.2:8000")
        )
        assertEquals(
            "http://10.0.2.2:8000/v1/chat/completions",
            ChatEndpoint.chatCompletionsUrl("http://10.0.2.2:8000/")
        )
    }

    @Test
    fun explicitVersionPathIsKept() {
        assertEquals(
            "http://10.0.2.2:8000/v1/chat/completions",
            ChatEndpoint.chatCompletionsUrl("http://10.0.2.2:8000/v1")
        )
    }

    @Test
    fun fullPathIsNotDuplicated() {
        assertEquals(
            "http://10.0.2.2:8000/v1/chat/completions",
            ChatEndpoint.chatCompletionsUrl("http://10.0.2.2:8000/v1/chat/completions")
        )
    }

    @Test
    fun missingSchemeDefaultsToHttp() {
        assertEquals(
            "http://10.0.2.2:8000/v1/chat/completions",
            ChatEndpoint.chatCompletionsUrl("10.0.2.2:8000")
        )
    }

    @Test
    fun customGatewayPathIsRespected() {
        assertEquals(
            "https://gw.local/openai/chat/completions",
            ChatEndpoint.chatCompletionsUrl("https://gw.local/openai")
        )
    }

    @Test
    fun defaultEndpointStaysIntact() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            ChatEndpoint.chatCompletionsUrl("https://api.deepseek.com/v1")
        )
    }

    @Test
    fun modelsUrlUsesSameBase() {
        assertEquals(
            "http://10.0.2.2:8000/v1/models",
            ChatEndpoint.modelsUrl("http://10.0.2.2:8000")
        )
        assertEquals(
            "http://10.0.2.2:8000/v1/models",
            ChatEndpoint.modelsUrl("http://10.0.2.2:8000/v1/")
        )
    }

    @Test
    fun blankInputProducesNoUrl() {
        assertEquals("", ChatEndpoint.chatCompletionsUrl("   "))
    }
}
