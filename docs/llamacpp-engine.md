# Local inference backends and llama.cpp provenance

This document describes the current Nova checkout, not the historical JNI-only implementation.

## Runtime paths

`LocalModelRuntime` asks `:ai-local` / `UnifiedEngine` to load the selected model first. GGUF models use Llamatik; LiteRT models use LiteRT-LM. If Llamatik cannot load a GGUF, Nova tries its own `LlamaCppEngine` JNI adapter. If both native paths fail, chat reports the native inference error and does not generate or save a synthetic/template response.

Llamatik is a separate Maven dependency, `com.llamatik:core:2.6.0`; Nova's git submodule pin does **not** identify the llama.cpp revision packaged inside that artifact. Nova does not include a Llamatik tracker-disable setting in this repository; claims about transitive SDK telemetry must be assessed against the actual resolved artifact and its runtime behavior.

## Nova's pinned llama.cpp source

The `app/src/main/cpp/llama.cpp` submodule is pinned by the superproject gitlink to:

- Full commit: `46eb1742db6d2caec1bfa848c5702b1bdcc815e5`
- Upstream release tag/build: `b12604` (tagged release)
- Upstream release note includes the GBNF grammar integer-overflow fix.

The pin is reproducible with:

```bash
git submodule update --init --recursive
git -C app/src/main/cpp/llama.cpp rev-parse HEAD
```

This identifies Nova's JNI adapter only. It should not be used to claim a specific version for Llamatik's separately packaged native library. NVD records were checked on 2026-12-21:

