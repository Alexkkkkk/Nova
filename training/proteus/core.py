"""Core modules for the experimental PROTEUS dynamic-LoRA prototype.

The implementation targets Hugging Face-style causal LMs whose transformer
blocks are exposed as ``model.model.layers`` (Qwen/Llama) or
``model.transformer.h`` (GPT-2 style). It is a research/training component,
not an Android or llama.cpp runtime adapter.
"""

from __future__ import annotations

from contextlib import contextmanager
from typing import Iterator, Mapping, Sequence

import torch
from torch import Tensor, nn
import torch.nn.functional as F


class LayerImportanceRouter(nn.Module):
    """Predict a relevance score for each transformer layer from a query vector."""

    def __init__(self, emb_dim: int, num_layers: int, hidden_dim: int = 256) -> None:
        super().__init__()
        if emb_dim <= 0 or num_layers <= 0 or hidden_dim <= 0:
            raise ValueError("emb_dim, num_layers and hidden_dim must be positive")
        self.num_layers = num_layers
        self.net = nn.Sequential(
            nn.Linear(emb_dim, hidden_dim),
            nn.GELU(),
            nn.Linear(hidden_dim, hidden_dim),
            nn.GELU(),
            nn.Linear(hidden_dim, num_layers),
        )

    def forward(self, query_emb: Tensor) -> Tensor:
        if query_emb.ndim != 2:
            raise ValueError("query_emb must have shape (batch, emb_dim)")
        return self.net(query_emb)

    def top_k_layers(self, query_emb: Tensor, k: int = 3) -> Tensor:
        if not 1 <= k <= self.num_layers:
            raise ValueError(f"k must be between 1 and {self.num_layers}")
        return self(query_emb).topk(k, dim=-1).indices


class PatchHypernetwork(nn.Module):
    """Generate per-example LoRA A/B matrices for each requested layer."""

    def __init__(
        self,
        emb_dim: int,
        num_layers: int,
        hidden_dim: int = 256,
        rank: int = 4,
        layer_in_dim: int = 896,
        layer_out_dim: int = 896,
    ) -> None:
        super().__init__()
        if min(emb_dim, num_layers, hidden_dim, rank, layer_in_dim, layer_out_dim) <= 0:
            raise ValueError("All dimensions must be positive")
        self.num_layers = num_layers
        self.rank = rank
        self.layer_in_dim = layer_in_dim
        self.layer_out_dim = layer_out_dim
        self.layer_emb = nn.Embedding(num_layers, hidden_dim)
        self.mlp = nn.Sequential(
            nn.Linear(emb_dim + hidden_dim, hidden_dim),
            nn.GELU(),
            nn.Linear(hidden_dim, hidden_dim),
            nn.GELU(),
        )
        self.head_A = nn.Linear(hidden_dim, rank * layer_in_dim)
        self.head_B = nn.Linear(hidden_dim, layer_out_dim * rank)
        # Start with very small patches rather than destabilizing the frozen base.
        nn.init.normal_(self.head_A.weight, std=0.01)
        nn.init.zeros_(self.head_A.bias)
        nn.init.normal_(self.head_B.weight, std=0.001)
        nn.init.zeros_(self.head_B.bias)

    def forward(self, query_emb: Tensor, layer_ids: Tensor) -> list[dict[str, Tensor]]:
        if query_emb.ndim != 2:
            raise ValueError("query_emb must have shape (batch, emb_dim)")
        if layer_ids.ndim == 1:
            layer_ids = layer_ids.unsqueeze(1)
        if layer_ids.ndim != 2 or layer_ids.shape[0] != query_emb.shape[0]:
            raise ValueError("layer_ids must have shape (batch,) or (batch, k)")
        if layer_ids.numel() and (layer_ids.min() < 0 or layer_ids.max() >= self.num_layers):
            raise ValueError("layer_ids contain an index outside the configured layer range")

        patches: list[dict[str, Tensor]] = []
        for slot in range(layer_ids.shape[1]):
            layer_id = layer_ids[:, slot].long()
            condition = torch.cat((query_emb, self.layer_emb(layer_id)), dim=-1)
            hidden = self.mlp(condition)
            batch = query_emb.shape[0]
            a = self.head_A(hidden).view(batch, self.rank, self.layer_in_dim)
            b = self.head_B(hidden).view(batch, self.layer_out_dim, self.rank)
            patches.append({"A": a, "B": b, "layer_id": layer_id})
        return patches


