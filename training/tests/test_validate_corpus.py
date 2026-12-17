"""Tests for the SFT corpus validator (issue #61)."""
from __future__ import annotations

import json

import pytest

from training.validate_corpus import (
    fingerprint,
    main,
    split_train_val,
    validate_example,
    validate_file,
    write_jsonl,
)

VALID = {
    "messages": [
        {"role": "system", "content": "Ты Nova."},
        {"role": "user", "content": "Привет"},
        {"role": "assistant", "content": "Привет! Чем помочь?"},
    ]
}


def test_valid_example_is_accepted():
    example, error = validate_example(VALID)
    assert error is None
    assert [m["role"] for m in example["messages"]] == ["system", "user", "assistant"]


def test_content_is_stripped():
    example, error = validate_example(
        {
            "messages": [
                {"role": "user", "content": "  hi  "},
                {"role": "assistant", "content": "\tответ\n"},
            ]
        }
    )
    assert error is None
    assert example["messages"][0]["content"] == "hi"
    assert example["messages"][1]["content"] == "ответ"


@pytest.mark.parametrize(
    "bad",
    [
        "not an object",
        {"messages": []},
        {"messages": "nope"},
        {},
        {
            "messages": [
                {"role": "tool", "content": "x"},
                {"role": "user", "content": "y"},
                {"role": "assistant", "content": "z"},
            ]
        },
        {
            "messages": [
                {"role": "user", "content": "   "},
                {"role": "assistant", "content": "z"},
            ]
        },
        {"messages": [{"role": "user", "content": "q"}]},
        {"messages": [{"role": "assistant", "content": "a"}]},
        {"messages": ["user: q", {"role": "assistant", "content": "a"}]},
        {"messages": [{"role": "user", "content": None}, {"role": "assistant", "content": "a"}]},
    ],
)
def test_invalid_examples_are_rejected(bad):
    example, error = validate_example(bad)
    assert example is None
    assert error


def test_validate_file_drops_duplicates_and_reports_errors(tmp_path):
    path = tmp_path / "corpus.jsonl"
    lines = [
        json.dumps(VALID, ensure_ascii=False),
        json.dumps(VALID, ensure_ascii=False),  # duplicate
        "{broken json",
        json.dumps({"messages": [{"role": "user", "content": "q"}]}),  # no assistant
        "",
        json.dumps(
            {"messages": [{"role": "user", "content": "2+2"}, {"role": "assistant", "content": "4"}]},
            ensure_ascii=False,
        ),
    ]
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")

    report = validate_file(path)

    assert report.total_lines == 6
    assert report.valid_examples == 2
    assert report.duplicates == 1
    assert len(report.errors) == 3  # broken json, no assistant, empty line
    assert report.ok is False  # errors make the corpus invalid
    assert "valid examples: 2" in report.summary()


def test_validate_file_ok_when_clean(tmp_path):
    path = tmp_path / "clean.jsonl"
    path.write_text(json.dumps(VALID, ensure_ascii=False) + "\n", encoding="utf-8")

    report = validate_file(path)

    assert report.ok is True
    assert report.errors == []


def test_fingerprint_ignores_content_whitespace():
    stripped, _ = validate_example(
        {"messages": [{"role": "user", "content": " hi "}, {"role": "assistant", "content": " ok "}]}
    )
    plain = {
        "messages": [{"role": "user", "content": "hi"}, {"role": "assistant", "content": "ok"}]
    }
    assert fingerprint(stripped) == fingerprint(plain)
    assert fingerprint(stripped) != fingerprint(VALID)


def test_split_is_deterministic_and_non_overlapping():
    examples = [
        {
            "messages": [
                {"role": "user", "content": f"q{i}"},
                {"role": "assistant", "content": f"a{i}"},
            ]
        }
        for i in range(50)
    ]

    train_a, val_a = split_train_val(examples, val_ratio=0.2, seed=7)
    train_b, val_b = split_train_val(examples, val_ratio=0.2, seed=7)

    assert train_a == train_b
    assert val_a == val_b
    assert len(val_a) == 10
    assert len(train_a) == 40
    assert {fingerprint(e) for e in train_a}.isdisjoint({fingerprint(e) for e in val_a})


def test_split_keeps_single_example_in_train():
    train, val = split_train_val([{"messages": []}], val_ratio=0.5)
    assert len(train) == 1 and val == []


def test_split_rejects_bad_ratio():
    with pytest.raises(ValueError):
        split_train_val([{"messages": []}], val_ratio=1.5)


def test_write_jsonl_roundtrip(tmp_path):
    out = tmp_path / "out" / "train.jsonl"
    write_jsonl(out, [VALID])
    assert json.loads(out.read_text(encoding="utf-8").strip()) == VALID


def test_cli_returns_1_on_invalid_corpus(tmp_path, capsys):
    path = tmp_path / "bad.jsonl"
    path.write_text("not json\n", encoding="utf-8")

    assert main(["--data", str(path)]) == 1
    assert "NOT valid" in capsys.readouterr().out


def test_cli_writes_split_files(tmp_path, capsys):
    src = tmp_path / "corpus.jsonl"
    examples = [
        {
            "messages": [
                {"role": "user", "content": f"q{i}"},
                {"role": "assistant", "content": f"a{i}"},
            ]
        }
        for i in range(10)
    ]
    src.write_text("".join(json.dumps(e, ensure_ascii=False) + "\n" for e in examples), encoding="utf-8")
    train_out = tmp_path / "train.jsonl"
    val_out = tmp_path / "val.jsonl"

    code = main(
        [
            "--data", str(src),
            "--val-ratio", "0.2",
            "--train-out", str(train_out),
            "--val-out", str(val_out),
        ]
    )

    assert code == 0
    train_lines = train_out.read_text(encoding="utf-8").strip().splitlines()
    val_lines = val_out.read_text(encoding="utf-8").strip().splitlines()
    assert (len(train_lines), len(val_lines)) == (8, 2)
    assert "train: 8 | validation: 2" in capsys.readouterr().out
