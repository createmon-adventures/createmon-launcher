#!/usr/bin/env bash
set -euo pipefail

VERSION="${1:-0.1.0}"
PACKAGE_TYPE="${2:-app-image}" # app-image, deb, or rpm
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
STAGE_DIR="$REPO_ROOT/build/packaging/linux-input"
OUT_DIR="$REPO_ROOT/build/dist/linux"

echo "==> Packaging Createmon Adventures Launcher v$VERSION for Linux x64 ($PACKAGE_TYPE)..."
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
  --name "createmon-launcher" \
  --app-version "$VERSION" \
  --vendor "Createmon Adventures" \
  --description "Community desktop launcher for Createmon Adventures" \
  --input "$STAGE_DIR" \
  --main-jar "createmon-launcher.jar" \
  --main-class "au.galaxynexus.createmon.MainKt" \
  --dest "$OUT_DIR" \
  --java-options "-XX:+UseG1GC" \
  --java-options "-Xms128m" \
  --java-options "-Xmx512m"

if [[ "$PACKAGE_TYPE" == "app-image" ]]; then
  TARBALL="$OUT_DIR/createmon-launcher-${VERSION}-linux-x64.tar.gz"
  tar -C "$OUT_DIR" -czf "$TARBALL" "createmon-launcher"
  sha256sum "$TARBALL" > "${TARBALL}.sha256"
else
  for f in "$OUT_DIR"/*; do
    [[ -f "$f" ]] && sha256sum "$f" > "${f}.sha256"
  done
fi

echo "==> Done. Artifacts located in: $OUT_DIR"
