package com.nova.app.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryGuardTest {
    @Test
    fun allowsWhenAvailableMemoryCoversModelKvAndOverhead() {
        val budget = MemoryBudget(
            modelBytes = 400_000_000L,
            kvBytes = 24_000_000L,
            overheadBytes = 500_000_000L
        )

        val decision = MemoryGuard.decide(budget.requiredBytes, budget)

        assertTrue(decision.allow)
        assertTrue(decision.reason.contains("Достаточно"))
    }

    @Test
    fun rejectsWhenAvailableMemoryIsBelowSafeBudget() {
        val budget = MemoryBudget(
            modelBytes = 400_000_000L,
            kvBytes = 24_000_000L,
            overheadBytes = 500_000_000L
        )

        val decision = MemoryGuard.decide(budget.requiredBytes - 1L, budget)

        assertFalse(decision.allow)
        assertTrue(decision.reason.contains("Нужно около"))
    }
}
