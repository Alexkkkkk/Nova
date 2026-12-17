"""Train the PROTEUS router and patch hypernetwork from a local profile file.

See training/proteus/README.md for model layout requirements and example usage.
"""

from __future__ import annotations

import argparse
from pathlib import Path
from typing import Any

import torch
import torch.nn.functional as F
from torch.utils.data import DataLoader, Dataset
from transformers import AutoModelForCausalLM

from .core import (
    LayerImportanceRouter,
    PatchHypernetwork,
    dynamic_lora_patches,
    freeze_model,
)
from .objectives import distillation_kl
from .v2 import PatchHypernetworkV2


class ProfileDataset(Dataset):
    def __init__(self, checkpoint: Path) -> None:
        # Only load files created by the trusted local profile.py command.
        payload = torch.load(checkpoint, map_location="cpu", weights_only=False)
        if not isinstance(payload, dict) or payload.get("format") != "nova-proteus-profile-v1":
            raise ValueError("Unsupported profile file; generate it with training.proteus.profile")
        self.records = payload.get("records", [])
        if not self.records:
            raise ValueError("Profile dataset is empty")

    def __len__(self) -> int:
        return len(self.records)

    def __getitem__(self, index: int) -> dict[str, torch.Tensor]:
        return self.records[index]


def make_collator(pad_token_id: int):
    def collate(records: list[dict[str, Any]]) -> dict[str, torch.Tensor]:
        max_len = max(record["input_ids"].numel() for record in records)
        ids, masks = [], []
        for record in records:
            input_ids = record["input_ids"].to(torch.long)
            attention_mask = record["attention_mask"].to(torch.long)
            padding = max_len - input_ids.numel()
            ids.append(F.pad(input_ids, (0, padding), value=pad_token_id))
            masks.append(F.pad(attention_mask, (0, padding), value=0))
        return {
            "input_ids": torch.stack(ids),
            "attention_mask": torch.stack(masks),
            "query_emb": torch.stack([r["query_emb"].float() for r in records]),
            "layer_importance": torch.stack([r["layer_importance"].float() for r in records]),
        }
    return collate


def _get_model_dims(model: torch.nn.Module, target_path: str) -> tuple[int, int, int, int]:
    config = model.config
    emb_dim = getattr(config, "hidden_size", getattr(config, "n_embd", None))
    num_layers = getattr(config, "num_hidden_layers", getattr(config, "n_layer", None))
    if emb_dim is None or num_layers is None:
        raise ValueError("Could not infer hidden_size and layer count from model config")
    layers = getattr(getattr(model, "model", None), "layers", None)
    if layers is None:
        raise ValueError("Training CLI currently expects model.model.layers (Qwen/Llama layout)")
    target: Any = layers[0]
    try:
        for part in target_path.split("."):
            target = getattr(target, part)
    except AttributeError as exc:
        raise ValueError(f"Model layer does not contain target module {target_path!r}") from exc
    in_dim = getattr(target, "in_features", None)
    out_dim = getattr(target, "out_features", None)
    if in_dim is None or out_dim is None:
        raise ValueError("Target module must be a torch.nn.Linear-compatible module")
    return int(emb_dim), int(num_layers), int(in_dim), int(out_dim)


