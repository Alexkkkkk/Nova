package com.nova.app.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryGuardTest {
    @Test
    fun reservesMemoryForAndroidAndNativeAllocator() {
        val available = 2_000_000_000L
        assertEquals(1_700_000_000L, MemoryGuard.safeAvailableBytes(available))
        assertEquals(1_600_000_000L, MemoryGuard.safeAvailableBytes(available, thresholdBytes = 400_000_000L))
    }

    @Test
    fun lowMemoryNeverApprovesInferenceBudget() {
        assertEquals(0L, MemoryGuard.safeAvailableBytes(2_000_000_000L, lowMemory = true))
    }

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
