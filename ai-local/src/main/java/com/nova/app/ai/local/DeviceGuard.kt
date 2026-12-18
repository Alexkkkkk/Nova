package com.nova.app.ai.local

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager

/** Решение о repack: удвоение mmap-образа допустимо только при запасе памяти. */
data class RepackDecision(
    val allowRepack: Boolean,
    val availableMb: Long,
    val requiredMb: Long,
    val reason: String
)

object MemoryGuard {
    private const val OVERHEAD_BYTES = 500_000_000L

    fun decide(
        context: Context,
        modelSizeBytes: Long,
        kvBytes: Long,
        quantIsRepackEligible: Boolean
    ): RepackDecision {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val available = info.availMem
        // Веса отображаются через mmap и вытесняются под давлением памяти:
        // в жёсткий бюджет идёт только резидентная часть модели (3/5 размера).
        val base = modelSizeBytes * 3 / 5 + kvBytes + OVERHEAD_BYTES
        val withRepack = base + modelSizeBytes

        return when {
            !quantIsRepackEligible -> RepackDecision(
                false, available / 1_000_000, base / 1_000_000,
                "Квант не поддерживает repack"
            )
            available >= withRepack -> RepackDecision(
                true, available / 1_000_000, withRepack / 1_000_000,
                "Запаса памяти хватает на repack"
            )
            available >= base -> RepackDecision(
                false, available / 1_000_000, base / 1_000_000,
                "Repack отключён: иначе пиковая память удвоится"
            )
            else -> RepackDecision(
                false, available / 1_000_000, base / 1_000_000,
                "Недостаточно памяти даже без repack"
            )
        }
    }

    fun isRepackEligible(quantName: String): Boolean =
        quantName.lowercase() in setOf("q4_0", "q4_k", "q4_k_m", "q5_k", "q8_0", "iq4_nl")
}

data class InferenceParams(val threads: Int, val maxTokens: Int, val contextTokens: Int, val batchSize: Int)

/**
 * Адаптация под троттлинг.
 *
 * getThermalHeadroom() возвращает БЕЗРАЗМЕРНЫЙ коэффициент: 0 — холодно,
 * 1.0 — порог троттлинга. Порогов вида 4/7/12 у этого API не существует
 * (это распространённая ошибка в примерах), поэтому здесь шкала 0..1
 * плюс currentThermalStatus как более надёжный сигнал.
 */
class ThermalScheduler(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)

    fun current(): InferenceParams {
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { power?.getThermalHeadroom(10) ?: 0f }.getOrDefault(0f)
        } else 0f
        val status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        } else PowerManager.THERMAL_STATUS_NONE

        return when {
            status >= PowerManager.THERMAL_STATUS_SEVERE || headroom >= 0.95f ->
                InferenceParams(1, 256, 1024, 64)
            status >= PowerManager.THERMAL_STATUS_MODERATE || headroom >= 0.85f ->
                InferenceParams(2, 512, 1536, 128)
            headroom >= 0.70f -> InferenceParams(3, 768, 2048, 256)
            else -> InferenceParams(4, 1024, 2048, 512)
        }
    }
}
