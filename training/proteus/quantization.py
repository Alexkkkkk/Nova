"""Per-example fake quantization helpers for PROTEUS research experiments.

These functions simulate symmetric signed INT8/INT4 quantization and return
floating-point dequantized tensors with a straight-through estimator (STE).
They do not create packed integer weights or execute integer/NPU kernels.
"""

from __future__ import annotations

import torch
from torch import Tensor


def fake_quantize_ste(
    value: Tensor,
    *,
    bits: int = 8,
    group_size: int | None = None,
    eps: float = 1e-8,
) -> Tensor:
    """Fake-quantize each batch item independently and pass identity gradients.

    The first dimension is treated as batch; all remaining dimensions are
    flattened per example. If ``group_size`` is given, the flattened values of
    each example are divided into consecutive groups, with the final group
    zero-padded internally and trimmed from the returned tensor. Symmetric
    signed levels are ``[-127, 127]`` for INT8 and ``[-7, 7]`` for INT4.

    The returned tensor has the input shape and dtype and contains
    dequantized floating-point values. It is a training-time simulation only.
    """
    if not isinstance(value, Tensor) or not value.is_floating_point():
        raise TypeError("value must be a floating-point torch.Tensor")
    if value.ndim < 2 or value.shape[0] < 1:
        raise ValueError("value must have shape (batch, ...) with a non-empty batch")
    if bits not in (4, 8):
        raise ValueError("bits must be 4 or 8")
    if eps <= 0:
        raise ValueError("eps must be positive")
    if group_size is not None and group_size < 1:
        raise ValueError("group_size must be positive when provided")

    qmax = (1 << (bits - 1)) - 1
    original_shape = value.shape
    flat = value.float().reshape(value.shape[0], -1)
    original_width = flat.shape[1]

    if group_size is None:
        padded_width = original_width
        padded = flat.unsqueeze(1)
    else:
        padded_width = ((original_width + group_size - 1) // group_size) * group_size
        if padded_width != original_width:
            flat = torch.nn.functional.pad(flat, (0, padded_width - original_width))
        padded = flat.reshape(value.shape[0], -1, group_size)

    scale = padded.detach().abs().amax(dim=-1, keepdim=True).clamp_min(eps) / qmax
    quantized = torch.round(padded / scale).clamp(-qmax, qmax)
    dequantized = quantized * scale

    if group_size is None:
        dequantized = dequantized.reshape(value.shape[0], original_width)
    else:
        dequantized = dequantized.reshape(value.shape[0], padded_width)[:, :original_width]
    dequantized = dequantized.reshape(original_shape).to(dtype=value.dtype)

    # Forward value is dequantized fake-quant output; backward d(value)/d(value)=1.
    return value + (dequantized - value).detach()


class STEQuantizeINT8(torch.nn.Module):
    """Per-example, per-matrix symmetric INT8 fake quantization."""

    def forward(self, value: Tensor) -> Tensor:
        return fake_quantize_ste(value, bits=8)


class STEQuantizeINT4(torch.nn.Module):
    """Per-example groupwise INT4 fake quantization over flattened matrices."""

    def __init__(self, group_size: int = 32) -> None:
        super().__init__()
        if group_size < 1:
            raise ValueError("group_size must be positive")
        self.group_size = group_size

    def forward(self, value: Tensor) -> Tensor:
        return fake_quantize_ste(value, bits=4, group_size=self.group_size)
