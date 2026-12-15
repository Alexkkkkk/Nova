"""Small, dependency-light language model for learning how a GPT-like model works.

The module is deliberately self-contained: it does not download models, call APIs,
or require a network connection. PyTorch is the only runtime dependency.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Optional, Sequence

import torch
from torch import Tensor, nn
import torch.nn.functional as F


class ByteTokenizer:
    """UTF-8 byte tokenizer with four reserved tokens.

    It is intentionally simple and reproducible. Every text can be encoded without
    an unknown-token path, which makes it useful for a first training experiment.
    """

    PAD, BOS, EOS, UNK = 0, 1, 2, 3
    vocab_size = 260

    def encode(self, text: str, *, add_bos: bool = False, add_eos: bool = False) -> list[int]:
        tokens = list(text.encode("utf-8"))
        result = [self.BOS] if add_bos else []
        result.extend(4 + token for token in tokens)
        if add_eos:
            result.append(self.EOS)
        return result

    def decode(self, tokens: Sequence[int]) -> str:
        data = bytes(token - 4 for token in tokens if 4 <= token < self.vocab_size)
        return data.decode("utf-8", errors="replace")


@dataclass
class ModelConfig:
    vocab_size: int = ByteTokenizer.vocab_size
    block_size: int = 512
    n_layer: int = 6
    n_head: int = 6
    n_embd: int = 384
    dropout: float = 0.0


class RMSNorm(nn.Module):
    def __init__(self, dim: int, eps: float = 1e-6) -> None:
        super().__init__()
        self.weight = nn.Parameter(torch.ones(dim))
        self.eps = eps

    def forward(self, x: Tensor) -> Tensor:
        return self.weight * x * torch.rsqrt(x.pow(2).mean(-1, keepdim=True) + self.eps)


def rotate_half(x: Tensor) -> Tensor:
    first, second = x.chunk(2, dim=-1)
    return torch.cat((-second, first), dim=-1)


class RotaryEmbedding(nn.Module):
    def __init__(self, dim: int, max_seq_len: int, base: float = 10_000.0) -> None:
        super().__init__()
        inv_freq = 1.0 / (base ** (torch.arange(0, dim, 2).float() / dim))
        positions = torch.arange(max_seq_len).float()
        freqs = torch.outer(positions, inv_freq)
        self.register_buffer("cos", freqs.cos().repeat_interleave(2, dim=-1), persistent=False)
        self.register_buffer("sin", freqs.sin().repeat_interleave(2, dim=-1), persistent=False)

    def forward(self, q: Tensor, k: Tensor, start: int) -> tuple[Tensor, Tensor]:
        length = q.size(-2)
        cos = self.cos[start : start + length].view(1, 1, length, -1)
        sin = self.sin[start : start + length].view(1, 1, length, -1)
        return (q * cos + rotate_half(q) * sin, k * cos + rotate_half(k) * sin)


class CausalSelfAttention(nn.Module):
    def __init__(self, config: ModelConfig) -> None:
        super().__init__()
        if config.n_embd % config.n_head != 0:
            raise ValueError("n_embd must be divisible by n_head")
        self.n_head = config.n_head
        self.head_dim = config.n_embd // config.n_head
        self.qkv = nn.Linear(config.n_embd, 3 * config.n_embd, bias=False)
        self.proj = nn.Linear(config.n_embd, config.n_embd, bias=False)
        self.rotary = RotaryEmbedding(self.head_dim, config.block_size)
        self.dropout = config.dropout
        mask = torch.tril(torch.ones(config.block_size, config.block_size, dtype=torch.bool))
        self.register_buffer("mask", mask.view(1, 1, config.block_size, config.block_size), persistent=False)

    def forward(
        self,
        x: Tensor,
        past: Optional[tuple[Tensor, Tensor]] = None,
    ) -> tuple[Tensor, tuple[Tensor, Tensor]]:
        batch, length, channels = x.shape
        q, k, v = self.qkv(x).split(channels, dim=-1)
        shape = (batch, length, self.n_head, self.head_dim)
        q = q.view(shape).transpose(1, 2)
        k = k.view(shape).transpose(1, 2)
        v = v.view(shape).transpose(1, 2)
        past_length = 0 if past is None else past[0].size(-2)
        q, k = self.rotary(q, k, past_length)
        if past is not None:
            k = torch.cat((past[0], k), dim=-2)
            v = torch.cat((past[1], v), dim=-2)
        present = (k, v)
        scores = q @ k.transpose(-2, -1) / (self.head_dim ** 0.5)
        if past is None:
            scores = scores.masked_fill(~self.mask[:, :, :length, :length], torch.finfo(scores.dtype).min)
        else:
            query_positions = torch.arange(past_length, past_length + length, device=x.device)
            key_positions = torch.arange(k.size(-2), device=x.device)
            allowed = key_positions.unsqueeze(0) <= query_positions.unsqueeze(1)
            scores = scores.masked_fill(~allowed.view(1, 1, length, -1), torch.finfo(scores.dtype).min)
        weights = F.softmax(scores, dim=-1)
        weights = F.dropout(weights, p=self.dropout, training=self.training)
        output = (weights @ v).transpose(1, 2).contiguous().view(batch, length, channels)
        return self.proj(output), present


class SwiGLU(nn.Module):
    def __init__(self, dim: int) -> None:
        super().__init__()
        hidden = int(8 * dim / 3)
        hidden = (hidden + 63) // 64 * 64
        self.gate = nn.Linear(dim, hidden, bias=False)
        self.value = nn.Linear(dim, hidden, bias=False)
        self.proj = nn.Linear(hidden, dim, bias=False)

    def forward(self, x: Tensor) -> Tensor:
        return self.proj(F.silu(self.gate(x)) * self.value(x))


class TransformerBlock(nn.Module):
    def __init__(self, config: ModelConfig) -> None:
        super().__init__()
        self.norm1 = RMSNorm(config.n_embd)
        self.attn = CausalSelfAttention(config)
        self.norm2 = RMSNorm(config.n_embd)
        self.ffn = SwiGLU(config.n_embd)

    def forward(self, x: Tensor, past: Optional[tuple[Tensor, Tensor]] = None):
        attention, present = self.attn(self.norm1(x), past)
        x = x + attention
        return x + self.ffn(self.norm2(x)), present


class NovaLanguageModel(nn.Module):
    def __init__(self, config: ModelConfig = ModelConfig()) -> None:
        super().__init__()
        self.config = config
        self.token_embedding = nn.Embedding(config.vocab_size, config.n_embd)
        self.blocks = nn.ModuleList(TransformerBlock(config) for _ in range(config.n_layer))
        self.norm = RMSNorm(config.n_embd)
        self.lm_head = nn.Linear(config.n_embd, config.vocab_size, bias=False)
        self.lm_head.weight = self.token_embedding.weight
        self.apply(self._init_weights)

    @staticmethod
    def _init_weights(module: nn.Module) -> None:
        if isinstance(module, nn.Linear):
            nn.init.normal_(module.weight, mean=0.0, std=0.02)
            if module.bias is not None:
                nn.init.zeros_(module.bias)
        elif isinstance(module, nn.Embedding):
            nn.init.normal_(module.weight, mean=0.0, std=0.02)

    def forward(
        self,
        tokens: Tensor,
        targets: Optional[Tensor] = None,
        past_key_values: Optional[list[tuple[Tensor, Tensor]]] = None,
    ) -> tuple[Tensor, Optional[Tensor], list[tuple[Tensor, Tensor]]]:
        if tokens.size(1) > self.config.block_size:
            raise ValueError(f"sequence is longer than block_size={self.config.block_size}")
        x = self.token_embedding(tokens)
        presents: list[tuple[Tensor, Tensor]] = []
        for index, block in enumerate(self.blocks):
            past = None if past_key_values is None else past_key_values[index]
            x, present = block(x, past)
            presents.append(present)
        logits = self.lm_head(self.norm(x))
        loss = None
        if targets is not None:
            loss = F.cross_entropy(logits.reshape(-1, logits.size(-1)), targets.reshape(-1))
        return logits, loss, presents

    @torch.no_grad()
    def generate(self, tokens: Tensor, max_new_tokens: int, temperature: float = 0.8, top_k: int = 40) -> Tensor:
        self.eval()
        tokens = tokens[:, -self.config.block_size :]
        past: Optional[list[tuple[Tensor, Tensor]]] = None
        for _ in range(max_new_tokens):
            if past is None:
                logits, _, past = self(tokens)
            elif past[0][0].size(-2) + 1 > self.config.block_size:
                # KV-cache заполнил контекстное окно: пересчитываем последние
                # block_size токенов без кэша вместо выхода за пределы
                # таблицы поворотов RoPE (раньше это приводило к падению).
                logits, _, past = self(tokens[:, -self.config.block_size :])
            else:
                logits, _, past = self(tokens[:, -1:], past_key_values=past)
            logits = logits[:, -1, :] / max(temperature, 1e-5)
            if top_k > 0:
                values, _ = torch.topk(logits, min(top_k, logits.size(-1)))
                logits[logits < values[:, [-1]]] = -torch.inf
            next_token = torch.multinomial(F.softmax(logits, dim=-1), num_samples=1)
            tokens = torch.cat((tokens, next_token), dim=1)
        return tokens
