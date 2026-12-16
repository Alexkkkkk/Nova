"""Train the Nova educational model with live sync (GitHub Actions, Colab, PC).

Identical math to ``python -m training.train``, but every step publishes a live
snapshot: ``runs/<run_id>/live.json`` (rewritten every 5 s), an optional HTTP
endpoint on ``--http-port`` and spaced commits to the ``live`` branch.

Usage::

    python scripts/train_with_sync.py --data data.txt --steps 200 \
        --block-size 128 --n-layer 4 --n-embd 192 --run-id ci-1
"""
from __future__ import annotations

import argparse
import math
import random
import sys
import time
from pathlib import Path
from types import SimpleNamespace

import torch

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from training.live_sync import LiveSync  # noqa: E402
from training.nova_lm import ByteTokenizer, ModelConfig, NovaLanguageModel  # noqa: E402
from training.train import batch, evaluate, load_tokens  # noqa: E402


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, required=True, help="local UTF-8 corpus")
    parser.add_argument("--out", type=Path, default=Path("checkpoints/nova.pt"))
    parser.add_argument("--steps", type=int, default=200)
    parser.add_argument("--batch-size", type=int, default=8)
    parser.add_argument("--block-size", type=int, default=128)
    parser.add_argument("--eval-every", type=int, default=25)
    parser.add_argument("--eval-batches", type=int, default=3)
    parser.add_argument("--n-layer", type=int, default=4)
    parser.add_argument("--n-head", type=int, default=4)
    parser.add_argument("--n-embd", type=int, default=192)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--run-id", default=None)
    parser.add_argument("--branch", default="live", help="branch for metrics commits")
    parser.add_argument("--sync-interval", type=float, default=5.0)
    parser.add_argument("--github-interval", type=float, default=120.0)
    parser.add_argument("--http-port", type=int, default=0)
    parser.add_argument("--no-github", action="store_true", help="disable commits")
    parser.add_argument("--quiet", action="store_true")
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    random.seed(args.seed)
    torch.manual_seed(args.seed)

    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    tokenizer = ByteTokenizer()
    tokens = load_tokens(args.data, tokenizer)
    split = min(max(args.block_size + 2, int(len(tokens) * 0.9)), len(tokens) - 1)
    train_tokens, val_tokens = tokens[:split], tokens[split:]
    if len(train_tokens) <= args.block_size or len(val_tokens) <= args.block_size:
        print(
            f"corpus too small: {len(tokens):,} tokens, need > {2 * (args.block_size + 2):,} "
            f"for --block-size {args.block_size}"
        )
        return 2

    config = ModelConfig(
        block_size=args.block_size,
        n_layer=args.n_layer,
        n_head=args.n_head,
        n_embd=args.n_embd,
    )
    model = NovaLanguageModel(config).to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=3e-4, weight_decay=0.1)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=args.steps)
    parameters = sum(parameter.numel() for parameter in model.parameters())
    eval_args = SimpleNamespace(
        eval_batches=args.eval_batches,
        batch_size=args.batch_size,
        block_size=args.block_size,
    )

    sync = LiveSync(
        run_id=args.run_id,
        branch=args.branch,
        interval=args.sync_interval,
        github_interval=args.github_interval,
        http_port=args.http_port,
        github=not args.no_github,
        verbose=not args.quiet,
    ).start()
    sync.update(
        status="training",
        total_steps=args.steps,
        device=str(device),
        note=f"{parameters:,} params · corpus {len(tokens):,} tokens",
    )

    started = time.time()
    summary: dict[str, float] = {}
    try:
        for step in range(1, args.steps + 1):
            x, y = batch(train_tokens, args.batch_size, args.block_size, device)
            _, loss, _ = model(x, y)
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
            scheduler.step()

            sync.update(
                step=step,
                loss=round(float(loss.item()), 4),
                lr=round(float(scheduler.get_last_lr()[0]), 8),
                tokens=step * args.batch_size * args.block_size,
            )

            if step == 1 or step % args.eval_every == 0 or step == args.steps:
                metrics = evaluate(model, train_tokens, val_tokens, eval_args, device)
                perplexity = math.exp(min(metrics["val"], 20))
                summary = {
                    "step": step,
                    "train_loss": round(metrics["train"], 4),
                    "val_loss": round(metrics["val"], 4),
                    "perplexity": round(perplexity, 2),
                }
                sync.update(val_loss=summary["val_loss"], perplexity=summary["perplexity"])
                args.out.parent.mkdir(parents=True, exist_ok=True)
                torch.save(
                    {
                        "model": model.state_dict(),
                        "config": {
                            "block_size": config.block_size,
                            "n_layer": config.n_layer,
                            "n_head": config.n_head,
                            "n_embd": config.n_embd,
                        },
                        "optimizer": optimizer.state_dict(),
                        "step": step,
                        "tokenizer": "byte-v1",
                    },
                    args.out,
                )
                print(
                    f"[{time.time() - started:7.1f}s] step={step}/{args.steps} "
                    f"train={metrics['train']:.4f} val={metrics['val']:.4f} "
                    f"ppl={perplexity:.2f} loss={loss.item():.4f}",
                    flush=True,
                )
        sync.update(status="finished")
    finally:
        sync.close()

    elapsed = time.time() - started
    print(f"saved checkpoint to {args.out} · {elapsed:.1f}s total", flush=True)
    if summary:
        print("final: " + " ".join(f"{k}={v}" for k, v in summary.items()), flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
