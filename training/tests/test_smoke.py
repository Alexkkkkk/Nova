"""Smoke test for Nova's actual Python training package."""

import pytest

# P1-5: smoke-тест должен собираться без PyTorch (training.nova_lm импортирует
# torch на уровне модуля); без него тест пропускается, а не ломает collection.
torch = pytest.importorskip("torch", reason="training package requires PyTorch")

from training.nova_lm import ByteTokenizer  # noqa: E402


def test_byte_tokenizer_smoke():
    tokenizer = ByteTokenizer()
    text = "Nova is running!"

    assert tokenizer.decode(tokenizer.encode(text)) == text
