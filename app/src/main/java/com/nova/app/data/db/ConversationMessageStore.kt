package com.nova.app.data.db

import androidx.room.withTransaction

/**
 * Persists chat messages only while their parent conversation still exists.
 *
 * The existence check, INSERT and conversation timestamp update share one
 * SQLite transaction, so deleting a conversation cannot slip between the
 * check and the message INSERT and trigger a foreign-key violation.
 */
internal class ConversationMessageStore(
    private val database: NovaDatabase,
    private val dao: ChatDao
) {
    suspend fun insert(message: MessageEntity): Boolean = database.withTransaction {
        if (!dao.conversationExists(message.conversationId)) {
            false
        } else {
            dao.insertMessage(message)
            dao.touch(message.conversationId, message.createdAt)
            true
        }
    }
}
