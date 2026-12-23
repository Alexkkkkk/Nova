package com.nova.app.ai.opt

import android.content.Context
import com.nova.app.ai.TokenEstimator
import org.json.JSONObject
import java.io.File

/** Parameters that require a native context reload when changed. */
const val KV_CACHE_Q8_0 = "q8_0"

data class InferenceProfile(
    val threads: Int = 2,
    val batch: Int = 128,
    val microBatch: Int = 128,
    val context: Int = 1024,
    val gpuLayers: Int = 0,
    val flashAttention: Boolean = true,
    val cacheTypeK: String = KV_CACHE_Q8_0,
    val cacheTypeV: String = KV_CACHE_Q8_0,
    val useMmap: Boolean = true,
    val prefillThreads: Int = threads
) {
    init { SafetyGuard.requireSafe(this) }

    fun toJson(): String = JSONObject().apply {
        put("threads", threads); put("prefillThreads", prefillThreads); put("batch", batch); put("microBatch", microBatch)
        put("context", context); put("gpuLayers", gpuLayers)
        put("flashAttention", flashAttention); put("cacheTypeK", cacheTypeK)
        put("cacheTypeV", cacheTypeV); put("useMmap", useMmap)
    }.toString()

    companion object {
        fun fromJson(value: String): InferenceProfile {
            val json = JSONObject(value)
            return InferenceProfile(
                threads = json.optInt("threads", 2),
                prefillThreads = json.optInt("prefillThreads", json.optInt("threads", 2)),
                batch = json.optInt("batch", 128),
                microBatch = json.optInt("microBatch", 128),
                context = json.optInt("context", 1024),
                gpuLayers = json.optInt("gpuLayers", 0),
                flashAttention = json.optBoolean("flashAttention", true),
                cacheTypeK = json.optString("cacheTypeK", KV_CACHE_Q8_0),
                cacheTypeV = json.optString("cacheTypeV", KV_CACHE_Q8_0),
                useMmap = json.optBoolean("useMmap", true)
            )
        }

        val SAFE_BASELINE = InferenceProfile()
        val MEMORY_SAVER = InferenceProfile(
            context = 512,
            cacheTypeK = KV_CACHE_Q8_0,
            cacheTypeV = KV_CACHE_Q8_0,
            flashAttention = true,
            useMmap = true
        )
        // Redmi Note 11 / SM6225. This is not a Snapdragon 778 alias.
        val SNAPDRAGON_680 = InferenceProfile(threads = 4, batch = 128, microBatch = 128)

    }
}

object SafetyGuard {
    fun requireValid(p: InferenceProfile) {
        require(p.threads in 1..32) { "threads must be in 1..32" }
        require(p.prefillThreads in 1..32) { "prefillThreads must be in 1..32" }
        require(p.context in 128..131072) { "context must be in 128..131072" }
        require(p.batch in 1..p.context) { "batch must be <= context" }
        require(p.microBatch in 1..p.batch) { "microBatch must be <= batch" }
        require(p.gpuLayers >= -1) { "gpuLayers must be >= -1" }
    }

    fun requireSafe(p: InferenceProfile, thermalStatus: Int = 0, lowMemory: Boolean = false) {
        requireValid(p)
        require(p.context in 256..2048) { "context out of range" }
        require(p.batch in 32..512) { "batch out of range" }
        require(p.microBatch in 32..512) { "microBatch out of range" }
        require(p.threads in 1..8) { "threads out of range" }
        require(p.prefillThreads in 1..8) { "prefillThreads out of range" }
        require(p.cacheTypeK in SUPPORTED_CACHE_TYPES) { "unsupported cacheTypeK" }
        require(p.cacheTypeV in SUPPORTED_CACHE_TYPES) { "unsupported cacheTypeV" }
        if (p.cacheTypeV != "f16") {
            require(p.flashAttention) { "cacheTypeV=${p.cacheTypeV} requires flashAttention=true" }
        }
        require(thermalStatus < 2) { "thermal too high" }
        require(!lowMemory) { "low memory" }
    }

    private val SUPPORTED_CACHE_TYPES = setOf("f16", "q8_0", "q4_0")
}

/**
 * Legacy callback-level benchmark result. firstChunkMs is not native token TTFT,
 * outputTokens is TokenEstimator output, and pssKb is an end-of-run sample (not peak PSS).
 */
