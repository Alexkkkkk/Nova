"""Compare a rough INT4 memory budget with an experimental SeedLM budget.

This is a planning calculator only; it does not train a hypernetwork or run inference.
"""
from __future__ import annotations

import argparse


def gib(value: float) -> float:
    return value / 1024**3


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--params", type=int, default=3_000_000_000)
    parser.add_argument("--int4-bytes", type=float, default=2.4, help="ordinary INT4 model size in GiB")
    parser.add_argument("--generator", type=float, default=0.3, help="SeedLM generator size in GiB")
    parser.add_argument("--anchors", type=float, default=0.35, help="exact anchor layers in GiB")
    parser.add_argument("--buffer", type=float, default=0.17, help="two-layer buffer in GiB")
    parser.add_argument("--kv", type=float, default=0.5, help="exact KV cache in GiB")
    parser.add_argument("--sketch-kv", type=float, default=0.1, help="optional sketch KV cache in GiB")
    parser.add_argument("--runtime", type=float, default=0.3, help="activations and runtime in GiB")
    args = parser.parse_args()

    ordinary = args.int4_bytes + args.kv + args.runtime
    seedlm = args.generator + args.anchors + args.buffer + args.kv + args.runtime
    seedlm_sketch = seedlm - args.kv + args.sketch_kv
    print(f"target parameters: {args.params:,}")
    print(f"ordinary INT4 estimate: {ordinary:.2f} GiB")
    print(f"SeedLM exact-KV estimate: {seedlm:.2f} GiB ({ordinary / seedlm:.2f}x lower)")
    print(f"SeedLM sketch-KV target: {seedlm_sketch:.2f} GiB ({ordinary / seedlm_sketch:.2f}x lower)")
    print("warning: estimates exclude allocator peaks and must be validated against quality and latency")


if __name__ == "__main__":
    main()
