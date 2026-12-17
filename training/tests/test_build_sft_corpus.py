"""Tests for the license-clean SFT corpus generator (issue #61)."""
from __future__ import annotations

import json
import re
from pathlib import Path

from scripts import build_sft_corpus as builder
from training.validate_corpus import split_train_val, validate_file


def _build(tmp_path: Path) -> tuple[Path, Path]:
    out = tmp_path / "corpus.jsonl"
    manifest = tmp_path / "manifest.json"
    assert builder.main(["--out", str(out), "--manifest", str(manifest)]) == 0
    return out, manifest


def test_corpus_is_valid_jsonl_with_user_and_assistant(tmp_path):
    out, _ = _build(tmp_path)
    report = validate_file(out)
    assert report.errors == []
    assert report.duplicates == 0
    assert report.valid_examples >= 50

    lines = out.read_text(encoding="utf-8").splitlines()
    assert len(lines) == report.total_lines == report.valid_examples
    for line in lines:
        record = json.loads(line)
        assert set(record) == {"messages"}, record.keys()
        roles = [message["role"] for message in record["messages"]]
        assert roles == ["user", "assistant"]
        assert all(message["content"].strip() for message in record["messages"])


def test_corpus_has_no_code_fences_and_no_secrets(tmp_path):
    out, _ = _build(tmp_path)
    text = out.read_text(encoding="utf-8")
    assert "```" not in text
    # No real credentials must leak into the corpus. Docs legitimately mention the
    # *pattern* (e.g. "scan ghp_*"), so match full token shapes, not bare prefixes.
    assert not re.search(r"ghp_[A-Za-z0-9]{20,}", text)
    assert not re.search(r"github_pat_[A-Za-z0-9_]{20,}", text)
    assert not re.search(r"sk-[A-Za-z0-9]{20,}", text)
    assert "BEGIN RSA PRIVATE KEY" not in text
    assert "BEGIN OPENSSH PRIVATE KEY" not in text


def test_manifest_records_rights_count_and_split(tmp_path):
    out, manifest_path = _build(tmp_path)
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    report = validate_file(out)
    assert manifest["dialogues"] == report.valid_examples
    assert "MIT" in manifest["license"]
    assert manifest["rights"]
    assert manifest["sources"], "provenance must list every source file"
    for source in manifest["sources"]:
        assert len(source["sha256"]) == 64
        assert source["chars"] > 0
    train, val = split_train_val(report.examples, val_ratio=0.1, seed=42)
    assert len(train) + len(val) == report.valid_examples
    assert val, "validation split must not be empty"


def test_committed_manifest_matches_current_sources(tmp_path):
    """The provenance manifest must be regenerated when documentation changes."""
    generated_out = tmp_path / "corpus.jsonl"
    generated_manifest = tmp_path / "manifest.json"
    assert builder.main(
        ["--out", str(generated_out), "--manifest", str(generated_manifest)]
    ) == 0

    committed = json.loads(
        (builder.ROOT / "docs/sft-corpus-manifest.json").read_text(encoding="utf-8")
    )
    generated = json.loads(generated_manifest.read_text(encoding="utf-8"))
    assert committed["dialogues"] == generated["dialogues"]
    assert committed["sources"] == generated["sources"]
    assert committed["license"] == generated["license"]
    assert committed["rights"] == generated["rights"]
    assert committed["format"] == generated["format"]
    assert committed["roles"] == generated["roles"]
    assert committed["split"] == generated["split"]


def test_split_sections_skips_headings_inside_code_fences():
    text = "# Top\n\nintro paragraph\n\n```bash\n# not a heading\n```\n\n## Sub\n\n" + "x" * 200
    sections = builder.split_sections(text)
    headings = [heading for heading, _ in sections]
    assert "not a heading" not in headings
    assert "Sub" in headings


def test_dialogues_are_deterministic(tmp_path):
    first, _ = _build(tmp_path)
    second = tmp_path / "second.jsonl"
    builder.main(["--out", str(second), "--manifest", str(tmp_path / "m2.json")])
    assert first.read_text(encoding="utf-8") == second.read_text(encoding="utf-8")
