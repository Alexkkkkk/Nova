package com.nova.app.ai.opt

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Parameters that require a native context reload when changed. */
data class InferenceProfile(
    val threads: Int = 2,
    val batch: Int = 128,
    val microBatch: Int = 128,
    val context: Int = 1024,
    val gpuLayers: Int = 0,
    val flashAttention: Boolean = true
) {
    init { SafetyGuard.requireValid(this) }

    companion object {
        val SAFE_BASELINE = InferenceProfile()
        val SNAPDRAGON_680 = InferenceProfile(threads = 2, batch = 64, microBatch = 64)
    }
}

object SafetyGuard {
    fun requireValid(p: InferenceProfile) {
        require(p.threads in 1..32) { "threads must be in 1..32" }
        require(p.context in 128..131072) { "context must be in 128..131072" }
        require(p.batch in 1..p.context) { "batch must be <= context" }
        require(p.microBatch in 1..p.batch) { "microBatch must be <= batch" }
        require(p.gpuLayers >= -1) { "gpuLayers must be >= -1" }
    }
}

data class BenchmarkResult(
    val profile: InferenceProfile,
    val firstChunkMs: Long,
    val elapsedMs: Long,
    val outputTokens: Int,
    val lowMemory: Boolean = false,
    val fallbackReason: String? = null
) {
    val tokensPerSecond: Double
        get() = if (elapsedMs <= 0) 0.0 else outputTokens * 1000.0 / elapsedMs
}

/** Deterministic policy: reject unsafe runs, then prefer latency without a large regression. */
object OptimizationAdvisor {
    fun choose(base: BenchmarkResult, candidates: List<BenchmarkResult>): BenchmarkResult? {
        val acceptable = candidates.filter { result ->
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
}

class ProfileStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("nova_inference_profiles", Context.MODE_PRIVATE)

    fun load(modelHash: String): InferenceProfile? = prefs.getString(key(modelHash), null)
        ?.let { encoded ->
            runCatching {
                val json = JSONObject(encoded)
                InferenceProfile(
                    threads = json.getInt("threads"), batch = json.getInt("batch"),
                    microBatch = json.getInt("microBatch"), context = json.getInt("context"),
                    gpuLayers = json.optInt("gpuLayers", 0),
                    flashAttention = json.optBoolean("flashAttention", true)
                )
            }.getOrNull()
        }

    fun save(modelHash: String, profile: InferenceProfile) {
        val json = JSONObject().apply {
            put("threads", profile.threads); put("batch", profile.batch)
            put("microBatch", profile.microBatch); put("context", profile.context)
            put("gpuLayers", profile.gpuLayers); put("flashAttention", profile.flashAttention)
        }
        prefs.edit().putString(key(modelHash), json.toString()).apply()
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
        put("lowMemory", result.lowMemory); result.fallbackReason?.let { put("fallbackReason", it) }
    }

    private fun profileJson(p: InferenceProfile) = JSONObject().apply {
        put("threads", p.threads); put("batch", p.batch); put("microBatch", p.microBatch)
        put("context", p.context); put("gpuLayers", p.gpuLayers); put("flashAttention", p.flashAttention)
    }
}
