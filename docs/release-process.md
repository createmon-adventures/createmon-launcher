# Release Process & GPL-3.0-or-later Corresponding Source Guide

This document defines the release checklist for maintainers publishing **Createmon Adventures Launcher** binary distributions.

---

## 1. Pre-Release Requirements

No public binary release may be published until **all** of the following prerequisites are satisfied:

1. **Microsoft/Mojang AppID Approval**: Client ID `14d2899e-135a-421a-baa2-c8e9e8d995b7` is approved by Microsoft/Mojang and live interactive authentication has been verified with both a licensed and an unlicensed Minecraft: Java Edition account.
2. **Code Signing Credentials**:
   - **Windows**: Organization Authenticode signing certificate configured (`WINDOWS_SIGNING_CERT_B64` / timestamping) so SmartScreen and Windows Installer verify publisher integrity.
   - **macOS**: Apple Developer ID Application certificate (`APPLE_DEVELOPER_ID_APP`) and Apple notarization configured for `.app` / `.dmg` bundles.
   - **Linux**: GPG/Ed25519 detached signatures and `SHA256SUMS.txt` published alongside `.deb` / `.tar.gz` archives.
3. **Operator Legal Details**: Formal legal entity / operator name and privacy/security contact addresses populated in [PRIVACY.md](../PRIVACY.md) and [SECURITY.md](../SECURITY.md).
4. **Green CI & Security Workflows**:
   - `.github/workflows/ci.yml` green on `windows-latest`, `ubuntu-latest`, and `macos-14`.
   - `.github/workflows/security.yml` green (Gitleaks `v8.30.1`, security regression suites, `LICENSE`/SPDX check, dependency version verification).
5. **Version Consistency**:
   - Strict numeric `X.Y.Z` version (required by `jpackage` on Windows/Linux/macOS) updated in `LauncherBuildInfo.LAUNCHER_VERSION` and [CHANGELOG.md](../CHANGELOG.md).

---

## 2. Building Native Packages & Corresponding Source

Packaging is performed via the manual-only workflow [`.github/workflows/release.yml`](../.github/workflows/release.yml) (`workflow_dispatch`) or locally on each target OS using:

- **Windows**: `.\packaging\build-windows-installer.ps1 -Version X.Y.Z`
- **Linux**: `./packaging/build-linux-package.sh X.Y.Z`
- **macOS**: `./packaging/build-macos-bundle.sh X.Y.Z`

Every packaging script automatically:

1. Validates that the version matches `^[0-9]+\.[0-9]+\.[0-9]+$`.
2. Cleans previous staging and output directories.
3. Builds `desktopApp` from the checked-out commit.
4. Bundles `LICENSE` (canonical GNU GPL v3.0), `THIRD_PARTY_NOTICES.md`, and `TRADEMARKS.md` inside the application package via `jpackage --app-content` and `--license-file`.
5. Exports an exact **Corresponding Source** archive (`createmon-launcher-<version>-src.tar.gz`) via `git archive` from the exact release commit `HEAD`.
6. Generates `.sha256` checksum files for every produced artifact.

---

## 3. GPL-3.0-or-later Distribution Obligations

Because Createmon Adventures Launcher is licensed under **GNU General Public License version 3 or any later version** (`GPL-3.0-or-later`), every public binary release (e.g., a GitHub Release for tag `vX.Y.Z`) MUST include:

1. **Exact Annotated Git Tag**: `git tag -s vX.Y.Z -m "Createmon Adventures Launcher vX.Y.Z"` pointing to the exact commit built.
2. **Corresponding Source Tarball**: Attach `createmon-launcher-X.Y.Z-src.tar.gz` and its `.sha256` directly to the release alongside the binary installers (do not rely solely on a moving branch link).
3. **Licence & Notice Files**: Confirm `LICENSE`, `THIRD_PARTY_NOTICES.md`, and `TRADEMARKS.md` are both bundled inside every installer and published with the release notes.
4. **No Proprietary Minecraft Components**: Confirm zero Mojang JARs, assets, or proprietary binaries are packaged inside any installer or source archive.
5. **Combined Checksums**: Publish `SHA256SUMS.txt` covering all binary packages and the Corresponding Source archive.

---

## 4. Offline Release Manifest Signing

When publishing a signed modpack or launcher self-update manifest:

1. Generate and store Ed25519 private signing keys offline (never commit `*.key` or `*.key.b64` to Git; keep POSIX permissions `0600`).
2. Use `tools/manifest-generator` with `--previous-manifest` so `releaseSequence` strictly increments (`newSequence > previousSequence`).
3. Keep separate release manifests per `ReleaseChannel` (`STABLE`, `BETA`, `EXPERIMENTAL`) — `SelfUpdateService` enforces channel isolation and rejects cross-channel manifests.
4. Pin the corresponding public root key IDs and public keys in the launcher's trust policy only after offline backup and rotation procedures are documented.
