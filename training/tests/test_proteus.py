"""Shape and behavior tests for the experimental PROTEUS components."""

import pytest

torch = pytest.importorskip("torch")
from torch import nn

from training.proteus import (
    LayerImportanceRouter,
    PatchHypernetwork,
    distillation_kl,
    dynamic_lora_patches,
    hidden_state_importance,
    masked_mean_pool,
)


class ToyAttention(nn.Module):
    def __init__(self, width):
        super().__init__()
        self.q_proj = nn.Linear(width, width, bias=False)

    def forward(self, x):
        return self.q_proj(x)


class ToyBlock(nn.Module):
    def __init__(self, width):
        super().__init__()
        self.self_attn = ToyAttention(width)

    def forward(self, x):
        return self.self_attn(x)


class ToyModel(nn.Module):
    def __init__(self, width=8, layers=3):
        super().__init__()
        self.model = nn.Module()
        self.model.layers = nn.ModuleList([ToyBlock(width) for _ in range(layers)])

    def forward(self, x):
        for layer in self.model.layers:
            x = layer(x)
        return x


def test_router_and_hypernetwork_shapes_and_gradients():
    query = torch.randn(2, 6)
    router = LayerImportanceRouter(6, 4, hidden_dim=12)
    layer_ids = router.top_k_layers(query, k=2)
    assert layer_ids.shape == (2, 2)
    hyper = PatchHypernetwork(6, 4, hidden_dim=12, rank=2, layer_in_dim=8, layer_out_dim=8)
    patches = hyper(query, layer_ids)
    assert len(patches) == 2
    assert patches[0]["A"].shape == (2, 2, 8)
    assert patches[0]["B"].shape == (2, 8, 2)
    (patches[0]["A"].square().mean() + patches[0]["B"].square().mean()).backward()
    assert hyper.head_A.weight.grad is not None


def test_dynamic_lora_routes_each_batch_item_and_removes_hooks():
    model = ToyModel(width=8, layers=3)
    x = torch.randn(2, 4, 8)
    baseline = model(x)
    a = torch.randn(2, 2, 8, requires_grad=True)
    b = torch.randn(2, 8, 2, requires_grad=True)
    patches = [{"A": a, "B": b, "layer_id": torch.tensor([0, 2])}]
    with dynamic_lora_patches(model, patches, target_path="self_attn.q_proj", alpha=2.0):
        patched = model(x)
    assert not torch.allclose(baseline, patched)
    (patched.square().mean()).backward()
    assert a.grad is not None and b.grad is not None
    assert torch.allclose(model(x), baseline)


def test_profile_pool_and_masked_kl():
    teacher = [torch.randn(2, 4, 5), torch.ones(2, 4, 5), torch.ones(2, 4, 5) * 2]
    student = [torch.randn(2, 4, 5), torch.zeros(2, 4, 5), torch.ones(2, 4, 5)]
    mask = torch.tensor([[1, 1, 1, 0], [1, 1, 0, 0]])
    importance = hidden_state_importance(teacher, student, mask)
    assert importance.shape == (2, 2)
    assert torch.allclose(importance.sum(-1), torch.ones(2))
    pooled = masked_mean_pool(teacher[-1], mask)
    assert pooled.shape == (2, 5)
    logits = torch.randn(2, 4, 9, requires_grad=True)
    loss = distillation_kl(logits, torch.randn_like(logits), mask, temperature=2.0)
    assert loss.ndim == 0 and torch.isfinite(loss)
    loss.backward()
    assert logits.grad is not None