data class BenchmarkResult(
    val profile: InferenceProfile,
    val firstChunkMs: Long,
    val elapsedMs: Long,
    val outputTokens: Int,
    val lowMemory: Boolean = false,
    val fallbackReason: String? = null,
    val pssKb: Long = 0,
    val pssBeforeKb: Long = 0,
    val peakPssKb: Long = 0,
    val thermalStatusStart: Int = 0,
    val thermalStatusEnd: Int = 0,
    val thermalHeadroomStart: Float? = null,
    val thermalHeadroomEnd: Float? = null,
    val qualityScore: Double? = null
) {
    init {
        require(qualityScore == null || qualityScore in 0.0..1.0) {
            "qualityScore must be null or within [0, 1]"
        }
    }

    /** Time to first callback chunk; a proxy until native token timestamps are wired. */
    val ttftMs: Long get() = firstChunkMs
    val ttftIsCallbackProxy: Boolean get() = true
    val outputTokensAreEstimated: Boolean get() = true

    val tokensPerSecond: Double
        get() = if (elapsedMs <= 0) 0.0 else outputTokens * 1000.0 / elapsedMs

    val pssDeltaKb: Long
        get() = if (pssKb > 0 && pssBeforeKb > 0) pssKb - pssBeforeKb else 0
}

/**
 * Comparable multi-objective measurements. Callers must populate these from the actual
 * backend; estimated token counts and sampled PSS must not be presented as exact/continuous.
 */
data class PerformanceScore(
    val ttftMs: Long,
    val prefillTokensPerSecond: Double,
    val decodeTokensPerSecond: Double,
    val peakPssKb: Long,
    val qualityScore: Double,
    val thermalStatus: Int,
    val ttftIsCallbackProxy: Boolean = false
) {
    init {
        require(ttftMs >= 0)
        require(prefillTokensPerSecond >= 0.0 && prefillTokensPerSecond.isFinite())
        require(decodeTokensPerSecond >= 0.0 && decodeTokensPerSecond.isFinite())
        require(peakPssKb >= 0)
        require(qualityScore in 0.0..1.0)
    }

    /** Harmonic mean avoids hiding a severe prefill or decode regression. */
    val balancedTokensPerSecond: Double
        get() {
            val total = prefillTokensPerSecond + decodeTokensPerSecond
            return if (total <= 0.0) 0.0
            else 2.0 * prefillTokensPerSecond * decodeTokensPerSecond / total
        }
}

object OptimizationAdvisor {
    /**
     * Select only candidates that preserve quality, stay inside memory/thermal limits,
     * and meet the TTFT ceiling. Short prompts optimize TTFT; longer prompts optimize
     * decode throughput after prefill feasibility has been established.
     */
    fun choosePerformance(
        baseline: PerformanceScore,
        candidates: List<PerformanceScore>,
        memoryBudgetKb: Long,
        ttftLimitMs: Long,
        shortQuery: Boolean
    ): PerformanceScore? {
        require(memoryBudgetKb > 0)
        require(ttftLimitMs >= 0)
        val acceptable = candidates.filter {
            it.qualityScore >= baseline.qualityScore &&
                it.peakPssKb in 1..memoryBudgetKb &&
                it.thermalStatus < 4 &&
                it.ttftMs <= ttftLimitMs &&
                if (shortQuery) {
                    it.ttftMs < baseline.ttftMs ||
                        it.decodeTokensPerSecond > baseline.decodeTokensPerSecond
                } else {
                    it.balancedTokensPerSecond > baseline.balancedTokensPerSecond ||
                        it.ttftMs < baseline.ttftMs
                }
        }
        return if (shortQuery) {
            acceptable.minWithOrNull(compareBy<PerformanceScore> { it.ttftMs }
                .thenByDescending { it.decodeTokensPerSecond })
        } else {
            acceptable.maxWithOrNull(compareBy<PerformanceScore> { it.balancedTokensPerSecond }
                .thenBy { it.decodeTokensPerSecond }
                .thenByDescending { it.ttftMs })
        }
    }

    fun candidatesForMemory(current: InferenceProfile): List<InferenceProfile> = listOf(
        current.copy(cacheTypeK = "q8_0", cacheTypeV = "q8_0", flashAttention = true),
        current.copy(cacheTypeK = "q8_0", cacheTypeV = "q8_0", flashAttention = true, context = 1024),
        current.copy(cacheTypeK = "q8_0", cacheTypeV = "q8_0", flashAttention = true, context = 512),
        current.copy(useMmap = true)
    ).distinct()

