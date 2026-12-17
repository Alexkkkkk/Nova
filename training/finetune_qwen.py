"""Chat-pair LoRA SFT of Qwen2.5-0.5B-Instruct on a JSONL corpus.

This is the realistic path to a working chat in the Nova Android app:
fine-tune the same base model that ships inside the APK (Qwen2.5-0.5B),
export a merged HF checkpoint, convert it to GGUF with llama.cpp tools and
import the GGUF in Nova (Settings -> local AI layer).

Corpus format (one dialogue per line, see ``training/validate_corpus.py``)::

    {"messages":[{"role":"user","content":"Вопрос"},
                 {"role":"assistant","content":"Краткий и точный ответ"}]}

Training details (issue #62):

* the dialogue is rendered as ChatML (``<|im_start|>role ... <|im_end|>``);
* **loss is computed on assistant tokens only** — everything the user or the
  system said is masked with ``-100``;
* if a record has no ``system`` message, ``SYSTEM_PROMPT`` is prepended;
* the corpus is validated before training (duplicates dropped, bad lines
  reported), so a broken JSONL fails fast instead of producing garbage weights.

Run on a PC/Colab GPU (not on the phone, not on CPU — it will be slow):

  pip install -r training/finetune_requirements.txt
  python -m training.finetune_qwen --data corpus.jsonl --model-dir models/qwen2.5-0.5b \
      --out qwen-nova-lora --merged-out qwen-nova-merged

Then convert to GGUF (llama.cpp repository):

  python convert_hf_to_gguf.py qwen-nova-merged --outfile nova-qwen-f16.gguf
  ./llama-quantize nova-qwen-f16.gguf nova-qwen-q4_k_m.gguf q4_k_m
  python scripts/gguf_info.py nova-qwen-q4_k_m.gguf     # size + SHA-256

No network calls happen inside this script: the base model must already be in
--model-dir (download it once with `hf download
Qwen/Qwen2.5-0.5B-Instruct --local-dir models/qwen2.5-0.5b`; the old
`huggingface-cli` entry point no longer exists in huggingface_hub >= 1.0).
"""
from __future__ import annotations

import argparse
import json
import time
from pathlib import Path

from training.validate_corpus import split_train_val, validate_file

SYSTEM_PROMPT = (
    "Ты Nova — локальный автономный помощник. Отвечай на языке пользователя, "
    "кратко и по делу."
)

IM_START = "<|im_start|>"
IM_END = "<|im_end|>"
IGNORE_INDEX = -100


class FallbackTokenizer:
    """Deterministic byte-level tokenizer used by ``--dry-run``.

    ``--dry-run`` proves that corpus -> ChatML -> assistant-only labels works
    without torch/transformers/GPU (issues #61/#62): every byte becomes one id,
    so token counts are only indicative of the real Qwen tokenizer.
    """

    def __call__(self, text: str, add_special_tokens: bool = False) -> dict:
        return {"input_ids": list(text.encode("utf-8"))}


def chat_segments(
    example: dict, system_prompt: str = SYSTEM_PROMPT
) -> list[tuple[bool, str]]:
    """Render one dialogue as ``[(is_target, text), ...]`` ChatML segments.

    ``is_target`` is True only for assistant content (including its trailing
    ``<|im_end|>`` marker) — those are the tokens the model is trained on.
    """
    messages = [dict(m) for m in example.get("messages", [])]
    if not messages:
        raise ValueError("example has no messages")
    if not any(m.get("role") == "system" for m in messages):
        messages.insert(0, {"role": "system", "content": system_prompt})

    segments: list[tuple[bool, str]] = []
    for message in messages:
        role = message["role"]
        if role not in ("system", "user", "assistant"):
            raise ValueError(f"unsupported role: {role!r}")
        content = (message.get("content") or "").strip()
        if not content:
            raise ValueError(f"empty content in {role} message")
        header = f"{IM_START}{role}\n"
        body = f"{content}{IM_END}\n"
        if role == "assistant":
            segments.append((False, header))
            segments.append((True, body))
        else:
            segments.append((False, header + body))
    return segments


