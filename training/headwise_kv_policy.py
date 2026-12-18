"""Head-wise KV token-budget allocation for adaptive eviction.

This is a deterministic reference policy. It allocates a bounded number of
cached tokens to each attention head according to calibration importance. The
runtime must still implement the corresponding eviction and attention mask;
this module deliberately does not claim Android kernel support.
"""
from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class HeadBudget:
    layer: int
    head: int
    importance: float
    tokens: int


@dataclass(frozen=True)
class HeadBudgetPlan:
    budgets: tuple[HeadBudget, ...]
    total_tokens: int
    requested_tokens: int

    @property
    def fully_allocated(self) -> bool:
        return self.total_tokens == self.requested_tokens


def allocate_head_tokens(
    *,
    importances: list[list[float]],
    requested_tokens: int,
    min_tokens: int,
    max_tokens: int,
) -> HeadBudgetPlan:
    """Allocate token capacity with minimums, caps, and marginal utility.

    Every head starts at ``min_tokens``. Remaining capacity is assigned one
    token at a time to the head with the largest importance / (tokens + 1)
    score. Ties are resolved by layer/head order, making calibration exports
    reproducible. If the requested budget is below all minimums, the function
    fails instead of silently violating the memory contract.
    """
    if not importances or any(not row for row in importances):
        raise ValueError("importances must contain at least one non-empty layer")
    if any(value < 0 for row in importances for value in row):
        raise ValueError("importance values must be non-negative")
    if requested_tokens < 0 or min_tokens < 0 or max_tokens < min_tokens:
        raise ValueError("invalid token budget bounds")
    heads = [(layer, head, value) for layer, row in enumerate(importances) for head, value in enumerate(row)]
    minimum_total = len(heads) * min_tokens
    if requested_tokens < minimum_total:
        raise ValueError("requested budget is smaller than head minimums")

    allocation = [min_tokens] * len(heads)
    remaining = requested_tokens - minimum_total
    while remaining and any(tokens < max_tokens for tokens in allocation):
        candidates = [
            (importance / (tokens + 1), -index)
            for index, ((_, _, importance), tokens) in enumerate(zip(heads, allocation))
            if tokens < max_tokens
        ]
        if not candidates:
            break
        _, negative_index = max(candidates)
        index = -negative_index
        allocation[index] += 1
        remaining -= 1

    budgets = tuple(
        HeadBudget(layer, head, importance, allocation[index])
        for index, (layer, head, importance) in enumerate(heads)
    )
    return HeadBudgetPlan(
        budgets=budgets,
        total_tokens=sum(allocation),
        requested_tokens=requested_tokens,
    )
