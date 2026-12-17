"""Checks for scripts/export_gguf.sh (issue #63)."""
from __future__ import annotations

import re
import shutil
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "export_gguf.sh"


def test_script_is_valid_bash():
    assert shutil.which("bash"), "bash is required to check the script"
    result = subprocess.run(["bash", "-n", str(SCRIPT)], capture_output=True, text=True)
    assert result.returncode == 0, result.stderr


def test_default_llama_ref_is_the_pinned_submodule_commit():
    """issue #63: convert with the llama.cpp commit the app ships."""
    pinned = subprocess.run(
        ["git", "ls-tree", "HEAD", "app/src/main/cpp/llama.cpp"],
        cwd=ROOT,
        capture_output=True,
        text=True,
    )
    if pinned.returncode != 0 or not pinned.stdout.strip():
        pytest.skip("git metadata for the submodule is not available")
    commit = pinned.stdout.split()[2]
    assert len(commit) == 40, pinned.stdout
    text = SCRIPT.read_text(encoding="utf-8")
    assert re.search(rf'PINNED_LLAMA_COMMIT="{commit}"', text)
    assert 'LLAMA_REF="${LLAMA_REF:-$PINNED_LLAMA_COMMIT}"' in text


def test_script_reports_the_gguf_with_sizes_quant_and_sha():
    text = SCRIPT.read_text(encoding="utf-8")
    assert "scripts/gguf_info.py" in text
    assert "--json" in text
    assert "llama-quantize" in text


def test_missing_checkpoint_fails_fast(tmp_path):
    result = subprocess.run(
        ["bash", str(SCRIPT), str(tmp_path / "missing-merged")],
        capture_output=True,
        text=True,
        cwd=ROOT,
    )
    assert result.returncode == 1
    assert "checkpoint not found" in result.stderr
