# Changelog

## v0.8.29 — 2026-12-23

### Dependency provenance and backend synchronization

- Capture the SHA-256 of the exact Llamatik `core:2.6.0` AAR resolved by the CI build; clearly distinguish artifact integrity from upstream source-to-binary attestation.
- Preserve and restore Gradle verification metadata while collecting provenance, so evidence collection does not silently change the repository's dependency-verification policy.
- Synchronize LiteRT-LM documentation with the pinned `0.21.0` artifact and use its non-deprecated `sendMessageStream` callback API.
- Correct the `ai-local` module documentation to reflect that the module is already included by the app; synchronize the README version badge with `0.8.25`.

### Local model and updater integrity

- Verify the bundled GGUF's exact size and SHA-256 at build time and again before
  atomically installing it; cap streaming imports at 4 GiB and keep imported files
  separate from the bundled model.
- Require a valid APK SHA-256 from the GitHub asset digest or release checksum
  sidecar before an update can be staged. APK package, version and installed
  signer checks remain enforced.
- Report actual optimization behavior: Llamatik's adapter does not expose KV
  cache type selection, and failed JNI profile application is no longer reported
  as successful.
- Pin and document the exact llama.cpp submodule commit and distinguish it from
  the separately versioned Llamatik native dependency.
- Update the llama.cpp submodule to upstream b12604, including the GBNF grammar
  integer-overflow fix, and keep CMake build metadata tied to the exact commit.

## v0.8.23 — 2026-12-20

### Snapdragon inference diagnostics

- Added a sequential diagnostics runner for every catalog model, covering file
  validation, memory, native backend loading, smoke generation, and a quality
  generation probe.
- Diagnostics now report the failing stage and reason, backend, threads, batch,
  context, PSS, RAM budget, load time, first-chunk latency, and output size.
- Stabilized the Snapdragon 680 CPU baseline by disabling unverified Flash
  Attention and MTP by default and marking the bundled 1.5B model experimental
  on low-end devices.
- Added privacy-safe first-delta shape logging without recording model or user
  text.
- Verified Python tests, Android unit tests, lint, native JNI checks, and debug
  APK build in GitHub Actions.

## v0.8.21 — 2026-12-20

### CI stability and memory-profile regression coverage

- Refreshed the reproducible SFT corpus manifest to include the current inference
  documentation and all 288 generated dialogues.
- Corrected the memory-profile test fixture to respect the existing 1.5x
  first-chunk latency budget without weakening the production selection policy.
- Added regression checks for the exact latency boundary, slower candidates,
  fallback results, and low-memory results.
- Included the memory-aware local inference changes from v0.8.20 with passing
  Python tests, Android unit tests, lint, native JNI checks, and debug APK builds.

## v0.8.20 — 2026-12-20

### Memory-aware local inference

- Added q8_0 KV-cache profiles for K/V tensors with Flash Attention safety checks.
- Added the `MEMORY_SAVER` profile with context 512 and mmap-backed model loading.
- Added process PSS measurements and memory-first A/B profile selection.
- Added native profile application, mmap reload handling, Vulkan capability reporting,
  and explicit Flash Attention support reporting.
- Added per-model profile persistence, JSONL optimization audits, and regression tests.

## v0.8.19 — 2026-12-20

### Snapdragon 680 local inference optimization

- Added a dedicated SM6225/Snapdragon 680 profile for Xiaomi 2201117TG with conservative `threads=2`, `batch=64`, `context=1024` and `maxTokens=192` defaults.
- Passed the selected prefill batch into the native llama.cpp context and recorded native prefill timing in diagnostics.
- Kept Arm KleidiAI enabled for `arm64-v8a` without forcing unsupported CPU instruction sets or treating Adreno 610 as a newer Snapdragon GPU.
- Synchronized the app and `ai-local` thermal profiles and documented Vulkan as a separate experimental backend rather than enabling an unverified GPU path.
- Refreshed the reproducible SFT corpus manifest and CI validation metadata.

## v0.8.18 — 2026-12-20

### Local inference performance and diagnostics

- Reduce the default local prompt budget to 384 estimated tokens and collapse consecutive duplicate user messages in the inference prompt while preserving the saved chat history and latest question.
- Apply the same thermal-selected thread, batch, output-token and context settings to Llamatik that Nova reports in its runtime snapshot.
- Record backend-specific generation start, first-chunk, completion, empty, cancellation and failure events; include effective inference settings, thermal state and MTP status in diagnostics.
- Clarify generation status and distinguish the latest event from the active runtime; label persisted failures as cumulative history.
- Add regression tests for duplicate prompt compaction and repeated questions separated by an assistant response.

## v0.8.17 — 2026-12-20

### Stability and updater reliability

- Isolated Nova's llama.cpp JNI libraries from Llamatik's shared-library names and added a CI dependency check.
- Hardened JNI text conversion and native-session lifetimes; avoided duplicate model initialization and overlapping chat submissions.
- Improved prompt budgeting and memory retrieval, and made training checkpoints and live-sync timestamps safer across resume/retry.
- Check the Android install-source permission before downloading a large update; resume the download after the user grants it and prevent accidental dismissal from cancelling it.

