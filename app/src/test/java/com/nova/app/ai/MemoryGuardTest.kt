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
    fun reserveIsBoundedAndMonotonicAcrossMemoryPressure() {
        val samples = listOf(0L, 128_000_000L, 512_000_000L, 1_000_000_000L, 2_000_000_000L)
        val safe = samples.map { MemoryGuard.safeAvailableBytes(it) }

        assertTrue(safe.zip(samples).all { (usable, available) -> usable in 0L..available })
        assertTrue(safe.zipWithNext().all { (left, right) -> left <= right })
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
