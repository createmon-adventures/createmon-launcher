# Createmon Adventures Launcher

A community-developed desktop game launcher for **Createmon Adventures**, built with Kotlin Multiplatform and Compose Desktop for Windows, Linux, and macOS.

> **Current Approval Status**
> **Microsoft/Mojang Minecraft Services AppID approval is pending. Production authentication availability has not yet been verified.**
> Live end-to-end sign-in against Mojang's Minecraft Services (`login_with_xbox`) cannot succeed until the submitted Application ID review is approved. All authentication tests in this repository currently run against deterministic local mocks.

> **Mandatory Disclaimer**
> **NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**

---

## Overview

Createmon Adventures Launcher installs, updates, verifies, and launches the **Createmon Adventures** modded Minecraft environment for legitimately licensed **Minecraft: Java Edition** players.

- **Target game**: Minecraft: Java Edition `1.21.1`
- **Mod loader**: NeoForge (`21.1.266`)
- **Runtime**: Java `21`
- **Desktop targets**: Windows x64, Linux x64, macOS (JVM Desktop)
- **Business model**: Free core launcher functionality, fair gameplay, no pay-to-win mechanics, and no authentication or ownership bypasses.

---

## Implemented vs. Planned Functionality

| Capability | Current Status | Notes |
| --- | --- | --- |
| Microsoft OAuth 2.0 + PKCE (`S256`) via system browser & loopback callback | **Implemented (mock-tested; live verification pending AppID approval)** | Public client ID `14d2899e-135a-421a-baa2-c8e9e8d995b7`; no client secret distributed. |
| Xbox Live → XSTS → Minecraft Services token exchange & ownership check | **Implemented (mock-tested; live verification pending AppID approval)** | Verifies both `/entitlements/mcstore` and `/minecraft/profile` before launch authorization. |
| Fail-closed launch authorization | **Implemented & unit-tested** | Rejects missing/unverified entitlement, expired tokens, blank/placeholder tokens, and invalid UUID/username. No offline or cracked mode exists. |
| OS credential storage | **Implemented & unit-tested** | Windows DPAPI (`CryptProtectData`), Linux Secret Service (`secret-tool`), macOS/fallback session-only in-memory storage (never plaintext JSON). |
| Signed modpack manifest verification (Ed25519) & transactional installer | **Implemented & unit-tested** | Verifies Ed25519 signatures, rollback sequence floor, SHA-256 hashes, content-addressed cache, atomic apply/rollback, and player-data protection (`saves/`, `screenshots/`, `options.txt`, etc.). |
| Vanilla Minecraft & NeoForge installation | **Implemented (unit-tested; live end-to-end launch pending AppID approval)** | Downloads exclusively from official Mojang (`piston-meta.mojang.com`, `libraries.minecraft.net`, `resources.download.minecraft.net`) and NeoForge (`maven.neoforged.net`) origins with checksum verification. |
| Download engine origin allowlist & redirect validation | **Implemented & unit-tested** | HTTPS-only, approved host allowlist, manual redirect validation (max 5 hops), streaming byte-ceiling enforcement, SHA-256 verification. |
| Self-updater (TUF-style metadata verification) | **Implemented; disabled until signing keys & feed are configured** | Short-circuits to `NotConfigured` with zero outbound HTTP when no trusted root keys are configured. |
| Network route diagnostics & regional edge proxy orchestration | **Implemented (API backend optional)** | TCP probing with bounded attempts; Createmon Platform API returns `NotConfigured` when unconfigured. |
| Discord Rich Presence (App ID `1574893413541613799`) | **Implemented; strictly opt-in (disabled by default)** | Sends local Discord IPC activity only when explicitly enabled in Settings; clears activity on disable/exit. |
| Redacted diagnostic support bundle export | **Implemented & unit-tested** | Scrubs tokens, JWTs, XBL headers, OAuth codes, and user home paths before zipping. |
| Code-signed native installers (Windows Authenticode / macOS notarization) | **Planned (owner signing certificates required)** | Packaging scripts exist under `packaging/`; release workflow is manual-only and produces unsigned builds until certificates are configured. |
| Live Createmon Platform API & production signed modpack feed | **Planned (infrastructure deployment pending)** | Launcher handles unconfigured endpoints gracefully without fabricating live status. |
| Mobile / Web KMP targets (`androidApp`, `iosApp`, `webApp`, `server`) | **Unused KMP template scaffolds** | Retained from initial project setup; only the JVM desktop launcher is active. |

