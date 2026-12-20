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
