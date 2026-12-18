"""Model-policy helpers for memory/quality-aware local inference.

The selector is model-agnostic: a model entry is a measured configuration,
not a claim inferred from its file size. Only candidates that fit the peak-RSS
budget and quality floor are eligible; among them we prefer higher quality,
then lower peak memory, then higher speed.
"""
from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class Candidate:
    name: str
    peak_rss_mb: int
    quality_pct: float
    tokens_per_second: float
    context_tokens: int
    quantization: str


@dataclass(frozen=True)
class Policy:
    max_peak_rss_mb: int
    min_quality_pct: float = 70.0
    min_tokens_per_second: float = 0.0


def eligible(candidates: list[Candidate], policy: Policy) -> list[Candidate]:
    """Return only measured candidates satisfying all hard requirements."""
    return [
        candidate
        for candidate in candidates
        if candidate.peak_rss_mb <= policy.max_peak_rss_mb
        and candidate.quality_pct >= policy.min_quality_pct
        and candidate.tokens_per_second >= policy.min_tokens_per_second
    ]


def pareto_frontier(candidates: list[Candidate]) -> list[Candidate]:
    """Keep candidates not dominated on quality, speed and memory.

    A candidate is dominated when another is at least as good in every metric
    and strictly better in one. Lower peak RSS is better.
    """
    frontier: list[Candidate] = []
    for candidate in candidates:
        dominated = any(
            other is not candidate
            and other.quality_pct >= candidate.quality_pct
            and other.tokens_per_second >= candidate.tokens_per_second
            and other.peak_rss_mb <= candidate.peak_rss_mb
            and (
                other.quality_pct > candidate.quality_pct
                or other.tokens_per_second > candidate.tokens_per_second
                or other.peak_rss_mb < candidate.peak_rss_mb
            )
            for other in candidates
        )
        if not dominated:
            frontier.append(candidate)
    return frontier


def choose(candidates: list[Candidate], policy: Policy) -> Candidate | None:
    """Choose the quality-first candidate after hard memory/speed filtering."""
    valid = eligible(candidates, policy)
    if not valid:
        return None
    return max(valid, key=lambda c: (c.quality_pct, c.tokens_per_second, -c.peak_rss_mb))