| CVE | Upstream affected builds | Relevance to Nova's checked-in build |
| --- | --- | --- |
| [CVE-2026-70638](https://nvd.nist.gov/vuln/detail/CVE-2026-70638) | b1886–b7445 inclusive; fixed by commit `5c0d18881e0e9794c96b2602736b758bac9d9388` (b7446) | Pinned build b12604 is newer than the affected range. More importantly, this advisory describes `new_1batch()` in the upstream LLaMA-Android JNI wrapper. Nova compiles its own `llamacpp_jni.cpp` bridge against llama.cpp's public C API and does not bundle that wrapper source. This is not evidence that every GGUF parser path or Llamatik's separate binary is safe. |
| [CVE-2026-116840](https://nvd.nist.gov/vuln/detail/CVE-2026-116840) | b5854 to before b11275 | Pinned build b12604 is newer than the affected range. This is a GGUF reader/parser issue, so it is relevant to any backend that parses untrusted GGUF, not only the JNI fallback. |
| [CVE-2026-116829](https://nvd.nist.gov/vuln/detail/CVE-2026-116829) | b10398 to before b11301 | Pinned build b12604 is newer than the affected range. This is a GGUF reader/parser issue, so it is relevant to any backend that parses untrusted GGUF, not only the JNI fallback. |
| [CVE-2026-137057](https://nvd.nist.gov/vuln/detail/CVE-2026-137057) | b7118 to before b12604 | The pin is b12604, the first unaffected build per the NVD range. The upstream b12604 release note identifies a GBNF grammar integer-overflow fix. Nova also disables the server and does not expose grammar input in its app/JNI call path. |
| [CVE-2026-119052](https://nvd.nist.gov/vuln/detail/CVE-2026-119052) | b2877 to before b11935 | Pinned build b12604 is newer than the affected range. The advisory is specific to the ggml-rpc server, which Nova does not build or start. |
| [CVE-2026-155920](https://nvd.nist.gov/vuln/detail/CVE-2026-155920) | b12658–b13467 inclusive | Pinned build b12604 predates the affected range; the described attack requires `ggml-rpc-server`, which Nova does not build or start. |

These conclusions cover Nova's pinned JNI source and current call graph. The separate Llamatik dependency has now also been traced to source: Nova resolves `com.llamatik:core:2.6.0`; upstream tag `v2.6.0` pins its `llama.cpp` submodule to `171527522610996f5f0acf12334e185156ca8f44`, and the Llamatik v2.6.0 release notes identify the embedded engine as llama.cpp v1.1.0. The exact submodule commit is recorded above; Llamatik's v2.6.0 release notes identify it as llama.cpp v1.1.0. That semver is later than the affected 0.9.0–0.17.1 range published for CVE-2026-70638 and the <0.6.0 semver ranges published for CVE-2026-116840/116829. Do not infer a b-number from the semver tag; the exact gitlink is the reproducible source identifier. This is source-provenance evidence, not a byte-for-byte SBOM attestation of the Maven AAR actually resolved by every Gradle configuration.

### Resolved Maven artifact evidence

The CI job runs `scripts/collect_dependency_provenance.sh` after `:app:assembleDebug` and uploads `nova-dependency-provenance` for 90 days. The report contains the source revision, JNI submodule gitlink, resolved `debugRuntimeClasspath`, APK and packaged native-library SHA-256 values, plus a note about verification metadata (or a copy if a reviewed file already exists). `llamatik-artifact.txt` is produced by a temporary Gradle init task that resolves `:app:debugRuntimeClasspath`, selects the exact `com.llamatik:core:2.6.0` component, and hashes the resolved artifact file directly. The task fails closed unless exactly one matching artifact is resolved. The script does not generate or modify Gradle verification metadata; it copies an existing file only when one is already present.

That digest is the checksum of the bytes Gradle resolved in that CI run. It enables artifact-to-artifact comparison and integrity checking, but does **not** prove which upstream source produced the AAR, nor that an upstream build is reproducible. Do not commit generated verification metadata as trusted policy without review. A cryptographic source-to-binary claim still requires an upstream-signed provenance attestation/SBOM or a reproducible build whose output matches the published AAR. The collection script does not change the repository's dependency-verification policy.

The Llamatik `:core` v2.6.0 module's Gradle source has no Firebase/Crashlytics/Analytics dependency and its Android manifest is empty. The upstream Llamatik `composeApp` is a separate application module that declares Firebase Crashlytics/Analytics; those app dependencies are not declared by the `:core` library Nova consumes. Therefore the cited Llamatik 1.7.0 tracker scan does not establish trackers in Nova's current `core:2.6.0` dependency. This source review does not prove the absence of all telemetry in every transitive binary; inspect the resolved APK/SBOM before making a blanket no-trackers claim. These conclusions do not replace monitoring upstream advisories. The CI/CMake pin check fixes the submodule commit and its native build number to avoid misleading build-info from shallow clones. Android/NDK compilation should be run in CI because this sandbox has no Android SDK.

## JNI build

The native llama.cpp JNI engine is mandatory in every APK build. Gradle always configures CMake, and CMake fails if the required llama.cpp submodule is absent; it never silently builds or packages a stub. Supported JNI ABIs are `arm64-v8a` and `x86_64`. Vulkan is opt-in (`-Pnova.enableVulkan=true`) and needs a compatible Vulkan SDK/toolchain; it is not enabled in standard builds. Llamatik and Nova's JNI library use private/renamed linkage so Android does not resolve colliding llama.cpp shared-library SONAMEs.

```bash
git submodule update --init --recursive
./gradlew --no-daemon :app:assembleDebug
```

The JNI bridge is mandatory in every APK build and always compiles against the pinned llama.cpp source. A stub JNI library is forbidden at compile time. The bridge exposes model initialization, generation/cancellation/free, build information, profile application, KV-cache profile application, and capability probes. C++ and Kotlin declarations should remain in sync when changing `LlamaCppEngine`.

## Model integrity and import

Release builds prepare the bundled Qwen2.5-1.5B Q4_K_M asset in `scripts/prepare_local_model.sh`, checking both exact size (`986,048,768` bytes) and SHA-256 (`1adf0b11065d8ad2e8123ea110d1ec956dab4ab038eab665614adba04b6c3370`). Runtime repeats the check before atomically installing the asset in app-private storage. A failed/incomplete asset is not promoted.

User-imported GGUFs are copied to a separate app-private file with a 4 GiB streaming cap and a basic GGUF magic check. That check is not a full structural or provenance validation: only import models from trusted sources. Native parsers still process imported model contents.

## Device and optimization behavior

- Snapdragon 680 has a device profile with 4 threads, a conservative context/batch profile, and a **256 estimated-token prompt budget**. This reduces prefill input but does not guarantee a particular latency or tokens/second on all devices.
- Qwen2.5-0.5B Q4_K_M is the recommended catalog model for Snapdragon 680. Nova does not silently download it on first launch; the user selects it explicitly. The bundled 1.5B model remains for compatibility and is marked experimental for low-end devices.
- The Llamatik adapter applies context, thread, generation, mmap, batch and Flash Attention parameters before `initGenerateModel`; it currently does not expose K/V cache-type selection. On that backend, the memory-saver action can reduce context but reports that q8_0 KV-cache is not applied.
- The JNI backend exposes its own q8_0 KV-cache and context/profile controls. A requested profile is reported as active only if the JNI apply operations succeed.
- Flash Attention and MTP remain disabled in the Llamatik CPU baseline; no Vulkan acceleration or speedup claim is enabled by default.

Run the device checklist in [device-testing.md](device-testing.md) for real-device measurements. JVM tests and CI builds do not replace hardware benchmarks.
