"""Optional v2 PROTEUS components built on the tested v1 routing/hooks API.

Quantized patches here are fake-quantized floating-point tensors for
research/training. This module does not implement integer export, NPU kernels,
KV-cache synthesis, or early-exit inference.
"""

from __future__ import annotations

import torch
from torch import Tensor, nn

from .core import PatchHypernetwork
from .quantization import fake_quantize_ste


class PatchHypernetworkV2(PatchHypernetwork):
    """Generate batch-specific LoRA patches with optional fake quantization.

    Output dictionaries retain the ``A``, ``B``, and ``layer_id`` contract of
    :class:`PatchHypernetwork`, so they can be passed to
    :func:`training.proteus.dynamic_lora_patches`.
    """

    def __init__(
        self,
        emb_dim: int,
        num_layers: int,
        hidden_dim: int = 256,
        rank: int = 4,
        layer_in_dim: int = 896,
        layer_out_dim: int = 896,
        *,
        quant_bits: int = 8,
        group_size: int = 32,
    ) -> None:
        if quant_bits not in (4, 8):
            raise ValueError("quant_bits must be 4 or 8")
        if group_size < 1:
            raise ValueError("group_size must be positive")
        super().__init__(
            emb_dim=emb_dim,
            num_layers=num_layers,
            hidden_dim=hidden_dim,
            rank=rank,
            layer_in_dim=layer_in_dim,
            layer_out_dim=layer_out_dim,
        )
        self.quant_bits = quant_bits
        self.group_size = group_size

    def forward(self, query_emb: Tensor, layer_ids: Tensor) -> list[dict[str, Tensor]]:
        patches = super().forward(query_emb, layer_ids)
        result: list[dict[str, Tensor]] = []
        for patch in patches:
            item = dict(patch)
            item["A"] = fake_quantize_ste(
                patch["A"], bits=self.quant_bits,
                group_size=self.group_size if self.quant_bits == 4 else None,
            )
            item["B"] = fake_quantize_ste(
                patch["B"], bits=self.quant_bits,
                group_size=self.group_size if self.quant_bits == 4 else None,
            )
            result.append(item)
        return result


class ContextCompilerHead(nn.Module):
    """Compress token-level context embeddings into one masked pooled vector.

    ``context_mask`` follows tokenizer convention: 1/True means a valid token,
    0/False means padding. The result is a standalone optional component; the
    v2 training CLI does not assume context-compiler targets or train it.
    """

    def __init__(self, emb_dim: int, out_dim: int | None = None, num_heads: int = 4) -> None:
        super().__init__()
        out_dim = emb_dim if out_dim is None else out_dim
        if emb_dim <= 0 or out_dim <= 0 or num_heads <= 0:
            raise ValueError("emb_dim, out_dim and num_heads must be positive")
        if emb_dim % num_heads != 0:
            raise ValueError("emb_dim must be divisible by num_heads")
        self.attention = nn.MultiheadAttention(emb_dim, num_heads, batch_first=True)
        self.projection = nn.Linear(emb_dim, out_dim)

    def forward(self, context_embs: Tensor, context_mask: Tensor | None = None) -> Tensor:
        if context_embs.ndim != 3:
            raise ValueError("context_embs must have shape (batch, sequence, emb_dim)")
        if context_mask is None:
            valid = torch.ones(
                context_embs.shape[:2], device=context_embs.device, dtype=torch.bool
            )
        else:
            if context_mask.shape != context_embs.shape[:2]:
                raise ValueError("context_mask must match batch and sequence dimensions")
            valid = context_mask.to(device=context_embs.device, dtype=torch.bool)
        if not bool(valid.any(dim=1).all()):
            raise ValueError("every context must contain at least one valid token")

        attended, _ = self.attention(
            context_embs,
            context_embs,
            context_embs,
            key_padding_mask=~valid,
            need_weights=False,
        )
        weights = valid.to(dtype=attended.dtype).unsqueeze(-1)
        pooled = (attended * weights).sum(dim=1) / weights.sum(dim=1).clamp_min(1.0)
        return self.projection(pooled)
