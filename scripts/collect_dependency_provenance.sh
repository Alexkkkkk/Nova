#!/usr/bin/env bash
set -euo pipefail

OUT_DIR="${1:-build/dependency-provenance}"
GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"
APK="app/build/outputs/apk/debug/app-debug.apk"
mkdir -p "$OUT_DIR"

{
  echo "# Nova dependency provenance"
  echo "Generated: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo
  echo "## Source revision"
  git rev-parse HEAD
  echo
  echo "## llama.cpp submodule"
  git submodule status app/src/main/cpp/llama.cpp
  echo
  echo "## Resolved Android runtime dependency graph"
  ./gradlew --no-daemon :app:dependencies --configuration debugRuntimeClasspath
} > "$OUT_DIR/provenance.txt"

find "$GRADLE_USER_HOME/caches/modules-2/files-2.1/com.llamatik/core/2.6.0" \
  -type f -name '*.aar' -print0 > "$OUT_DIR/llamatik-aar.paths"
mapfile -d '' LLAMATIK_AARS < "$OUT_DIR/llamatik-aar.paths"
if (("${#LLAMATIK_AARS[@]}" != 1)); then
  echo "Expected exactly one resolved com.llamatik:core:2.6.0 AAR, found ${#LLAMATIK_AARS[@]}" >&2
  exit 1
fi

{
  echo "## Resolved Llamatik AAR"
  sha256sum "${LLAMATIK_AARS[0]}"
  echo
  echo "## Native libraries inside Llamatik AAR"
  while IFS= read -r entry; do
    [[ "$entry" == jni/*/*.so ]] || continue
    tmp="$(mktemp)"
    unzip -p "${LLAMATIK_AARS[0]}" "$entry" > "$tmp"
    printf '%s  %s\n' "$(sha256sum "$tmp" | awk '{print $1}')" "$entry"
    rm -f "$tmp"
  done < <(unzip -Z1 "${LLAMATIK_AARS[0]}")
} >> "$OUT_DIR/provenance.txt"

if [[ ! -f "$APK" ]]; then
  echo "Debug APK not found: $APK" >&2
  exit 1
fi

{
  echo
  echo "## Native libraries packaged in debug APK"
  while IFS= read -r entry; do
    [[ "$entry" == lib/*/*.so ]] || continue
    tmp="$(mktemp)"
    unzip -p "$APK" "$entry" > "$tmp"
    printf '%s  %s\n' "$(sha256sum "$tmp" | awk '{print $1}')" "$entry"
    rm -f "$tmp"
  done < <(unzip -Z1 "$APK")
} >> "$OUT_DIR/provenance.txt"

rm -f "$OUT_DIR/llamatik-aar.paths"
echo "Dependency provenance written to $OUT_DIR/provenance.txt"
