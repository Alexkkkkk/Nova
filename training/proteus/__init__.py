"""Experimental PROTEUS dynamic-LoRA components for Nova model research."""

from .core import LayerImportanceRouter, PatchHypernetwork, dynamic_lora_patches, freeze_model
from .objectives import distillation_kl, hidden_state_importance, masked_mean_pool
from .quantization import STEQuantizeINT4, STEQuantizeINT8, fake_quantize_ste
from .v2 import ContextCompilerHead, PatchHypernetworkV2

__all__ = [
    "LayerImportanceRouter",
    "PatchHypernetwork",
    "PatchHypernetworkV2",
    "ContextCompilerHead",
    "STEQuantizeINT4",
    "STEQuantizeINT8",
    "distillation_kl",
    "dynamic_lora_patches",
    "freeze_model",
    "fake_quantize_ste",
    "hidden_state_importance",
    "masked_mean_pool",
]
