"""Budget-aware KV-cache precision planning.

This module is a deterministic reference planner, not a native attention kernel.
It chooses one K/V precision per layer from measured importance scores while
respecting a hard byte budget. The default asymmetric layout uses per-channel K
and per-token V metadata costs supplied by the caller; the planner itself only
optimizes the storage budget and never pretends that quantization is lossless.
"""
from __future__ import annotations

import argparse
import json
from dataclasses import dataclass


@dataclass(frozen=True)
class KVPrecision:
    name: str
    k_bits: int
    v_bits: int
    metadata_bytes_per_token: float = 0.0

    @property
    def bits_per_value(self) -> float:
        return (self.k_bits + self.v_bits) / 2.0


@dataclass(frozen=True)
class KVLayerPlan:
    layer: int
    importance: float
    precision: KVPrecision
    bytes: int


@dataclass(frozen=True)
class KVPlan:
    layers: tuple[KVLayerPlan, ...]
    budget_bytes: int
    total_bytes: int

    @property
    def fits(self) -> bool:
        return self.total_bytes <= self.budget_bytes


def plan_to_dict(plan: KVPlan) -> dict[str, object]:
    """Serialize a plan into a stable, runtime-friendly JSON structure."""
    return {
        "budget_bytes": plan.budget_bytes,
        "total_bytes": plan.total_bytes,
        "fits": plan.fits,
        "layers": [
            {
                "layer": item.layer,
                "importance": item.importance,
                "bytes": item.bytes,
                "precision": {
                    "name": item.precision.name,
                    "k_bits": item.precision.k_bits,
                    "v_bits": item.precision.v_bits,
                    "metadata_bytes_per_token": item.precision.metadata_bytes_per_token,
                },
            }
            for item in plan.layers
        ],
    }


def _layer_bytes(
    *,
    context_tokens: int,
    kv_heads: int,
    head_dim: int,
    precision: KVPrecision,
) -> int:
    values = context_tokens * kv_heads * head_dim
    value_bytes = values * (precision.k_bits + precision.v_bits) / 8.0
    metadata = context_tokens * kv_heads * precision.metadata_bytes_per_token
    return int(value_bytes + metadata + 0.999999)


def plan_kv_precision(
    *,
    importances: list[float],
    context_tokens: int,
    kv_heads: int,
    head_dim: int,
    budget_bytes: int,
    precisions: tuple[KVPrecision, ...] = (
        KVPrecision("q2_k_q2_v", 2, 2, 0.0),
        KVPrecision("q2_k_q4_v", 2, 4, 0.0),
        KVPrecision("q4_k_q2_v", 4, 2, 0.0),
        KVPrecision("q4_k_q4_v", 4, 4, 0.0),
        KVPrecision("q8_k_q4_v", 8, 4, 0.0),
        KVPrecision("q8_k_q8_v", 8, 8, 0.0),
    ),
    minimum_precision: str = "q2_k_q2_v",
) -> KVPlan:
    """Allocate precision upgrades to the most important layers first.

    The algorithm starts every layer at ``minimum_precision`` and repeatedly
    upgrades the layer with the best importance-per-extra-byte ratio. This is
    deterministic, conservative, and always returns a plan that fits when the
    minimum layout fits. Importance scores should come from calibration; they
    are not inferred from layer number.
    """
    if not importances:
        raise ValueError("importances must not be empty")
    if any(value < 0 for value in importances):
        raise ValueError("importance values must be non-negative")
    if context_tokens <= 0 or kv_heads <= 0 or head_dim <= 0:
        raise ValueError("context_tokens, kv_heads and head_dim must be positive")
    if budget_bytes < 0:
        raise ValueError("budget_bytes must be non-negative")
    by_name = {precision.name: precision for precision in precisions}
    if minimum_precision not in by_name:
        raise ValueError(f"unknown minimum precision: {minimum_precision}")
    ordered = sorted(precisions, key=lambda item: (item.k_bits + item.v_bits, item.name))
    minimum_index = ordered.index(by_name[minimum_precision])
    if any((item.k_bits + item.v_bits) < (by_name[minimum_precision].k_bits + by_name[minimum_precision].v_bits) for item in precisions):
        raise ValueError("precisions below minimum_precision are not allowed")

    current = [minimum_index] * len(importances)
    costs = [
        _layer_bytes(context_tokens=context_tokens, kv_heads=kv_heads, head_dim=head_dim, precision=ordered[index])
        for index in current
    ]
    total = sum(costs)
    if total > budget_bytes:
        raise ValueError("budget is smaller than the minimum KV layout")

    while True:
        candidates: list[tuple[float, int, int]] = []
        for layer, index in enumerate(current):
            if index + 1 >= len(ordered):
                continue
            extra = _layer_bytes(
                context_tokens=context_tokens,
                kv_heads=kv_heads,
                head_dim=head_dim,
                precision=ordered[index + 1],
            ) - costs[layer]
            if extra > 0 and total + extra <= budget_bytes:
                candidates.append((importances[layer] / extra, layer, extra))
        if not candidates:
            break
        _, layer, extra = max(candidates, key=lambda item: (item[0], importances[item[1]], -item[1]))
        current[layer] += 1
        costs[layer] += extra
        total += extra

    layers = tuple(
        KVLayerPlan(layer, importances[layer], ordered[current[layer]], costs[layer])
        for layer in range(len(importances))
    )
    return KVPlan(layers=layers, budget_bytes=budget_bytes, total_bytes=total)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--importances", required=True, help="comma-separated non-negative layer scores")
    parser.add_argument("--context", type=int, required=True)
    parser.add_argument("--kv-heads", type=int, required=True)
    parser.add_argument("--head-dim", type=int, required=True)
    parser.add_argument("--budget-bytes", type=int, required=True)
    parser.add_argument("--minimum", default="q2_k_q2_v")
    args = parser.parse_args()
    importances = [float(value.strip()) for value in args.importances.split(",") if value.strip()]
    plan = plan_kv_precision(
        importances=importances,
        context_tokens=args.context,
        kv_heads=args.kv_heads,
        head_dim=args.head_dim,
        budget_bytes=args.budget_bytes,
        minimum_precision=args.minimum,
    )
    print(json.dumps(plan_to_dict(plan), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
