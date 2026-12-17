"""Build a license-clean SFT corpus for Nova from the repository's own docs (issue #61).

Every dialogue is derived from MIT-licensed documentation that lives in this
repository (see LICENSE), so no third-party text and no personal data is used.
The output is JSONL in the format consumed by ``training/validate_corpus.py``
and ``training/finetune_qwen.py``.

Usage::

    python scripts/build_sft_corpus.py --out corpus/nova-docs.jsonl \
        --manifest docs/sft-corpus-manifest.json

The generated JSONL is git-ignored on purpose (issue #61: the dataset lives
outside the public repository); only the generator and its provenance manifest
are committed, so the corpus is reproducible from source.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

BASE_SOURCES = [
    "README.md",
    "CONTRIBUTING.md",
    "SECURITY.md",
    "training/README.md",
    "ai-local/README.md",
]
EXTRA_GLOBS = ["docs/*.md"]

MIN_SECTION_CHARS = 160
MAX_ANSWER_CHARS = 1800
SUMMARY_SENTENCES = 3

HEADING_RE = re.compile(r"^(#{1,6})\s+(.+?)\s*$")


def strip_code_fences(text: str) -> str:
    """Drop fenced code blocks so answers read as prose, and headings inside them are ignored."""
    out: list[str] = []
    inside = False
    for line in text.splitlines():
        if line.lstrip().startswith("```"):
            inside = not inside
            continue
        if not inside:
            out.append(line)
    return "\n".join(out)


def split_sections(text: str) -> list[tuple[str, str]]:
    """Split markdown into ``(heading, body)`` pairs; headings inside code fences are skipped."""
    sections: list[tuple[str, str]] = []
    stack: list[str] = []
    buf: list[str] = []
    inside = False

    def flush() -> None:
        if not stack:
            return
        body = "\n".join(buf).strip()
        body = re.sub(r"\n{3,}", "\n\n", body)
        if len(body) >= MIN_SECTION_CHARS:
            sections.append((stack[-1], body))
        buf.clear()

    for line in text.splitlines():
        if line.lstrip().startswith("```"):
            inside = not inside
            buf.append(line)
            continue
        match = None if inside else HEADING_RE.match(line)
        if match:
            flush()
            level = len(match.group(1))
            stack = stack[: level - 1]
            stack.append(match.group(2).strip())
        else:
            buf.append(line)
    flush()
    return sections


def trim_answer(body: str, limit: int = MAX_ANSWER_CHARS) -> str:
    if len(body) <= limit:
        return body
    cut = body[:limit]
    pivot = cut.rfind("\n\n")
    if pivot > limit // 3:
        cut = cut[:pivot]
    return cut.rstrip() + " …"


def first_sentences(body: str, count: int = SUMMARY_SENTENCES) -> str:
    parts = re.split(r"(?<=[.!?])\s+", body.strip())
    picked = " ".join(parts[:count]).strip()
    return trim_answer(picked, 600)


def dialogues_for(heading: str, body: str) -> list[dict]:
    answer = trim_answer(body)
    turns = [
        {"role": "user", "content": f"Что документация Nova говорит про «{heading}»?"},
        {"role": "assistant", "content": answer},
    ]
    result = [{"messages": turns, "_section": heading}]
    summary = first_sentences(body)
    if len(summary) >= 80 and summary != answer:
        result.append(
            {
                "messages": [
                    {"role": "user", "content": f"Кратко: о чём раздел «{heading}» в документации Nova?"},
                    {"role": "assistant", "content": summary},
                ],
                "_section": heading,
            }
        )
    return result


def source_files() -> list[Path]:
    files = [ROOT / name for name in BASE_SOURCES]
    for pattern in EXTRA_GLOBS:
        files.extend(sorted(ROOT.glob(pattern)))
    return [path for path in files if path.is_file()]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=Path("corpus/nova-docs.jsonl"))
    parser.add_argument("--manifest", type=Path, default=Path("docs/sft-corpus-manifest.json"))
    args = parser.parse_args(argv)

    records: list[dict] = []
    provenance: list[dict] = []
    for path in source_files():
        raw = path.read_text(encoding="utf-8", errors="replace")
        rel = path.relative_to(ROOT).as_posix()
        provenance.append(
            {
                "source": rel,
                "sha256": hashlib.sha256(raw.encode("utf-8")).hexdigest(),
                "chars": len(raw),
            }
        )
        for heading, body in split_sections(strip_code_fences(raw)):
            for record in dialogues_for(heading, body):
                record["_source"] = rel
                records.append(record)

    if not records:
        raise SystemExit("no dialogues built — check the markdown sources")

    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("w", encoding="utf-8") as handle:
        for record in records:
            handle.write(
                json.dumps({"messages": record["messages"]}, ensure_ascii=False) + "\n"
            )

    manifest = {
        "generator": "scripts/build_sft_corpus.py",
        "corpus": args.out.as_posix(),
        "license": "MIT (repository LICENSE) — generated only from Nova's own documentation",
        "rights": "Original Nova documentation written for this repository; no third-party or personal data",
        "format": "JSONL, one dialogue per line, field 'messages'",
        "roles": ["system", "user", "assistant"],
        "dialogues": len(records),
        "sources": provenance,
        "split": "deterministic train/val via training.validate_corpus.split_train_val (val_ratio, seed)",
    }
    args.manifest.parent.mkdir(parents=True, exist_ok=True)
    args.manifest.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    sections = len({(r["_source"], r["_section"]) for r in records})
    print(f"corpus: {args.out} dialogues={len(records)} sections={sections} sources={len(provenance)}")
    print(f"manifest: {args.manifest}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
