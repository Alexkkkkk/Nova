#!/usr/bin/env bash
set -euo pipefail

OUT_DIR="${1:-build/dependency-provenance}"
APK="app/build/outputs/apk/debug/app-debug.apk"
VERIFY_FILE="gradle/verification-metadata.xml"
mkdir -p "$OUT_DIR"

# Evidence collection must not modify Gradle's dependency-verification policy.
INIT_SCRIPT="$(mktemp)"
VERIFY_BACKUP=""
if [[ -f "$VERIFY_FILE" ]]; then
  VERIFY_BACKUP="$(mktemp)"
  cp "$VERIFY_FILE" "$VERIFY_BACKUP"
fi
cleanup() {
  rm -f "$INIT_SCRIPT"
  if [[ -n "$VERIFY_BACKUP" ]]; then
    cp "$VERIFY_BACKUP" "$VERIFY_FILE"
    rm -f "$VERIFY_BACKUP"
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
            // Resolve from the Android library module itself. Resolving the app
            // runtime artifact set also traverses :ai-local as a project
            // dependency and can make Gradle 9 attempt to select an artifact
            // variant for that project (which is ambiguous for artifact views).
            // The :ai-local runtime classpath is the precise consumer classpath
            // that declares Llamatik and avoids resolving unrelated app projects.
            def aiLocal = root.findProject(":ai-local")
            if (aiLocal == null) {
                throw new GradleException("Project :ai-local was not found")
            }
            def configuration = aiLocal.configurations.findByName("debugRuntimeClasspath")
            if (configuration == null) {
                throw new GradleException(":ai-local:debugRuntimeClasspath was not found")
            }

            def view = configuration.incoming.artifactView {
                componentFilter { component ->
                    component instanceof ModuleComponentIdentifier &&
                        component.group == "com.llamatik" &&
                        component.version == "2.6.0" &&
                        component.module in ["core", "core-android"]
                }
            }
            def matches = view.artifacts.artifacts.findAll { artifact ->
                artifact.file.isFile() && artifact.file.name.toLowerCase().endsWith(".aar")
            }
            if (matches.size() != 1) {
                def resolved = view.artifacts.artifacts.collect {
                    "${it.id.displayName} -> ${it.file.name}"
                }.join("; ")
                throw new GradleException(
                    "Expected exactly one Android AAR from com.llamatik core 2.6.0 " +
                    "in :ai-local:debugRuntimeClasspath; found ${matches.size()}. " +
                    "Resolved: ${resolved}"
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
            if (!file.name.toLowerCase().endsWith(".aar")) {
                throw new GradleException("Expected the Android AAR variant for com.llamatik:core:2.6.0, got: ${file.name}")
            }
            def target = new File(output)
            target.parentFile.mkdirs()
            target.text =
                "Declared component: com.llamatik:core:2.6.0\n" +
                "Configuration: :ai-local:debugRuntimeClasspath\n" +
                "Resolved artifact id: ${artifact.id.displayName}\n" +
                "Selected variant: ${artifact.variant.displayName}\n" +
                "Resolved Android artifact: ${file.name}\n" +
                "Artifact size: ${file.length()} bytes\n" +
                "SHA-256: ${checksum}\n" +
                "Upstream source tag: https://github.com/llamatik/Llamatik/tree/v2.6.0\n" +
                "Upstream tag commit: 3d2e27ba77b1ef049a7aeb5efe7872cf6d61a8b7\n" +
                "Upstream llama.cpp gitlink: 171527522610996f5f0acf12334e185156ca8f44\n" +
                "Upstream release workflow: .github/workflows/publish-mavencentral.yml at v2.6.0\n" +
                "Meaning: checksum of the exact Android AAR resolved by this Gradle variant; " +
                "the upstream release workflow is source evidence, not a signed source-to-binary attestation.\n"
            println("Resolved Llamatik artifact checksum written to ${target}")
        }
    }
}
GROOVY

# Keep the app build and custom artifact-view resolution in separate Gradle
# invocations. With org.gradle.parallel=true, resolving :ai-local's runtime
# configuration from a custom task while :app tasks are resolving project
# dependencies can race Gradle's configuration locks.
./gradlew --no-daemon \
  :app:dependencies --configuration debugRuntimeClasspath \
  :app:assembleDebug \
  > "$OUT_DIR/gradle-dependency-graph.txt"

LLAMATIK_PROVENANCE_OUT="$OUT_DIR/llamatik-artifact.txt" \
  ./gradlew --no-daemon --write-verification-metadata sha256 -I "$INIT_SCRIPT" \
  :writeLlamatikArtifactChecksum \
  >> "$OUT_DIR/gradle-dependency-graph.txt"

if [[ ! -s "$OUT_DIR/llamatik-artifact.txt" ]]; then
  echo "Resolved Llamatik artifact checksum was not written" >&2
  exit 1
fi
if [[ ! -s "$VERIFY_FILE" ]]; then
  echo "Gradle did not generate verification-metadata.xml" >&2
  exit 1
fi
if ! grep -q 'com.llamatik' "$VERIFY_FILE"; then
  echo "Generated Gradle verification metadata does not contain the resolved Llamatik module" >&2
  exit 1
fi
cp "$VERIFY_FILE" "$OUT_DIR/verification-metadata.xml"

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
  cat "$OUT_DIR/gradle-dependency-graph.txt"
  echo
  echo "## Exact Llamatik Android artifact checksum and upstream source reference"
  cat "$OUT_DIR/llamatik-artifact.txt"
  echo
  echo "## Upstream Llamatik release build path"
  echo "Release: https://github.com/llamatik/Llamatik/releases/tag/v2.6.0"
  echo "Source tag commit: 3d2e27ba77b1ef049a7aeb5efe7872cf6d61a8b7"
  echo "llama.cpp submodule commit: 171527522610996f5f0acf12334e185156ca8f44"
  echo "Release workflow: https://github.com/llamatik/Llamatik/blob/v2.6.0/.github/workflows/publish-mavencentral.yml"
  echo "The workflow checks out the release tag with recursive submodules, runs :core:assembleRelease, and publishes to Sonatype using the configured signing key."
  echo "No upstream SLSA/in-toto attestation or published source-to-AAR digest was found in the release workflow; do not claim byte-for-byte source-to-binary verification."
  echo
  echo "## SHA-256 of generated Gradle verification metadata (evidence only; not committed)"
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