def encode_example(
    example: dict, tokenizer, max_length: int = 1024, system_prompt: str = SYSTEM_PROMPT
) -> dict | None:
    """Tokenise a dialogue, masking every non-assistant token with -100.

    Returns ``None`` when truncation leaves no trainable assistant token (such
    an example teaches nothing and must be skipped, never trained as all-IC).
    """
    input_ids: list[int] = []
    labels: list[int] = []
    for is_target, text in chat_segments(example, system_prompt=system_prompt):
        ids = tokenizer(text, add_special_tokens=False)["input_ids"]
        input_ids.extend(ids)
        labels.extend(ids if is_target else [IGNORE_INDEX] * len(ids))

    input_ids = input_ids[:max_length]
    labels = labels[:max_length]
    if all(token == IGNORE_INDEX for token in labels):
        return None
    return {
        "input_ids": input_ids,
        "labels": labels,
        "attention_mask": [1] * len(input_ids),
    }


def load_dataset_records(path: Path) -> list[dict]:
    """Validate a JSONL corpus and return its de-duplicated dialogues."""
    report = validate_file(path)
    if report.errors:
        raise SystemExit(
            f"{path}: invalid corpus\n{report.summary()}\n"
            "fix the lines above (see training/validate_corpus.py) before training"
        )
    if not report.examples:
        raise SystemExit(f"{path}: no usable dialogues")
    print(
        f"{path}: {report.valid_examples} dialogues "
        f"(duplicates dropped: {report.duplicates})"
    )
    return report.examples