## v0.8.15 — 2026-12-19

### Full health check

- Added a local health-check AI layer for GGUF validity, native runtime readiness,
  free storage, synchronization storage, and fallback availability.
- Health-check results are shown in Settings → Локальные AI-слои.

## v0.8.14 — 2026-12-19

### AI layers

- Added local AI-layer orchestration for updates, device optimization, confirmed
  self-learning examples, local synchronization, and full offline autonomy.
- Added layer status details to Settings so the active behavior is visible.
- Synchronization writes only an app-private local manifest; chat data is not sent
  to an external AI service.

## v0.8.13 — 2026-12-19

### Agent workspace

- Added Manus-like `Working` task cards above the composer.
- Added background `/run <command>` execution inside Nova's private Android app
  workspace with captured output, status, timeout and stop controls.
- Normal chat messages continue to use the local AI layer unchanged.

## v0.8.12 — 2026-12-19

### Native generation stability

- Added token callbacks so JNI generation appears progressively in the chat.
- Added cooperative cancellation for stalled native generation and a 180-second
  timeout with a safe fallback response.
- Reduced the mobile generation budget to prevent long apparent hangs on large GGUF
  models while preserving the compact-model fallback path.

## v0.8.11 — 2026-12-19

### Release

- Published the updater timeout and full diagnostic-copy fixes from v0.8.10
  as the next installable Nova release.

## v0.8.10 — 2026-12-19

### Updates and diagnostics

- Increased the automatic updater timeouts for the bundled ~1 GB APK so downloads
  on slower mobile connections are not cancelled after five minutes.
- Debug copy now includes the complete diagnostic context and confirms successful
  copying to the Android clipboard.

## v0.8.9 — 2026-12-19

### Live layer status

- Debug now shows the active diagnostic layer and latest event above the report.
- The enabled layer set is visible in the dialog so runtime activity is readable
  without parsing the full technical timeline.

## v0.8.8 — 2026-12-19

### Diagnostic layers

- Added live diagnostic layers for APP, MEMORY, MODEL, JNI, GENERATION, IMPORT
  and UPDATE events.
- Debug now includes a rolling timeline of the last 40 runtime events and copies
  that timeline with the technical report.

## v0.8.7 — 2026-12-19

### Live debug

- Debug / диагностика now stays live while the dialog is open: runtime stage,
  process PSS and available memory refresh every second.
- Runtime stage transitions are observable without closing the diagnostic window.

## v0.8.6 — 2026-12-19

### Auto-update

- Fixed APK auto-update for releases containing the bundled GGUF model: the updater
  now accepts release APKs up to 2 GB instead of rejecting Nova's 1.14 GB package.
- Added persistent runtime crash checkpoints, safer model replacement and eager JNI
  session validation to the update baseline.

## v0.8.5 — 2026-12-19

### Runtime adaptation

- Passed the MemoryGuard/ThermalScheduler-selected thread count, context size and
  generation limit into the llama.cpp JNI fallback path; both native paths now use
  the same memory and thermal adaptation instead of silently reverting to 2048 context.
- Debug diagnostics now describe the active native backend truthfully and identify
  the rule-based fallback only when native inference is unavailable.

### Real-device benchmark

- Confirmed on Xiaomi 2201117TG, Android 13/API 33: Qwen2.5-1.5B Q4_K_M,
  llama.cpp (JNI), `native=true`, `allow=true`, 2163 MB available, 1544 MB
  estimated required, and 1688133 kB process PSS.
- The 1.5 GB peak target is not yet proven: this run is approximately 1.61 GiB
  PSS. The result is recorded as a successful native run, not as a claim that the
  strict memory target has been reached.

## v0.8.4 — 2026-12-19

### App diagnostics and UX

- Added an in-app Debug / diagnostics panel with runtime, backend, model, memory and process-PSS information.
- Added a copy-to-clipboard action for reproducible bug reports.
- Added a visible blinking cursor while the assistant response is streaming, including the first empty chunk.
- Clarified that LocalAiEngine is a rule-based fallback stub, not a language model.

### Validation

- Python tests: 81 passed, 4 skipped.
- Python syntax compilation and diff checks passed.
- Android verification runs in GitHub Actions because the release sandbox has no Android SDK.

## v0.8.3 — 2026-12-18

### AI memory research and planning

- Added a budget-aware mixed-precision KV planner with deterministic JSON export and CLI.
- Added asymmetric K/V precision profiles, including KIVI-style configurations where K and V use different bit widths.
- Added head-wise adaptive KV token budgets for calibration-driven eviction planning.
- Added conservative tests for hard memory budgets, precision allocation, token caps, and invalid inputs.
- Documented the research boundary: these are reference policies until native Android kernels and real-device RSS/TTFT/tokens-per-second benchmarks are available.

### Validation

- Python tests: 81 passed, 4 skipped.
- Python syntax compilation passed.
- Android release verification is performed by the tag-triggered GitHub Actions workflow.
