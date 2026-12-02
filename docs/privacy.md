# Technical Privacy & Data-Flow Reference

This technical companion to [PRIVACY.md](../PRIVACY.md) maps every local storage path, privacy default, redaction control, and outbound network call directly to the code that handles it.

## 1. Local Storage Inventory

Managed via [`OsPaths`](../launcher/platform/src/au/galaxynexus/createmon/platform/OsPaths.kt):

- **Windows**: `%LOCALAPPDATA%\Createmon Adventures`
- **Linux**: XDG conventions (`$XDG_DATA_HOME/createmon-adventures`, `$XDG_CONFIG_HOME/createmon-adventures`, `$XDG_CACHE_HOME/createmon-adventures`)
- **macOS**: `~/Library/Application Support/Createmon Adventures`, `~/Library/Caches/Createmon Adventures`, and `~/Library/Logs/Createmon Adventures`

Files written locally:

- `settings.json` — Non-secret launcher preferences (`SettingsRepository.kt`).
- `accounts.json` — Signed-in Minecraft UUIDs, usernames, optional skin/cape URLs, and active account selection; **contains no credentials** (`AccountManager.kt`).
- OS Credential Vault (`WindowsDpapiCredentialVault`, `LinuxSecretServiceVault`, `MacOsKeychainCredentialVault`, or `SessionOnlyCredentialVault`) — Encrypted OAuth refresh and short-lived Minecraft session credentials (`CredentialVault.kt`).
- `cache/`, `instances/`, `runtimes/`, `logs/`, `backups/` — Downloaded game/mod files, player worlds, Java runtime, redacted local logs, and instance backups.

## 2. Complete Outbound Network & IPC Data Inventory

| Component | Target Endpoint(s) | Trigger | Data Sent | Opt-In / Optional? |
| --- | --- | --- | --- | --- |
| `MicrosoftAuthService` + `PkceOAuthFlow` | `login.microsoftonline.com`, `user.auth.xboxlive.com`, `xsts.auth.xboxlive.com`, `api.minecraftservices.com` | User clicks **Sign in with Microsoft** or launches with an expired session | OAuth 2.0 PKCE challenge/verifier, public client ID (`14d2899e-135a-421a-baa2-c8e9e8d995b7`), auth code / refresh grant, XBL/XSTS assertions | User-initiated only |
| `MojangAndNeoForgeInstaller` | `piston-meta.mojang.com`, `libraries.minecraft.net`, `resources.download.minecraft.net`, `maven.neoforged.net` | User installs, updates, or repairs Minecraft `1.21.1` / NeoForge `21.1.266` | Standard HTTPS GET requests for version manifests, libraries, assets, and NeoForge installer | User-initiated only |
| `ManagedRuntimeManager` | `api.adoptium.net` (+ Adoptium release CDN) | User requests managed Java 21 runtime install when none is present locally | OS/architecture query parameters for Eclipse Temurin 21 | User-initiated only |
| `DownloadEngine` | Approved hosts in `DownloadOriginPolicy` (`cdn.modrinth.com`, `api.modrinth.com`, `edge.forgecdn.net`, `mediafilez.forgecdn.net`, official Mojang/NeoForge/Adoptium, or configured Createmon CDN) | User installs/updates/repairs modpack | HTTPS GET requests for hash-verified manifest artifacts | User-initiated only |
| `ModrinthHashResolver` | `api.modrinth.com/v2/version_files` | User imports a local profile directory in Installations settings | Batch of local mod JAR SHA-512 hashes (`algorithm=sha512`) and launcher User-Agent | User-initiated only |
| `HttpCreatemonPlatformApi` | Configured `CREATEMON_API_BASE_URL` (HTTPS) | App startup / News refresh / Edge proxy request (only when configured) | Unauthenticated GET for status/news/events/endpoints/manifests; authenticated `Bearer` + Minecraft UUID only for trainer profile or explicit edge proxy request | Disabled (`NotConfigured`) when unset |
| `SelfUpdateService` | Configured update feed URL (HTTPS) | User clicks **Check for updates** (only when feed AND trusted Ed25519 root keys are configured) | HTTPS GET for signed launcher update manifest | Disabled (`NotConfigured`) when unset |
| `NetworkRoutingEngine` | Configured Createmon endpoints or user-entered `host:port` | User clicks **Run test** in Network settings | TCP connect handshake only (zero payload bytes; skipped if server is known offline) | User-initiated only |
| `DiscordPresenceAdapter` | Local Discord IPC pipe (`\\.\pipe\discord-ipc-0..9` on Windows; `$XDG_RUNTIME_DIR`/`$TMPDIR` Unix domain socket `discord-ipc-0..9` on Linux/macOS) | Only when `PrivacySettings.discordRichPresenceEnabled == true` | Application ID (`1574893413541613799`), `"Createmon Adventures"`, and active release channel name | **Strictly opt-in (disabled by default)** |

No automated telemetry, analytics, crash upload, or advertising endpoints exist in the launcher.

## 3. Privacy Defaults in Code

Defined in [`PrivacySettings`](../core/src/au/galaxynexus/createmon/core/model/LauncherSettings.kt):

- `anonymousDiagnosticsOptIn = false` (no telemetry upload service is implemented; removed from interactive UI)
- `crashReportPromptEnabled = true`
- `discordRichPresenceEnabled = false`

Verified by automated tests in [`PlatformServicesTest.kt`](../launcher/platform/test/au/galaxynexus/createmon/platform/PlatformServicesTest.kt) and [`NetworkRoutingTest.kt`](../integrations/network-routing/test/au/galaxynexus/createmon/network/NetworkRoutingTest.kt).

## 4. Redaction Controls

[`LogRedactor`](../core/src/au/galaxynexus/createmon/core/security/LogRedactor.kt) scrubs:

- `--accessToken`, `--refreshToken`, `--xuid`, `--clientId`, and `--flag=value` variants
- `Authorization: Bearer ...` and JWT strings (`eyJ...`)
- `XBL3.0 x=<uhs>;<token>` and `d=<RpsTicket>` strings
- OAuth query parameters (`code`, `state`, `code_verifier`, `access_token`, `refresh_token`, `id_token`)
- JSON fields containing credentials, codes, secrets, or verifiers
- Windows (`C:\Users\<name>`), macOS (`/Users/<name>`), and Linux (`/home/<name>`) home directory paths

[`SupportBundleExporter`](../launcher/platform/src/au/galaxynexus/createmon/platform/SupportBundleExporter.kt) passes exported settings and logs through `LogRedactor` and generates a user-visible preview prior to writing any ZIP archive.

## 5. Discord Rich Presence Isolation

[`DiscordPresenceAdapter`](../integrations/network-routing/src/au/galaxynexus/createmon/network/DiscordPresenceAdapter.kt):

- Does **not** open any IPC pipe or socket when `discordRichPresenceEnabled == false`.
- Uses public Discord Application ID `1574893413541613799` (validated against Snowflake regex `^\d{17,20}$`).
- Communicates only with the local Discord desktop IPC socket/pipe (no Discord REST API credential or OAuth login).
- Sends only `"Createmon Adventures"` and active release channel metadata — never credentials, Microsoft identity, or world saves.
- Sends an explicit `SET_ACTIVITY` payload with `activity: null` before closing the pipe/socket when disabled or closed.
- Applies a 30-second cooldown after IPC connection failures and redacts error messages via `LogRedactor`.
