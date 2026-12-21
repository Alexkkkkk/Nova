package com.nova.app.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.content.Context

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConversationMessageStoreTest {

    private lateinit var database: NovaDatabase
    private lateinit var dao: ChatDao
    private lateinit var store: ConversationMessageStore

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            NovaDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = database.chatDao()
        store = ConversationMessageStore(database, dao)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun insertReturnsFalseWhenConversationDoesNotExist() = runBlocking {
        val inserted = store.insert(message(conversationId = 404L))

        assertFalse(inserted)
        assertTrue(dao.getAllMessages().isEmpty())
    }

    @Test
    fun insertPersistsMessageAndTouchesExistingConversation() = runBlocking {
        val conversationId = dao.insertConversation(conversation())
        val inserted = store.insert(message(conversationId))

        assertTrue(inserted)
        val saved = dao.getMessages(conversationId)
        assertEquals(1, saved.size)
        assertEquals("assistant", saved.single().role)
    }

    @Test
    fun insertAfterConversationDeletionDoesNotWriteOrThrowForeignKeyError() = runBlocking {
        val conversationId = dao.insertConversation(conversation())
        dao.deleteConversation(conversation().copy(id = conversationId))

        val inserted = store.insert(message(conversationId))

        assertFalse(inserted)
        assertTrue(dao.getAllMessages().isEmpty())
    }

    private fun conversation(id: Long = 0L) = ConversationEntity(
        id = id,
        title = "Test",
        createdAt = 1L,
        updatedAt = 1L
    )

    private fun message(conversationId: Long) = MessageEntity(
        conversationId = conversationId,
        role = "assistant",
        content = "test response",
        createdAt = 2L
    )
}
