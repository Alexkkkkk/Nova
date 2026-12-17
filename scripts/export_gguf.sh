#!/usr/bin/env bash
# Convert a merged Hugging Face checkpoint into a mobile GGUF and verify it (issue #63).
#
#   ./scripts/export_gguf.sh qwen-nova-merged nova-qwen-q4_k_m.gguf
#
# Env knobs: QUANT (Q4_K_M), LLAMA_DIR (.cache/llama.cpp), LLAMA_REF (pinned tag/commit),
#            GOPY (python interpreter), JOBS.
set -euo pipefail

HF_DIR="${1:-qwen-nova-merged}"
OUT_GGUF="${2:-nova-qwen-q4_k_m.gguf}"
QUANT="${QUANT:-Q4_K_M}"
LLAMA_DIR="${LLAMA_DIR:-.cache/llama.cpp}"
LLAMA_REF="${LLAMA_REF:-master}"
PY_BIN="${GOPY:-python3}"
JOBS="${JOBS:-$(nproc 2>/dev/null || echo 4)}"

if [[ ! -d "$HF_DIR" ]]; then
  echo "error: Hugging Face checkpoint not found: $HF_DIR (run training/finetune_qwen.py first)" >&2
  exit 1
fi

if [[ ! -f "$LLAMA_DIR/convert_hf_to_gguf.py" ]]; then
  echo "==> cloning llama.cpp ($LLAMA_REF) into $LLAMA_DIR"
  mkdir -p "$(dirname "$LLAMA_DIR")"
  git clone --depth 1 --branch "$LLAMA_REF" https://github.com/ggml-org/llama.cpp.git "$LLAMA_DIR"
fi

echo "==> installing conversion dependencies"
"$PY_BIN" -m pip install --quiet -r "$LLAMA_DIR/requirements/requirements-convert_hf_to_gguf.txt" 2>/dev/null \
  || "$PY_BIN" -m pip install --quiet gguf sentencepiece

F16_GGUF="${OUT_GGUF%.gguf}-f16.gguf"
echo "==> convert $HF_DIR -> $F16_GGUF"
"$PY_BIN" "$LLAMA_DIR/convert_hf_to_gguf.py" "$HF_DIR" --outfile "$F16_GGUF" --outtype f16

echo "==> building llama-quantize"
cmake -S "$LLAMA_DIR" -B "$LLAMA_DIR/build" -DLLAMA_CURL=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF >/dev/null
cmake --build "$LLAMA_DIR/build" --target llama-quantize -j "$JOBS" >/dev/null

echo "==> quantize $QUANT"
"$LLAMA_DIR/build/bin/llama-quantize" "$F16_GGUF" "$OUT_GGUF" "${QUANT,,}"

echo "==> verify (size, quantization, context, SHA-256, truncation)"
"$PY_BIN" scripts/gguf_info.py "$OUT_GGUF"
"$PY_BIN" scripts/gguf_info.py "$OUT_GGUF" --json > "${OUT_GGUF%.gguf}.json"

echo
echo "ready: $OUT_GGUF"
echo "import it in Nova: Настройки -> Локальный AI-слой -> Импортировать GGUF"
