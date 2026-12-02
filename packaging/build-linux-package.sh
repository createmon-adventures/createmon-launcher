#!/usr/bin/env bash
set -euo pipefail

VERSION="${1:-0.1.0}"
PACKAGE_TYPE="${2:-app-image}" # app-image, deb, or rpm

if [[ ! "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "ERROR: Version '$VERSION' must be numeric major.minor.patch for jpackage." >&2
  exit 1
fi

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
STAGE_DIR="$REPO_ROOT/build/packaging/linux-input"
LEGAL_DIR="$REPO_ROOT/build/packaging/linux-legal"
OUT_DIR="$REPO_ROOT/build/dist/linux"

echo "==> Packaging Createmon Adventures Launcher v$VERSION for Linux x64 ($PACKAGE_TYPE)..."
cd "$REPO_ROOT"

./kotlin package -m desktopApp -f executable-jar

JAR_PATH="$(find "$REPO_ROOT/build/tasks/_desktopApp_executableJarJvm" -maxdepth 2 -type f -name "*.jar" 2>/dev/null | head -n 1 || true)"
if [[ -z "${JAR_PATH:-}" ]]; then
  JAR_PATH="$(find "$REPO_ROOT/build" -type f -name "*desktopApp*executable*.jar" | head -n 1 || true)"
fi
if [[ -z "${JAR_PATH:-}" ]]; then
  echo "ERROR: Could not locate desktopApp executable JAR under build/." >&2
  exit 1
fi

rm -rf "$STAGE_DIR" "$LEGAL_DIR" "$OUT_DIR"
mkdir -p "$STAGE_DIR" "$LEGAL_DIR" "$OUT_DIR"
cp "$JAR_PATH" "$STAGE_DIR/createmon-launcher.jar"

for doc in LICENSE THIRD_PARTY_NOTICES.md TRADEMARKS.md; do
  if [[ ! -f "$REPO_ROOT/$doc" ]]; then
    echo "ERROR: Required legal/notice file missing: $doc" >&2
    exit 1
  fi
  cp "$REPO_ROOT/$doc" "$LEGAL_DIR/$doc"
done

JPACKAGE_ARGS=(
  --type "$PACKAGE_TYPE"
  --name "createmon-launcher"
  --app-version "$VERSION"
  --vendor "Createmon Adventures"
  --copyright "Createmon Adventures Contributors (GPL-3.0-or-later)"
  --description "Community desktop launcher for Createmon Adventures (Minecraft 1.21.1 + NeoForge). NOT AN OFFICIAL MINECRAFT PRODUCT."
  --input "$STAGE_DIR"
  --app-content "$LEGAL_DIR"
  --main-jar "createmon-launcher.jar"
  --main-class "au.galaxynexus.createmon.MainKt"
  --dest "$OUT_DIR"
  --java-options "-XX:+UseG1GC"
  --java-options "-Xms128m"
  --java-options "-Xmx512m"
)

if [[ "$PACKAGE_TYPE" == "deb" || "$PACKAGE_TYPE" == "rpm" ]]; then
  JPACKAGE_ARGS+=(--license-file "$REPO_ROOT/LICENSE")
fi

jpackage "${JPACKAGE_ARGS[@]}"

if [[ "$PACKAGE_TYPE" == "app-image" ]]; then
  TARBALL="$OUT_DIR/createmon-launcher-${VERSION}-linux-x64.tar.gz"
  tar -C "$OUT_DIR" -czf "$TARBALL" "createmon-launcher"
fi

if command -v git >/dev/null 2>&1 && [[ -d "$REPO_ROOT/.git" ]]; then
  echo "==> Exporting GPL-3.0-or-later Corresponding Source archive..."
  git archive --format=tar.gz --prefix="createmon-launcher-${VERSION}/" -o "$OUT_DIR/createmon-launcher-${VERSION}-src.tar.gz" HEAD
fi

for f in "$OUT_DIR"/*; do
  if [[ -f "$f" && "$f" != *.sha256 ]]; then
    (cd "$OUT_DIR" && sha256sum "$(basename "$f")" > "$(basename "$f").sha256")
  fi
done

echo "==> Done. Artifacts located in: $OUT_DIR"
