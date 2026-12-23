package com.nova.app.ai

import com.nova.app.ai.opt.BenchmarkResult
import com.nova.app.ai.opt.InferenceProfile
import com.nova.app.ai.opt.OptimizationAdvisor
import com.nova.app.ai.opt.OptimizationAuditLogger
import com.nova.app.ai.opt.OptimizationDecision
import com.nova.app.ai.opt.PerformanceScore
import com.nova.app.ai.opt.SafetyGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class OptimizationTest {
    private fun result(
        profile: InferenceProfile,
        first: Long,
        elapsed: Long,
        lowMemory: Boolean = false,
        fallback: String? = null,
        qualityScore: Double? = 1.0
    ) = BenchmarkResult(profile, first, elapsed, 32, lowMemory, fallback, qualityScore = qualityScore)

    @Test fun profileSelectionRequiresMeasuredQualityAndRejectsRegressions() {
        val profile = InferenceProfile.SAFE_BASELINE
        val unscoredBaseline = BenchmarkResult(profile, 100, 200, 20)
        val scoredCandidate = result(profile, 80, 190, qualityScore = 0.99)
        assertNull(OptimizationAdvisor.choose(unscoredBaseline, listOf(scoredCandidate)))
        assertNull(OptimizationAdvisor.chooseForMemory(unscoredBaseline, listOf(scoredCandidate)))

        val baseline = result(profile, 100, 200, qualityScore = 0.95)
        val regressed = result(profile, 80, 190, qualityScore = 0.94)
        assertNull(OptimizationAdvisor.choose(baseline, listOf(regressed)))
        assertNull(OptimizationAdvisor.chooseForMemory(baseline, listOf(regressed)))
    }

    @Test fun choosesFastestWithinElapsedBudget() {
        val base = result(InferenceProfile.SAFE_BASELINE, 35_000, 45_000)
        val best = OptimizationAdvisor.choose(base, listOf(
            result(InferenceProfile(batch = 64, microBatch = 64), 12_000, 46_000),
            result(InferenceProfile(context = 512, batch = 64, microBatch = 64), 15_000, 44_000),
            result(InferenceProfile(threads = 6), 10_000, 60_000)
        ))
        assertEquals(12_000L, best?.firstChunkMs)
    }

    @Test fun selectionIsDeterministicWhenCandidatesHaveEqualLatency() {
        val base = result(InferenceProfile.SAFE_BASELINE, 35_000, 45_000)
        val slowerDecode = result(InferenceProfile(context = 512), 12_000, 44_000)
        val fasterDecode = result(InferenceProfile(context = 768), 12_000, 43_000)

        assertEquals(fasterDecode, OptimizationAdvisor.choose(base, listOf(slowerDecode, fasterDecode)))
        assertEquals(fasterDecode, OptimizationAdvisor.choose(base, listOf(fasterDecode, slowerDecode)))
    }

    @Test fun rejectsFallbackAndLowMemory() {
        val base = result(InferenceProfile.SAFE_BASELINE, 35_000, 45_000)
        val chosen = OptimizationAdvisor.choose(base, listOf(
            result(InferenceProfile(gpuLayers = -1), 5_000, 40_000, fallback = "vulkan_missing"),
            result(InferenceProfile(gpuLayers = -1), 4_000, 40_000, lowMemory = true)
        ))
        assertNull(chosen)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMicroBatchLargerThanBatch() {
        SafetyGuard.requireValid(InferenceProfile(batch = 64, microBatch = 128))
    }

    @Test fun baselineUsesConsistentBatchValues() {
        assertEquals(InferenceProfile.SAFE_BASELINE.batch, InferenceProfile.SAFE_BASELINE.microBatch)
    }

    @Test fun thermalInferenceProfileCarriesSeparatePrefillThreads() {
        val params = InferenceParams(
            threads = 4,
            maxTokens = 192,
            contextTokens = 1024,
            batchSize = 128,
            prefillThreads = 6
        )
        assertEquals(4, params.threads)
        assertEquals(6, params.prefillThreads)
    }

    @Test fun decodeAndPrefillThreadsRoundTripIndependently() {
        val profile = InferenceProfile(threads = 2, prefillThreads = 6)
        assertEquals(profile, InferenceProfile.fromJson(profile.toJson()))
        assertEquals(2, profile.threads)
        assertEquals(6, profile.prefillThreads)
    }

    @Test fun performanceScoringRejectsQualityRegressionMemoryAndThermalViolations() {
        val baseline = PerformanceScore(100, 50.0, 10.0, 1_000, 0.90, 1)
        val acceptable = PerformanceScore(80, 55.0, 12.0, 950, 0.91, 2)
        val selected = OptimizationAdvisor.choosePerformance(
            baseline, listOf(
                acceptable,
                PerformanceScore(60, 60.0, 15.0, 900, 0.89, 1),
                PerformanceScore(70, 60.0, 15.0, 1_300, 0.95, 1),
                PerformanceScore(65, 60.0, 15.0, 900, 0.95, 4)
            ), memoryBudgetKb = 1_200, ttftLimitMs = 120, shortQuery = true
        )
        assertEquals(acceptable, selected)
    }

    @Test fun longQueryScoringBalancesPrefillAndDecodeThroughput() {
        val baseline = PerformanceScore(120, 10.0, 10.0, 1_000, 0.90, 1)
        val prefillHeavy = PerformanceScore(110, 30.0, 8.0, 950, 0.91, 2)
        val balanced = PerformanceScore(115, 15.0, 15.0, 940, 0.92, 2)
        assertEquals(
            balanced,
            OptimizationAdvisor.choosePerformance(
                baseline, listOf(prefillHeavy, balanced),
                memoryBudgetKb = 1_200, ttftLimitMs = 150, shortQuery = false
            )
        )
        assertTrue(balanced.balancedTokensPerSecond > prefillHeavy.balancedTokensPerSecond)
    }

    @Test fun performanceScoringRejectsCandidatesThatRegressEveryPerformanceMetric() {
        val baseline = PerformanceScore(100, 20.0, 20.0, 1_000, 0.90, 1)
        val slower = PerformanceScore(110, 18.0, 18.0, 900, 0.95, 1)
        assertNull(
            OptimizationAdvisor.choosePerformance(
                baseline, listOf(slower),
                memoryBudgetKb = 1_200, ttftLimitMs = 150, shortQuery = false
            )
        )
    }

    @Test fun performanceScoringPrioritizesDecodeThroughputForLongQueries() {
        val baseline = PerformanceScore(100, 50.0, 10.0, 1_000, 0.90, 1)
        val faster = PerformanceScore(110, 55.0, 16.0, 950, 0.92, 2)
        val lowerLatency = PerformanceScore(75, 55.0, 12.0, 900, 0.91, 1)
        assertEquals(
            faster,
            OptimizationAdvisor.choosePerformance(
                baseline, listOf(lowerLatency, faster),
                memoryBudgetKb = 1_200, ttftLimitMs = 120, shortQuery = false
            )
        )
    }


    @Test fun memoryChoiceUsesPeakPssInsteadOfOnlyEndOfRunSample() {
        val baseline = result(InferenceProfile.SAFE_BASELINE, 20_000, 40_000)
            .copy(pssKb = 1_000_000, peakPssKb = 1_200_000)
        val misleadingLowEndSample = result(InferenceProfile(context = 768), 21_000, 41_000)
            .copy(pssKb = 800_000, peakPssKb = 1_250_000)
        val actualLowerPeak = result(InferenceProfile(context = 512), 22_000, 42_000)
            .copy(pssKb = 950_000, peakPssKb = 1_100_000)

        assertEquals(actualLowerPeak, OptimizationAdvisor.chooseForMemory(
            baseline, listOf(misleadingLowEndSample, actualLowerPeak)
        ))
    }

    @Test fun benchmarkResultRetainsPeakMemoryAndThermalSamples() {
        val result = BenchmarkResult(
            profile = InferenceProfile.SAFE_BASELINE,
            firstChunkMs = 100,
            elapsedMs = 500,
            outputTokens = 10,
            pssKb = 900,
            pssBeforeKb = 700,
            peakPssKb = 1_100,
            thermalStatusStart = 1,
            thermalStatusEnd = 2,
            thermalHeadroomStart = 0.4f,
            thermalHeadroomEnd = 0.6f
        )
        assertEquals(1_100L, result.peakPssKb)
        assertEquals(1, result.thermalStatusStart)
        assertEquals(2, result.thermalStatusEnd)
        assertEquals(0.4f, result.thermalHeadroomStart!!, 0.001f)
        assertEquals(0.6f, result.thermalHeadroomEnd!!, 0.001f)
    }

    @Test fun memoryChoicePrefersLowerPssWithinLatencyBudget() {
        val base = result(InferenceProfile.SAFE_BASELINE, 20_000, 40_000)
            .copy(pssKb = 1_200_000)
        val selected = OptimizationAdvisor.chooseForMemory(base, listOf(
            result(InferenceProfile(context = 1024), 25_000, 42_000).copy(pssKb = 1_100_000),
            result(InferenceProfile(context = 512), 30_000, 48_000).copy(pssKb = 1_000_000),
            result(InferenceProfile(context = 512), 40_000, 50_000, lowMemory = true).copy(pssKb = 900_000)
        ))
        assertEquals(1_000_000L, selected?.pssKb)
    }

    @Test fun memoryChoiceRejectsCandidateOutsideLatencyBudget() {
        val base = result(InferenceProfile.SAFE_BASELINE, 20_000, 40_000)
            .copy(pssKb = 1_200_000)
        val acceptable = result(InferenceProfile.SAFE_BASELINE, 25_000, 42_000)
            .copy(pssKb = 1_100_000)
        val tooSlow = result(InferenceProfile.MEMORY_SAVER, 35_000, 48_000)
            .copy(pssKb = 1_000_000)
        assertEquals(acceptable, OptimizationAdvisor.chooseForMemory(base, listOf(tooSlow, acceptable)))
        assertNull(OptimizationAdvisor.chooseForMemory(base, listOf(tooSlow)))
    }

    @Test fun memoryChoiceIncludesExactLatencyBoundary() {
        val base = result(InferenceProfile.SAFE_BASELINE, 20_000, 40_000)
            .copy(pssKb = 1_200_000)
        val boundary = result(InferenceProfile.MEMORY_SAVER, 30_000, 48_000)
            .copy(pssKb = 1_000_000)
        assertEquals(boundary, OptimizationAdvisor.chooseForMemory(base, listOf(boundary)))
        assertNull(OptimizationAdvisor.chooseForMemory(base, listOf(boundary.copy(firstChunkMs = 30_001))))
    }

    @Test fun memoryChoiceRejectsFallbackWithinLatencyBudget() {
        val base = result(InferenceProfile.SAFE_BASELINE, 20_000, 40_000)
            .copy(pssKb = 1_200_000)
        val eligible = result(InferenceProfile.MEMORY_SAVER, 25_000, 48_000)
            .copy(pssKb = 1_000_000)
        assertEquals(eligible, OptimizationAdvisor.chooseForMemory(base, listOf(eligible)))
        assertNull(OptimizationAdvisor.chooseForMemory(base, listOf(eligible.copy(fallbackReason = "vulkan_missing"))))
    }

    @Test fun memoryChoiceRejectsLowMemoryWithinLatencyBudget() {
        val base = result(InferenceProfile.SAFE_BASELINE, 20_000, 40_000)
            .copy(pssKb = 1_200_000)
        val eligible = result(InferenceProfile.MEMORY_SAVER, 25_000, 48_000)
            .copy(pssKb = 1_000_000)
        assertEquals(eligible, OptimizationAdvisor.chooseForMemory(base, listOf(eligible)))
        assertNull(OptimizationAdvisor.chooseForMemory(base, listOf(eligible.copy(lowMemory = true))))
    }

    @Test(expected = IllegalArgumentException::class)
    fun cacheQuantizationRequiresFlashAttention() {
        InferenceProfile(cacheTypeK = "q8_0", cacheTypeV = "q8_0", flashAttention = false)
    }

    @Test fun memorySaverRoundTripsThroughJson() {
        val restored = InferenceProfile.fromJson(InferenceProfile.MEMORY_SAVER.toJson())
        assertEquals(InferenceProfile.MEMORY_SAVER, restored)
    }

    @Test fun memoryCandidatesAreUniqueAndKeepCurrentSafeConfiguration() {
        val current = InferenceProfile(context = 1024)
        val candidates = OptimizationAdvisor.candidatesForMemory(current)

        assertEquals(candidates.size, candidates.toSet().size)
        assertEquals(current.copy(cacheTypeK = "q8_0", cacheTypeV = "q8_0", flashAttention = true), candidates.first())
        candidates.forEach(SafetyGuard::requireSafe)
    }

    @Test fun malformedProfileJsonIsRejectedBySafetyConstructor() {
        val malformed = """{"threads":0,"batch":1,"microBatch":1,"context":128}"""

        try {
            InferenceProfile.fromJson(malformed)
            error("Unsafe profile JSON must not be accepted")
        } catch (expected: IllegalArgumentException) {
            assertNotEquals("", expected.message)
        }
    }

    @Test fun benchmarkResultReportsPssDeltaAndTokensPerSecond() {
        val result = BenchmarkResult(
            profile = InferenceProfile.SAFE_BASELINE,
            firstChunkMs = 1_000,
            elapsedMs = 2_000,
            outputTokens = 20,
            pssKb = 1_200,
            pssBeforeKb = 1_000
        )
        assertEquals(200L, result.pssDeltaKb)
        assertEquals(10.0, result.tokensPerSecond, 0.001)
        assertEquals(1_000L, result.ttftMs)
        assertTrue(result.ttftIsCallbackProxy)
        assertTrue(result.outputTokensAreEstimated)
    }

    @Test fun auditLoggerKeepsConcurrentDecisionRecordsAsCompleteJsonLines() {
        val directory = Files.createTempDirectory("nova-opt-audit").toFile()
        val logger = OptimizationAuditLogger(directory)
        val workers = 4
        val recordsPerWorker = 10
        val executor = Executors.newFixedThreadPool(workers)
        val done = CountDownLatch(workers)
        val baseline = result(InferenceProfile.SAFE_BASELINE, 1_000, 2_000)

        repeat(workers) { worker ->
            executor.execute {
                try {
                    repeat(recordsPerWorker) { index ->
                        logger.append(
                            OptimizationDecision(
                                modelHash = "model-$worker-$index",
                                baseline = baseline,
                                chosen = null,
                                rejected = listOf(InferenceProfile.MEMORY_SAVER to "test")
                            )
                        )
                    }
                } finally {
                    done.countDown()
                }
            }
        }
        done.await()
        executor.shutdown()

        val lines = File(directory, "opt-decisions.jsonl").readLines()
        assertEquals(workers * recordsPerWorker, lines.size)
        lines.forEach { line ->
            val json = JSONObject(line)
            assertTrue(json.getString("modelHash").startsWith("model-"))
            assertTrue(json.getJSONObject("baseline").has("pssDeltaKb"))
            assertTrue(json.getJSONObject("baseline").has("peakPssKb"))
        }
    }
}