    fun choose(base: BenchmarkResult, candidates: List<BenchmarkResult>): BenchmarkResult? {
        // Never auto-apply a speed/memory profile without a measured quality baseline.
        val baselineQuality = base.qualityScore ?: return null
        val acceptable = candidates.filter { result ->
            val candidateQuality = result.qualityScore
            candidateQuality != null && candidateQuality >= baselineQuality &&
                !result.lowMemory && result.fallbackReason == null &&
                result.elapsedMs <= base.elapsedMs * 1.10
        }
        val best = acceptable.minWithOrNull(
            compareBy<BenchmarkResult> { it.firstChunkMs }.thenBy { it.elapsedMs }
        )
        return best?.takeIf {
            it.firstChunkMs < base.firstChunkMs || it.elapsedMs < base.elapsedMs
        }
    }

    fun chooseForMemory(baseline: BenchmarkResult, results: List<BenchmarkResult>): BenchmarkResult? {
        val baselineQuality = baseline.qualityScore ?: return null
        return results.filter { result ->
            result.qualityScore != null && result.qualityScore >= baselineQuality
        }.filter { result ->
            val measuredPss = result.peakPssKb.takeIf { it > 0 } ?: result.pssKb
            val baselinePss = baseline.peakPssKb.takeIf { it > 0 } ?: baseline.pssKb
            measuredPss in 1..baselinePss
        }
            .filter { it.firstChunkMs <= baseline.firstChunkMs * 1.5 }
            .filter { !it.lowMemory && it.fallbackReason == null }
            .minByOrNull { it.peakPssKb.takeIf { peak -> peak > 0 } ?: it.pssKb }
    }
}

class ProfileStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("nova_inference_profiles", Context.MODE_PRIVATE)

    fun load(modelHash: String): InferenceProfile? = prefs.getString(key(modelHash), null)
        ?.let { encoded ->
            runCatching { InferenceProfile.fromJson(encoded) }.getOrNull()
        }

    fun save(modelHash: String, profile: InferenceProfile) {
        prefs.edit().putString(key(modelHash), profile.toJson()).apply()
    }

    private fun key(modelHash: String) = "profile_${modelHash.trim().lowercase()}"
}

data class OptimizationDecision(
    val modelHash: String,
    val baseline: BenchmarkResult,
    val chosen: BenchmarkResult?,
    val rejected: List<Pair<InferenceProfile, String>>,
    val timestamp: Long = System.currentTimeMillis()
)

class OptimizationAuditLogger(private val filesDir: File) {
    private val file get() = File(filesDir, "opt-decisions.jsonl")

    @Synchronized fun append(decision: OptimizationDecision) {
        val json = JSONObject().apply {
            put("modelHash", decision.modelHash); put("timestamp", decision.timestamp)
            put("baseline", resultJson(decision.baseline))
            decision.chosen?.let { put("chosen", resultJson(it)) }
            put("rejected", decision.rejected.map { (profile, reason) ->
                JSONObject().put("profile", profileJson(profile)).put("reason", reason)
            })
        }
        file.appendText(json.toString() + "\n", Charsets.UTF_8)
    }

    private fun resultJson(result: BenchmarkResult) = JSONObject().apply {
        put("profile", profileJson(result.profile)); put("firstChunkMs", result.firstChunkMs)
        put("elapsedMs", result.elapsedMs); put("outputTokens", result.outputTokens)
        put("ttftMetric", "first_callback_chunk_proxy")
        put("outputTokenCountSource", "TokenEstimator.estimated")
        put("lowMemory", result.lowMemory); put("pssKb", result.pssKb)
        put("pssBeforeKb", result.pssBeforeKb); put("pssDeltaKb", result.pssDeltaKb)
        put("peakPssKb", result.peakPssKb)
        put("pssMetric", if (result.peakPssKb > 0) "sampled_peak_250ms" else "end_of_run_sample_not_peak")
        put("thermalStatusStart", result.thermalStatusStart); put("thermalStatusEnd", result.thermalStatusEnd)
        result.thermalHeadroomStart?.let { put("thermalHeadroomStart", it) }
        result.thermalHeadroomEnd?.let { put("thermalHeadroomEnd", it) }
        result.qualityScore?.let { put("qualityScore", it) }
        result.fallbackReason?.let { put("fallbackReason", it) }
    }

    private fun profileJson(p: InferenceProfile) = JSONObject().apply {
        put("threads", p.threads); put("prefillThreads", p.prefillThreads); put("batch", p.batch); put("microBatch", p.microBatch)
        put("context", p.context); put("gpuLayers", p.gpuLayers); put("flashAttention", p.flashAttention)
        put("cacheTypeK", p.cacheTypeK); put("cacheTypeV", p.cacheTypeV); put("useMmap", p.useMmap)
    }
}

object MemoryMetrics {
    fun currentPssKb(context: Context): Long {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        return manager.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))
            .firstOrNull()?.totalPss?.toLong() ?: 0L
    }
}