---

## Microsoft & Mojang Reviewer Guide

This section maps key AppID review questions directly to the implementation and automated tests:

1. **What does the launcher do?**
   Installs, verifies, repairs, and launches the Createmon Adventures Minecraft `1.21.1` / NeoForge `21.1.266` modpack for licensed Minecraft: Java Edition players.
2. **Who operates it?**
   The Createmon Adventures community project (`https://github.com/createmon-adventures/createmon-launcher`). Formal operator contact details for public binary release are tracked in [PRIVACY.md](PRIVACY.md).
3. **Why does it require Minecraft authentication access?**
   To authenticate legitimately licensed Minecraft: Java Edition accounts and obtain short-lived Minecraft session tokens required to join online-mode servers and launch Minecraft legitimately.
4. **Does it require legitimate game ownership?**
   Yes. [`MicrosoftAuthService`](launcher/authentication/src/au/galaxynexus/createmon/auth/MicrosoftAuthService.kt) verifies both `/entitlements/mcstore` and `/minecraft/profile` and sets `entitlementVerified = true` only after both succeed.
5. **Can ownership checks be bypassed?**
   No. There is no offline mode, no demo bypass, and no developer auth bypass. [`AccountManager.getValidSessionForLaunch`](launcher/authentication/src/au/galaxynexus/createmon/auth/AccountManager.kt) enforces `StoredAccountTokens.isValidForLaunch(...)`, and [`LaunchCommandBuilder.build`](launcher/minecraft/src/au/galaxynexus/createmon/minecraft/LaunchCommandBuilder.kt) rejects blank, malformed, or placeholder credentials.
6. **Does it collect Microsoft account passwords?**
   No. Sign-in opens the user's default system browser to Microsoft's official authorization endpoint using OAuth 2.0 Authorization Code Flow with PKCE (`S256`) and public client ID `14d2899e-135a-421a-baa2-c8e9e8d995b7`. No embedded WebView or password prompt exists. See [`PkceOAuthFlow.kt`](launcher/authentication/src/au/galaxynexus/createmon/auth/PkceOAuthFlow.kt).
7. **How are account tokens stored?**
   Never in plaintext files. Windows uses DPAPI (`CryptProtectData`) with buffer zeroing; Linux uses the system keyring via `secret-tool` (libsecret); unsupported environments fall back to session-only in-memory storage. See [`CredentialVault.kt`](launcher/authentication/src/au/galaxynexus/createmon/auth/CredentialVault.kt).
8. **Does it respect account and multiplayer restrictions?**
   Yes. XSTS error codes (`2148916233` no Xbox account, `2148916235` region unavailable, `2148916236`/`2148916237` adult verification required, `2148916238` child account family consent required, `2148916227` suspended) are surfaced explicitly and never bypassed.
9. **Where are Minecraft files obtained?**
   Directly from official Mojang endpoints (`piston-meta.mojang.com`, `libraries.minecraft.net`, `resources.download.minecraft.net`) and NeoForge (`maven.neoforged.net`) with host allowlisting and checksum verification. No Mojang JARs or assets are redistributed in this repository. See [`MojangAndNeoForgeInstaller.kt`](launcher/minecraft/src/au/galaxynexus/createmon/minecraft/MojangAndNeoForgeInstaller.kt).
10. **How is third-party content distributed?**
    Through Ed25519-signed modpack manifests referencing upstream hosts (such as Modrinth CDN) and verified SHA-256 hashes. See [`docs/distribution.md`](docs/distribution.md).
11. **What information is shared with external services?**
    Only what is required for authentication (Microsoft/Xbox/Mojang), official game/loader/runtime/mod downloads, optional Createmon status endpoints (when configured), and optional local Discord IPC (disabled by default). Zero telemetry or advertising SDKs. See [PRIVACY.md](PRIVACY.md).
