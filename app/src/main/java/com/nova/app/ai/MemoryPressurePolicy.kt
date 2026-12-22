package com.nova.app.ai

import android.content.ComponentCallbacks2

/**
 * Process-level memory pressure signal used to gate new inference work.
 * Background/UI trim levels are kept separate from running-process pressure:
 * they can release rebuildable resources, but do not automatically reject a
 * user-requested inference.
 */
enum class MemoryPressure {
    NORMAL,
    ELEVATED,
    CRITICAL,
    BACKGROUND
}

data class MemoryPressureSnapshot(
    val pressure: MemoryPressure = MemoryPressure.NORMAL,
    val trimLevel: Int = 0
) {
    val reservePercent: Long
        get() = when (pressure) {
            MemoryPressure.ELEVATED -> 25L
            MemoryPressure.CRITICAL -> 100L
            MemoryPressure.NORMAL,
            MemoryPressure.BACKGROUND -> MemoryGuard.INFERENCE_RESERVE_PERCENT
        }

    val rejectNewInference: Boolean
        get() = pressure == MemoryPressure.CRITICAL
}

object MemoryPressurePolicy {
    fun classify(trimLevel: Int): MemoryPressure = when {
        trimLevel >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> MemoryPressure.BACKGROUND
        // UI_HIDDEN (20) is a normal background transition, not evidence that
        // the foreground process is critically short of memory. Android sends
        // this frequently when the activity is no longer visible.
        trimLevel >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> MemoryPressure.BACKGROUND
        trimLevel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> MemoryPressure.CRITICAL
        trimLevel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> MemoryPressure.ELEVATED
        else -> MemoryPressure.NORMAL
    }
}

object MemoryPressureState {
    @Volatile
    private var snapshot = MemoryPressureSnapshot()

    fun current(): MemoryPressureSnapshot = snapshot

    fun onTrimMemory(trimLevel: Int) {
        snapshot = MemoryPressureSnapshot(
            pressure = MemoryPressurePolicy.classify(trimLevel),
            trimLevel = trimLevel
        )
    }

    fun onLowMemory() {
        snapshot = MemoryPressureSnapshot(
            pressure = MemoryPressure.CRITICAL,
            trimLevel = ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        )
    }

    fun resetForTests() {
        snapshot = MemoryPressureSnapshot()
    }
}
