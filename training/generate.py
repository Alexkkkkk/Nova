"""Generate text from a local Nova checkpoint without a network connection."""
from __future__ import annotations

import argparse
from pathlib import Path

import torch

from .nova_lm import ByteTokenizer, ModelConfig, NovaLanguageModel


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--checkpoint", type=Path, required=True)
    parser.add_argument("--prompt", required=True)
    parser.add_argument("--tokens", type=int, default=120)
    parser.add_argument("--temperature", type=float, default=0.8)
    parser.add_argument("--top-k", type=int, default=40)
    args = parser.parse_args()

    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    checkpoint = torch.load(args.checkpoint, map_location=device, weights_only=False)
    config = ModelConfig(**checkpoint["config"])
    model = NovaLanguageModel(config).to(device)
    model.load_state_dict(checkpoint["model"])
    tokenizer = ByteTokenizer()
    prompt = torch.tensor([tokenizer.encode(args.prompt, add_bos=True)], dtype=torch.long, device=device)
    result = model.generate(prompt, args.tokens, args.temperature, args.top_k)
    print(tokenizer.decode(result[0].tolist()))


if __name__ == "__main__":
    main()
