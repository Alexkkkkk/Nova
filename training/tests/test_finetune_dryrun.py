"""--dry-run must validate and tokenise a corpus without torch or a GPU (issue #62)."""
from __future__ import annotations

import json
from pathlib import Path

import pytest

from training import finetune_qwen as ft


def _write_corpus(path: Path, count: int = 4) -> Path:
    with path.open("w", encoding="utf-8") as handle:
        for index in range(count):
            handle.write(
                json.dumps(
                    {
                        "messages": [
                            {"role": "user", "content": f"Вопрос номер {index}"},
                            {"role": "assistant", "content": f"Ответ номер {index}"},
                        ]
                    },
                    ensure_ascii=False,
                )
                + "\n"
            )
    return path


def test_dry_run_pipeline(tmp_path, capsys):
    data = _write_corpus(tmp_path / "corpus.jsonl")
    code = ft.main(["--data", str(data), "--model-dir", str(tmp_path / "model"), "--dry-run"])
    out = capsys.readouterr().out
    assert code == 0
    assert "dry-run OK" in out
    assert "assistant_tokens=" in out
    assert "train:" in out and "validation:" in out


def test_dry_run_rejects_broken_corpus(tmp_path):
    data = tmp_path / "broken.jsonl"
    data.write_text('{"messages":[{"role":"user","content":"без ответа"}]}\n', encoding="utf-8")
    with pytest.raises(SystemExit):
        ft.main(["--data", str(data), "--model-dir", str(tmp_path / "model"), "--dry-run"])


def test_assistant_only_labels_are_masked():
    tokenizer = ft.FallbackTokenizer()
    encoded = ft.encode_example(
        {"messages": [{"role": "user", "content": "привет"}, {"role": "assistant", "content": "здравствуй"}]},
        tokenizer,
        max_length=512,
    )
    assert encoded is not None
    assert len(encoded["input_ids"]) == len(encoded["labels"])
    assert ft.IGNORE_INDEX in encoded["labels"], "user/system tokens must be masked"
    assert any(label != ft.IGNORE_INDEX for label in encoded["labels"])
