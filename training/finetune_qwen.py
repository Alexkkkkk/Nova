"""Offline LoRA fine-tune of Qwen2.5-0.5B-Instruct on a local UTF-8 corpus.

This is the realistic path to a working chat in the Nova Android app:
fine-tune the same base model that ships inside the APK (Qwen2.5-0.5B),
export a merged HF checkpoint, convert it to GGUF with llama.cpp tools and
import the GGUF in Nova (Settings -> local AI layer).

Run on a PC/Colab GPU (not on the phone, not on CPU — it will be slow):

  pip install -r training/finetune_requirements.txt
  python -m training.finetune_qwen --data data.txt --out qwen-nova-lora

Then convert to GGUF (llama.cpp repository):

  python convert_hf_to_gguf.py qwen-nova-merged --outfile nova-qwen-f16.gguf
  ./llama-quantize nova-qwen-f16.gguf nova-qwen-q4_k_m.gguf q4_k_m

No network calls happen inside this script: the base model must already be in
--model-dir (download it once with `huggingface-cli download
Qwen/Qwen2.5-0.5B-Instruct --local-dir models/qwen2.5-0.5b`).
"""
from __future__ import annotations

import argparse
from pathlib import Path

SYSTEM_PROMPT = (
    "Ты Nova — локальный автономный помощник. Отвечай на языке пользователя, "
    "кратко и по делу."
)


def load_text(path: Path) -> str:
    text = path.read_text(encoding="utf-8")
    if len(text.strip()) < 200:
        raise ValueError("corpus is too small; collect at least a few pages of text")
    return text


def split_paragraphs(text: str, max_chars: int) -> list[str]:
    chunks: list[str] = []
    for paragraph in text.split("\n\n"):
        paragraph = paragraph.strip()
        if not paragraph:
            continue
        while len(paragraph) > max_chars:
            chunks.append(paragraph[:max_chars])
            paragraph = paragraph[max_chars:]
        if paragraph:
            chunks.append(paragraph)
    return chunks


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, required=True, help="local UTF-8 corpus")
    parser.add_argument("--model-dir", type=Path, required=True,
                        help="local directory with Qwen2.5-0.5B-Instruct (safetensors)")
    parser.add_argument("--out", type=Path, default=Path("qwen-nova-lora"))
    parser.add_argument("--merged-out", type=Path, default=Path("qwen-nova-merged"))
    parser.add_argument("--epochs", type=float, default=1.0)
    parser.add_argument("--batch-size", type=int, default=4)
    parser.add_argument("--lr", type=float, default=2e-4)
    parser.add_argument("--max-chars", type=int, default=1024)
    args = parser.parse_args()

    try:
        import torch  # noqa: F401
        from datasets import Dataset
        from peft import LoraConfig, get_peft_model
        from transformers import (
            AutoModelForCausalLM,
            AutoTokenizer,
            DataCollatorForLanguageModeling,
            Trainer,
            TrainingArguments,
        )
    except ImportError as error:  # pragma: no cover - depends on environment
        raise SystemExit(
            "Missing dependencies. Install them first: "
            "pip install -r training/finetune_requirements.txt"
        ) from error

    text = load_text(args.data)
    chunks = split_paragraphs(text, args.max_chars)
    print(f"training chunks: {len(chunks)}")

    tokenizer = AutoTokenizer.from_pretrained(str(args.model_dir))
    if tokenizer.pad_token is None:
        tokenizer.pad_token = tokenizer.eos_token
    model = AutoModelForCausalLM.from_pretrained(
        str(args.model_dir),
        torch_dtype="auto",
    )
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

    def tokenize(example: dict) -> dict:
        prompt = f"<|im_start|>system\n{SYSTEM_PROMPT}<|im_end|>\n<|im_start|>user\n{example['text']}<|im_end|>\n<|im_start|>assistant\n"
        return tokenizer(prompt, truncation=True, max_length=1024)

    dataset = Dataset.from_dict({"text": chunks}).map(tokenize, remove_columns=["text"])

    trainer = Trainer(
        model=model,
        train_dataset=dataset,
        data_collator=DataCollatorForLanguageModeling(tokenizer, mlm=False),
        args=TrainingArguments(
            output_dir=str(args.out),
            num_train_epochs=args.epochs,
            per_device_train_batch_size=args.batch_size,
            learning_rate=args.lr,
            logging_steps=20,
            save_strategy="no",
            report_to=[],
        ),
    )
    trainer.train()

    model = model.merge_and_unload()
    model.save_pretrained(str(args.merged_out))
    tokenizer.save_pretrained(str(args.merged_out))
    print(f"merged checkpoint saved to {args.merged_out}")
    print(
        "next: convert to GGUF with llama.cpp "
        "(convert_hf_to_gguf.py + llama-quantize) and import into Nova"
    )


if __name__ == "__main__":
    main()
