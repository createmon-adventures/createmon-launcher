# Architecture Overview

Createmon Adventures Launcher is a modular Kotlin Multiplatform / Compose Desktop application orchestrated with the JetBrains Amper toolchain (`./kotlin` / `.\kotlin.bat`) on JDK 21.

## Module Map

### Active Desktop Launcher Modules

| Module | Path | Responsibility |
| --- | --- | --- |
| `desktopApp` | `app/desktopApp` | Compose Desktop UI shell, screens (`Play`, `Mods`, `Diagnostics`, `Settings`), application state (`LauncherState`), and `LauncherAppController`. |
| `design-system` | `design-system` | Desktop color palette, typography scale, spacing tokens, and reusable Compose primitives. |
| `core` | `core` | Shared models (`LauncherSettings`, `ModpackManifest`, `MemoryRecommendationEngine`), manifest validation (`ManifestValidator`), and centralized secret/path scrubber (`LogRedactor`). |
| `authentication` | `launcher/authentication` | Microsoft OAuth 2.0 + PKCE (`S256`), hardened loopback callback server, Xbox Live/XSTS/Minecraft Services client, OS credential vaults (DPAPI / libsecret / session-only), and `AccountManager`. |
| `distribution` | `launcher/distribution` | Ed25519 manifest signature verification, `DownloadOriginPolicy`, resumable streaming `DownloadEngine`, content-addressed storage (`ContentAddressedCache`), `SafePaths`, and `TransactionalInstaller`. |
| `minecraft` | `launcher/minecraft` | Official Mojang & NeoForge installers, Eclipse Adoptium Java 21 runtime manager, fail-closed `LaunchCommandBuilder`, `GameProcessManager`, and `CrashDiagnosticsAnalyzer`. |
| `platform` | `launcher/platform` | OS directory conventions (`OsPaths`), atomic `SettingsRepository`, `HardwareDetector` (OSHI), and redacted `SupportBundleExporter`. |
| `updater` | `launcher/updater` | TUF-style metadata verification (`TufVerifier`) and staged `SelfUpdateService` (short-circuits to `NotConfigured` when no trusted root keys are provisioned). |
| `createmon-api` | `integrations/createmon-api` | Optional Createmon Platform HTTP client (server status, news/events, signed manifest feed, proxy orchestration) and Modrinth SHA-512/SHA-1 hash resolver. |
| `network-routing` | `integrations/network-routing` | Bounded TCP endpoint prober (`NetworkRoutingEngine`), AWS edge proxy state orchestrator, and strictly opt-in local Discord IPC adapter (`DiscordPresenceAdapter`). |
| `manifest-generator` | `tools/manifest-generator` | CLI utility for hashing modpack files and generating Ed25519-signed modpack manifests. |

### Unused KMP Template Scaffolds

The repository currently retains the initial multiplatform project scaffolds (`app/androidApp`, `app/iosApp`, `app/webApp`, `app/shared`, `server`, `core/src/GreetingUtil.kt`). They are **not** built or distributed as part of the Createmon Adventures desktop launcher and contain no authentication logic, credentials, or Minecraft assets.

## Security & Trust Boundaries

1. **UI Layer (`app/desktopApp`) ↔ Domain Engines (`launcher/*`)**:
   - The UI never handles raw Microsoft passwords or constructs Minecraft CLI arguments directly.
   - Launch requests must pass through `AccountManager.getValidSessionForLaunch` (requiring `entitlementVerified == true` and valid non-expired Minecraft access token) and `LaunchCommandBuilder.build` (fail-closed validation).
2. **Loopback OAuth Boundary (`LoopbackOAuthCallbackServer`)**:
   - Ephemeral localhost-only listener (`127.0.0.1` + best-effort paired `::1`) restricted to `GET /callback`, single-use `AtomicBoolean` replay guard, constant-time anti-CSRF `state` verification, expiry enforcement, and strict HTML/CSP response headers.
3. **External Network Boundary (`DownloadOriginPolicy`)**:
   - All production downloads enforce `https://`, approved host allowlists, manual redirect validation (max 5 hops), streaming byte-ceiling abort, and cryptographic hash verification (SHA-256 / SHA-1) before placing files into cache or instance directories.
4. **Filesystem & Player Data Boundary (`SafePaths`, `ManifestValidator`, `TransactionalInstaller`)**:
   - All manifest and library relative paths are normalized, validated against traversal/reserved names/symlinks, and checked against protected player paths (`saves/`, `screenshots/`, `options.txt`, `servers.dat`, etc.) so updates and repairs never overwrite or delete player worlds or personal settings.
5. **Diagnostic Boundary (`LogRedactor`, `SupportBundleExporter`)**:
   - All exception summaries, redacted launch command strings, and user-exported diagnostic archives scrub access/refresh tokens, JWTs, OAuth codes, PKCE verifiers, XBL headers, and user home directory paths.
