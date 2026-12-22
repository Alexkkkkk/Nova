#!/usr/bin/env bash
set -euo pipefail

OUT_DIR="${1:-build/dependency-provenance}"
APK="app/build/outputs/apk/debug/app-debug.apk"
mkdir -p "$OUT_DIR"

# Ask Gradle to resolve the actual build graph and emit SHA-256 verification
# metadata for every artifact it resolves. The generated file is evidence only;
# it is not trusted/committed until reviewed.
./gradlew --no-daemon --write-verification-metadata sha256 :app:assembleDebug
if [[ ! -s gradle/verification-metadata.xml ]]; then
  echo "Gradle did not generate verification-metadata.xml" >&2
  exit 1
fi
cp gradle/verification-metadata.xml "$OUT_DIR/verification-metadata.xml"
if ! grep -q 'com.llamatik' "$OUT_DIR/verification-metadata.xml"; then
  echo "Generated Gradle verification metadata does not contain the resolved Llamatik module" >&2
  exit 1
fi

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
  echo
  echo "## SHA-256 of generated Gradle verification metadata"
  sha256sum "$OUT_DIR/verification-metadata.xml"
} > "$OUT_DIR/provenance.txt"

if [[ ! -f "$APK" ]]; then
  echo "Debug APK not found: $APK" >&2
  exit 1
fi

{
  echo
  echo "## Debug APK SHA-256"
  sha256sum "$APK"
  echo
  echo "## Native libraries packaged in debug APK (SHA-256)"
  while IFS= read -r entry; do
    [[ "$entry" == lib/*/*.so ]] || continue
    tmp="$(mktemp)"
    unzip -p "$APK" "$entry" > "$tmp"
    printf '%s  %s\n' "$(sha256sum "$tmp" | awk '{print $1}')" "$entry"
    rm -f "$tmp"
  done < <(unzip -Z1 "$APK")
} >> "$OUT_DIR/provenance.txt"

echo "Dependency provenance written to $OUT_DIR"
