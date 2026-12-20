"""Train the educational Nova model on a local UTF-8 text file.

Example:
  python -m training.train --data data.txt --steps 1000 --out checkpoints/nova.pt
"""
from __future__ import annotations

import argparse
import math
import random
from pathlib import Path

import torch

from .nova_lm import ByteTokenizer, ModelConfig, NovaLanguageModel


def load_tokens(path: Path, tokenizer: ByteTokenizer) -> torch.Tensor:
    text = path.read_text(encoding="utf-8")
    ids = tokenizer.encode(text, add_bos=True, add_eos=True)
    if len(ids) < 2:
        raise ValueError("training corpus must contain at least two tokens")
    return torch.tensor(ids, dtype=torch.long)


def batch(tokens: torch.Tensor, batch_size: int, block_size: int, device: torch.device):
    if tokens.ndim != 1:
        raise ValueError("tokens must be a one-dimensional tensor")
    if batch_size < 1 or block_size < 1:
        raise ValueError("batch_size and block_size must be positive")
    # N tokens contain N - block_size valid next-token windows; randint's high is exclusive.
    window_count = len(tokens) - block_size
    if window_count < 1:
        raise ValueError("training data must contain at least block_size + 1 tokens")
    starts = torch.randint(0, window_count, (batch_size,))
    x = torch.stack([tokens[i : i + block_size] for i in starts])
    y = torch.stack([tokens[i + 1 : i + block_size + 1] for i in starts])
    return x.to(device), y.to(device)


def evaluate(model, train_tokens, val_tokens, args, device):
    model.eval()
    values = {}
    with torch.no_grad():
        for name, tokens in (("train", train_tokens), ("val", val_tokens)):
            losses = []
            for _ in range(args.eval_batches):
                x, y = batch(tokens, args.batch_size, args.block_size, device)
                _, loss, _ = model(x, y)
                losses.append(loss.item())
            values[name] = sum(losses) / len(losses)
    model.train()
    return values


def restore_scheduler(scheduler, optimizer, checkpoint: dict, start_step: int, total_steps: int) -> None:
    """Restore schedule position, preserving compatibility with older checkpoints."""
    state = checkpoint.get("scheduler")
    if state:
        scheduler.load_state_dict(state)
    else:
        # Legacy checkpoints saved the optimizer after scheduler.step(), but did not
        # save the scheduler. Its base_lrs were captured before optimizer restoration.
        scheduler.last_epoch = start_step
        scheduler._step_count = start_step + 1
        scheduler._last_lr = [group["lr"] for group in optimizer.param_groups]
    # --steps is the requested final step; allow a resumed run to extend its horizon.
    scheduler.T_max = max(1, total_steps)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, required=True, help="local UTF-8 corpus")
    parser.add_argument("--out", type=Path, default=Path("checkpoints/nova.pt"))
    parser.add_argument("--steps", type=int, default=1000)
    parser.add_argument("--batch-size", type=int, default=8)
    parser.add_argument("--block-size", type=int, default=256)
    parser.add_argument("--eval-every", type=int, default=100)
    parser.add_argument("--eval-batches", type=int, default=10)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--resume", type=Path, default=None,
                        help="checkpoint to resume from (weights + optimizer + step)")
    # Размеры модели — чтобы можно было запустить быстрый smoke-тест на CPU.
    parser.add_argument("--n-layer", type=int, default=6)
    parser.add_argument("--n-head", type=int, default=6)
    parser.add_argument("--n-embd", type=int, default=384)
    args = parser.parse_args()

    random.seed(args.seed)
    torch.manual_seed(args.seed)
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    tokenizer = ByteTokenizer()
    tokens = load_tokens(args.data, tokenizer)
    split = max(args.block_size + 2, int(len(tokens) * 0.9))
    split = min(split, len(tokens) - 1)
    train_tokens, val_tokens = tokens[:split], tokens[split:]
    if len(train_tokens) <= args.block_size or len(val_tokens) <= args.block_size:
        raise ValueError("corpus is too small; provide more text or use a smaller --block-size")

    config = ModelConfig(
        block_size=args.block_size,
        n_layer=args.n_layer,
        n_head=args.n_head,
        n_embd=args.n_embd,
    )
    model = NovaLanguageModel(config).to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=3e-4, weight_decay=0.1)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=args.steps)
    start_step = 0
    if args.resume is not None:
        checkpoint = torch.load(args.resume, map_location=device, weights_only=False)
        model.load_state_dict(checkpoint["model"])
        optimizer.load_state_dict(checkpoint["optimizer"])
        start_step = int(checkpoint.get("step", 0))
        restore_scheduler(scheduler, optimizer, checkpoint, start_step, args.steps)
        if "python_rng_state" in checkpoint:
            random.setstate(checkpoint["python_rng_state"])
        if "torch_rng_state" in checkpoint:
            torch.set_rng_state(checkpoint["torch_rng_state"].cpu())
        if device.type == "cuda" and checkpoint.get("cuda_rng_states") is not None:
            torch.cuda.set_rng_state_all([state.cpu() for state in checkpoint["cuda_rng_states"]])
        print(f"resumed from {args.resume} at step={start_step}")
    parameters = sum(parameter.numel() for parameter in model.parameters())
    print(f"device={device} parameters={parameters:,} train_tokens={len(train_tokens):,}")

    for step in range(start_step + 1, args.steps + 1):
        x, y = batch(train_tokens, args.batch_size, args.block_size, device)
        _, loss, _ = model(x, y)
        optimizer.zero_grad(set_to_none=True)
        loss.backward()
        torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
        optimizer.step()
        scheduler.step()

        if step == 1 or step % args.eval_every == 0 or step == args.steps:
            metrics = evaluate(model, train_tokens, val_tokens, args, device)
            perplexity = math.exp(min(metrics["val"], 20))
            print(f"step={step} train={metrics['train']:.4f} val={metrics['val']:.4f} ppl={perplexity:.2f}")
            args.out.parent.mkdir(parents=True, exist_ok=True)
            checkpoint = {
                    "model": model.state_dict(),
                    "config": vars(config),
                    "optimizer": optimizer.state_dict(),
                    "scheduler": scheduler.state_dict(),
                    "step": step,
                    "tokenizer": "byte-v1",
                    "python_rng_state": random.getstate(),
                    "torch_rng_state": torch.get_rng_state(),
                    "cuda_rng_states": torch.cuda.get_rng_state_all() if device.type == "cuda" else None,
            }
            temporary = args.out.with_name(args.out.name + ".tmp")
            try:
                torch.save(checkpoint, temporary)
                temporary.replace(args.out)
            except Exception:
                temporary.unlink(missing_ok=True)
                raise


if __name__ == "__main__":
    main()
