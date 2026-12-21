#!/usr/bin/env bash
set -euo pipefail

MODEL_NAME="Qwen2.5-1.5B-Instruct-Q4_K_M.gguf"
MODEL_URL="https://huggingface.co/bartowski/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/${MODEL_NAME}"
MODEL_SHA256="1adf0b11065d8ad2e8123ea110d1ec956dab4ab038eab665614adba04b6c3370"
MODEL_SIZE_BYTES="986048768"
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
