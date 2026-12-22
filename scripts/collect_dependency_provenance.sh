#!/usr/bin/env bash
set -euo pipefail

OUT_DIR="${1:-build/dependency-provenance}"
APK="app/build/outputs/apk/debug/app-debug.apk"
VERIFY_FILE="gradle/verification-metadata.xml"
mkdir -p "$OUT_DIR"

# Gradle writes verification metadata at a fixed repository path. Preserve any
# pre-existing file and restore it on exit: evidence collection must not alter
# the repository's dependency-verification policy.
BACKUP=""
INIT_SCRIPT="$(mktemp)"
if [[ -f "$VERIFY_FILE" ]]; then
  BACKUP="$(mktemp)"
  cp "$VERIFY_FILE" "$BACKUP"
fi
cleanup() {
  rm -f "$INIT_SCRIPT"
  if [[ -n "$BACKUP" ]]; then
    cp "$BACKUP" "$VERIFY_FILE"
    rm -f "$BACKUP"
  else
    rm -f "$VERIFY_FILE"
  fi
}
trap cleanup EXIT

cat > "$INIT_SCRIPT" <<'GROOVY'
import java.security.MessageDigest
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

gradle.projectsEvaluated {
    def root = gradle.rootProject
    root.tasks.register("writeLlamatikArtifactChecksum") {
        doLast {
            def app = root.findProject(":app")
            if (app == null) {
                throw new GradleException("Project :app was not found")
            }
            def configuration = app.configurations.findByName("debugRuntimeClasspath")
            if (configuration == null) {
                throw new GradleException(":app:debugRuntimeClasspath was not found")
            }

            def matches = configuration.incoming.artifacts.artifacts.findAll { artifact ->
                def component = artifact.id.componentIdentifier
                component instanceof ModuleComponentIdentifier &&
                    component.group == "com.llamatik" &&
                    component.module == "core" &&
                    component.version == "2.6.0"
            }
            if (matches.size() != 1) {
                throw new GradleException(
                    "Expected exactly one resolved com.llamatik:core:2.6.0 artifact " +
                    "in :app:debugRuntimeClasspath; found ${matches.size()}"
                )
            }

            def artifact = matches.first()
            def file = artifact.file
            if (!file.isFile()) {
                throw new GradleException("Resolved Llamatik artifact is not a file: ${file}")
            }
            def digest = MessageDigest.getInstance("SHA-256")
            file.withInputStream { input ->
                byte[] buffer = new byte[1024 * 1024]
                int count
                while ((count = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, count)
                }
            }
            def checksum = digest.digest().collect { String.format("%02x", it & 0xff) }.join()
            def output = System.getenv("LLAMATIK_PROVENANCE_OUT")
            if (output == null || output.trim().isEmpty()) {
                throw new GradleException("LLAMATIK_PROVENANCE_OUT is not set")
            }
            def target = new File(output)
            target.parentFile.mkdirs()
            target.text =
                "Coordinate: com.llamatik:core:2.6.0\n" +
                "Configuration: :app:debugRuntimeClasspath\n" +
                "Resolved artifact: ${file.name}\n" +
                "Artifact size: ${file.length()} bytes\n" +
                "SHA-256: ${checksum}\n" +
                "Meaning: checksum of the exact file resolved by this Gradle configuration; " +
                "not upstream build attestation.\n"
            println("Resolved Llamatik artifact checksum written to ${target}")
        }
    }
}
GROOVY

LLAMATIK_PROVENANCE_OUT="$OUT_DIR/llamatik-artifact.txt" \
  ./gradlew --no-daemon -I "$INIT_SCRIPT" --write-verification-metadata sha256 \
  :app:assembleDebug :writeLlamatikArtifactChecksum

if [[ ! -s "$VERIFY_FILE" ]]; then
  echo "Gradle did not generate $VERIFY_FILE" >&2
  exit 1
fi
cp "$VERIFY_FILE" "$OUT_DIR/verification-metadata.xml"
if [[ ! -s "$OUT_DIR/llamatik-artifact.txt" ]]; then
  echo "Resolved Llamatik artifact checksum was not written" >&2
  exit 1
fi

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
  echo "## Exact Llamatik artifact checksum"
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