12. **Where are the security and authentication tests?**
    - Authentication & loopback security tests: [`AuthenticationTest.kt`](launcher/authentication/test/au/galaxynexus/createmon/auth/AuthenticationTest.kt)
    - Launch fail-closed & installer origin tests: [`MinecraftEngineTest.kt`](launcher/minecraft/test/au/galaxynexus/createmon/minecraft/MinecraftEngineTest.kt)
    - Download origin, redirect, hash, rollback & player-data tests: [`DownloadEngineAndInstallerIntegrationTest.kt`](launcher/distribution/test/au/galaxynexus/createmon/distribution/DownloadEngineAndInstallerIntegrationTest.kt)
    - Manifest signature, zip-slip & symlink escape tests: [`ManifestSigningAndSecurityTest.kt`](launcher/distribution/test/au/galaxynexus/createmon/distribution/ManifestSigningAndSecurityTest.kt)
    - Log & support bundle redaction tests: [`CoreFoundationTest.kt`](core/test/au/galaxynexus/createmon/core/CoreFoundationTest.kt), [`PlatformServicesTest.kt`](launcher/platform/test/au/galaxynexus/createmon/platform/PlatformServicesTest.kt)

---

## Architecture Summary

The project uses Kotlin Multiplatform with the JetBrains Amper build wrapper (`./kotlin` / `.\kotlin.bat`) and JDK 21:

- `app/desktopApp` — Compose Desktop UI, state controller, and application entrypoint.
- `design-system` — Desktop theme, typography, tokens, and reusable UI primitives.
- `core` — Shared domain models, manifest schema/validation, settings validation, and [`LogRedactor`](core/src/au/galaxynexus/createmon/core/security/LogRedactor.kt).
- `launcher/authentication` — Microsoft OAuth 2.0 + PKCE, hardened loopback callback server, XBL/XSTS/Minecraft Services exchange, OS credential vault, and `AccountManager`.
- `launcher/distribution` — Ed25519 manifest verification, download origin policy, resumable download engine, content-addressed cache, and transactional installer.
- `launcher/minecraft` — Official Mojang & NeoForge installers, Adoptium Java 21 runtime manager, fail-closed launch command builder, process lifecycle, and crash analyzer.
- `launcher/platform` — OS path resolution, atomic settings persistence, hardware detection, and redacted support bundle export.
- `launcher/updater` — TUF-style metadata verification and staged launcher updater (inactive until root keys are provisioned).
- `integrations/createmon-api` — Optional Createmon Platform HTTP client and Modrinth hash resolver.
- `integrations/network-routing` — TCP route prober, edge proxy orchestrator, and opt-in Discord IPC presence adapter.
- `tools/manifest-generator` — CLI tool for generating and signing modpack manifests.

See [`docs/architecture.md`](docs/architecture.md) for full details.

---

## Building and Testing from Source

### Prerequisites

- **JDK 21** (e.g., Eclipse Temurin 21)
- Internet access for initial Amper toolchain and Maven dependency resolution

### Run Tests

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

### Build Desktop Application

Windows:

```powershell
.\kotlin.bat build -m design-system -m desktopApp -m manifest-generator
```

Linux / macOS:

```bash
./kotlin build -m design-system -m desktopApp -m manifest-generator
```

### Run Desktop Application (Development)

```powershell
.\kotlin.bat run -m desktopApp
```

See [`docs/development.md`](docs/development.md) for local development details.

---

## Documentation

- [Authentication Architecture & Flow](docs/authentication.md)
- [Architecture Overview](docs/architecture.md)
- [Security Design](docs/security.md)
- [Threat Model](docs/threat-model.md)
- [Minecraft & Platform Compliance Matrix](docs/compliance.md)
- [Modpack Distribution & Integrity](docs/distribution.md)
- [Privacy Details](docs/privacy.md)
- [Development Guide](docs/development.md)

---

## Security & Privacy

- **Security reporting**: See [SECURITY.md](SECURITY.md) for responsible disclosure instructions. Never post credentials, tokens, or exploitable vulnerability details in public GitHub issues.
- **Privacy policy**: See [PRIVACY.md](PRIVACY.md). Telemetry is off by default, Discord Rich Presence is strictly opt-in, and exported support bundles are automatically redacted.

---

## License Status

**No open-source license has been selected yet.** Until the project owner adds an explicit `LICENSE` file, all rights in this repository's original source code and artwork are reserved by Createmon Adventures. Viewing this public repository for review or evaluation does not grant permission to redistribute, rebrand, or commercially exploit the launcher.

Third-party libraries and components are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) under their respective licenses.
