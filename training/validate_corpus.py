"""Validate a Nova SFT corpus in JSONL chat format (issue #61).

Every line is one dialogue::

    {"messages":[{"role":"user","content":"..."},
                 {"role":"assistant","content":"..."}]}

Rules enforced by :func:`validate_example`:

* the object is a JSON dict with a non-empty ``messages`` list;
* every message has ``role`` in ``system|user|assistant`` and a non-empty
  string ``content``;
* at least one ``user`` message and at least one ``assistant`` message exist.

:func:`validate_file` additionally drops duplicates (by a normalised
fingerprint of the whole dialogue), and :func:`split_train_val` produces a
deterministic split so the same corpus always yields the same validation set.

The module is pure Python (no third-party imports) so it can run anywhere.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import random
from dataclasses import dataclass, field
from pathlib import Path

ALLOWED_ROLES = ("system", "user", "assistant")


@dataclass
class ValidationReport:
    """Result of validating one JSONL file."""

    path: str = ""
    total_lines: int = 0
    valid_examples: int = 0
    duplicates: int = 0
    errors: list[str] = field(default_factory=list)
    examples: list[dict] = field(default_factory=list)

    @property
    def ok(self) -> bool:
        return not self.errors and self.valid_examples > 0

    def summary(self) -> str:
        lines = [
            f"file: {self.path}",
            f"lines: {self.total_lines}",
            f"valid examples: {self.valid_examples}",
            f"duplicates dropped: {self.duplicates}",
            f"errors: {len(self.errors)}",
        ]
        lines.extend(f"  line {err}" for err in self.errors[:20])
        if len(self.errors) > 20:
            lines.append(f"  ... and {len(self.errors) - 20} more")
        return "\n".join(lines)


def _message_error(position: int, message: object) -> str | None:
    if not isinstance(message, dict):
        return f"message {position}: not an object"
    role = message.get("role")
    if role not in ALLOWED_ROLES:
        return f"message {position}: role {role!r} is not one of {ALLOWED_ROLES}"
    content = message.get("content")
    if not isinstance(content, str) or not content.strip():
        return f"message {position}: empty or non-string content"
    return None


def validate_example(obj: object) -> tuple[dict | None, str | None]:
    """Return ``(normalised_example, None)`` or ``(None, error_message)``."""
    if not isinstance(obj, dict):
        return None, "line is not a JSON object"
    messages = obj.get("messages")
    if not isinstance(messages, list) or not messages:
        return None, "missing non-empty 'messages' list"

    normalised: list[dict] = []
    for position, message in enumerate(messages):
        err = _message_error(position, message)
        if err:
            return None, err
        normalised.append(
            {"role": message["role"], "content": message["content"].strip()}
        )

    roles = {m["role"] for m in normalised}
    if "user" not in roles:
        return None, "dialogue has no 'user' message"
    if "assistant" not in roles:
        return None, "dialogue has no target 'assistant' message"
    return {"messages": normalised}, None


def fingerprint(example: dict) -> str:
    """Stable hash of a dialogue, used to drop duplicates."""
    payload = json.dumps(example["messages"], ensure_ascii=False, sort_keys=True)
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def validate_file(path: Path) -> ValidationReport:
    """Read *path* line by line and keep the valid, de-duplicated dialogues."""
    report = ValidationReport(path=str(path))
    seen: set[str] = set()

    with path.open("r", encoding="utf-8") as handle:
        for lineno, raw in enumerate(handle, start=1):
            report.total_lines += 1
            if not raw.strip():
                report.errors.append(f"{lineno}: empty line")
                continue
            try:
                obj = json.loads(raw)
            except json.JSONDecodeError as exc:
                report.errors.append(f"{lineno}: invalid JSON ({exc.msg})")
                continue
            example, err = validate_example(obj)
            if err:
                report.errors.append(f"{lineno}: {err}")
                continue
            key = fingerprint(example)
            if key in seen:
                report.duplicates += 1
                continue
            seen.add(key)
            report.examples.append(example)

    report.valid_examples = len(report.examples)
    return report


def split_train_val(
    examples: list[dict], val_ratio: float = 0.1, seed: int = 42
) -> tuple[list[dict], list[dict]]:
    """Deterministic shuffle + split, keeping at least one validation example."""
    if not examples:
        return [], []
    if not 0.0 < val_ratio < 1.0:
        raise ValueError("val_ratio must be between 0 and 1")
    shuffled = list(examples)
    random.Random(seed).shuffle(shuffled)
    val_size = max(1, int(round(len(shuffled) * val_ratio)))
    val_size = min(val_size, len(shuffled) - 1) if len(shuffled) > 1 else 0
    return shuffled[val_size:], shuffled[:val_size]


def write_jsonl(path: Path, examples: list[dict]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8") as handle:
        for example in examples:
            handle.write(json.dumps(example, ensure_ascii=False) + "\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, required=True, help="JSONL corpus")
    parser.add_argument("--val-ratio", type=float, default=0.1)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--train-out", type=Path, default=None)
    parser.add_argument("--val-out", type=Path, default=None)
    args = parser.parse_args(argv)

    report = validate_file(args.data)
    print(report.summary())
    if report.errors:
        print("corpus is NOT valid: fix the reported lines", flush=True)
        return 1

    train, val = split_train_val(report.examples, args.val_ratio, args.seed)
    print(f"train: {len(train)} | validation: {len(val)}")
    if args.train_out:
        write_jsonl(args.train_out, train)
    if args.val_out:
        write_jsonl(args.val_out, val)
    return 0


if __name__ == "__main__":  # pragma: no cover
    raise SystemExit(main())
