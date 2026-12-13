"""Базовый смоук-тест проекта Nova."""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

import nova  # noqa: E402


def test_version():
    assert nova.__version__ == "0.1.0"


def test_main():
    assert nova.main() == "Nova is running!"
