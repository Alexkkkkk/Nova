package com.nova.app.learning

import com.nova.app.data.SelfDevelopmentSettings
import com.nova.app.data.db.MessageEntity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevelopmentPolicyTest {
    @Test
    fun defaultsMatchSelectedPrivacyPolicy() {
        val settings = SelfDevelopmentSettings()
        assertTrue(settings.requireWifi)
        assertTrue(settings.trustedSourcesOnly)
        assertTrue(settings.automaticTraining)
        assertTrue(settings.backgroundOnlyWhileCharging)
        assertTrue(settings.requireApprovalForPersonalDataAndCode)
    }

    @Test
    fun datasetIncludesOnlyExplicitlyLikedAssistantReplies() {
        val messages = listOf(
            MessageEntity(conversationId = 1, role = "user", content = "private question", createdAt = 1),
            MessageEntity(conversationId = 1, role = "assistant", content = "approved answer", createdAt = 2, feedback = 1),
            MessageEntity(conversationId = 2, role = "user", content = "another question", createdAt = 3),
            MessageEntity(conversationId = 2, role = "assistant", content = "neutral answer", createdAt = 4, feedback = 0),
            MessageEntity(conversationId = 3, role = "user", content = "third question", createdAt = 5),
            MessageEntity(conversationId = 3, role = "assistant", content = "disliked answer", createdAt = 6, feedback = -1)
        )

        val lines = ApprovedTrainingDataset.from(messages).lineSequence().filter { it.isNotBlank() }.toList()
        assertEquals(1, lines.size)
        val pair = JSONObject(lines.single()).getJSONArray("messages")
        assertEquals("private question", pair.getJSONObject(0).getString("content"))
        assertEquals("approved answer", pair.getJSONObject(1).getString("content"))
        assertFalse(lines.single().contains("neutral answer"))
        assertFalse(lines.single().contains("disliked answer"))
    }

    @Test
    fun settingsCanBeExplicitlyDisabledWithoutChangingOtherDefaults() {
        val settings = SelfDevelopmentSettings(automaticTraining = false)
        assertFalse(settings.automaticTraining)
        assertTrue(settings.requireWifi)
        assertTrue(settings.trustedSourcesOnly)
        assertTrue(settings.backgroundOnlyWhileCharging)
        assertTrue(settings.requireApprovalForPersonalDataAndCode)
    }
}
