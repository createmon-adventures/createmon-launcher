# Createmon Adventures Launcher

A community-developed, open-source desktop game launcher for **Createmon Adventures**, built with Kotlin Multiplatform and Compose Desktop for Windows, Linux, and macOS.

> **Current Approval Status**
> **Microsoft/Mojang Minecraft Services AppID approval is pending. Production authentication availability has not yet been verified.**
> Live end-to-end sign-in against Mojang's Minecraft Services (`login_with_xbox`) cannot succeed until the submitted Application ID review is approved. All authentication tests in this repository currently run against deterministic local HTTP mocks.

> **Mandatory Disclaimer**
> **NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**

---

## Overview

Createmon Adventures Launcher installs, updates, verifies, and launches the **Createmon Adventures** modded Minecraft environment for legitimately licensed **Minecraft: Java Edition** players.

- **Licence**: GNU General Public License v3.0 or later ([`GPL-3.0-or-later`](LICENSE))
- **Target game**: Minecraft: Java Edition `1.21.1`
- **Mod loader**: NeoForge (`21.1.266`)
- **Runtime**: Java `21`
- **Desktop targets**: Windows x64, Linux x64, macOS (JVM Desktop)
- **Community principles**: Free open-source launcher, fair gameplay, zero background telemetry, explicit opt-in for optional integrations, and no authentication or ownership bypasses.

---

## Implemented vs. Planned Functionality

| Capability | Current Status | Notes |
| --- | --- | --- |
| Microsoft OAuth 2.0 + PKCE (`S256`) via system browser & loopback callback | **Implemented (mock-tested; live verification pending AppID approval)** | Public client ID `14d2899e-135a-421a-baa2-c8e9e8d995b7`; registered redirect `http://localhost/callback`, runtime `http://localhost:<ephemeral-port>/callback`; no client secret distributed. Enforces loopback remote IP and `Host` header validation against DNS rebinding. |
| Xbox Live → XSTS → Minecraft Services exchange & ownership check | **Implemented (mock-tested; live verification pending AppID approval)** | Verifies both `/entitlements/mcstore` and `/minecraft/profile` before launch authorization, and enforces account UUID match on session refresh. |
| Fail-closed launch authorization | **Implemented & unit-tested** | Rejects missing/unverified entitlement, expired sessions, blank/placeholder credentials, and invalid UUID/username. No offline or cracked mode exists. |
| OS credential storage | **Implemented & unit-tested** | Windows DPAPI (`CryptProtectData`), Linux Secret Service (`secret-tool`), macOS Keychain (`/usr/bin/security -i` via stdin, never argv), and session-only in-memory fallback (never plaintext JSON). |
| Account management & credential wipe | **Implemented & unit-tested** | Multi-account switching, sign-in cancellation, per-account sign-out, and **Remove all local accounts** (`AccountManager.clearAllAccounts`). |
| Signed modpack manifest verification (Ed25519) & transactional installer | **Implemented & unit-tested** | Verifies Ed25519 signatures, rollback sequence floor, SHA-256 hashes, content-addressed cache, disk-space preflight, NTFS junction/symlink escape protection, atomic apply/rollback, and player-data protection (`saves/`, `screenshots/`, `options.txt`, etc.). |
| Vanilla Minecraft & NeoForge installation | **Implemented (unit-tested; live end-to-end launch pending AppID approval)** | Downloads exclusively from official Mojang (`piston-meta.mojang.com`, `libraries.minecraft.net`, `resources.download.minecraft.net`) and NeoForge (`maven.neoforged.net`) origins with streaming hash verification. |
| Download engine origin allowlist & redirect validation | **Implemented & unit-tested** | HTTPS-only, approved host allowlist, manual redirect validation (max 5 hops), streaming byte-ceiling enforcement, SHA-256 verification. |
| Self-updater (TUF-style metadata verification) | **Implemented; disabled until signing keys & feed are configured** | Enforces Ed25519 signature threshold, release sequence rollback floor, and release channel isolation; short-circuits to `NotConfigured` with zero outbound HTTP when no trusted root keys are configured. |
| Network route diagnostics & regional edge proxy orchestration | **Implemented (API backend optional)** | Bounded TCP probing (skipped when server is known offline), host:port cache isolation, and optional Createmon Platform API integration (`NotConfigured` when unset). |
| Discord Rich Presence (App ID `1574893413541613799`) | **Implemented; strictly opt-in (disabled by default)** | Local IPC only (Windows named pipe and Unix domain socket on Linux/macOS); sends only `"Createmon Adventures"` and active release channel when enabled; clears on disable/exit. |
| Redacted diagnostic support bundle export | **Implemented & unit-tested** | Scrubs access/refresh credentials, JWTs, XBL headers, OAuth codes/states, and user home paths before zipping. |
| Code-signed native installers (Windows Authenticode / macOS notarization) | **Planned (owner signing certificates required)** | Packaging scripts under `packaging/` bundle `LICENSE`, `THIRD_PARTY_NOTICES.md`, `TRADEMARKS.md`, and emit GPL Corresponding Source archives; release workflow is manual-only and produces unsigned builds until certificates are configured. |
| Live Createmon Platform API & production signed modpack feed | **Planned (infrastructure deployment pending)** | Launcher handles unconfigured endpoints gracefully without fabricating live status. |
| Mobile / Web KMP targets (`androidApp`, `iosApp`, `webApp`, `server`) | **Unused KMP template scaffolds** | Retained from initial project setup; only the JVM desktop launcher is active. |

