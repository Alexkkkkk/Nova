#!/usr/bin/env python3
"""Summarize comparable local inference JSONL benchmark runs."""

from __future__ import annotations

import argparse
import json
import statistics
import sys
from collections import defaultdict
from pathlib import Path
from typing import Any

REQUIRED = (
    "backend", "device", "android_api", "abi", "model", "model_sha256",
    "quantization", "prompt_tokens", "generated_tokens", "ttft_ms",
    "prefill_tokens_per_sec", "decode_tokens_per_sec", "peak_pss_mb",
    "threads", "batch_size", "context_tokens", "run_index",
)
GROUP_FIELDS = (
    "device", "android_api", "abi", "model", "model_sha256", "quantization",
    "prompt_tokens", "generated_tokens", "threads", "batch_size", "context_tokens",
)
METRICS = ("ttft_ms", "prefill_tokens_per_sec", "decode_tokens_per_sec", "peak_pss_mb")


def load_rows(path: Path) -> list[dict[str, Any]]:
    rows: list[dict[str, Any]] = []
    for line_no, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        try:
            row = json.loads(line)
        except json.JSONDecodeError as exc:
            raise ValueError(f"{path}:{line_no}: invalid JSON: {exc}") from exc
        if not isinstance(row, dict):
            raise ValueError(f"{path}:{line_no}: each JSONL row must be an object")
        missing = [key for key in REQUIRED if key not in row]
        if missing:
            raise ValueError(f"{path}:{line_no}: missing required fields: {', '.join(missing)}")
        for key in METRICS:
            if not isinstance(row[key], (int, float)) or isinstance(row[key], bool) or row[key] < 0:
                raise ValueError(f"{path}:{line_no}: {key} must be a non-negative number")
        rows.append(row)
    if not rows:
        raise ValueError(f"{path}: no benchmark rows found")
    return rows


def fmt(value: float) -> str:
    return f"{value:.2f}"


def summarize(rows: list[dict[str, Any]]) -> str:
    groups: dict[tuple[Any, ...], list[dict[str, Any]]] = defaultdict(list)
    for row in rows:
        groups[tuple(row[field] for field in GROUP_FIELDS)].append(row)

    output = [
        "# Local inference benchmark summary",
        "",
        f"Measured runs: **{len(rows)}** · comparable workload groups: **{len(groups)}**",
        "",
    ]
    for index, (key, group_rows) in enumerate(sorted(groups.items(), key=lambda item: str(item[0])), 1):
        workload = dict(zip(GROUP_FIELDS, key))
        output.extend([
            f"## Workload {index}",
            "",
            f"- Device: {workload['device']} (Android {workload['android_api']}, {workload['abi']})",
            f"- Model: {workload['model']} · {workload['quantization']} · SHA-256: `{workload['model_sha256']}`",
            f"- Prompt/generated tokens: {workload['prompt_tokens']}/{workload['generated_tokens']}",
            f"- Threads/batch/context: {workload['threads']}/{workload['batch_size']}/{workload['context_tokens']}",
            "",
            "| Backend | Runs | TTFT median ms (min–max) | Prefill median tok/s | Decode median tok/s | Peak PSS median MB |",
            "|---|---:|---:|---:|---:|---:|",
        ])
        backends: dict[str, list[dict[str, Any]]] = defaultdict(list)
        for row in group_rows:
            backends[str(row["backend"])].append(row)
        for backend, samples in sorted(backends.items()):
            vals = {metric: [float(row[metric]) for row in samples] for metric in METRICS}
            ttft = vals["ttft_ms"]
            output.append(
                f"| {backend} | {len(samples)} | {fmt(statistics.median(ttft))} "
                f"({fmt(min(ttft))}–{fmt(max(ttft))}) | "
                f"{fmt(statistics.median(vals['prefill_tokens_per_sec']))} | "
                f"{fmt(statistics.median(vals['decode_tokens_per_sec']))} | "
                f"{fmt(statistics.median(vals['peak_pss_mb']))} |"
            )
        output.append("")
    output.extend([
        "> Compare rows only inside the same workload group. Review run count, thermal state, "
        "crashes and output correctness before drawing a conclusion.",
        "",
    ])
    return "\n".join(output)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jsonl", type=Path, help="JSONL file containing one measured run per line")
    args = parser.parse_args()
    try:
        print(summarize(load_rows(args.jsonl)))
    except (OSError, ValueError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
