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
        assertEquals(1_700_000_000L, MemoryGuard.safeAvailableBytes(available, thresholdBytes = 400_000_000L))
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
    fun androidSystemThresholdIsNotSubtractedAsAnAdditionalReserve() {
        val available = 1_000_000_000L

        assertEquals(850_000_000L, MemoryGuard.safeAvailableBytes(available, thresholdBytes = 100_000_000L))
        assertEquals(850_000_000L, MemoryGuard.safeAvailableBytes(available, thresholdBytes = 400_000_000L))
        assertEquals(850_000_000L, MemoryGuard.safeAvailableBytes(available, thresholdBytes = -1L))
    }

    @Test
    fun reserveDoesNotOverflowForLargeTelemetryValues() {
        val safe = MemoryGuard.safeAvailableBytes(Long.MAX_VALUE)
        val expectedReserve = (Long.MAX_VALUE / 100L) * 15L +
            (Long.MAX_VALUE % 100L) * 15L / 100L

        assertTrue(safe > 0L)
        assertEquals(Long.MAX_VALUE - expectedReserve, safe)
    }

    @Test
    fun zeroAndNegativeAvailableMemoryAlwaysProduceZeroBudget() {
        assertEquals(0L, MemoryGuard.safeAvailableBytes(0L))
        assertEquals(0L, MemoryGuard.safeAvailableBytes(-1L))
    }

    @Test
    fun modelBudgetClampsContextToMemoryPlanningLimit() {
        val spec = ModelCatalog.byId("qwen25-05b-q4km")!!

        assertEquals(MemoryGuard.budget(spec, 4096), MemoryGuard.budget(spec, 8192))
        assertEquals(MemoryGuard.budget(spec, 1), MemoryGuard.budget(spec, 0))
    }

    @Test
    fun qwenHalfBMinimumContextBudgetFitsWithinTwoGbSafeMemory() {
        val spec = ModelCatalog.byId("qwen25-05b-q4km")!!
        val safeAvailable = MemoryGuard.safeAvailableBytes(2_370_000_000L)
        val budget = MemoryGuard.budget(spec, 128)

        assertTrue("safe=${safeAvailable}, required=${budget.requiredBytes}", safeAvailable >= budget.requiredBytes)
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
