"""Smoke test for Nova's actual Python training package."""

from training.nova_lm import ByteTokenizer


def test_byte_tokenizer_smoke():
    tokenizer = ByteTokenizer()
    text = "Nova is running!"

    assert tokenizer.decode(tokenizer.encode(text)) == text
