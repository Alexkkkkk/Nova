#!/usr/bin/env bash
set -euo pipefail

OUT_DIR="${1:-build/dependency-provenance}"
APK="app/build/outputs/apk/debug/app-debug.apk"
VERIFY_FILE="gradle/verification-metadata.xml"
mkdir -p "$OUT_DIR"

# Gradle writes verification metadata at a fixed repository path. Preserve any
# pre-existing file and restore it on exit so this evidence-only script never
# changes the checkout's dependency policy as a side effect.
BACKUP=""
if [[ -f "$VERIFY_FILE" ]]; then
  BACKUP="$(mktemp)"
  cp "$VERIFY_FILE" "$BACKUP"
fi
cleanup() {
  if [[ -n "$BACKUP" ]]; then
    cp "$BACKUP" "$VERIFY_FILE"
    rm -f "$BACKUP"
  else
    rm -f "$VERIFY_FILE"
  fi
}
trap cleanup EXIT

./gradlew --no-daemon --write-verification-metadata sha256 :app:assembleDebug
if [[ ! -s "$VERIFY_FILE" ]]; then
  echo "Gradle did not generate $VERIFY_FILE" >&2
  exit 1
fi
cp "$VERIFY_FILE" "$OUT_DIR/verification-metadata.xml"

# Extract the checksum for the exact resolved Maven AAR, not merely a grep hit
# for the group name. The checksum identifies downloaded artifact bytes; it
# does not attest that those bytes were reproducibly built from upstream source.
python3 - "$OUT_DIR/verification-metadata.xml" "$OUT_DIR/llamatik-artifact.txt" <<'PY'
import sys
import xml.etree.ElementTree as ET

metadata_path, output_path = sys.argv[1:]
root = ET.parse(metadata_path).getroot()
matches = []
for component in root.findall(".//component"):
    if (component.get("group"), component.get("name"), component.get("version")) != (
        "com.llamatik", "core", "2.6.0"
    ):
        continue
    for artifact in component.findall("artifact"):
        name = artifact.get("name", "")
        if name.endswith(".aar"):
            checksums = {
                node.tag: node.get("value", "")
                for node in artifact
                if node.tag in {"sha256", "sha512"}
            }
            if checksums.get("sha256"):
                matches.append((name, checksums["sha256"]))

if len(matches) != 1:
    raise SystemExit(
        "Expected exactly one SHA-256 entry for com.llamatik:core:2.6.0 AAR; "
        f"found {len(matches)}. Inspect the resolved Gradle graph and metadata."
    )

name, digest = matches[0]
with open(output_path, "w", encoding="utf-8") as output:
    output.write("Coordinate: com.llamatik:core:2.6.0\n")
    output.write(f"Artifact: {name}\n")
    output.write(f"SHA-256: {digest}\n")
    output.write(
        "Meaning: checksum of the AAR resolved by this Gradle build; "
        "not upstream build attestation.\n"
    )
PY

{
  echo "# Nova dependency provenance"
  echo "Generated (UTC): $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo
  echo "## Source revision"
  git rev-parse HEAD
  echo
  echo "## llama.cpp submodule (Nova JNI backend)"
  git submodule status app/src/main/cpp/llama.cpp
  echo
  echo "## Resolved Android runtime dependency graph"
  ./gradlew --no-daemon :app:dependencies --configuration debugRuntimeClasspath
  echo
  echo "## Llamatik resolved AAR checksum"
  cat "$OUT_DIR/llamatik-artifact.txt"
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
