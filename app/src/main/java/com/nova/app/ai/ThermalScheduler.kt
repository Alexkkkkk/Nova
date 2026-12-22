package com.nova.app.ai

import android.content.Context
import android.os.Build
import android.os.PowerManager

data class InferenceParams(
    val threads: Int,
    val maxTokens: Int,
    val contextTokens: Int,
    val batchSize: Int,
    val thermalStatus: Int = 0,
    val thermalHeadroom: Float? = null,
    val deviceProfile: String = "generic",
    val prefillThreads: Int = threads
)

class ThermalScheduler(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val deviceProfile = detectProfile()

    // На целевом Xiaomi batch=512/context=2048 давали 32–39 s до первого
    // чанка. 128/1024 — безопасный стартовый профиль для CPU prefill; более
    // агрессивное снижение остаётся в thermal-ветках ниже.
    private companion object {
        const val DEFAULT_CONTEXT = 1024
        const val DEFAULT_BATCH = 128
        const val SNAPDRAGON_680_THREADS = 4
        const val SNAPDRAGON_680_BATCH = 128
    }

    fun current(): InferenceParams {
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { power?.getThermalHeadroom(10) }
                .getOrNull()
                ?.takeIf { it.isFinite() && it >= 0f }
        } else null
        val status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        } else PowerManager.THERMAL_STATUS_NONE
        val value = headroom ?: 0f
        val result = when {
            status >= PowerManager.THERMAL_STATUS_SEVERE || value >= 0.95f -> InferenceParams(1, 128, 1024, 64, prefillThreads = 1)
            status >= PowerManager.THERMAL_STATUS_MODERATE || value >= 0.85f -> InferenceParams(2, 192, 1536, 128, prefillThreads = 2)
            // SM6225 (Snapdragon 680) has four performance cores. The old 2/64
            // profile produced a ~60 s first chunk on the target Redmi Note 11.
            // Keep the conservative context, but do not artificially underuse CPU.
            deviceProfile == "snapdragon-680" -> InferenceParams(
                SNAPDRAGON_680_THREADS, 192, DEFAULT_CONTEXT, SNAPDRAGON_680_BATCH,
                prefillThreads = SNAPDRAGON_680_THREADS
            )
            value >= 0.70f -> InferenceParams(3, 256, DEFAULT_CONTEXT, DEFAULT_BATCH, prefillThreads = 3)
            else -> InferenceParams(4, 256, DEFAULT_CONTEXT, DEFAULT_BATCH, prefillThreads = 4)
        }
        return result.copy(
            thermalStatus = status,
            thermalHeadroom = headroom,
            deviceProfile = deviceProfile
        )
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
