"""Profile a compatible teacher/student pair into a local PROTEUS dataset.

Input is JSONL with one object per line. Use ``{"text": "..."}`` or
``{"instruction": "...", "input": "..."}``. The model checkpoints and data
are supplied by the user; this tool does not download datasets itself.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
from typing import Any

import torch
from transformers import AutoModelForCausalLM, AutoTokenizer

from .objectives import hidden_state_importance, masked_mean_pool


def read_prompt(item: dict[str, Any]) -> str:
    if isinstance(item.get("text"), str):
        return item["text"].strip()
    instruction = str(item.get("instruction", "")).strip()
    context = str(item.get("input", "")).strip()
    return "\n\n".join(part for part in (instruction, context) if part)


def profile_prompts(
    teacher: torch.nn.Module,
    student: torch.nn.Module,
    tokenizer: Any,
    prompts: list[str],
    *,
    device: torch.device,
    max_length: int = 256,
) -> list[dict[str, torch.Tensor]]:
    """Return serialized-ready records from actual, separate model forwards."""
    teacher.eval()
    student.eval()
    records = []
    for prompt in prompts:
        if not prompt:
            continue
        encoded = tokenizer(
            prompt,
            return_tensors="pt",
            truncation=True,
            max_length=max_length,
            add_special_tokens=True,
        )
        input_ids = encoded["input_ids"].to(device)
        attention_mask = encoded.get("attention_mask", torch.ones_like(input_ids)).to(device)
        with torch.no_grad():
            teacher_out = teacher(
                input_ids=input_ids,
                attention_mask=attention_mask,
                output_hidden_states=True,
                return_dict=True,
            )
            student_out = student(
                input_ids=input_ids,
                attention_mask=attention_mask,
                output_hidden_states=True,
                return_dict=True,
            )
            query = masked_mean_pool(teacher_out.hidden_states[-1], attention_mask)
            importance = hidden_state_importance(
                teacher_out.hidden_states,
                student_out.hidden_states,
                attention_mask,
            )
        records.append({
            "text": prompt,
            "input_ids": input_ids[0].detach().cpu().to(torch.long),
            "attention_mask": attention_mask[0].detach().cpu().to(torch.long),
            "query_emb": query[0].detach().cpu().float(),
            "layer_importance": importance[0].detach().cpu().float(),
        })
    return records


def _load_jsonl(path: Path) -> list[str]:
    prompts = []
    with path.open("r", encoding="utf-8") as stream:
        for line_number, line in enumerate(stream, start=1):
            if not line.strip():
                continue
            try:
                item = json.loads(line)
            except json.JSONDecodeError as exc:
                raise ValueError(f"Invalid JSON on line {line_number}: {exc}") from exc
            if not isinstance(item, dict):
                raise ValueError(f"Line {line_number} must contain a JSON object")
            prompt = read_prompt(item)
            if prompt:
                prompts.append(prompt)
    if not prompts:
        raise ValueError("No non-empty prompts found in the JSONL input")
    return prompts


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", required=True, type=Path, help="Local JSONL prompts")
    parser.add_argument("--teacher", required=True, help="Teacher HF ID or local checkpoint")
    parser.add_argument("--student", required=True, help="Distinct student HF ID or local checkpoint")
    parser.add_argument("--out", default="profile_dataset.pt", type=Path)
    parser.add_argument("--max-length", default=256, type=int)
    parser.add_argument("--limit", default=0, type=int, help="Optional prompt limit; 0 means all")
    parser.add_argument("--device", default="cuda" if torch.cuda.is_available() else "cpu")
    parser.add_argument("--local-files-only", action="store_true")
    args = parser.parse_args()
    if args.max_length < 1 or args.limit < 0:
        parser.error("--max-length must be positive and --limit cannot be negative")
    if args.teacher == args.student:
        parser.error("Teacher and student must be distinct checkpoints for useful profiles")

    device = torch.device(args.device)
    tokenizer = AutoTokenizer.from_pretrained(args.teacher, local_files_only=args.local_files_only)
    model_kwargs = {"local_files_only": args.local_files_only, "torch_dtype": "auto"}
    teacher = AutoModelForCausalLM.from_pretrained(args.teacher, **model_kwargs).to(device).eval()
    student = AutoModelForCausalLM.from_pretrained(args.student, **model_kwargs).to(device).eval()
    prompts = _load_jsonl(args.data)
    if args.limit:
        prompts = prompts[:args.limit]

    records = profile_prompts(
        teacher, student, tokenizer, prompts, device=device, max_length=args.max_length
    )
    args.out.parent.mkdir(parents=True, exist_ok=True)
    torch.save({
        "format": "nova-proteus-profile-v1",
        "teacher": args.teacher,
        "student": args.student,
        "max_length": args.max_length,
        "records": records,
    }, args.out)
    print(f"Saved {len(records)} profiles to {args.out}")
    print("Layer labels are masked hidden-state error proxies, not exact layerwise KL.")


if __name__ == "__main__":
    main()
