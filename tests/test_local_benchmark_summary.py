import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "scripts" / "summarize_local_benchmark.py"


def sample(backend: str, ttft: int) -> dict:
    return {
        "backend": backend, "device": "test phone", "android_api": 33, "abi": "arm64-v8a",
        "model": "tiny.gguf", "model_sha256": "abc123", "quantization": "Q4_K_M",
        "prompt_tokens": 64, "generated_tokens": 32, "ttft_ms": ttft,
        "prefill_tokens_per_sec": 20.0, "decode_tokens_per_sec": 5.0,
        "peak_pss_mb": 500, "threads": 4, "batch_size": 64,
        "context_tokens": 512, "run_index": 1,
    }


class BenchmarkSummaryTest(unittest.TestCase):
    def run_script(self, content: str) -> subprocess.CompletedProcess:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "runs.jsonl"
            path.write_text(content, encoding="utf-8")
            return subprocess.run(
                [sys.executable, str(SCRIPT), str(path)],
                text=True, capture_output=True, check=False,
            )

    def test_summarizes_backends_in_one_comparable_group(self):
        rows = [sample("llamatik", 900), sample("llamatik", 700), sample("mnn_cpu", 500)]
        result = self.run_script("\n".join(json.dumps(row) for row in rows))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("llamatik", result.stdout)
        self.assertIn("mnn_cpu", result.stdout)
        self.assertIn("800.00", result.stdout)

    def test_rejects_missing_required_field(self):
        row = sample("llamatik", 900)
        del row["model_sha256"]
        result = self.run_script(json.dumps(row))
        self.assertEqual(result.returncode, 2)
        self.assertIn("model_sha256", result.stderr)

    def test_separates_different_workloads(self):
        a = sample("llamatik", 900)
        b = sample("mnn_cpu", 500)
        b["threads"] = 2
        result = self.run_script("\n".join(json.dumps(row) for row in (a, b)))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("comparable workload groups: **2**", result.stdout)


if __name__ == "__main__":
    unittest.main()
