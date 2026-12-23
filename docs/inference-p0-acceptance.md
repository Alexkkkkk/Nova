# Inference P0 acceptance matrix

This document separates source-level implementation from device-level acceptance. A green JVM/Android CI run is not evidence that the Snapdragon 680 runtime meets a throughput or memory target.

## Implemented in the parent inference PR

The parent branch `feature/inference-performance-v1` contains the implementation for:

- JNI chunked prefill, with each submitted batch bounded by `min(n_batch, n_ubatch)`.
- KV K/V type preservation when rebuilding a llama.cpp context.
- Candidate model validation and staged runtime replacement; Llamatik's process-global bridge is replaced sequentially and the previous model is reloaded if the candidate fails.
- LiteRT GPU-first initialization with CPU fallback and a diagnostic reason.
- Independent decode and prefill thread settings.
- A Qwen2.5-0.5B Q4_K_M model entry with exact size and SHA-256 metadata.

## Follow-up hardening in this branch

The app-level and `:ai-local:` model catalogs both describe the same Qwen2.5-0.5B Q4_K_M GGUF. The runtime-module catalog now carries the same pinned SHA-256 as the app catalog, and a regression test checks that file name, URL, size, and digest stay in sync.

## Required CI checks

The repository CI, CodeQL, and dependency-audit workflows now also trigger for `feature/**` and `followup/**` branches, so this stacked PR receives the same automated checks as changes targeting `main`.

- JVM regression suite, including model-catalog parity.
- Android lint and debug APK build.
- Native JNI build against the pinned llama.cpp submodule.
- Dependency audit and CodeQL.

## Required physical-device acceptance (not runnable in GitHub-hosted CI)

Target: Xiaomi 2201117TG / Snapdragon 680 / SM6225.

For both the currently bundled Qwen2.5-1.5B Q4_K_M and downloaded Qwen2.5-0.5B Q4_K_M, capture at least five repetitions per case:

1. Cold model load and first-token latency (TTFT).
2. Prompt prefill tokens/second, measured from native token counts and the prefill phase timer.
3. Decode tokens/second, measured from generated token IDs and decode-only elapsed time.
4. Peak process PSS, steady-state PSS, and Android thermal status/headroom.
5. Short prompt, long prompt exceeding `n_batch`, and multi-turn conversation.
6. Model replacement: valid candidate, malformed GGUF, insufficient-memory rejection, and native initialization failure. Confirm the previous model remains usable after every rejected candidate.
7. KV profile changes across at least two K/V quantization pairs; verify the effective native context parameters, not only the requested Kotlin profile.
8. LiteRT GPU success and CPU fallback on a device/runtime that supports the selected LiteRT model. Record the actual backend and fallback reason.

Do not publish the academic 15 tok/s decode or 50 tok/s prefill figures as Nova measurements. They are hypotheses until this device matrix is completed and raw JSONL is attached.

## Llamatik AAR supply-chain boundary

The dependency provenance workflow records the SHA-256 of the exact Android AAR resolved by Gradle and emits Gradle verification metadata as a CI artifact. This proves which bytes the build consumed and detects later dependency substitution.

It does **not** prove that those bytes were built from the Llamatik v2.6.0 source tag or its llama.cpp gitlink. The upstream release workflow/source tag is contextual evidence only unless upstream publishes a signed SLSA/in-toto attestation, SBOM with artifact digest, or a reproducible build whose output digest matches the Maven AAR.

Keep the AAR source-to-binary relationship marked as unverified until one of those cryptographic links is available. Do not infer it from semver, a matching gitlink, or a local checksum alone.