---

## Microsoft & Mojang Reviewer Guide

This section maps key AppID review questions directly to the implementation and automated tests:

1. **What does the launcher do?**
   Installs, verifies, repairs, and launches the Createmon Adventures Minecraft `1.21.1` / NeoForge `21.1.266` modpack for legitimately licensed Minecraft: Java Edition players.
2. **Who operates it?**
   The Createmon Adventures community project (`https://github.com/createmon-adventures/createmon-launcher`). Formal operator contact details required prior to public binary release are tracked in [PRIVACY.md](PRIVACY.md) and [GOVERNANCE.md](GOVERNANCE.md).
3. **Why does it require Minecraft authentication access?**
   To authenticate legitimately licensed Minecraft: Java Edition accounts and obtain short-lived Minecraft session credentials required to launch Minecraft legitimately and join online-mode servers.
4. **Does it require legitimate game ownership?**
   Yes. [`MicrosoftAuthService`](launcher/authentication/src/au/galaxynexus/createmon/auth/MicrosoftAuthService.kt) verifies both `/entitlements/mcstore` and `/minecraft/profile` and sets `entitlementVerified = true` only after both succeed.
5. **Can ownership checks be bypassed?**
   No. There is no offline mode, no demo bypass, and no developer auth bypass. [`AccountManager.acquireValidLaunchToken`](launcher/authentication/src/au/galaxynexus/createmon/auth/AccountManager.kt) enforces `StoredAccountTokens.isValidForLaunch(...)` and account UUID match on refresh, and [`LaunchCommandBuilder.build`](launcher/minecraft/src/au/galaxynexus/createmon/minecraft/LaunchCommandBuilder.kt) rejects blank, malformed, or placeholder credentials.
6. **Does it collect Microsoft account passwords?**
   No. Sign-in opens the user's default system browser to Microsoft's official authorization endpoint using OAuth 2.0 Authorization Code Flow with PKCE (`S256`) and public client ID `14d2899e-135a-421a-baa2-c8e9e8d995b7`. No embedded WebView or password prompt exists. See [`PkceOAuthFlow.kt`](launcher/authentication/src/au/galaxynexus/createmon/auth/PkceOAuthFlow.kt).
7. **How are account credentials stored?**
   Never in plaintext files. Windows uses DPAPI (`CryptProtectData`) with buffer zeroing; Linux uses the system keyring via `secret-tool` (libsecret); macOS uses the system Keychain via `/usr/bin/security -i` over stdin (never command-line arguments); unsupported environments fall back to session-only in-memory storage. See [`CredentialVault.kt`](launcher/authentication/src/au/galaxynexus/createmon/auth/CredentialVault.kt).
8. **Does it respect account and multiplayer restrictions?**
   Yes. XSTS error codes (`2148916233` no Xbox profile, `2148916235` region unavailable, `2148916236`/`2148916237` adult verification required, `2148916238` child account family consent required, `2148916227` suspended) are surfaced explicitly and never bypassed.
9. **Where are Minecraft files obtained?**
   Directly from official Mojang endpoints (`piston-meta.mojang.com`, `libraries.minecraft.net`, `resources.download.minecraft.net`) and NeoForge (`maven.neoforged.net`) with host allowlisting and streaming checksum verification. No Mojang JARs or assets are redistributed in this repository. See [`MojangAndNeoForgeInstaller.kt`](launcher/minecraft/src/au/galaxynexus/createmon/minecraft/MojangAndNeoForgeInstaller.kt).
10. **How is third-party content distributed?**
    Through Ed25519-signed modpack manifests referencing approved upstream hosts (such as Modrinth CDN) and verified SHA-256 hashes. See [`docs/distribution.md`](docs/distribution.md).
11. **What information is shared with external services?**
    Only what is required for authentication (Microsoft/Xbox/Mojang), official game/loader/runtime/mod downloads, optional Createmon status endpoints (when configured), and optional local Discord IPC (disabled by default). Zero telemetry or advertising SDKs. See [PRIVACY.md](PRIVACY.md) and [`docs/privacy.md`](docs/privacy.md).
