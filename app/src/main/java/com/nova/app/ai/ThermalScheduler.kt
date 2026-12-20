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
    val thermalHeadroom: Float? = null
)

class ThermalScheduler(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)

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
        return when {
            status >= PowerManager.THERMAL_STATUS_SEVERE || value >= 0.95f -> InferenceParams(1, 128, 1024, 64)
            status >= PowerManager.THERMAL_STATUS_MODERATE || value >= 0.85f -> InferenceParams(2, 192, 1536, 128)
            value >= 0.70f -> InferenceParams(3, 256, 2048, 256)
            else -> InferenceParams(4, 256, 2048, 512)
        }.copy(thermalStatus = status, thermalHeadroom = headroom)
    }
}
