"""Estimate mobile memory usage for a local quantized language model.

This is a planning tool, not a benchmark. It performs no network requests.
Example:
  python -m training.mobile_profile --params 3000000000 --ram 8 --quant int4 --ctx 2048
"""
from __future__ import annotations

import argparse

BITS_PER_WEIGHT = {"fp16": 16, "int8": 8, "int4": 4}


def model_gib(parameters: int, quantization: str) -> float:
    return parameters * BITS_PER_WEIGHT[quantization] / 8 / 1024**3


def kv_cache_gib(
    layers: int,
    context: int,
    kv_heads: int,
    head_dim: int,
    quantization: str,
    batch: int = 1,
) -> float:
    # K and V, with one byte per value for int8 and two for fp16.
    bytes_per_value = 2 if quantization == "fp16" else 1
    return 2 * layers * context * kv_heads * head_dim * bytes_per_value * batch / 1024**3


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--params", type=int, required=True, help="number of model parameters")
    parser.add_argument("--ram", type=float, required=True, help="device RAM in GiB")
    parser.add_argument("--quant", choices=BITS_PER_WEIGHT, default="int4")
    parser.add_argument("--ctx", type=int, default=2048)
    parser.add_argument("--layers", type=int, default=32)
    parser.add_argument("--kv-heads", type=int, default=8)
    parser.add_argument("--head-dim", type=int, default=128)
    parser.add_argument("--overhead", type=float, default=0.75, help="reserved RAM for Android and runtime")
    args = parser.parse_args()

    weights = model_gib(args.params, args.quant)
    cache = kv_cache_gib(args.layers, args.ctx, args.kv_heads, args.head_dim, args.quant)
    available = max(args.ram - args.overhead, 0.0)
    total = weights + cache
    print(f"weights: {weights:.2f} GiB ({args.quant})")
    print(f"KV-cache: {cache:.2f} GiB (context={args.ctx}, batch=1)")
    print(f"estimated total: {total:.2f} GiB")
    print(f"budget after Android/runtime reserve: {available:.2f} GiB")
    if total <= available * 0.9:
        print("status: comfortable; keep mmap enabled and monitor peak memory")
    elif total <= available:
        print("status: tight; reduce ctx, use chunked loading, or lower KV precision")
    else:
        print("status: does not fit; use a smaller model/quantization or reduce ctx")


if __name__ == "__main__":
    main()
