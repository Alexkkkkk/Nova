"""Run dynamic PROTEUS patches with a Hugging Face causal language model.

This is a Python/HF reference inference path. It does not load GGUF or run inside
Nova Android.
"""

from __future__ import annotations

import argparse
from pathlib import Path

import torch
from transformers import AutoModelForCausalLM, AutoTokenizer

from .core import LayerImportanceRouter, PatchHypernetwork, dynamic_lora_patches
from .objectives import masked_mean_pool
from .v2 import PatchHypernetworkV2


def generate(
    model: torch.nn.Module,
    tokenizer,
    router: LayerImportanceRouter,
    hyper: PatchHypernetwork,
    prompt: str,
    *,
    device: torch.device,
    target_path: str,
    top_k: int,
    max_new_tokens: int,
    temperature: float,
) -> str:
    if not prompt.strip():
        raise ValueError("prompt must not be empty")
    encoded = tokenizer(prompt, return_tensors="pt", truncation=True)
    inputs = {name: value.to(device) for name, value in encoded.items()}
    attention_mask = inputs.get("attention_mask", torch.ones_like(inputs["input_ids"]))

    model.eval()
    router.eval()
    hyper.eval()
    with torch.no_grad():
        # Route from the unpatched prompt representation to avoid a circular dependency.
        base = model(
            input_ids=inputs["input_ids"],
            attention_mask=attention_mask,
            output_hidden_states=True,
            return_dict=True,
        )
        query_emb = masked_mean_pool(base.hidden_states[-1], attention_mask)
        layer_ids = router.top_k_layers(query_emb, k=top_k)
        patches = hyper(query_emb, layer_ids)
        generation_kwargs = {
            "max_new_tokens": max_new_tokens,
            "use_cache": True,
            "pad_token_id": tokenizer.pad_token_id or tokenizer.eos_token_id,
        }
        if temperature > 0:
            generation_kwargs.update({"do_sample": True, "temperature": temperature})
        else:
            generation_kwargs["do_sample"] = False

        with dynamic_lora_patches(model, patches, target_path=target_path):
            generated = model.generate(**inputs, **generation_kwargs)
    continuation = generated[0, inputs["input_ids"].shape[1]:]
    return tokenizer.decode(continuation, skip_special_tokens=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--checkpoint", required=True, type=Path, help="PROTEUS output directory")
    parser.add_argument("--model", help="Student checkpoint; defaults to path saved in config.pt")
    parser.add_argument("--prompt", required=True)
    parser.add_argument("--max-new-tokens", default=128, type=int)
    parser.add_argument("--temperature", default=0.7, type=float, help="0 selects greedy decoding")
    parser.add_argument("--device", default="cuda" if torch.cuda.is_available() else "cpu")
    parser.add_argument("--local-files-only", action="store_true")
    args = parser.parse_args()
    if args.max_new_tokens < 1 or args.temperature < 0:
        parser.error("max-new-tokens must be positive and temperature cannot be negative")
    device = torch.device(args.device)
    config_path = args.checkpoint / "config.pt"
    # Only load checkpoints created by the trusted local training command.
    config = torch.load(config_path, map_location="cpu", weights_only=False)
    model_name = args.model or config["student"]
    kwargs = {"local_files_only": args.local_files_only, "torch_dtype": "auto"}
    tokenizer = AutoTokenizer.from_pretrained(model_name, local_files_only=args.local_files_only)
    model = AutoModelForCausalLM.from_pretrained(model_name, **kwargs).to(device).eval()

    router = LayerImportanceRouter(config["hidden_size"], config["num_layers"]).to(device)
    hyper_kwargs = {
        "emb_dim": config["hidden_size"],
        "num_layers": config["num_layers"],
        "rank": config["rank"],
        "layer_in_dim": config["target_in_dim"],
        "layer_out_dim": config["target_out_dim"],
    }
    quant_bits = config.get("fake_quant_bits", 0)
    if quant_bits in (4, 8):
        hyper = PatchHypernetworkV2(
            **hyper_kwargs,
            quant_bits=quant_bits,
            group_size=config.get("quant_group_size", 32),
        ).to(device)
    else:
        hyper = PatchHypernetwork(**hyper_kwargs).to(device)
    router.load_state_dict(torch.load(args.checkpoint / "router.pt", map_location=device, weights_only=True))
    hyper.load_state_dict(torch.load(args.checkpoint / "hypernetwork.pt", map_location=device, weights_only=True))
    result = generate(
        model, tokenizer, router, hyper, args.prompt,
        device=device,
        target_path=config["target_path"],
        top_k=config["top_k"],
        max_new_tokens=args.max_new_tokens,
        temperature=args.temperature,
    )
    print(result)


if __name__ == "__main__":
    main()
