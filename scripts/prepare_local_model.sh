#!/usr/bin/env bash
set -euo pipefail

MODEL_NAME="qwen2.5-0.5b-instruct-q4_k_m.gguf"
MODEL_URL="https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/${MODEL_NAME}"
MODEL_SHA256="74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
MODEL_SIZE_BYTES="491400032"
TARGET_DIR="${1:-app/src/main/assets}"
TARGET="${TARGET_DIR}/nova-model.gguf"

mkdir -p "$TARGET_DIR"
if [[ -f "$TARGET" ]] && [[ "$(stat -c '%s' "$TARGET")" == "$MODEL_SIZE_BYTES" ]] && \
  [[ "$(sha256sum "$TARGET" | awk '{print $1}')" == "$MODEL_SHA256" ]]; then
  echo "Nova local model already prepared: $TARGET"
  exit 0
fi

TMP="${TARGET}.download"
trap 'rm -f "$TMP"' EXIT
curl --fail --location --retry 3 --progress-bar "$MODEL_URL" -o "$TMP"
printf '%s  %s\n' "$MODEL_SHA256" "$TMP" | sha256sum --check --status
[[ "$(stat -c '%s' "$TMP")" == "$MODEL_SIZE_BYTES" ]] || {
  echo "Unexpected model size: expected $MODEL_SIZE_BYTES bytes, got $(stat -c '%s' "$TMP")" >&2
  exit 1
}
mv "$TMP" "$TARGET"
echo "Prepared Nova local model: $TARGET"
