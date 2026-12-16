package com.nova.app.ai

import android.app.ActivityManager
import android.content.Context

data class MemoryBudget(val modelBytes: Long, val kvBytes: Long, val overheadBytes: Long = 500_000_000L) {
    val requiredBytes: Long get() = modelBytes + kvBytes + overheadBytes
}

data class MemoryDecision(
    val allow: Boolean,
    val availableMb: Long,
    val requiredMb: Long,
    val reason: String
)

object MemoryGuard {
    fun budget(spec: ModelSpec, contextTokens: Int): MemoryBudget =
        MemoryBudget(spec.sizeBytes, spec.kvBytes(contextTokens))

    fun decide(availableBytes: Long, budget: MemoryBudget): MemoryDecision {
        val availableMb = availableBytes / 1_000_000
        val requiredMb = budget.requiredBytes / 1_000_000
        return if (availableBytes >= budget.requiredBytes) {
            MemoryDecision(true, availableMb, requiredMb, "Достаточно свободной памяти")
        } else {
            MemoryDecision(false, availableMb, requiredMb,
                "Нужно около ${requiredMb} МБ, доступно ${availableMb} МБ")
        }
    }

    fun decide(context: Context, spec: ModelSpec, contextTokens: Int): MemoryDecision {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return decide(info.availMem, budget(spec, contextTokens))
    }

    fun hasDiskSpace(context: Context, bytes: Long, reservePercent: Int = 20): Boolean {
        val required = bytes + bytes * reservePercent / 100
        return context.filesDir.usableSpace >= required
    }

    fun isRepackEligible(quantName: String): Boolean =
        quantName.lowercase() in setOf("q4_0", "q4_k", "q4_k_m", "q5_k", "q8_0", "iq4_nl")
}
