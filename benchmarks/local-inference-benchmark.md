# Local inference performance benchmark

This document defines the device-side acceptance protocol for `feature/inference-performance-v1`.
Do not publish speedup percentages from emulator runs or estimated text-token counts.

## What changed in this branch

- JNI prompt prefill is submitted in chunks no larger than the configured logical batch.
  Each chunk now carries explicit token positions, sequence ID 0, and a logits flag only on the final prompt token; chunk size is bounded by both n_batch and n_ubatch.
- Recreating a JNI context through `nativeApplyProfile()` restores the session's K/V cache types.
- LiteRT-LM now attempts its GPU backend for `.litertlm` models. `LiteRtEngine` falls back to CPU if GPU initialization fails.
- GGUF/Llamatik and the JNI llama.cpp fallback remain separate from the LiteRT GPU route.
- GGUF chat turns use Llamatik's `generateContinueStream` when the model exposes an embedded chat template; its token-prefix matching reuses the common KV prefix. Models without a template retain the context-aware streaming fallback.
- BenchmarkRunner samples process PSS every 250 ms during generation and records Android thermal status/headroom before and after each run.

## Required device metadata

Record these fields with every run:

- device model, SoC, Android build, ABI, RAM class, battery level and charging state;
- Nova version, Git commit, native build info, llama.cpp gitlink revision;
- model filename, SHA-256, format, quantization and context length;
- backend actually selected (including CPU fallback), decode threads, prefill threads,
  n_batch, n_ubatch, KV K/V types and Flash Attention state;
- thermal status/headroom before and after the run.

Never infer GPU use from a requested setting. Record the backend reported by the runtime.

## Workload protocol

1. Use a release-like build with the same ABI and native flags for all candidates.
2. Keep the device unplugged or plugged in consistently; disable battery saver and close
   unrelated foreground apps. Record the chosen condition.
3. Start below `THERMAL_STATUS_MODERATE`; reject and repeat a run if the device enters
   severe thermal throttling or reports low memory.
4. Run one warm-up, then at least five measured repetitions per configuration.
5. Keep prompt bytes, model, output limit, sampler settings and backend fixed while
   comparing CPU profiles. Use a deterministic sampler/seed where the backend permits it.
6. Run short and long prompts separately. Suggested prompt lengths: 128, 256, 512 and
   1024 input tokens. Do not compare runs with different tokenized prompt lengths.
7. Save raw per-run records as JSONL. Report median and P90, not only the fastest run.

## Initial Snapdragon 680 candidate matrix

These are test candidates, not claimed optimal values:

| Decode threads | Prefill threads | n_batch | n_ubatch | Context |
|---:|---:|---:|---:|---:|
| 1 | 2 | 64 | 32 | 1024 |
| 2 | 4 | 128 | 64 | 1024 |
| 4 | 4 | 128 | 128 | 1024 |
| 4 | 6 | 128 | 128 | 1024 |
| 4 | 8 | 256 | 128 | 1024 |
| 4 | 4 | 128 | 128 | 512 |

The JNI profile passes independent `threads` (decode) and `prefillThreads` values both
at native model initialization and context rebuild; `prefillThreads` maps to llama.cpp's
`n_threads_batch`. Llamatik currently uses its single `numThreads` setting; the independent
JNI controls do not imply independent Llamatik thread tuning.

## Metrics and definitions

- `ttft_ms`: elapsed time from generation start to the first actual token callback.
  A UI chunk timestamp is only a proxy and must be labeled as such.
- `prompt_tokens`: exact tokenizer count from the selected backend.
- `prefill_ms`: time spent decoding all prompt chunks, excluding model load.
- `prefill_tokens_per_second`: `prompt_tokens * 1000 / prefill_ms`.
- `output_tokens`: exact generated token IDs, not a character/word heuristic.
- `decode_ms`: time from first generated token to generation completion.
- `decode_tokens_per_second`: exact generated token count divided by decode time.
- `total_ms`: end-to-end generation time, excluding model load and warm-up.
- `peak_pss_kb`: maximum sampled process PSS during generation. Before/after PSS
  is not a substitute for peak PSS.
- `thermal_before`, `thermal_after`: Android thermal status and headroom.
- `fallback_reason`: null only when the requested backend actually remained active.
- `quality_score`: measured task-quality score on a documented 0..1 rubric, using the same prompts and evaluator for baseline and candidate. If no quality score is available, automatic profile selection must reject the candidate.

The legacy optimization selectors now require a measured quality score and reject missing scores or regressions. The current `BenchmarkRunner` does not yet produce a quality score; it reports estimated output tokens and a 250 ms sampled peak PSS.
The output token count is not exact native token-ID telemetry, and 250 ms sampling can miss
shorter-lived peaks. These limitations must remain explicit; do not claim exact token
throughput or continuous peak-memory capture.

## JSONL record

One JSON object per measured repetition:

```json
{
  "schema": "nova.local-inference-benchmark.v1",
  "commit": "feature-inference-performance-v1 commit SHA",
  "device": {
    "model": "Redmi Note 11",
    "soc": "SM6225",
    "android_api": 33,
    "abi": "arm64-v8a"
  },
  "model": {
    "file": "model.gguf",
    "sha256": "actual SHA-256",
    "quantization": "Q4_K_M",
    "prompt_tokens": 512,
    "output_limit": 128
  },
  "runtime": {
    "backend_requested": "llama.cpp",
    "backend_actual": "llama.cpp (JNI)",
    "fallback_reason": null,
    "decode_threads": 4,
    "prefill_threads": 4,
    "n_batch": 128,
    "n_ubatch": 128,
    "kv_k": "q8_0",
    "kv_v": "q8_0",
    "flash_attention": "actual runtime state"
  },
  "metrics": {
    "ttft_ms": null,
    "prefill_ms": null,
    "prefill_tokens_per_second": null,
    "output_tokens": null,
    "decode_ms": null,
    "decode_tokens_per_second": null,
    "quality_score": null,
    "total_ms": null,
    "peak_pss_kb": null,
    "pss_sampling_interval_ms": 250
  },
  "thermal": {
    "status_before": null,
    "status_after": null,
    "headroom_before": null,
    "headroom_after": null
  },
  "repetition": 1,
  "warmup": false
}
```

Replace every null with a measured value or keep it null and explain why the metric is
unavailable. Never insert synthetic benchmark numbers.

## Acceptance gates

- Long prompts larger than `n_batch` complete without decode errors and preserve output
  quality relative to a single-batch reference where the reference is valid.
- Applying a CPU/batch profile after a KV profile preserves the selected K/V cache types.
- LiteRT GPU initialization is attempted and CPU fallback is observable.
- No run is marked GPU when the runtime reports CPU.
- At least five measured runs per configuration; publish median, P90 and dispersion.
- No performance claim until real-device data and quality checks are attached.

## Build and device execution

Use the repository's documented Gradle/NDK setup and run the existing unit suite before
installing the release-like APK. The native build requires the llama.cpp submodule at the
pinned gitlink revision. On the device, collect Android bugreport/thermal information and
sample `dumpsys meminfo <package>` during the workload; preserve raw logs with the JSONL.
