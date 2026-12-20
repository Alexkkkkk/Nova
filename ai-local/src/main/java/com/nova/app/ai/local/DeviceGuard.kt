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
        // До калибровки на конкретном Android считаем весь mmap-файл резидентным.
        // Repack может добавить ещё один буфер размером с модель.
        val base = modelSizeBytes + kvBytes + OVERHEAD_BYTES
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

data class InferenceParams(
    val threads: Int,
    val maxTokens: Int,
    val contextTokens: Int,
    val batchSize: Int,
    val deviceProfile: String = "generic"
)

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
    private val deviceProfile = detectProfile()

    // Keep the healthy baseline aligned with the app module: large batches
    // make CPU prefill disproportionately slow on low-memory Android devices.
    private companion object {
        const val DEFAULT_CONTEXT = 1024
        const val DEFAULT_BATCH = 128
        const val SNAPDRAGON_680_THREADS = 4
        const val SNAPDRAGON_680_BATCH = 128
    }

    fun current(): InferenceParams {
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { power?.getThermalHeadroom(10) ?: 0f }.getOrDefault(0f)
        } else 0f
        val status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        } else PowerManager.THERMAL_STATUS_NONE

        val result = when {
            status >= PowerManager.THERMAL_STATUS_SEVERE || headroom >= 0.95f ->
                InferenceParams(1, 256, 1024, 64)
            status >= PowerManager.THERMAL_STATUS_MODERATE || headroom >= 0.85f ->
                InferenceParams(2, 512, 1536, 128)
            deviceProfile == "snapdragon-680" ->
                InferenceParams(SNAPDRAGON_680_THREADS, 192, DEFAULT_CONTEXT, SNAPDRAGON_680_BATCH)
            headroom >= 0.70f -> InferenceParams(3, 768, DEFAULT_CONTEXT, DEFAULT_BATCH)
            else -> InferenceParams(4, 1024, DEFAULT_CONTEXT, DEFAULT_BATCH)
        }
        return result.copy(deviceProfile = deviceProfile)
    }

    private fun detectProfile(): String {
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Build.SOC_MODEL, Build.HARDWARE, Build.BOARD).joinToString(" ")
        } else {
            listOf(Build.HARDWARE, Build.BOARD).joinToString(" ")
        }.lowercase()
        return if ("sm6225" in soc || "snapdragon 680" in soc || "holi" in soc) {
            "snapdragon-680"
        } else "generic"
    }
}
