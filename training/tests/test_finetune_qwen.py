"""Tests for the chat-pair SFT pipeline (issue #62).

These run without torch/transformers: they exercise the pure-Python parts of
``training.finetune_qwen`` — ChatML rendering and the assistant-only loss mask.
"""
from __future__ import annotations

import pytest

from training.finetune_qwen import (
    IGNORE_INDEX,
    SYSTEM_PROMPT,
    chat_segments,
    encode_example,
)

DIALOGUE = {
    "messages": [
        {"role": "user", "content": "Привет"},
        {"role": "assistant", "content": "Привет! Чем помочь?"},
    ]
}


class FakeTokenizer:
    """Character-level tokenizer: one token per character."""

    def __call__(self, text: str, add_special_tokens: bool = False):
        return {"input_ids": [ord(ch) for ch in text]}


def test_segments_mark_only_assistant_as_target():
    segments = chat_segments(DIALOGUE)

    targets = [text for is_target, text in segments if is_target]
    assert targets == ["Привет! Чем помочь?<|im_end|>\n"]
    assert all(not is_target for is_target, _ in segments[:-1])


def test_segments_are_chatml_and_add_default_system_prompt():
    segments = chat_segments(DIALOGUE)
    rendered = "".join(text for _, text in segments)

    assert rendered.startswith(f"<|im_start|>system\n{SYSTEM_PROMPT}<|im_end|>\n")
    assert "<|im_start|>user\nПривет<|im_end|>\n" in rendered
    assert "<|im_start|>assistant\nПривет! Чем помочь?<|im_end|>\n" in rendered
    assert rendered.count("<|im_start|>") == 3
    assert rendered.count("<|im_end|>") == 3


def test_explicit_system_message_is_not_duplicated():
    example = {
        "messages": [
            {"role": "system", "content": "Ты Nova."},
            {"role": "user", "content": "q"},
            {"role": "assistant", "content": "a"},
        ]
    }
    rendered = "".join(text for _, text in chat_segments(example))

    assert rendered.count("<|im_start|>system") == 1
    assert SYSTEM_PROMPT not in rendered


def test_multi_turn_keeps_every_assistant_turn_as_target():
    example = {
        "messages": [
            {"role": "user", "content": "1"},
            {"role": "assistant", "content": "один"},
            {"role": "user", "content": "2"},
            {"role": "assistant", "content": "два"},
        ]
    }
    targets = [text for is_target, text in chat_segments(example) if is_target]

    assert targets == ["один<|im_end|>\n", "два<|im_end|>\n"]


def test_unsupported_role_and_empty_content_raise():
    with pytest.raises(ValueError):
        chat_segments({"messages": [{"role": "tool", "content": "x"}]})
    with pytest.raises(ValueError):
        chat_segments(
            {
                "messages": [
                    {"role": "user", "content": "   "},
                    {"role": "assistant", "content": "a"},
                ]
            }
        )
    with pytest.raises(ValueError):
        chat_segments({"messages": []})


def test_encode_example_masks_everything_but_the_answer():
    encoded = encode_example(DIALOGUE, FakeTokenizer())

    input_ids = encoded["input_ids"]
    labels = encoded["labels"]
    assert len(input_ids) == len(labels) == len(encoded["attention_mask"])
    assert set(encoded["attention_mask"]) == {1}

    # Only the assistant body is trainable.
    trainable = "".join(chr(i) for i, lbl in zip(input_ids, labels) if lbl != IGNORE_INDEX)
    assert trainable == "Привет! Чем помочь?<|im_end|>\n"
    # Labels that are trainable equal the input tokens at those positions.
    assert all(lbl == i for i, lbl in zip(input_ids, labels) if lbl != IGNORE_INDEX)
    # And the majority of the sequence is masked (system + user part).
    assert labels.count(IGNORE_INDEX) > len(labels) // 2


def test_encode_example_returns_none_when_truncation_removes_the_answer():
    # max_length stops inside the user turn, so no assistant token survives.
    encoded = encode_example(DIALOGUE, FakeTokenizer(), max_length=20)

    assert encoded is None


def test_encode_example_truncates_to_max_length():
    example = {
        "messages": [
            {"role": "user", "content": "q"},
            {"role": "assistant", "content": "ответ " * 50},
        ]
    }
    # The full rendering (system + user + 300-char answer) is ~480 chars,
    # so 400 cuts into the assistant turn but still leaves trainable tokens.
    encoded = encode_example(example, FakeTokenizer(), max_length=400)

    assert len(encoded["input_ids"]) == 400
    assert len(encoded["labels"]) == 400
    assert any(lbl != IGNORE_INDEX for lbl in encoded["labels"])
    assert encoded["labels"].count(IGNORE_INDEX) > 0
