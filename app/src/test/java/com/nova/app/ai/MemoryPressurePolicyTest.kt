package com.nova.app.ai

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test

class MemoryPressurePolicyTest {
    @After
    fun resetGlobalPressureState() {
        MemoryPressureState.resetForTests()
    }

    @Test
    fun runningLowRaisesReserveWithoutBlockingInference() {
        MemoryPressureState.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)

        val snapshot = MemoryPressureState.current()
        assertEquals(MemoryPressure.ELEVATED, snapshot.pressure)
        assertEquals(25L, snapshot.reservePercent)
        assertFalse(snapshot.rejectNewInference)
        assertEquals(750_000_000L, MemoryGuard.safeAvailableBytes(1_000_000_000L, reservePercent = snapshot.reservePercent))
    }

    @Test
    fun runningCriticalBlocksNewInference() {
        MemoryPressureState.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)

        val snapshot = MemoryPressureState.current()
        assertEquals(MemoryPressure.CRITICAL, snapshot.pressure)
        assertTrue(snapshot.rejectNewInference)
        assertEquals(0L, MemoryGuard.safeAvailableBytes(2_000_000_000L, lowMemory = snapshot.rejectNewInference))
    }

    @Test
    fun backgroundTrimIsNotMisreadAsRunningCritical() {
        MemoryPressureState.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)

        val snapshot = MemoryPressureState.current()
        assertEquals(MemoryPressure.BACKGROUND, snapshot.pressure)
        assertFalse(snapshot.rejectNewInference)
        assertEquals(MemoryGuard.INFERENCE_RESERVE_PERCENT, snapshot.reservePercent)
    }

    @Test
    fun uiHiddenTrimIsBackgroundAndDoesNotBlockInference() {
        MemoryPressureState.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)

        val snapshot = MemoryPressureState.current()
        assertEquals(MemoryPressure.BACKGROUND, snapshot.pressure)
        assertFalse(snapshot.rejectNewInference)
        assertEquals(MemoryGuard.INFERENCE_RESERVE_PERCENT, snapshot.reservePercent)
    }

    @Test
    fun lowMemoryCallbackProducesCriticalSnapshot() {
        MemoryPressureState.onLowMemory()

        assertTrue(MemoryPressureState.current().rejectNewInference)
        assertEquals(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            MemoryPressureState.current().trimLevel
        )
    }

    @Test
    fun trimLevelsAreMonotonicWithinRunningPressureClasses() {
        assertEquals(
            MemoryPressure.NORMAL,
            MemoryPressurePolicy.classify(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        )
        assertEquals(
            MemoryPressure.ELEVATED,
            MemoryPressurePolicy.classify(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        )
        assertEquals(
            MemoryPressure.CRITICAL,
            MemoryPressurePolicy.classify(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        )
    }
}
