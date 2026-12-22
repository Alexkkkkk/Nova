# Local inference A/B benchmark

This benchmark is deliberately separate from runtime selection. It measures the same GGUF model on the existing Llamatik backend and any experimental backend (for example MNN) without changing the production default.

## Test protocol

1. Use the exact same model file and SHA-256, quantization, prompt text, generated-token limit, context size, thread count and batch size for every backend.
2. Run one warm-up per backend, then at least 5 measured runs. Alternate backend order (A/B, B/A) to reduce thermal/order bias.
3. Start each run after the device returns to a comparable thermal state. Record Android thermal status and battery/temperature where available.
4. Keep the screen state, power mode and background workload consistent. Do not compare a cold run from one backend with a throttled run from another.
5. Record TTFT (time to first token), prompt/prefill throughput, decode throughput, peak PSS/RAM and temperature. Keep raw per-run rows; do not report only the best run.
6. Treat a backend as eligible only if all runs complete without crash, OOM, fallback, malformed output or model-load failure.

## JSONL format

One JSON object per measured run. The parser accepts the following required fields:

- `backend`: stable backend identifier, e.g. `llamatik` or `mnn_cpu`.
- `device`, `android_api`, `abi`, `model`, `model_sha256`, `quantization`.
- `prompt_tokens`, `generated_tokens`, `ttft_ms`, `prefill_tokens_per_sec`, `decode_tokens_per_sec`.
- `peak_pss_mb`, `threads`, `batch_size`, `context_tokens`, `run_index`.

Optional fields: `temperature_c`, `thermal_status`, `gpu_delegate`, `notes`.

Example:

```json
{"backend":"llamatik","device":"Xiaomi 2201117TG","android_api":33,"abi":"arm64-v8a","model":"qwen2.5-0.5b-instruct-q2_k.gguf","model_sha256":"<sha256>","quantization":"Q2_K","prompt_tokens":256,"generated_tokens":128,"ttft_ms":820,"prefill_tokens_per_sec":31.2,"decode_tokens_per_sec":8.4,"peak_pss_mb":740,"threads":4,"batch_size":128,"context_tokens":1024,"run_index":1,"temperature_c":36.5,"thermal_status":"none"}
```

## Summarize

Append each run as one JSON line, then run:

```bash
python3 scripts/summarize_local_benchmark.py benchmarks/device-runs.jsonl
```

The report groups only identical workloads (device, model hash, quantization, prompt/generated token counts, threads, batch and context) and reports median, minimum and maximum. Compare medians within a group. A missing backend is not a zero and should not be inferred.

## Rollout gate

MNN remains opt-in until the target device has repeatable A/B evidence. Do not auto-select it based on SoC name or published results from another phone. Keep Llamatik as the fallback. LiteRT-LM remains a separate model-format/backend experiment; its GPU/NPU availability does not establish Adreno 610 support or speed on Snapdragon 680.

For the Nova Xiaomi 2201117TG / Android 13 baseline, use the same Qwen2.5-0.5B GGUF and the existing Llamatik settings first. Do not change model quantization between backends. Record thermal state because sustained decode speed can differ materially from a short run.
