package com.nova.app.ai.opt

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.nova.app.ai.TokenEstimator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * A deterministic benchmark harness shared by native engines and instrumentation.
 * The caller supplies generation so this class does not know about a specific
 * backend or prompt format.
 */
class BenchmarkRunner(private val context: Context) {
    suspend fun run(
        profile: InferenceProfile,
        apply: suspend (InferenceProfile) -> Boolean,
        generate: suspend (onChunk: (String) -> Unit) -> Unit,
        fallbackReason: () -> String? = { null }
    ): BenchmarkResult {
        SafetyGuard.requireSafe(profile)
        check(apply(profile)) { "Профиль не удалось применить" }

        val pssBefore = MemoryMetrics.currentPssKb(context)
        val peakPss = AtomicLong(pssBefore)
        fun samplePeakPss() {
            val sample = MemoryMetrics.currentPssKb(context)
            peakPss.updateAndGet { previous -> max(previous, sample) }
        }
        val thermalStart = thermalStatus()
        val thermalHeadroomStart = thermalHeadroom()
        val started = SystemClock.elapsedRealtime()
        var firstChunkMs: Long? = null
        val output = StringBuilder()
        coroutineScope {
            // Sampling continues during long prefill/decode gaps, not just at callback
            // boundaries. 250 ms keeps overhead modest while capturing transient peaks.
            val sampler = launch(Dispatchers.IO) {
                while (isActive) {
                    samplePeakPss()
                    delay(250)
                }
            }
            try {
                generate { chunk ->
                    samplePeakPss()
                    if (chunk.isNotEmpty() && firstChunkMs == null) {
                        firstChunkMs = SystemClock.elapsedRealtime() - started
                    }
                    output.append(chunk)
                }
            } finally {
                sampler.cancelAndJoin()
                samplePeakPss()
            }
        }
        val elapsed = max(0L, SystemClock.elapsedRealtime() - started)
        val pss = MemoryMetrics.currentPssKb(context)
        val fallback = fallbackReason()
        return BenchmarkResult(
            profile = profile,
            firstChunkMs = firstChunkMs ?: elapsed,
            elapsedMs = elapsed,
            outputTokens = TokenEstimator.estimate(output.toString()),
            lowMemory = isLowMemory(),
            fallbackReason = fallback,
            pssKb = pss,
            pssBeforeKb = pssBefore,
            peakPssKb = peakPss.get(),
            thermalStatusStart = thermalStart,
            thermalStatusEnd = thermalStatus(),
            thermalHeadroomStart = thermalHeadroomStart,
            thermalHeadroomEnd = thermalHeadroom()
        )
    }

    private fun thermalHeadroom(): Float? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val power = context.getSystemService(PowerManager::class.java) ?: return null
        return runCatching { power.getThermalHeadroom(10) }
            .getOrNull()
            ?.takeIf { it.isFinite() && it >= 0f }
    }

    private fun thermalStatus(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return PowerManager.THERMAL_STATUS_NONE
        val power = context.getSystemService(PowerManager::class.java) ?: return PowerManager.THERMAL_STATUS_NONE
        return power.currentThermalStatus
    }

    private fun isLowMemory(): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val info = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.lowMemory
    }
}
