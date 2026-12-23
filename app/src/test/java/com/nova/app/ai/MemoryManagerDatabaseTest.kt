package com.nova.app.ai

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.nova.app.ai.memory.NovaMemoryManager
import com.nova.app.data.db.NovaDatabase
import kotlinx.coroutines.flow.first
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemoryManagerDatabaseTest {
    private lateinit var database: NovaDatabase
    private lateinit var manager: NovaMemoryManager

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            NovaDatabase::class.java
        ).allowMainThreadQueries().build()
        manager = NovaMemoryManager(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun suggestionStaysPendingUntilExplicitApproval() = runBlocking {
        assertTrue(manager.suggestFromUserMessage("Я предпочитаю короткие ответы на русском языке."))
        assertEquals(1, manager.candidates.first().size)
        assertTrue(database.chatDao().getMemory().isEmpty())

        assertTrue(manager.approve(manager.candidates.first().single().id))
        assertTrue(manager.candidates.first().isEmpty())
        assertEquals(1, database.chatDao().getMemory().size)
    }

    @Test
    fun rejectingSuggestionDoesNotWriteMemory() = runBlocking {
        manager.suggestFromUserMessage("I prefer concise explanations with practical examples.")
        val candidate = manager.candidates.first().single()

        manager.reject(candidate.id)

        assertTrue(manager.candidates.first().isEmpty())
        assertTrue(database.chatDao().getMemory().isEmpty())
    }

    @Test
    fun exactDuplicateSuggestionsAreSuppressed() = runBlocking {
        assertTrue(manager.suggestFromUserMessage("Я предпочитаю короткие ответы на русском языке."))
        assertFalse(manager.suggestFromUserMessage("я предпочитаю короткие ответы на русском языке"))
        assertEquals(1, manager.candidates.first().size)
    }

    @Test
    fun clearRemovesApprovedAndPendingMemory() = runBlocking {
        manager.remember("Использую Kotlin для разработки Android")
        manager.suggestFromUserMessage("Я предпочитаю короткие ответы на русском языке.")

        manager.clear()

        assertTrue(database.chatDao().getMemory().isEmpty())
        assertTrue(manager.candidates.first().isEmpty())
    }
}
