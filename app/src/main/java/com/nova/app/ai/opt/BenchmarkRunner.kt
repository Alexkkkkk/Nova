package com.nova.app.ai.opt

import android.content.Context
import android.os.SystemClock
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

        val started = SystemClock.elapsedRealtime()
        var firstChunkMs: Long? = null
        var chars = 0
        generate { chunk ->
            if (chunk.isNotEmpty() && firstChunkMs == null) {
                firstChunkMs = SystemClock.elapsedRealtime() - started
            }
            chars += chunk.length
        }
        val elapsed = max(0L, SystemClock.elapsedRealtime() - started)
        val pss = MemoryMetrics.currentPssKb(context)
        val fallback = fallbackReason()
        return BenchmarkResult(
            profile = profile,
            firstChunkMs = firstChunkMs ?: elapsed,
            elapsedMs = elapsed,
            outputTokens = estimateTokens(chars),
            lowMemory = isLowMemory(),
            fallbackReason = fallback,
            pssKb = pss
        )
    }

    private fun estimateTokens(chars: Int): Int = max(0, chars / 4)

    private fun isLowMemory(): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val info = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.lowMemory
    }
}
