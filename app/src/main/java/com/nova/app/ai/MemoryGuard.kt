package com.nova.app.ai

import android.app.ActivityManager
import android.content.Context
import kotlin.math.max

data class MemoryBudget(val modelBytes: Long, val kvBytes: Long, val overheadBytes: Long = 500_000_000L) {
    /**
     * Без калибровки на конкретном устройстве считаем весь файл резидентным.
     * CPU repack может временно создать второй буфер модели.
     */
    val requiredBytes: Long get() = modelBytes + kvBytes + overheadBytes
}

data class MemoryDecision(
    val allow: Boolean,
    val availableMb: Long,
    val requiredMb: Long,
    val reason: String
)

data class MemoryAvailabilitySnapshot(
    val availableBytes: Long,
    val systemThresholdBytes: Long,
    val lowMemory: Boolean,
    val pressure: MemoryPressureSnapshot,
    val safeAvailableBytes: Long
)

data class MemoryFitEvaluation(
    val selectedContext: Int?,
    val requestedContext: Int,
    val candidates: List<Int>,
    val availability: MemoryAvailabilitySnapshot,
    val minimumRequiredBytes: Long
) {
    fun diagnosticDetail(): String = buildString {
        append("requestedContext=").append(requestedContext)
        append("; selectedContext=").append(selectedContext ?: "none")
        append("; candidates=").append(candidates.joinToString(","))
        append("; availBytes=").append(availability.availableBytes)
        append("; systemThresholdBytes=").append(availability.systemThresholdBytes)
        append("; lowMemory=").append(availability.lowMemory)
        append("; pressure=").append(availability.pressure.pressure)
        append("; trimLevel=").append(availability.pressure.trimLevel)
        append("; reservePercent=").append(availability.pressure.reservePercent)
        append("; safeAvailableBytes=").append(availability.safeAvailableBytes)
        append("; minimumRequiredBytes=").append(minimumRequiredBytes)
    }
}

object MemoryGuard {
    /** Ограничиваем оценку KV-кэша контекстом, реально разрешённым планировщиком. */
    const val MAX_BUDGET_CONTEXT_TOKENS = 4096

    /** Запас на Android, UI и фрагментацию native allocator. */
    const val INFERENCE_RESERVE_PERCENT = 15L

    /**
     * ActivityManager.MemoryInfo.threshold — системная граница low-memory,
     * а не объём RAM, который нужно вычесть из availMem второй раз.
     * Состояние low-memory уже передаётся отдельным флагом lowMemory.
     *
     * thresholdBytes оставлен в сигнатуре для совместимости с вызывающим кодом;
     * он намеренно не влияет на вычисление доступной памяти.
     */
    @Suppress("UNUSED_PARAMETER")
    fun safeAvailableBytes(
        availableBytes: Long,
        lowMemory: Boolean = false,
        thresholdBytes: Long = 0L,
        reservePercent: Long = INFERENCE_RESERVE_PERCENT
    ): Long {
        if (lowMemory || availableBytes <= 0L) return 0L
        val boundedReservePercent = reservePercent.coerceIn(0L, 100L)
        val percentageReserve =
            (availableBytes / 100L) * boundedReservePercent +
                (availableBytes % 100L) * boundedReservePercent / 100L
        return (availableBytes - percentageReserve).coerceAtLeast(0L)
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

    fun availability(context: Context): MemoryAvailabilitySnapshot {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        val pressure = MemoryPressureState.current()
        return MemoryAvailabilitySnapshot(
            availableBytes = info.availMem,
            systemThresholdBytes = info.threshold,
            lowMemory = info.lowMemory,
            pressure = pressure,
            safeAvailableBytes = safeAvailableBytes(
                availableBytes = info.availMem,
                lowMemory = info.lowMemory || pressure.rejectNewInference,
                reservePercent = pressure.reservePercent
            )
        )
    }

    fun decide(context: Context, spec: ModelSpec, contextTokens: Int): MemoryDecision {
        val available = availability(context)
        return decide(available.safeAvailableBytes, budget(spec, contextTokens))
    }

    /** Рассчитывает контекст и возвращает полный снимок, использованный для решения. */
    fun evaluate(context: Context, spec: ModelSpec, requested: Int): MemoryFitEvaluation {
        val available = availability(context)
        val candidates = listOf(requested, 1024, 768, 512, 256, 128)
            .filter { it in 128..requested && it <= spec.contextLength }
            .distinct()
            .sortedDescending()
        val selected = candidates.firstOrNull {
            available.safeAvailableBytes >= budget(spec, it).requiredBytes
        }
        return MemoryFitEvaluation(
            selectedContext = selected,
            requestedContext = requested,
            candidates = candidates,
            availability = available,
            minimumRequiredBytes = budget(spec, 128).requiredBytes
        )
    }

    /** Возвращает первый контекст из безопасной лестницы или null. */
    fun fittingContext(context: Context, spec: ModelSpec, requested: Int): Int? =
        evaluate(context, spec, requested).selectedContext

    fun hasDiskSpace(context: Context, bytes: Long, reservePercent: Int = 20): Boolean {
        val required = bytes + bytes * reservePercent / 100
        return context.filesDir.usableSpace >= required
    }

    fun isRepackEligible(quantName: String): Boolean =
        quantName.lowercase() in setOf("q4_0", "q4_k", "q4_k_m", "q5_k", "q8_0", "iq4_nl")
}
