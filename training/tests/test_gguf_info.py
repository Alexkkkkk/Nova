"""Tests for scripts/gguf_info.py — the GGUF header reader (issue #63)."""
from __future__ import annotations

import json
import struct

import pytest

from scripts.gguf_info import GGUFError, format_report, main, parse_gguf

STRING = 8
UINT32 = 4
ARRAY = 9


def _string(value: str) -> bytes:
    raw = value.encode("utf-8")
    return struct.pack("<Q", len(raw)) + raw


def build_gguf(
    *,
    version: int = 3,
    metadata: dict | None = None,
    tensors: list[tuple[str, list[int], int, int]] | None = None,
    payload_bytes: int | None = None,
    alignment: int = 32,
) -> bytes:
    """Assemble a minimal GGUF file in memory.

    *tensors* entries are ``(name, dims, ggml_type, byte_size)``.
    """
    metadata = metadata or {}
    tensors = tensors or []
    out = bytearray()
    out += b"GGUF"
    out += struct.pack("<I", version)
    out += struct.pack("<Q", len(tensors))
    out += struct.pack("<Q", len(metadata) + 1)  # +1 for general.alignment

    for key, (value_type, value) in metadata.items():
        out += _string(key)
        out += struct.pack("<I", value_type)
        if value_type == STRING:
            out += _string(value)
        elif value_type == UINT32:
            out += struct.pack("<I", value)
        elif value_type == ARRAY:
            item_type, items = value
            out += struct.pack("<I", item_type)
            out += struct.pack("<Q", len(items))
            for item in items:
                out += _string(item) if item_type == STRING else struct.pack("<I", item)
        else:  # pragma: no cover - not used by the tests
            raise AssertionError(value_type)

    out += _string("general.alignment")
    out += struct.pack("<I", UINT32)
    out += struct.pack("<I", alignment)

    offset = 0
    for name, dims, ggml_type, byte_size in tensors:
        out += _string(name)
        out += struct.pack("<I", len(dims))
        for dim in dims:
            out += struct.pack("<Q", dim)
        out += struct.pack("<I", ggml_type)
        out += struct.pack("<Q", offset)
        offset += byte_size

    padding = (-len(out)) % alignment
    out += b"\x00" * padding
    total = payload_bytes if payload_bytes is not None else offset
    out += b"\x00" * total
    return bytes(out)


BASE_META = {
    "general.architecture": (STRING, "qwen2"),
    "general.name": (STRING, "nova-qwen-q4_k_m"),
    "general.file_type": (UINT32, 15),
    "qwen2.context_length": (UINT32, 32768),
    "tokenizer.ggml.tokens": (ARRAY, (STRING, ["<unk>", "<s>", "</s>"])),
}
# one Q4_K tensor: 64x64 = 4096 elements -> 16 blocks of 144 bytes = 2304
BASE_TENSORS = [("blk.0.attn_q.weight", [64, 64], 12, 2304)]


def test_parse_reads_metadata_and_tensors(tmp_path):
    path = tmp_path / "nova.gguf"
    path.write_bytes(build_gguf(metadata=BASE_META, tensors=BASE_TENSORS))

    info = parse_gguf(path)

    assert info["version"] == 3
    assert info["architecture"] == "qwen2"
    assert info["name"] == "nova-qwen-q4_k_m"
    assert info["quantization"] == "MOSTLY_Q4_K_M"
    assert info["context_length"] == 32768
    assert info["tensor_count"] == 1
    assert info["tensors"][0]["ggml_type_name"] == "Q4_K"
    assert info["tensors"][0]["n_elements"] == 4096
    assert info["tensors"][0]["bytes"] == 2304
    assert info["truncated"] is False
    assert info["metadata"]["tokenizer.ggml.tokens"] == ["<unk>", "<s>", "</s>"]
    assert len(info["sha256"]) == 64
    assert info["size_bytes"] == path.stat().st_size


def test_truncated_file_is_flagged(tmp_path):
    path = tmp_path / "cut.gguf"
    path.write_bytes(
        build_gguf(metadata=BASE_META, tensors=BASE_TENSORS, payload_bytes=100)
    )

    info = parse_gguf(path)

    assert info["truncated"] is True
    assert info["tensor_bytes"] == 2304
    assert info["tensor_data_available"] == 100


@pytest.mark.parametrize(
    "payload",
    [b"", b"GGUF", b"NOPE" + b"\x00" * 64, b"GGUF" + struct.pack("<I", 9) + b"\x00" * 32],
)
def test_bad_containers_raise(tmp_path, payload):
    path = tmp_path / "bad.gguf"
    path.write_bytes(payload)
    with pytest.raises(GGUFError):
        parse_gguf(path)


def test_gguf_v2_is_supported(tmp_path):
    path = tmp_path / "v2.gguf"
    path.write_bytes(build_gguf(version=2, metadata=BASE_META, tensors=BASE_TENSORS))
    assert parse_gguf(path)["version"] == 2


def test_unknown_quantization_is_reported(tmp_path):
    meta = dict(BASE_META)
    meta["general.file_type"] = (UINT32, 999)
    path = tmp_path / "weird.gguf"
    path.write_bytes(build_gguf(metadata=meta, tensors=BASE_TENSORS))

    info = parse_gguf(path)

    assert info["quantization"] == "FILE_TYPE_999"


def test_report_contains_hash_size_and_quantization(tmp_path):
    path = tmp_path / "nova.gguf"
    path.write_bytes(build_gguf(metadata=BASE_META, tensors=BASE_TENSORS))

    text = format_report(parse_gguf(path))

    assert "sha256:" in text
    assert "MOSTLY_Q4_K_M" in text
    assert "context length:  32768" in text
    assert "truncated:       no" in text
    assert "Q4_K: 1" in text


def test_cli_json_output(tmp_path, capsys):
    path = tmp_path / "nova.gguf"
    path.write_bytes(build_gguf(metadata=BASE_META, tensors=BASE_TENSORS))

    code = main([str(path), "--json"])

    assert code == 0
    payload = json.loads(capsys.readouterr().out)
    assert payload["sha256"] and payload["quantization"] == "MOSTLY_Q4_K_M"


def test_cli_returns_1_for_truncated(tmp_path, capsys):
    path = tmp_path / "cut.gguf"
    path.write_bytes(build_gguf(metadata=BASE_META, tensors=BASE_TENSORS, payload_bytes=8))

    assert main([str(path)]) == 1
    assert "truncated:       YES" in capsys.readouterr().out


def test_cli_returns_1_for_missing_file(tmp_path, capsys):
    assert main([str(tmp_path / "nope.gguf")]) == 1
    assert "cannot read" in capsys.readouterr().err
