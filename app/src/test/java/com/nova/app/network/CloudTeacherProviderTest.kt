package com.nova.app.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
