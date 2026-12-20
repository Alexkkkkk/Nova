# Inference optimization

Nova now has a small, deterministic optimization layer in
`app/src/main/java/com/nova/app/ai/opt/Optimization.kt`.

`InferenceProfile` validates `threads`, `context`, `batch`, and `microBatch` before
any native call. `OptimizationAdvisor` accepts a candidate only when it has no
fallback or low-memory marker, stays within 10% of the baseline elapsed time, and
improves first-chunk or total latency. If every candidate is rejected, the current
profile remains unchanged (`choose()` returns `null`).

Profiles can be stored per model hash with `ProfileStore`. A reproducible decision
can be appended as one JSON object per line to `filesDir/opt-decisions.jsonl` with
`OptimizationAuditLogger`.

Profiles also carry `cacheTypeK`, `cacheTypeV`, and `useMmap`. The safe default is
q8_0 for both KV-cache tensors with Flash Attention enabled. Non-f16 V-cache
profiles are rejected unless Flash Attention is enabled. `MemoryMetrics` records
the process PSS in KB, and `chooseForMemory()` prefers the lowest-PSS candidate
that is no slower than 1.5x the baseline first-chunk latency.

## Reserve-aware memory adaptation

`MemoryGuard` no longer treats `ActivityManager.MemoryInfo.availMem` as a fully
allocatable process budget. Android documents `availMem` as a system-wide,
non-absolute snapshot, so model admission now keeps the larger of the system
`threshold` and a 15% reserve for the UI, native allocator fragmentation and
background reclaim. When the resulting safe budget is insufficient, the runtime
walks down the existing context ladder (1024, 768, 512, 256, 128) before
rejecting the model. This is an adaptive memory policy, not a claim that PSS is
bounded exactly; the target device still needs a `dumpsys meminfo` benchmark.

KV-cache quantization, Flash Attention, Vulkan/OpenCL and MTP remain opt-in
experiments. They must be compared on the same handset and prompt because the
upstream llama.cpp API marks cache types and some context options experimental.

The JNI fallback now sets `n_ubatch` and Flash Attention explicitly and exposes
`LlamaCppEngine.applyProfile()`. Applying a profile recreates the context while
keeping the mapped model weights. GPU layers are intentionally rejected by this
method until the model-load path is rebuilt with a Vulkan backend; this prevents a
CPU build from falsely reporting GPU acceleration. `isVulkanAvailable` reports
whether the loaded native library was compiled with `GGML_VULKAN`.

`LlamaCppEngine.applyMemoryProfile()` recreates the context with the requested
KV-cache types. In the pinned llama.cpp revision, mmap is a model-load setting
(`LLAMA_LOAD_MODE_MMAP`), so changing `useMmap` requires reloading the model
rather than pretending it can be changed on a live context.

Vulkan is an explicit opt-in build:

```shell
./gradlew assembleDebug -Pnova.enableVulkan=true
```

The build host must provide a compatible Vulkan SDK, `glslc`, and SPIR-V headers.
The default remains `false`, so ordinary Android/CI builds do not fail merely
because those host tools are absent. A successful build and `isVulkanAvailable`
result are not sufficient device validation: test `gpuLayers` separately on the
target handset and record first-token latency, PSS, thermal status, and fallback
reason.

## Benchmark caveats

The upstream llama.cpp header marks `type_k`, `type_v`, and Flash Attention as
experimental. Nova therefore treats q8_0 KV-cache results as candidates that must
be validated on the target device, not as a universal quality or stability claim.
The upstream performance guidance also recommends starting with one CPU thread
and increasing gradually, because oversubscription can make generation slower.

Android documents `getProcessMemoryInfo()` as a debugging or user-facing process
management API and limits its sampling rate on Android Q and newer. The benchmark
runner records PSS after a run; it does not poll continuously or claim byte-level
peak-RSS accuracy.

Sources:

- [llama.cpp API header](https://raw.githubusercontent.com/ggml-org/llama.cpp/master/include/llama.h)
- [llama.cpp token-generation performance tips](https://raw.githubusercontent.com/ggml-org/llama.cpp/master/docs/development/token_generation_performance_tips.md)
- [Android ActivityManager memory API](https://developer.android.com/reference/android/app/ActivityManager#getProcessMemoryInfo(int[]))
