# Development Guide

## Prerequisites

- **JDK 21** (Eclipse Temurin 21 recommended)
- **Git**
- Windows 10/11, Linux (x64), or macOS

The repository includes the JetBrains Amper build wrapper (`./kotlin` on Linux/macOS and `.\kotlin.bat` on Windows). No separate Gradle installation is required.

## Common Commands

### Run All Active JVM Tests

Windows (PowerShell):

```powershell
.\kotlin.bat test -m core -p jvm
.\kotlin.bat test -m platform -m distribution -m authentication -m minecraft -m createmon-api -m network-routing -m updater -m desktopApp
```

Linux / macOS:

```bash
chmod +x ./kotlin
./kotlin test -m core -p jvm
./kotlin test -m platform -m distribution -m authentication -m minecraft -m createmon-api -m network-routing -m updater -m desktopApp
```

*(Note: Always pass `-p jvm` when running tests for the multiplatform `core` module so Amper runs the JVM test suite without downloading browser/Node toolchains for unused JS/Wasm targets.)*

### Build Desktop Application & CLI Tools

```powershell
.\kotlin.bat build -m design-system -m desktopApp -m manifest-generator
```

### Run Desktop Launcher Locally

```powershell
.\kotlin.bat run -m desktopApp
```

### Inspect Resolved Dependencies

```powershell
.\kotlin.bat show dependencies -m desktopApp
.\kotlin.bat show dependencies -m authentication
```

## Testing Notes: Mocked vs. Live Authentication

- Automated tests in `launcher/authentication` use deterministic in-process HTTP servers (`com.sun.net.httpserver.HttpServer`) and an injectable `VaultCommandRunner` to verify the full 6-stage OAuth + PKCE → XBL → XSTS → Minecraft Services → Entitlement → Profile flow, loopback DNS-rebinding & CSRF/replay controls, macOS Keychain stdin transport, and vault persistence.
- **Microsoft/Mojang Minecraft Services AppID approval is currently pending.** Live sign-in against Mojang's `login_with_xbox` endpoint will return a `403` application registration error until Mojang approves Client ID `14d2899e-135a-421a-baa2-c8e9e8d995b7`.
- Never disable or weaken ownership checks or credential validation to work around pending approval.

## Packaging Scripts (Maintainers)

Platform packaging scripts live under `packaging/`:

- `packaging/build-windows-installer.ps1`
- `packaging/build-linux-package.sh`
- `packaging/build-macos-bundle.sh`

All scripts require a strict numeric `X.Y.Z` version for `jpackage`, bundle `LICENSE`, `THIRD_PARTY_NOTICES.md`, and `TRADEMARKS.md`, and export a `GPL-3.0-or-later` Corresponding Source archive (`git archive`). Produced packages are **unsigned** unless code-signing credentials (Windows Authenticode / Apple Developer ID) are provided in the build environment. See [`docs/release-process.md`](release-process.md).

## Repository Hygiene

- Never commit `.idea/`, `build/`, `.env*`, private keys (`*.key`, `*.key.b64`, `*.pem`), credential vault files, support bundles, or personal workstation paths.
- Every first-party `.kt` file under `au/galaxynexus/createmon/` must include `SPDX-License-Identifier: GPL-3.0-or-later` at the top of the file.
- Keep `libs.versions.toml` and module `module.yaml` versions pinned and reviewed for CVEs and `GPL-3.0-or-later` compatibility before merging updates.
