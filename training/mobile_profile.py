"""Estimate peak RSS for a quantized mobile language-model launch.

This is a planning tool, not a benchmark. It deliberately models the dangerous
startup peak separately from the steady-state KV cache:

    peak = resident_weights + repack_buffer + kv_cache + runtime_overhead

For a conservative mmap estimate, ``resident_weights`` is the complete GGUF
file. If the backend repacks quantized tensors while mmap is enabled,
``repack_buffer`` may be another complete model-sized allocation. Real devices
must still be measured with ``dumpsys meminfo``.

Examples:
  python -m training.mobile_profile --params 1500000000 --ram 1.5 \
      --model-bytes 777000000 --quant int4 --ctx 512 --kv-quant int8
  python -m training.mobile_profile --params 500000000 --ram 1.5 \
      --model-bytes 398000000 --quant int4 --ctx 512 --kv-quant int8
"""
from __future__ import annotations

import argparse
from dataclasses import dataclass

BITS_PER_WEIGHT = {"fp16": 16, "int8": 8, "int4": 4}
BYTES_PER_KV = {"fp16": 2, "int8": 1, "int4": 0.5}


@dataclass(frozen=True)
class MemoryEstimate:
    weights_bytes: float
    resident_weights_bytes: float
    repack_bytes: float
    kv_bytes: float
    runtime_overhead_bytes: float
    peak_bytes: float
    usable_budget_bytes: float

    @property
    def fits(self) -> bool:
        return self.peak_bytes <= self.usable_budget_bytes


def model_gib(parameters: int, quantization: str) -> float:
    return parameters * BITS_PER_WEIGHT[quantization] / 8 / 1024**3


def kv_cache_bytes(
    layers: int,
    context: int,
    kv_heads: int,
    head_dim: int,
    quantization: str,
    batch: int = 1,
) -> int:
    """Return K+V bytes; context and batch are explicit to avoid hidden factors."""
    if quantization not in BYTES_PER_KV:
        raise ValueError(f"unsupported KV quantization: {quantization}")
    return int(2 * layers * context * kv_heads * head_dim * BYTES_PER_KV[quantization] * batch)


def kv_cache_gib(
    layers: int,
    context: int,
    kv_heads: int,
    head_dim: int,
    quantization: str,
    batch: int = 1,
) -> float:
    return kv_cache_bytes(layers, context, kv_heads, head_dim, quantization, batch) / 1024**3


def estimate_peak(
    *,
    model_bytes: int,
    layers: int,
    context: int,
    kv_heads: int,
    head_dim: int,
    kv_quantization: str = "int8",
    batch: int = 1,
    ram_gib: float,
    android_overhead_gib: float = 0.50,
    safety_fraction: float = 0.90,
    mmap: bool = True,
    repack: bool = False,
    resident_fraction: float = 1.0,
) -> MemoryEstimate:
    """Estimate the launch peak and usable budget using binary GiB units.

    ``resident_fraction`` may only be lowered when an experiment measured it;
    the default 1.0 prevents the previous unsafe 3/5 optimistic assumption.
    """
    if not 0 < resident_fraction <= 1:
        raise ValueError("resident_fraction must be in (0, 1]")
    if not 0 < safety_fraction <= 1:
        raise ValueError("safety_fraction must be in (0, 1]")
    resident = model_bytes * (resident_fraction if mmap else 1.0)
    repack_bytes = model_bytes if mmap and repack else 0.0
    kv = kv_cache_bytes(layers, context, kv_heads, head_dim, kv_quantization, batch)
    overhead = android_overhead_gib * 1024**3
    usable = max(ram_gib * 1024**3 - overhead, 0.0) * safety_fraction
    return MemoryEstimate(
        weights_bytes=float(model_bytes),
        resident_weights_bytes=resident,
        repack_bytes=repack_bytes,
        kv_bytes=float(kv),
        runtime_overhead_bytes=overhead,
        peak_bytes=resident + repack_bytes + kv + overhead,
        usable_budget_bytes=usable,
    )


def _gib(value: float) -> float:
    return value / 1024**3


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--params", type=int, required=True, help="number of model parameters")
    parser.add_argument("--ram", type=float, required=True, help="device RAM in GiB")
    parser.add_argument("--quant", choices=BITS_PER_WEIGHT, default="int4")
    parser.add_argument("--model-bytes", type=int, help="actual GGUF/LiteRT file size; preferred over parameter estimate")
    parser.add_argument("--ctx", type=int, default=2048)
    parser.add_argument("--layers", type=int, default=32)
    parser.add_argument("--kv-heads", type=int, default=8)
    parser.add_argument("--head-dim", type=int, default=128)
    parser.add_argument("--kv-quant", choices=BYTES_PER_KV, default="int8")
    parser.add_argument("--batch", type=int, default=1)
    parser.add_argument("--overhead", type=float, default=0.50, help="Android/runtime reserve in GiB")
    parser.add_argument("--safety", type=float, default=0.90, help="fraction of post-reserve RAM allowed")
    parser.add_argument("--no-mmap", action="store_true")
    parser.add_argument("--repack", action="store_true", help="model an additional mmap repack buffer")
    args = parser.parse_args()

    weights = args.model_bytes or int(model_gib(args.params, args.quant) * 1024**3)
    estimate = estimate_peak(
        model_bytes=weights,
        layers=args.layers,
        context=args.ctx,
        kv_heads=args.kv_heads,
        head_dim=args.head_dim,
        kv_quantization=args.kv_quant,
        batch=args.batch,
        ram_gib=args.ram,
        android_overhead_gib=args.overhead,
        safety_fraction=args.safety,
        mmap=not args.no_mmap,
        repack=args.repack,
    )
    print(f"weights file: {_gib(estimate.weights_bytes):.3f} GiB")
    print(f"resident weights: {_gib(estimate.resident_weights_bytes):.3f} GiB")
    print(f"repack buffer: {_gib(estimate.repack_bytes):.3f} GiB")
    print(f"KV-cache: {_gib(estimate.kv_bytes):.3f} GiB (context={args.ctx}, batch={args.batch}, {args.kv_quant}-like)")
    print(f"runtime/Android reserve: {_gib(estimate.runtime_overhead_bytes):.3f} GiB")
    print(f"estimated peak RSS: {_gib(estimate.peak_bytes):.3f} GiB")
    print(f"safe usable budget: {_gib(estimate.usable_budget_bytes):.3f} GiB")
    if estimate.fits:
        print("status: candidate; validate with adb shell dumpsys meminfo")
    else:
        print("status: does not fit; reduce model, disable repack, or lower context")


if __name__ == "__main__":
    main()
