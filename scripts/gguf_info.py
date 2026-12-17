"""Read a GGUF file and report what is inside it (issue #63 checklist).

The GGUF header is plain binary metadata, so this script needs no llama.cpp
build and no Python packages: it reads the magic, version, tensor count and
every metadata key/value pair, then walks the tensor table to confirm the
file is not truncated. It prints:

* file size in bytes and MiB, plus SHA-256 (record it in the release notes);
* architecture / model name / quantization / context length;
* tensor count and a per-tensor byte check against the file size.

Usage::

    python scripts/gguf_info.py nova-qwen-q4_k_m.gguf
    python scripts/gguf_info.py nova-qwen-q4_k_m.gguf --json

Exit code 0 means the file parsed completely; 1 means it is unreadable,
truncated or has a corrupted tensor table.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import struct
import sys
from pathlib import Path

GGUF_MAGIC = b"GGUF"
SUPPORTED_VERSIONS = (2, 3)
GGUF_DEFAULT_ALIGNMENT = 32

# GGUF metadata value types (gguf.h)
SCALAR_FORMATS = {
    0: ("<B", 1),   # UINT8
    1: ("<b", 1),   # INT8
    2: ("<H", 2),   # UINT16
    3: ("<h", 2),   # INT16
    4: ("<I", 4),   # UINT32
    5: ("<i", 4),   # INT32
    6: ("<f", 4),   # FLOAT32
    7: ("<?", 1),   # BOOL
    10: ("<Q", 8),  # UINT64
    11: ("<q", 8),  # INT64
    12: ("<d", 8),  # FLOAT64
}
TYPE_STRING = 8
TYPE_ARRAY = 9

# llama_ftype -> human readable quantization (llama.cpp ggml.h)
FILE_TYPES = {
    0: "ALL_F32",
    1: "MOSTLY_F16",
    2: "MOSTLY_Q4_0",
    3: "MOSTLY_Q4_1",
    7: "MOSTLY_Q8_0",
    8: "MOSTLY_Q5_0",
    9: "MOSTLY_Q5_1",
    10: "MOSTLY_Q2_K",
    11: "MOSTLY_Q3_K_S",
    12: "MOSTLY_Q3_K_M",
    13: "MOSTLY_Q3_K_L",
    14: "MOSTLY_Q4_K_S",
    15: "MOSTLY_Q4_K_M",
    16: "MOSTLY_Q5_K_S",
    17: "MOSTLY_Q5_K_M",
    18: "MOSTLY_Q6_K",
    19: "MOSTLY_IQ2_XXS",
    20: "MOSTLY_IQ2_XS",
    21: "MOSTLY_IQ3_XXS",
    22: "MOSTLY_IQ1_S",
    23: "MOSTLY_IQ4_NL",
    24: "MOSTLY_IQ3_S",
    25: "MOSTLY_IQ3_M",
    26: "MOSTLY_IQ2_S",
    27: "MOSTLY_IQ2_M",
    28: "MOSTLY_IQ4_XS",
    29: "MOSTLY_IQ1_M",
    30: "MOSTLY_BF16",
    31: "MOSTLY_Q4_0_4_4",
    32: "MOSTLY_Q4_0_4_8",
    33: "MOSTLY_Q4_0_8_8",
    34: "MOSTLY_Q4_0_16_16",
    35: "MOSTLY_Q4_0_32_32",
    36: "MOSTLY_Q4_0_64_64",
}

# ggml_type -> (name, block_size, bytes_per_block)
GGML_TYPES = {
    0: ("F32", 1, 4),
    1: ("F16", 1, 2),
    2: ("Q4_0", 32, 18),
    3: ("Q4_1", 32, 20),
    6: ("Q5_0", 32, 22),
    7: ("Q5_1", 32, 24),
    8: ("Q8_0", 32, 34),
    9: ("Q8_1", 32, 36),
    10: ("Q2_K", 256, 84),
    11: ("Q3_K", 256, 110),
    12: ("Q4_K", 256, 144),
    13: ("Q5_K", 256, 176),
    14: ("Q6_K", 256, 210),
    15: ("Q8_K", 256, 292),
    16: ("IQ2_XXS", 256, 66),
    17: ("IQ2_XS", 256, 74),
    18: ("IQ3_XXS", 256, 98),
    19: ("IQ1_S", 256, 50),
    20: ("IQ4_NL", 32, 18),
    21: ("IQ3_S", 256, 110),
    22: ("IQ2_S", 256, 82),
    23: ("IQ4_XS", 256, 136),
    24: ("I8", 1, 1),
    25: ("I16", 1, 2),
    26: ("I32", 1, 4),
    27: ("I64", 1, 8),
    28: ("F64", 1, 8),
    29: ("IQ1_M", 256, 56),
    30: ("BF16", 1, 2),
}


class GGUFError(Exception):
    """Raised when the file is not a readable GGUF container."""


class Reader:
    def __init__(self, data: bytes) -> None:
        self.data = data
        self.pos = 0

    def take(self, size: int) -> bytes:
        end = self.pos + size
        if end > len(self.data):
            raise GGUFError(
                f"unexpected end of file at offset {self.pos} (wanted {size} bytes)"
            )
        chunk = self.data[self.pos:end]
        self.pos = end
        return chunk

    def unpack(self, fmt: str) -> object:
        size = struct.calcsize(fmt)
        return struct.unpack(fmt, self.take(size))[0]

    def string(self) -> str:
        length = self.unpack("<Q")
        return self.take(length).decode("utf-8", errors="replace")

    def value(self, value_type: int):
        if value_type in SCALAR_FORMATS:
            fmt, _size = SCALAR_FORMATS[value_type]
            return self.unpack(fmt)
        if value_type == TYPE_STRING:
            return self.string()
        if value_type == TYPE_ARRAY:
            item_type = self.unpack("<I")
            count = self.unpack("<Q")
            if count > 10_000_000:
                raise GGUFError(f"array too large: {count} items")
            return [self.value(item_type) for _ in range(count)]
        raise GGUFError(f"unknown metadata value type {value_type}")


def _tensor_info(reader: Reader) -> dict:
    name = reader.string()
    n_dims = reader.unpack("<I")
    dims = [reader.unpack("<Q") for _ in range(n_dims)]
    ggml_type = reader.unpack("<I")
    offset = reader.unpack("<Q")
    return {
        "name": name,
        "dims": dims,
        "ggml_type": ggml_type,
        "ggml_type_name": GGML_TYPES.get(ggml_type, (f"UNKNOWN_{ggml_type}", 0, 0))[0],
        "offset": offset,
    }


def _tensor_bytes(tensor: dict) -> int:
    ggml_type = tensor["ggml_type"]
    if ggml_type not in GGML_TYPES:
        return 0
    _name, block_size, bytes_per_block = GGML_TYPES[ggml_type]
    elements = 1
    for dim in tensor["dims"]:
        elements *= dim
    if block_size <= 1:
        return elements * bytes_per_block
    return ((elements + block_size - 1) // block_size) * bytes_per_block


def parse_gguf(path: Path) -> dict:
    """Parse *path* and return a JSON-serialisable description of it."""
    raw = path.read_bytes()
    size = len(raw)
    if size < 24:
        raise GGUFError(f"file is too small to be GGUF ({size} bytes)")
    if raw[:4] != GGUF_MAGIC:
        raise GGUFError(f"bad magic {raw[:4]!r}; expected {GGUF_MAGIC!r}")

    reader = Reader(raw)
    reader.take(4)
    version = reader.unpack("<I")
    if version not in SUPPORTED_VERSIONS:
        raise GGUFError(f"unsupported GGUF version {version}")
    tensor_count = reader.unpack("<Q")
    kv_count = reader.unpack("<Q")

    metadata: dict = {}
    for _ in range(kv_count):
        key = reader.string()
        value_type = reader.unpack("<I")
        metadata[key] = reader.value(value_type)

    tensors = [_tensor_info(reader) for _ in range(tensor_count)]
    data_start = reader.pos
    alignment = int(metadata.get("general.alignment", GGUF_DEFAULT_ALIGNMENT) or 32)
    if alignment <= 0:
        alignment = GGUF_DEFAULT_ALIGNMENT
    data_start_aligned = ((data_start + alignment - 1) // alignment) * alignment

    declared_bytes = 0
    for tensor in tensors:
        tensor["n_elements"] = 1
        for dim in tensor["dims"]:
            tensor["n_elements"] *= dim
        tensor["bytes"] = _tensor_bytes(tensor)
        declared_bytes = max(declared_bytes, tensor["offset"] + tensor["bytes"])

    available = max(0, size - data_start_aligned)
    truncated = declared_bytes > available

    file_type = metadata.get("general.file_type")
    return {
        "path": str(path),
        "version": version,
        "size_bytes": size,
        "size_mib": round(size / (1024 * 1024), 2),
        "sha256": hashlib.sha256(raw).hexdigest(),
        "tensor_count": tensor_count,
        "metadata_count": kv_count,
        "metadata": metadata,
        "architecture": metadata.get("general.architecture"),
        "name": metadata.get("general.name"),
        "file_type": file_type,
        "quantization": FILE_TYPES.get(file_type, f"FILE_TYPE_{file_type}"),
        "context_length": _context_length(metadata),
        "tensor_bytes": declared_bytes,
        "tensor_data_available": available,
        "tensor_data_offset": data_start_aligned,
        "truncated": truncated,
        "tensors": tensors[: int(tensor_count)],
    }


def _context_length(metadata: dict):
    arch = metadata.get("general.architecture")
    if arch and f"{arch}.context_length" in metadata:
        return metadata[f"{arch}.context_length"]
    for key, value in metadata.items():
        if key.endswith(".context_length"):
            return value
    return None


def format_report(info: dict) -> str:
    lines = [
        f"file:            {info['path']}",
        f"size:            {info['size_bytes']} bytes ({info['size_mib']} MiB)",
        f"sha256:          {info['sha256']}",
        f"gguf version:    {info['version']}",
        f"architecture:    {info['architecture']}",
        f"name:            {info['name']}",
        f"quantization:    {info['quantization']}",
        f"context length:  {info['context_length']}",
        f"tensors:         {info['tensor_count']}",
        f"metadata keys:   {info['metadata_count']}",
        f"tensor bytes:    {info['tensor_bytes']} "
        f"(available after header: {info['tensor_data_available']})",
        f"truncated:       {'YES — file is incomplete' if info['truncated'] else 'no'}",
    ]
    if info["tensors"]:
        lines.append("tensor types:")
        seen: dict[str, int] = {}
        for tensor in info["tensors"]:
            seen[tensor["ggml_type_name"]] = seen.get(tensor["ggml_type_name"], 0) + 1
        for name, count in sorted(seen.items()):
            lines.append(f"  {name}: {count}")
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("path", type=Path, help="GGUF file to inspect")
    parser.add_argument("--json", action="store_true", help="print JSON instead of text")
    parser.add_argument(
        "--no-tensors", action="store_true", help="omit the per-tensor list in JSON"
    )
    args = parser.parse_args(argv)

    try:
        info = parse_gguf(args.path)
    except (GGUFError, OSError) as error:
        print(f"cannot read {args.path}: {error}", file=sys.stderr)
        return 1

    if args.json:
        payload = dict(info)
        if args.no_tensors:
            payload.pop("tensors", None)
        print(json.dumps(payload, ensure_ascii=False, indent=2, default=str))
    else:
        print(format_report(info))
    return 1 if info["truncated"] else 0


if __name__ == "__main__":  # pragma: no cover
    raise SystemExit(main())