12. **Where are the security and authentication tests?**
    - Authentication, loopback DNS-rebinding, macOS Keychain & account isolation tests: [`AuthenticationTest.kt`](launcher/authentication/test/au/galaxynexus/createmon/auth/AuthenticationTest.kt)
    - Launch fail-closed & installer origin tests: [`MinecraftEngineTest.kt`](launcher/minecraft/test/au/galaxynexus/createmon/minecraft/MinecraftEngineTest.kt)
    - Download origin, redirect, hash, rollback & player-data tests: [`DownloadEngineAndInstallerIntegrationTest.kt`](launcher/distribution/test/au/galaxynexus/createmon/distribution/DownloadEngineAndInstallerIntegrationTest.kt)
    - Manifest signature, zip-slip & symlink escape tests: [`ManifestSigningAndSecurityTest.kt`](launcher/distribution/test/au/galaxynexus/createmon/distribution/ManifestSigningAndSecurityTest.kt)
    - Platform API redirect/UUID & Modrinth hash-resolver tests: [`CreatemonApiTest.kt`](integrations/createmon-api/test/au/galaxynexus/createmon/api/CreatemonApiTest.kt)
    - Network routing, edge proxy & Discord privacy tests: [`NetworkRoutingTest.kt`](integrations/network-routing/test/au/galaxynexus/createmon/network/NetworkRoutingTest.kt)
    - Updater TUF, rollback & channel-isolation tests: [`UpdaterAndTufTest.kt`](launcher/updater/test/au/galaxynexus/createmon/updater/UpdaterAndTufTest.kt)
    - Log & support bundle redaction tests: [`CoreFoundationTest.kt`](core/test/au/galaxynexus/createmon/core/CoreFoundationTest.kt), [`PlatformServicesTest.kt`](launcher/platform/test/au/galaxynexus/createmon/platform/PlatformServicesTest.kt)

---

## Architecture Summary

The project uses Kotlin Multiplatform with the JetBrains Amper build wrapper (`./kotlin` / `.\kotlin.bat`) and JDK 21:

- `app/desktopApp` — Compose Desktop UI, state controller, and application entrypoint.
- `design-system` — Desktop theme, typography, tokens, and reusable accessible UI primitives.
- `core` — Shared domain models, manifest schema/validation, settings validation, and [`LogRedactor`](core/src/au/galaxynexus/createmon/core/security/LogRedactor.kt).
- `launcher/authentication` — Microsoft OAuth 2.0 + PKCE, hardened loopback callback server, XBL/XSTS/Minecraft Services exchange, OS credential vault (Windows DPAPI, Linux Secret Service, macOS Keychain, session-only fallback), and [`AccountManager`](launcher/authentication/src/au/galaxynexus/createmon/auth/AccountManager.kt).
- `launcher/distribution` — Ed25519 manifest verification, download origin policy, resumable download engine, content-addressed cache, and transactional installer.
- `launcher/minecraft` — Official Mojang & NeoForge installers, Adoptium Java 21 runtime manager, fail-closed launch command builder, process lifecycle, and crash analyzer.
- `launcher/platform` — OS path resolution, atomic settings persistence, hardware detection, and redacted support bundle export.
- `launcher/updater` — TUF-style metadata verification and staged launcher updater (inactive until root keys are provisioned).
- `integrations/createmon-api` — Optional Createmon Platform HTTP client and Modrinth SHA-512 hash resolver.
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
- [Minecraft, Microsoft & Licensing Compliance Matrix](docs/compliance.md)
- [Modpack Distribution & Integrity](docs/distribution.md)
- [Privacy Technical Inventory](docs/privacy.md)
- [Development Guide](docs/development.md)
- [Release Process & Corresponding Source](docs/release-process.md)
- [Governance](GOVERNANCE.md) · [Contributing](CONTRIBUTING.md) · [Code of Conduct](CODE_OF_CONDUCT.md) · [Changelog](CHANGELOG.md)

---

## Security & Privacy

- **Security reporting**: See [SECURITY.md](SECURITY.md) for responsible disclosure instructions. Never post credentials or exploitable vulnerability details in public GitHub issues.
- **Privacy policy**: See [PRIVACY.md](PRIVACY.md). Zero background telemetry is collected, Discord Rich Presence is strictly opt-in, and exported support bundles are automatically redacted.

---

## Licence & Intellectual Property

Createmon Adventures Launcher is free software licensed under the **GNU General Public License version 3 or any later version** (`GPL-3.0-or-later`). See [LICENSE](LICENSE) for the complete, unmodified licence text.

This program is distributed in the hope that it will be useful, but **WITHOUT ANY WARRANTY**; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.

- **Third-party notices & GPL compatibility analysis**: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
- **Trademark & branding policy**: [TRADEMARKS.md](TRADEMARKS.md)
- **Corresponding Source**: Every tagged binary distribution includes its exact Corresponding Source archive (`createmon-launcher-<version>-src.tar.gz`), build scripts, and packaging scripts in accordance with GPL v3 §6. See [`docs/release-process.md`](docs/release-process.md).
- **Minecraft & proprietary components**: Minecraft: Java Edition binaries, assets, and libraries are NOT included in this repository and are NOT licensed under the GPL; they are downloaded separately from official Mojang endpoints for legitimately licensed players.
