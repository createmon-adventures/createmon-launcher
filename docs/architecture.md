# Architecture Overview

Createmon Adventures Launcher is a modular Kotlin Multiplatform / Compose Desktop application orchestrated with the JetBrains Amper toolchain (`./kotlin` / `.\kotlin.bat`) on JDK 21 and licensed under [`GPL-3.0-or-later`](../LICENSE).

## Module Map

### Active Desktop Launcher Modules

| Module | Path | Responsibility |
| --- | --- | --- |
| `desktopApp` | `app/desktopApp` | Compose Desktop UI shell (`CreatemonLauncherShell`), screens (`HomeScreen`, `NewsScreen`, `SettingsScreen` including `Accounts`, `Privacy`, and `About`), application state (`LauncherUiState`), and `LauncherAppController`. |
| `design-system` | `design-system` | Desktop color palette (`CreatemonTheme`), typography scale, spacing tokens, and accessible reusable Compose primitives (`LauncherComponents`). |
| `core` | `core` | Shared models (`LauncherSettings`, `ModpackManifest`, `LauncherBuildInfo`, `MemoryRecommendationEngine`), manifest validation (`ManifestValidator`), and centralized secret/path scrubber (`LogRedactor`). |
| `authentication` | `launcher/authentication` | Microsoft OAuth 2.0 + PKCE (`S256`), hardened loopback callback server (`LoopbackOAuthCallbackServer`), Xbox Live/XSTS/Minecraft Services client (`MicrosoftAuthService`), OS credential vaults (`WindowsDpapiCredentialVault`, `LinuxSecretServiceVault`, `MacOsKeychainCredentialVault`, `SessionOnlyCredentialVault`), and `AccountManager`. |
| `distribution` | `launcher/distribution` | Ed25519 manifest signature verification (`ManifestCrypto`), `DownloadOriginPolicy`, resumable streaming `DownloadEngine`, content-addressed storage (`ContentAddressableCache`), `SafePaths`, and `TransactionalInstaller`. |
| `minecraft` | `launcher/minecraft` | Official Mojang & NeoForge installers (`MojangAndNeoForgeInstaller`), Eclipse Adoptium Java 21 runtime manager (`ManagedRuntimeManager`), fail-closed `LaunchCommandBuilder`, `GameProcessManager`, and `CrashDiagnosticsAnalyzer`. |
| `platform` | `launcher/platform` | OS directory conventions (`OsPaths`), atomic `SettingsRepository`, `HardwareDetector` (OSHI), and redacted `SupportBundleExporter`. |
| `updater` | `launcher/updater` | TUF-style multi-role metadata verification (`TufTrustVerifier`) and staged `SelfUpdateService` with release channel isolation (short-circuits to `LauncherUpdateCheckResult.NotConfigured` when no trusted root keys are provisioned). |
| `createmon-api` | `integrations/createmon-api` | Optional Createmon Platform HTTP client (`HttpCreatemonPlatformApi` with redirect refusal, bounded responses, and offline cache) and Modrinth SHA-512 hash resolver (`ModrinthHashResolver`). |
| `network-routing` | `integrations/network-routing` | Bounded TCP endpoint prober (`NetworkRoutingEngine`), mutex-serialized AWS edge proxy state orchestrator (`EdgeProxyOrchestrator`), and strictly opt-in local Discord IPC adapter (`DiscordPresenceAdapter` via Windows named pipe or Linux/macOS Unix domain socket). |
| `manifest-generator` | `tools/manifest-generator` | Hardened CLI utility for generating Ed25519 keys (`0600` permissions), hashing modpack directories, and signing modpack manifests with strict sequence monotonicity. |

### Unused KMP Template Scaffolds

The repository currently retains the initial multiplatform project scaffolds (`app/androidApp`, `app/iosApp`, `app/webApp`, `app/shared`, `server`, `core/src/GreetingUtil.kt`). They are **not** built or distributed as part of the Createmon Adventures desktop launcher and contain no authentication logic, credentials, or Minecraft assets.

## Security & Trust Boundaries

1. **UI Layer (`app/desktopApp`) ↔ Domain Engines (`launcher/*`)**:
   - The UI never handles raw Microsoft passwords or constructs Minecraft CLI arguments directly.
   - Launch requests must pass through `AccountManager.acquireValidLaunchToken` (requiring `entitlementVerified == true`, non-expired Minecraft credentials, and account UUID consistency on refresh) and `LaunchCommandBuilder.build` (independent fail-closed validation).
2. **Loopback OAuth Boundary (`LoopbackOAuthCallbackServer`)**:
   - Ephemeral localhost-only listener (`127.0.0.1` + best-effort paired `::1`) restricted to `GET /callback`, loopback remote address & HTTP `Host` header validation (DNS-rebinding defense), single-use `AtomicBoolean` replay guard, constant-time anti-CSRF `state` verification, expiry enforcement, and strict HTML/CSP response headers.
3. **External Network Boundary (`DownloadOriginPolicy` & HTTP Clients)**:
   - All production downloads and API calls enforce `https://` via strict `URI` host parsing, disable automatic redirect following (`followRedirects = false`), validate every redirect hop manually where redirects are needed (max 5 hops), enforce streaming byte ceilings, and verify cryptographic hashes (SHA-256 / SHA-1) before promoting files into cache or instance directories.
4. **Filesystem & Player Data Boundary (`SafePaths`, `ManifestValidator`, `TransactionalInstaller`)**:
   - All manifest and library relative paths are normalized, validated against traversal, reserved Windows device names, symlinks, broken symlinks, and Windows NTFS junctions (`LinkOption.NOFOLLOW_LINKS` + `isSymbolicLink || isOther`), and checked against protected player paths (`saves/`, `screenshots/`, `options.txt`, `servers.dat`, etc.) so updates and repairs never overwrite or delete player worlds or personal settings.
5. **Diagnostic Boundary (`LogRedactor`, `SupportBundleExporter`)**:
   - All exception summaries, redacted launch command strings, and user-exported diagnostic archives scrub access/refresh credentials, JWTs, OAuth codes/states, PKCE verifiers, XBL headers, and user home directory paths.
