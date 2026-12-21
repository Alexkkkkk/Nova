package com.nova.app.ai

import android.app.ActivityManager
import android.content.Context
import kotlin.math.max

data class MemoryBudget(val modelBytes: Long, val kvBytes: Long, val overheadBytes: Long = 500_000_000L) {
    /**
     * Без калибровки на конкретном устройстве считаем весь файл резидентным.
     * Оценка 3/5 была оптимистичной: mmap не гарантирует вытеснение страниц,
     * а CPU repack может временно создать второй буфер модели.
     */
    val requiredBytes: Long get() = modelBytes + kvBytes + overheadBytes
}

data class MemoryDecision(
    val allow: Boolean,
    val availableMb: Long,
    val requiredMb: Long,
    val reason: String
)

object MemoryGuard {
    /** Реальный контекст инференса ограничен ThermalScheduler (1024–2048;
     *  для Snapdragon 680 используется 1024);
     *  полный contextLength модели в бюджет памяти не закладывается. */
    const val MAX_BUDGET_CONTEXT_TOKENS = 4096

    /**
     * ActivityManager.availMem is a system-wide snapshot, not a process budget.
     * Keep a reserve for Android, the UI and native allocator fragmentation before
     * deciding whether a model/context combination is safe.
     */
    const val INFERENCE_RESERVE_PERCENT = 15L

    fun safeAvailableBytes(
        availableBytes: Long,
        lowMemory: Boolean = false,
        thresholdBytes: Long = 0L,
        reservePercent: Long = INFERENCE_RESERVE_PERCENT
    ): Long {
        if (lowMemory || availableBytes <= 0L) return 0L
        val boundedReservePercent = reservePercent.coerceIn(0L, 100L)
        // Делим до умножения, чтобы policy оставалась корректной для любых
        // Long-sized telemetry inputs, а не только для обычной RAM устройства.
        val percentageReserve =
            (availableBytes / 100L) * boundedReservePercent +
                (availableBytes % 100L) * boundedReservePercent / 100L
        val reserve = max(percentageReserve, thresholdBytes.coerceAtLeast(0L))
        return (availableBytes - reserve).coerceAtLeast(0L)
    }

    fun budget(spec: ModelSpec, contextTokens: Int): MemoryBudget =
        MemoryBudget(spec.sizeBytes, spec.kvBytes(contextTokens.coerceAtMost(MAX_BUDGET_CONTEXT_TOKENS)))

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
        val pressure = MemoryPressureState.current()
        return decide(
            safeAvailableBytes(
                info.availMem,
                info.lowMemory || pressure.rejectNewInference,
                info.threshold,
                pressure.reservePercent
            ),
            budget(spec, contextTokens)
        )
    }

    /** Возвращает первый контекст из безопасной лестницы или null. */
    fun fittingContext(context: Context, spec: ModelSpec, requested: Int): Int? {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        val pressure = MemoryPressureState.current()
        val safeAvailable = safeAvailableBytes(
            info.availMem,
            info.lowMemory || pressure.rejectNewInference,
            info.threshold,
            pressure.reservePercent
        )
        val candidates = listOf(requested, 1024, 768, 512, 256, 128)
            .filter { it in 128..requested && it <= spec.contextLength }
            .distinct()
            .sortedDescending()
        return candidates.firstOrNull { safeAvailable >= budget(spec, it).requiredBytes }
    }

    fun hasDiskSpace(context: Context, bytes: Long, reservePercent: Int = 20): Boolean {
        val required = bytes + bytes * reservePercent / 100
        return context.filesDir.usableSpace >= required
    }

    fun isRepackEligible(quantName: String): Boolean =
        quantName.lowercase() in setOf("q4_0", "q4_k", "q4_k_m", "q5_k", "q8_0", "iq4_nl")
}