def _resolve_layers(model: nn.Module) -> Sequence[nn.Module]:
    """Find common Hugging Face decoder block containers without guessing names."""
    candidates = (
        ("model", "layers"),
        ("transformer", "h"),
        ("gpt_neox", "layers"),
    )
    for path in candidates:
        node: object = model
        try:
            for part in path:
                node = getattr(node, part)
        except AttributeError:
            continue
        if isinstance(node, (nn.ModuleList, list, tuple)):
            return node
    raise ValueError(
        "Unsupported model layout: expected model.layers, transformer.h, "
        "or gpt_neox.layers. Supply a compatible Hugging Face causal LM."
    )


def _resolve_target(block: nn.Module, target_path: str) -> nn.Module:
    node: object = block
    try:
        for part in target_path.split("."):
            node = getattr(node, part)
    except AttributeError as exc:
        raise ValueError(f"Layer has no target module {target_path!r}") from exc
    if not isinstance(node, nn.Module):
        raise ValueError(f"Target {target_path!r} is not a torch module")
    return node


@contextmanager
def dynamic_lora_patches(
    model: nn.Module,
    patches: Sequence[Mapping[str, Tensor]],
    *,
    target_path: str = "self_attn.q_proj",
    alpha: float | None = None,
) -> Iterator[None]:
    """Temporarily add batch-specific LoRA deltas to selected linear layers.

    ``patches`` is the list returned by :class:`PatchHypernetwork`. Different
    examples in the batch may route to different layers. Hooks are always
    removed, including if the model forward raises.
    """
    if not patches:
        yield
        return
    layers = _resolve_layers(model)
    handles = []
    batch_size = patches[0]["A"].shape[0]
    rank = patches[0]["A"].shape[1]
    scaling = (alpha / rank) if alpha is not None else (1.0 / rank)

    try:
        for layer_index, block in enumerate(layers):
            layer_patches = [p for p in patches if bool((p["layer_id"] == layer_index).any())]
            if not layer_patches:
                continue
            target = _resolve_target(block, target_path)

            def make_hook(items: list[Mapping[str, Tensor]], selected_layer_index: int):
                def hook(_module: nn.Module, inputs: tuple[Tensor, ...], output: Tensor) -> Tensor:
                    if not inputs or not isinstance(inputs[0], Tensor) or not isinstance(output, Tensor):
                        raise TypeError("LoRA hook expects a tensor input and tensor output")
                    x = inputs[0]
                    if x.ndim == 2:
                        x = x.unsqueeze(1)
                        squeeze_sequence = True
                    elif x.ndim == 3:
                        squeeze_sequence = False
                    else:
                        raise ValueError("LoRA target input must have shape (B, S, D) or (B, D)")
                    if x.shape[0] != batch_size:
                        raise ValueError("Patch batch size does not match model input batch size")

                    output_was_2d = output.ndim == 2
                    output_expanded = output.unsqueeze(1) if output_was_2d else output
                    delta = torch.zeros_like(output_expanded)
                    for item in items:
                        a, b, ids = item["A"], item["B"], item["layer_id"]
                        if a.shape[0] != x.shape[0] or b.shape[0] != x.shape[0]:
                            raise ValueError("Patch batch size does not match model input batch size")
                        mask = (ids == selected_layer_index).to(device=x.device, dtype=x.dtype)
                        # Batched low-rank projection: x[B,S,I] A[B,R,I]^T B[B,O,R]^T.
                        hidden = torch.einsum(
                            "bsi,bri->bsr", x, a.to(device=x.device, dtype=x.dtype)
                        )
                        projected = torch.einsum(
                            "bsr,bor->bso", hidden, b.to(device=x.device, dtype=x.dtype)
                        )
                        delta = delta + projected * mask[:, None, None]
                    result = output_expanded + delta.to(dtype=output_expanded.dtype) * scaling
                    if output_was_2d:
                        result = result.squeeze(1)
                    return result
                return hook

            handles.append(target.register_forward_hook(make_hook(layer_patches, layer_index)))
        yield
    finally:
        for handle in handles:
            handle.remove()


def freeze_model(model: nn.Module) -> nn.Module:
    """Freeze a base model and switch it to evaluation mode."""
    model.eval()
    for parameter in model.parameters():
        parameter.requires_grad_(False)
    return model
