#!/usr/bin/env bash
set -euo pipefail

MODEL_NAME="qwen2.5-0.5b-instruct-q2_k.gguf"
MODEL_URL="https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/${MODEL_NAME}?download=true"
MODEL_SHA256="9ee36184e616dfc76df4f5dd66f908dbde6979524ae36e6cefb67f532f798cb8"
TARGET_DIR="${1:-app/src/main/assets}"
TARGET="${TARGET_DIR}/nova-model.gguf"

mkdir -p "$TARGET_DIR"
if [[ -f "$TARGET" ]] && [[ "$(sha256sum "$TARGET" | awk '{print $1}')" == "$MODEL_SHA256" ]]; then
  echo "Nova local model already prepared: $TARGET"
  exit 0
fi

TMP="${TARGET}.download"
trap 'rm -f "$TMP"' EXIT
curl --fail --location --retry 3 --progress-bar "$MODEL_URL" -o "$TMP"
printf '%s  %s\n' "$MODEL_SHA256" "$TMP" | sha256sum --check --status
mv "$TMP" "$TARGET"
echo "Prepared Nova local model: $TARGET"
