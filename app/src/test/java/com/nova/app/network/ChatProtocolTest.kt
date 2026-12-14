package com.nova.app.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Разбор SSE и полного JSON. Ключевой случай — чанк с одной ролью без контента:
 * на Android `optString("content")` для `null` возвращает «null», и этот литерал
 * попадал в текст ответа.
 */
class ChatProtocolTest {

    @Test
    fun roleOnlyDeltaCarriesNoText() {
        assertNull(
            ChatProtocol.deltaContent("""data: {"choices":[{"delta":{"role":"assistant"}}]}""")
        )
    }

    @Test
    fun nullContentCarriesNoText() {
        assertNull(
            ChatProtocol.deltaContent("""data: {"choices":[{"delta":{"content":null}}]}""")
        )
    }

    @Test
    fun contentDeltaIsExtracted() {
        assertEquals(
            "При",
            ChatProtocol.deltaContent("""data: {"choices":[{"delta":{"content":"При"}}]}""")
        )
        assertEquals(
            "вет",
            ChatProtocol.deltaContent("""data:{"choices":[{"delta":{"content":"вет"}}]}""")
        )
    }

    @Test
    fun doneAndKeepAliveAreIgnored() {
        assertNull(ChatProtocol.deltaContent("data: [DONE]"))
        assertNull(ChatProtocol.deltaContent(": keep-alive"))
        assertNull(ChatProtocol.deltaContent("event: message"))
        assertNull(ChatProtocol.deltaContent(""))
    }

    @Test
    fun fullResponseContentIsExtracted() {
        assertEquals(
            "hello",
            ChatProtocol.fullContent("""{"choices":[{"message":{"role":"assistant","content":"hello"}}]}""")
        )
        assertNull(ChatProtocol.fullContent("""{"choices":[{"message":{"role":"assistant","content":null}}]}"""))
        assertNull(ChatProtocol.fullContent("not a json"))
    }

    @Test
    fun apiErrorIsSurfaced() {
        assertEquals(
            "model not found",
            ChatProtocol.errorMessage("""{"error":{"message":"model not found"}}""")
        )
        assertEquals(
            "Model qwen does not exist",
            ChatProtocol.errorMessage("""{"detail":"Model qwen does not exist"}""")
        )
        assertNull(ChatProtocol.errorMessage("""{"choices":[]}"""))
    }

    @Test
    fun firstModelIdIsReadable() {
        assertEquals("qwen2.5-0.5b", ChatProtocol.firstModelId("""{"data":[{"id":"qwen2.5-0.5b"}]}"""))
        assertNull(ChatProtocol.firstModelId("""{"data":[]}"""))
    }
}
