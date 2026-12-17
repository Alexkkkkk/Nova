"""Profiling and loss functions used by the PROTEUS research experiment."""

from __future__ import annotations

import torch
import torch.nn.functional as F
from torch import Tensor


def hidden_state_importance(
    teacher_hidden_states: tuple[Tensor, ...] | list[Tensor],
    student_hidden_states: tuple[Tensor, ...] | list[Tensor],
    attention_mask: Tensor | None = None,
    *,
    eps: float = 1e-8,
) -> Tensor:
    """Return normalized per-example hidden-state error for each transformer layer.

    This is an explicit *proxy* for layer importance, not a layerwise KL
    decomposition. Hidden states must have the same architecture and shapes.
    The embedding output at index zero is excluded.
    """
    teacher_layers = teacher_hidden_states[1:]
    student_layers = student_hidden_states[1:]
    if not teacher_layers or len(teacher_layers) != len(student_layers):
        raise ValueError("Teacher and student must expose the same non-empty layer count")
    scores = []
    for teacher_state, student_state in zip(teacher_layers, student_layers):
        if teacher_state.shape != student_state.shape or teacher_state.ndim != 3:
            raise ValueError("Corresponding hidden states must have matching (B,S,D) shapes")
        error = (teacher_state.float() - student_state.float()).square().mean(dim=-1).sqrt()
        if attention_mask is not None:
            if attention_mask.shape != error.shape:
                raise ValueError("attention_mask must match hidden-state batch and sequence axes")
            mask = attention_mask.to(device=error.device, dtype=error.dtype)
            score = (error * mask).sum(dim=-1) / mask.sum(dim=-1).clamp_min(1.0)
        else:
            score = error.mean(dim=-1)
        scores.append(score)
    importance = torch.stack(scores, dim=-1).clamp_min(0)
    totals = importance.sum(dim=-1, keepdim=True)
    normalized = importance / totals.clamp_min(eps)
    uniform = torch.full_like(importance, 1.0 / importance.shape[-1])
    return torch.where(totals > eps, normalized, uniform)


def masked_mean_pool(hidden: Tensor, attention_mask: Tensor | None = None) -> Tensor:
    """Pool token hidden states into the query embedding used by router/hypernet."""
    if hidden.ndim != 3:
        raise ValueError("hidden must have shape (batch, sequence, hidden_dim)")
    if attention_mask is None:
        return hidden.mean(dim=1)
    if attention_mask.shape != hidden.shape[:2]:
        raise ValueError("attention_mask must match hidden batch and sequence dimensions")
    mask = attention_mask.to(device=hidden.device, dtype=hidden.dtype).unsqueeze(-1)
    return (hidden * mask).sum(dim=1) / mask.sum(dim=1).clamp_min(1.0)


def distillation_kl(
    student_logits: Tensor,
    teacher_logits: Tensor,
    attention_mask: Tensor | None = None,
    *,
    temperature: float = 2.0,
) -> Tensor:
    """Compute teacher||student KL over non-padding positions with T² scaling."""
    if student_logits.shape != teacher_logits.shape:
        raise ValueError("Teacher and student logits must have identical shapes")
    if student_logits.ndim != 3:
        raise ValueError("Logits must have shape (batch, sequence, vocab)")
    if temperature <= 0:
        raise ValueError("temperature must be positive")

    teacher_probs = F.softmax(teacher_logits.detach().float() / temperature, dim=-1)
    student_log_probs = F.log_softmax(student_logits.float() / temperature, dim=-1)
    per_token = F.kl_div(student_log_probs, teacher_probs, reduction="none").sum(dim=-1)
    if attention_mask is not None:
        if attention_mask.shape != per_token.shape:
            raise ValueError("attention_mask must match logits batch and sequence axes")
        mask = attention_mask.to(device=per_token.device, dtype=per_token.dtype)
        loss = (per_token * mask).sum() / mask.sum().clamp_min(1.0)
    else:
        loss = per_token.mean()
    return loss * (temperature * temperature)
