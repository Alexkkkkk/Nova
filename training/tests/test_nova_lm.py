"""Fast CPU tests for the educational Nova model and training helpers."""

import pytest

torch = pytest.importorskip("torch")

from training.nova_lm import ByteTokenizer, ModelConfig, NovaLanguageModel
from training.train import batch


def test_byte_tokenizer_round_trips_unicode_and_ignores_reserved_tokens():
    tokenizer = ByteTokenizer()
    text = "Nova — привет 🌌"
    encoded = tokenizer.encode(text, add_bos=True, add_eos=True)

    assert encoded[0] == tokenizer.BOS
    assert encoded[-1] == tokenizer.EOS
    assert tokenizer.decode(encoded) == text
    assert tokenizer.decode([tokenizer.PAD, tokenizer.UNK, *encoded]) == text


def test_incremental_kv_cache_matches_full_causal_forward():
    torch.manual_seed(19)
    model = NovaLanguageModel(
        ModelConfig(block_size=8, n_layer=2, n_head=2, n_embd=8, dropout=0.0)
    ).eval()
    tokens = torch.randint(0, ByteTokenizer.vocab_size, (2, 5))

    full_logits, _, _ = model(tokens)
    past = None
    incremental_logits = []
    for position in range(tokens.shape[1]):
        logits, _, past = model(
            tokens[:, position : position + 1], past_key_values=past
        )
        incremental_logits.append(logits)

    torch.testing.assert_close(
        torch.cat(incremental_logits, dim=1), full_logits, rtol=1e-5, atol=1e-6
    )
    assert len(past) == model.config.n_layer
    assert all(key.shape[-2] == tokens.shape[1] for key, _ in past)


def test_batch_supports_the_smallest_valid_training_window():
    tokens = torch.arange(5, dtype=torch.long)

    x, y = batch(tokens, batch_size=3, block_size=4, device=torch.device("cpu"))

    assert x.shape == y.shape == (3, 4)
    assert torch.equal(x, torch.tensor([[0, 1, 2, 3]]).expand(3, -1))
    assert torch.equal(y, torch.tensor([[1, 2, 3, 4]]).expand(3, -1))


def test_batch_rejects_invalid_or_too_short_windows():
    with pytest.raises(ValueError, match="one-dimensional"):
        batch(torch.zeros(2, 4, dtype=torch.long), 1, 2, torch.device("cpu"))
    with pytest.raises(ValueError, match=r"at least block_size \+ 1 tokens"):
        batch(torch.arange(4), 1, 4, torch.device("cpu"))
