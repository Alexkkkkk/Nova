package com.nova.app.ai

import android.content.Context
import android.os.Build
import android.os.PowerManager

data class InferenceParams(val threads: Int, val maxTokens: Int, val contextTokens: Int, val batchSize: Int)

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
            status >= PowerManager.THERMAL_STATUS_SEVERE || headroom >= 0.95f -> InferenceParams(1, 256, 1024, 64)
            status >= PowerManager.THERMAL_STATUS_MODERATE || headroom >= 0.85f -> InferenceParams(2, 512, 1536, 128)
            headroom >= 0.70f -> InferenceParams(3, 768, 2048, 256)
            else -> InferenceParams(4, 1024, 2048, 512)
        }
    }
}
