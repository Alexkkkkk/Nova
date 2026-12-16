"""Build a UTF-8 training corpus from the repository's own documentation.

Usage::

    python scripts/build_corpus.py --out data.txt --limit-chars 200000
"""
from __future__ import annotations

import argparse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

BASE_FILES = [
    "README.md",
    "CONTRIBUTING.md",
    "SECURITY.md",
    "training/README.md",
    "training/proteus/README.md",
]
EXTRA_GLOBS = ["docs/*.md"]


def collect(limit_chars: int) -> str:
    parts: list[str] = []
    seen: set[Path] = set()

    def add(path: Path) -> None:
        if path in seen or not path.is_file():
            return
        seen.add(path)
        text = path.read_text(encoding="utf-8", errors="replace").strip()
        if text:
            parts.append(text)

    for name in BASE_FILES:
        add(ROOT / name)
    for pattern in EXTRA_GLOBS:
        for path in sorted(ROOT.glob(pattern)):
            add(path)

    if not parts:
        raise SystemExit("no documentation found to build a corpus from")

    corpus = "\n\n".join(parts)
    if len(corpus) > limit_chars:
        # Cut on a paragraph boundary so no sample ends mid-sentence.
        corpus = corpus[:limit_chars].rsplit("\n\n", 1)[0]
    return corpus.rstrip() + "\n"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=Path("data.txt"))
    parser.add_argument("--limit-chars", type=int, default=200_000)
    args = parser.parse_args()

    corpus = collect(args.limit_chars)
    args.out.write_text(corpus, encoding="utf-8")
    paragraphs = [p for p in corpus.split("\n\n") if p.strip()]
    words = len(corpus.split())
    print(f"corpus: {args.out} chars={len(corpus):,} words={words:,} paragraphs={len(paragraphs):,}")
    if len(corpus) < 4000:
        raise SystemExit("corpus is too small for training; add more text")


if __name__ == "__main__":
    main()