def dry_run(args, train_examples: list[dict], val_examples: list[dict]) -> int:
    """Validate the whole pipeline without torch: corpus -> ChatML -> labels."""
    tokenizer = FallbackTokenizer()

    def report(name: str, records: list[dict]) -> None:
        tokens = 0
        trainable = 0
        skipped = 0
        for record in records:
            encoded = encode_example(record, tokenizer, max_length=args.max_length)
            if encoded is None:
                skipped += 1
                continue
            tokens += len(encoded["input_ids"])
            trainable += sum(1 for label in encoded["labels"] if label != IGNORE_INDEX)
        print(
            f"dry-run {name}: examples={len(records)} tokens={tokens} "
            f"assistant_tokens={trainable} skipped={skipped}"
        )

    report("train", train_examples)
    report("validation", val_examples)
    print(
        "dry-run OK: corpus is valid, ChatML rendering works, loss is masked to "
        "assistant tokens only (byte-level fallback tokenizer; real Qwen counts differ)"
    )
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, required=True, help="JSONL chat corpus")
    parser.add_argument(
        "--model-dir",
        type=Path,
        required=True,
        help="local directory with Qwen2.5-0.5B-Instruct (safetensors)",
    )
    parser.add_argument("--out", type=Path, default=Path("qwen-nova-lora"))
    parser.add_argument("--merged-out", type=Path, default=Path("qwen-nova-merged"))
    parser.add_argument(
        "--metrics-out",
        type=Path,
        default=None,
        help="write training parameters, package versions, duration and eval metrics as JSON",
    )
    parser.add_argument("--epochs", type=float, default=1.0)
    parser.add_argument("--batch-size", type=int, default=4)
    parser.add_argument("--lr", type=float, default=2e-4)
    parser.add_argument("--max-length", type=int, default=1024)
    parser.add_argument("--val-ratio", type=float, default=0.1)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="validate + tokenise the corpus and print label statistics, then exit "
        "(no torch, no GPU, no weights needed)",
    )
    args = parser.parse_args(argv)

    examples = load_dataset_records(args.data)
    train_examples, val_examples = split_train_val(
        examples, val_ratio=args.val_ratio, seed=args.seed
    )
    print(f"train: {len(train_examples)} | validation: {len(val_examples)}")

    if args.dry_run:
        return dry_run(args, train_examples, val_examples)

    try:
        import torch  # noqa: F401
        from datasets import Dataset
        from peft import LoraConfig, get_peft_model
        from transformers import (
            AutoModelForCausalLM,
            AutoTokenizer,
            DataCollatorForSeq2Seq,
            Trainer,
            TrainingArguments,
        )
    except ImportError as error:  # pragma: no cover - depends on environment
        raise SystemExit(
            "Missing dependencies. Install them first: "
            "pip install -r training/finetune_requirements.txt"
        ) from error

    started_at = time.time()
    tokenizer = AutoTokenizer.from_pretrained(str(args.model_dir))
    if tokenizer.pad_token is None:
        tokenizer.pad_token = tokenizer.eos_token
    model = AutoModelForCausalLM.from_pretrained(str(args.model_dir), torch_dtype="auto")
    model.config.use_cache = False

    lora = LoraConfig(
        r=16,
        lora_alpha=32,
        lora_dropout=0.05,
        bias="none",
        task_type="CAUSAL_LM",
        target_modules=["q_proj", "k_proj", "v_proj", "o_proj"],
    )
    model = get_peft_model(model, lora)
    model.print_trainable_parameters()

    def encode_split(records: list[dict]) -> Dataset:
        rows = []
        for record in records:
            encoded = encode_example(record, tokenizer, max_length=args.max_length)
            if encoded is not None:
                rows.append(encoded)
        if not rows:
            raise SystemExit(
                "no example survived tokenisation — check --max-length and the corpus"
            )
        return Dataset.from_list(rows)

    train_dataset = encode_split(train_examples)
    eval_dataset = encode_split(val_examples) if val_examples else None
    print(f"tokenised: train {len(train_dataset)} | eval {len(eval_dataset) if eval_dataset else 0}")

    trainer = Trainer(
        model=model,
        train_dataset=train_dataset,
        eval_dataset=eval_dataset,
        data_collator=DataCollatorForSeq2Seq(
            tokenizer, padding=True, label_pad_token_id=IGNORE_INDEX
        ),
        args=TrainingArguments(
            output_dir=str(args.out),
            num_train_epochs=args.epochs,
            per_device_train_batch_size=args.batch_size,
            per_device_eval_batch_size=args.batch_size,
            learning_rate=args.lr,
            seed=args.seed,
            logging_steps=20,
            save_strategy="no",
            report_to=[],
        ),
    )
    trainer.train()
    metrics = trainer.evaluate() if eval_dataset else {}
    print("metrics:", json.dumps(metrics, ensure_ascii=False, default=str))

    model = model.merge_and_unload()
    model.save_pretrained(str(args.merged_out))
    tokenizer.save_pretrained(str(args.merged_out))
    print(f"merged checkpoint saved to {args.merged_out}")
    if args.metrics_out is not None:
        from importlib.metadata import PackageNotFoundError, version

        def package_version(name: str) -> str | None:
            try:
                return version(name)
            except PackageNotFoundError:
                return None

        report = {
            "data": str(args.data),
            "model_dir": str(args.model_dir),
            "lora_out": str(args.out),
            "merged_out": str(args.merged_out),
            "parameters": {
                "epochs": args.epochs,
                "batch_size": args.batch_size,
                "learning_rate": args.lr,
                "max_length": args.max_length,
                "val_ratio": args.val_ratio,
                "seed": args.seed,
            },
            "examples": {
                "train": len(train_dataset),
                "validation": len(eval_dataset) if eval_dataset else 0,
            },
            "metrics": metrics,
            "duration_seconds": round(time.time() - started_at, 3),
            "packages": {
                name: package_version(name)
                for name in ("torch", "transformers", "peft", "datasets")
            },
        }
        args.metrics_out.parent.mkdir(parents=True, exist_ok=True)
        args.metrics_out.write_text(
            json.dumps(report, ensure_ascii=False, indent=2, default=str) + "\n",
            encoding="utf-8",
        )
        print(f"training report saved to {args.metrics_out}")
    print(
        "next: convert to GGUF with llama.cpp "
        "(convert_hf_to_gguf.py + llama-quantize), then `python scripts/gguf_info.py "
        "<file>.gguf` and import it in Nova"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
