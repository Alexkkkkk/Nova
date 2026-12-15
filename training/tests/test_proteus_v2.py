"""Tests for the experimental PROTEUS v2 fake-quant components."""

import pytest

torch = pytest.importorskip("torch")
from torch import nn

from training.proteus import (
    ContextCompilerHead,
    PatchHypernetworkV2,
    dynamic_lora_patches,
    fake_quantize_ste,
)


class ToyAttention(nn.Module):
    def __init__(self, width):
        super().__init__()
        self.q_proj = nn.Linear(width, width, bias=False)

    def forward(self, value):
        return self.q_proj(value)


class ToyBlock(nn.Module):
    def __init__(self, width):
        super().__init__()
        self.self_attn = ToyAttention(width)

    def forward(self, value):
        return self.self_attn(value)


class ToyModel(nn.Module):
    def __init__(self, width=8, layers=3):
        super().__init__()
        self.model = nn.Module()
        self.model.layers = nn.ModuleList([ToyBlock(width) for _ in range(layers)])

    def forward(self, value):
        for layer in self.model.layers:
            value = layer(value)
        return value


@pytest.mark.parametrize("bits,qmax", [(4, 7), (8, 127)])
def test_fake_quant_has_expected_shape_dtype_range_and_identity_gradient(bits, qmax):
    values = (torch.randn(2, 5, 11) * 2).requires_grad_()
    output = fake_quantize_ste(values, bits=bits, group_size=32 if bits == 4 else None)
    assert output.shape == values.shape
    assert output.dtype == values.dtype
    assert output.abs().max() <= values.abs().max() + 1e-6
    output.sum().backward()
    assert torch.equal(values.grad, torch.ones_like(values))


def test_fake_quant_scale_is_per_example_not_coupled_across_batch():
    values = torch.tensor([[[0.1, 0.2, 0.3]], [[9.0, -8.0, 7.0]]])
    together = fake_quantize_ste(values, bits=4, group_size=2)
    alone = fake_quantize_ste(values[:1], bits=4, group_size=2)
    assert torch.allclose(together[:1], alone)


def test_quantized_hypernetwork_patches_work_with_existing_dynamic_hooks():
    hyper = PatchHypernetworkV2(
        emb_dim=8,
        num_layers=3,
        hidden_dim=12,
        rank=2,
        layer_in_dim=8,
        layer_out_dim=8,
        quant_bits=4,
        group_size=16,
    )
    query = torch.randn(2, 8)
    layer_ids = torch.tensor([[0, 2], [1, 2]])
    patches = hyper(query, layer_ids)
    assert len(patches) == 2
    assert patches[0]["A"].shape == (2, 2, 8)
    assert patches[0]["B"].shape == (2, 8, 2)

    model = ToyModel()
    value = torch.randn(2, 4, 8)
    baseline = model(value)
    with dynamic_lora_patches(model, patches):
        patched = model(value)
    assert not torch.allclose(baseline, patched)
    patched.square().mean().backward()
    assert hyper.head_A.weight.grad is not None
    assert hyper.head_B.weight.grad is not None
    assert torch.allclose(model(value), baseline)


def test_context_compiler_respects_padding_mask_and_returns_fixed_width():
    torch.manual_seed(7)
    compiler = ContextCompilerHead(emb_dim=8, out_dim=5, num_heads=2).eval()
    context = torch.randn(1, 4, 8)
    mask = torch.tensor([[1, 1, 0, 0]])
    changed_padding = context.clone()
    changed_padding[:, 2:] = torch.randn_like(changed_padding[:, 2:]) * 100
    first = compiler(context, mask)
    second = compiler(changed_padding, mask)
    assert first.shape == (1, 5)
    assert torch.allclose(first, second, atol=1e-6)


def test_context_compiler_rejects_all_padding_context():
    compiler = ContextCompilerHead(emb_dim=8, num_heads=2)
    with pytest.raises(ValueError, match="at least one valid token"):
        compiler(torch.randn(2, 3, 8), torch.zeros(2, 3, dtype=torch.bool))


def test_fake_quant_rejects_unsupported_bit_width():
    with pytest.raises(ValueError, match="bits must be 4 or 8"):
        fake_quantize_ste(torch.randn(2, 4), bits=3)