def train(
    teacher: torch.nn.Module,
    student: torch.nn.Module,
    loader: DataLoader,
    *,
    router: LayerImportanceRouter,
    hyper: PatchHypernetwork,
    target_path: str,
    top_k: int,
    temperature: float,
    router_weight: float,
    optimizer: torch.optim.Optimizer,
    device: torch.device,
) -> dict[str, float]:
    """Run one training epoch and return mean component losses."""
    teacher.eval()
    student.eval()
    router.train()
    hyper.train()
    sums = {"loss": 0.0, "kl": 0.0, "router": 0.0}
    batches = 0
    for batch in loader:
        input_ids = batch["input_ids"].to(device)
        attention_mask = batch["attention_mask"].to(device)
        query_emb = batch["query_emb"].to(device)
        importance = batch["layer_importance"].to(device)

        with torch.no_grad():
            teacher_out = teacher(
                input_ids=input_ids, attention_mask=attention_mask, return_dict=True
            )

        route_logits = router(query_emb)
        route_loss = F.kl_div(
            F.log_softmax(route_logits, dim=-1), importance, reduction="batchmean"
        )
        layer_ids = router.top_k_layers(query_emb, k=top_k)
        patches = hyper(query_emb, layer_ids)

        with dynamic_lora_patches(student, patches, target_path=target_path):
            student_out = student(
                input_ids=input_ids, attention_mask=attention_mask, return_dict=True
            )
            kl_loss = distillation_kl(
                student_out.logits,
                teacher_out.logits,
                attention_mask,
                temperature=temperature,
            )
        loss = kl_loss + router_weight * route_loss
        optimizer.zero_grad(set_to_none=True)
        loss.backward()
        optimizer.step()
        sums["loss"] += float(loss.detach())
        sums["kl"] += float(kl_loss.detach())
        sums["router"] += float(route_loss.detach())
        batches += 1

    if not batches:
        raise ValueError("No batches were produced from the profile dataset")
    return {name: value / batches for name, value in sums.items()}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--teacher", required=True, help="Teacher HF ID or local checkpoint")
    parser.add_argument("--student", required=True, help="Student HF ID or local checkpoint")
    parser.add_argument("--profiles", required=True, type=Path, help="Output of proteus.profile")
    parser.add_argument("--out", default=Path("proteus-checkpoint"), type=Path)
    parser.add_argument("--epochs", default=1, type=int)
    parser.add_argument("--batch-size", default=2, type=int)
    parser.add_argument("--rank", default=4, type=int)
    parser.add_argument("--top-k", default=3, type=int)
    parser.add_argument("--temperature", default=2.0, type=float)
    parser.add_argument("--router-weight", default=1.0, type=float)
    parser.add_argument("--learning-rate", default=1e-4, type=float)
    parser.add_argument("--target-path", default="self_attn.q_proj")
    parser.add_argument(
        "--fake-quant-bits", default=0, type=int, choices=(0, 4, 8),
        help="Use v2 fake-quantized patches (4/8); 0 keeps the v1 floating-point path",
    )
    parser.add_argument("--quant-group-size", default=32, type=int,
                        help="Flattened per-example group size for 4-bit fake quantization")
    parser.add_argument("--device", default="cuda" if torch.cuda.is_available() else "cpu")
    parser.add_argument("--local-files-only", action="store_true")
    args = parser.parse_args()
    if min(args.epochs, args.batch_size, args.rank, args.top_k) < 1:
        parser.error("epochs, batch-size, rank and top-k must be positive")
    if args.temperature <= 0 or args.learning_rate <= 0:
        parser.error("temperature and learning-rate must be positive")
    if args.quant_group_size < 1:
        parser.error("quant-group-size must be positive")
    if args.teacher == args.student:
        parser.error("Teacher and student must be distinct checkpoints")

    device = torch.device(args.device)
    kwargs = {"local_files_only": args.local_files_only, "torch_dtype": "auto"}
    teacher = AutoModelForCausalLM.from_pretrained(args.teacher, **kwargs).to(device)
    student = AutoModelForCausalLM.from_pretrained(args.student, **kwargs).to(device)
    freeze_model(teacher)
    freeze_model(student)
    emb_dim, num_layers, in_dim, out_dim = _get_model_dims(student, args.target_path)
    if args.top_k > num_layers:
        parser.error(f"--top-k cannot exceed the model's {num_layers} layers")

    pad_token_id = getattr(student.config, "pad_token_id", None)
    if pad_token_id is None:
        pad_token_id = getattr(student.config, "eos_token_id", 0)
    dataset = ProfileDataset(args.profiles)
    loader = DataLoader(
        dataset,
        batch_size=args.batch_size,
        shuffle=True,
        collate_fn=make_collator(int(pad_token_id)),
    )
    router = LayerImportanceRouter(emb_dim, num_layers).to(device)
    hyper_kwargs = {
        "emb_dim": emb_dim,
        "num_layers": num_layers,
        "rank": args.rank,
        "layer_in_dim": in_dim,
        "layer_out_dim": out_dim,
    }
    if args.fake_quant_bits:
        hyper = PatchHypernetworkV2(
            **hyper_kwargs,
            quant_bits=args.fake_quant_bits,
            group_size=args.quant_group_size,
        ).to(device)
    else:
        hyper = PatchHypernetwork(**hyper_kwargs).to(device)
    optimizer = torch.optim.AdamW(
        list(router.parameters()) + list(hyper.parameters()), lr=args.learning_rate
    )

    for epoch in range(args.epochs):
        metrics = train(
            teacher, student, loader, router=router, hyper=hyper,
            target_path=args.target_path, top_k=args.top_k,
            temperature=args.temperature, router_weight=args.router_weight,
            optimizer=optimizer, device=device,
        )
        print(f"epoch={epoch + 1} " + " ".join(f"{k}={v:.6f}" for k, v in metrics.items()))

    args.out.mkdir(parents=True, exist_ok=True)
    torch.save(router.state_dict(), args.out / "router.pt")
    torch.save(hyper.state_dict(), args.out / "hypernetwork.pt")
    torch.save({
        "teacher": args.teacher,
        "student": args.student,
        "target_path": args.target_path,
        "top_k": args.top_k,
        "rank": args.rank,
        "hidden_size": emb_dim,
        "num_layers": num_layers,
        "target_in_dim": in_dim,
        "target_out_dim": out_dim,
        "hypernetwork_version": 2 if args.fake_quant_bits else 1,
        "fake_quant_bits": args.fake_quant_bits,
        "quant_group_size": args.quant_group_size,
    }, args.out / "config.pt")
    print(f"Saved router and hypernetwork checkpoints to {args.out}")


if __name__ == "__main__":
    main()
