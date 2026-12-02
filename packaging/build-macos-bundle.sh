#!/usr/bin/env bash
set -euo pipefail

VERSION="${1:-0.1.0}"
PACKAGE_TYPE="${2:-dmg}" # dmg, pkg, or app-image
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
STAGE_DIR="$REPO_ROOT/build/packaging/macos-input"
OUT_DIR="$REPO_ROOT/build/dist/macos"

echo "==> Packaging Createmon Adventures Launcher v$VERSION for macOS ($PACKAGE_TYPE)..."
cd "$REPO_ROOT"

./kotlin package -m desktopApp -f executable-jar

JAR_PATH="$(find "$REPO_ROOT/build" -type f -name "*desktopApp*.jar" | head -n 1)"
if [[ -z "${JAR_PATH:-}" ]]; then
  echo "ERROR: Could not locate desktopApp executable JAR under build/." >&2
  exit 1
fi

rm -rf "$STAGE_DIR"
mkdir -p "$STAGE_DIR" "$OUT_DIR"
cp "$JAR_PATH" "$STAGE_DIR/createmon-launcher.jar"

jpackage \
  --type "$PACKAGE_TYPE" \
  --name "Createmon Adventures Launcher" \
  --app-version "$VERSION" \
  --vendor "Createmon Adventures" \
  --mac-package-identifier "au.galaxynexus.createmon.launcher" \
  --input "$STAGE_DIR" \
  --main-jar "createmon-launcher.jar" \
  --main-class "au.galaxynexus.createmon.MainKt" \
  --dest "$OUT_DIR" \
  --java-options "-XX:+UseG1GC" \
  --java-options "-Xms128m" \
  --java-options "-Xmx512m"

for f in "$OUT_DIR"/*; do
  [[ -f "$f" ]] && shasum -a 256 "$f" > "${f}.sha256"
done

echo "==> Done. Artifacts located in: $OUT_DIR"
echo "    REMINDER: Sign with Developer ID Application certificate and notarize via xcrun notarytool before public release."
