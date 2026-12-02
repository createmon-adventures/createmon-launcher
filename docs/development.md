# Development Guide

## Prerequisites

- **JDK 21** (Eclipse Temurin 21 recommended)
- **Git**
- Windows 10/11, Linux (x64), or macOS

The repository includes the JetBrains Amper build wrapper (`./kotlin` on Linux/macOS and `.\kotlin.bat` on Windows). No separate Gradle installation is required.

## Common Commands

### Run All Tests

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

- Automated tests in `launcher/authentication` use deterministic in-process HTTP servers (`com.sun.net.httpserver.HttpServer`) and Ktor `MockEngine` to verify the full 6-stage OAuth + PKCE → XBL → XSTS → Minecraft Services → Entitlement → Profile flow, loopback security controls, and vault persistence.
- **Microsoft/Mojang Minecraft Services AppID approval is currently pending.** Live sign-in against Mojang's `login_with_xbox` endpoint will return a `403` application registration error until Mojang approves Client ID `14d2899e-135a-421a-baa2-c8e9e8d995b7`.
- Never disable or weaken ownership checks or token validation to work around pending approval.

## Packaging Scripts (Maintainers)

Platform packaging scripts live under `packaging/`:

- `packaging/build-windows-installer.ps1`
- `packaging/build-linux-package.sh`
- `packaging/build-macos-bundle.sh`

Produced packages are **unsigned** unless code-signing credentials (Windows Authenticode / Apple Developer ID) are provided in the build environment. Do not distribute unsigned installers as official production releases.

## Repository Hygiene

- Never commit `.idea/`, `build/`, `.env*`, private keys, credential vault files, or personal workstation paths.
- Keep `libs.versions.toml` and module `module.yaml` versions pinned and reviewed for CVEs before merging updates.
