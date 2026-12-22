package com.nova.app.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertNull
import org.junit.Test

class CloudTeacherProviderTest {
    @Test
    fun allSupportedProvidersHaveStableIdsAndHttpsEndpoints() {
        CloudTeacherProvider.entries.forEach { provider ->
            assertNotNull(CloudTeacherProvider.fromId(provider.id))
            assertEquals(true, provider.endpoint.startsWith("https://"))
            assertEquals(true, provider.defaultModel.isNotBlank())
        }
    }

    @Test
    fun providerLookupRejectsUnknownIds() {
        assertNull(CloudTeacherProvider.fromId("unknown"))
        assertNull(CloudTeacherProvider.fromId(""))
    }

    @Test
    fun geminiCredentialIsSentInHeaderAndNeverInUrl() {
        val request = CloudTeacherClient().geminiRequest(
            CloudTeacherProvider.GEMINI,
            "test-secret",
            listOf(TeacherMessage("user", "hello")),
            CloudTeacherProvider.GEMINI.defaultModel,
            128
        )
        assertNull(request.url.queryParameter("key"))
        assertEquals("test-secret", request.header("x-goog-api-key"))
        assertEquals(
            "/v1beta/models/gemini-2.5-flash:generateContent",
            request.url.encodedPath
        )
    }

    @Test
    fun protocolsAreSelectedForEachProviderFamily() {
        assertEquals(CloudTeacherProvider.Protocol.GEMINI, CloudTeacherProvider.GEMINI.protocol)
        assertEquals(CloudTeacherProvider.Protocol.ANTHROPIC, CloudTeacherProvider.ANTHROPIC.protocol)
        listOf(
            CloudTeacherProvider.OPENAI,
            CloudTeacherProvider.DEEPSEEK,
            CloudTeacherProvider.QWEN,
            CloudTeacherProvider.GROK,
            CloudTeacherProvider.MISTRAL
        ).forEach { assertEquals(CloudTeacherProvider.Protocol.OPENAI, it.protocol) }
    }
}
