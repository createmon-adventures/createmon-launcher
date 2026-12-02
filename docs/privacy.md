# Technical Privacy & Data-Flow Reference

This technical companion to [PRIVACY.md](../PRIVACY.md) maps every data category directly to the code that handles it.

## 1. Local Storage Inventory

Managed via [`OsPaths`](../launcher/platform/src/au/galaxynexus/createmon/platform/OsPaths.kt):

- **Windows**: `%LOCALAPPDATA%\Createmon Adventures`
- **Linux**: XDG conventions (`$XDG_DATA_HOME/createmon-adventures`, `$XDG_CONFIG_HOME/createmon-adventures`, `$XDG_CACHE_HOME/createmon-adventures`)
- **macOS**: `~/Library/Application Support/Createmon Adventures` and `~/Library/Caches/Createmon Adventures`

Files written locally:

- `settings.json` — Non-secret launcher preferences (`SettingsRepository.kt`).
- `accounts.json` — Signed-in Minecraft UUIDs, usernames, and active account selection; **contains no tokens** (`AccountManager.kt`).
- OS Credential Vault (`WindowsDpapiCredentialVault` / `LinuxSecretServiceVault`) — Encrypted OAuth refresh token and short-lived Minecraft session token (`CredentialVault.kt`).
- `cache/`, `instances/`, `runtimes/`, `logs/` — Downloaded game/mod files, player worlds, Java runtime, and redacted local logs.

## 2. Privacy Defaults in Code

Defined in [`PrivacySettings`](../core/src/au/galaxynexus/createmon/core/model/LauncherSettings.kt):

- `anonymousDiagnosticsOptIn = false`
- `crashReportPromptEnabled = true`
- `discordRichPresenceEnabled = false`

Verified by automated tests in [`PlatformServicesTest.kt`](../launcher/platform/test/au/galaxynexus/createmon/platform/PlatformServicesTest.kt) and [`NetworkRoutingTest.kt`](../integrations/network-routing/test/au/galaxynexus/createmon/network/NetworkRoutingTest.kt).

## 3. Redaction Controls

[`LogRedactor`](../core/src/au/galaxynexus/createmon/core/security/LogRedactor.kt) scrubs:

- `--accessToken`, `--refreshToken`, `--xuid`, `--clientId`, and `--flag=value` variants
- `Authorization: Bearer ...` and JWT strings (`eyJ...`)
- `XBL3.0 x=<uhs>;<token>` and `d=<RpsTicket>` strings
- OAuth query parameters (`code`, `state`, `code_verifier`, `access_token`, `refresh_token`, `id_token`)
- JSON fields containing tokens, codes, secrets, or verifiers
- Windows (`C:\Users\<name>`), macOS (`/Users/<name>`), and Linux (`/home/<name>`) home directory paths

[`SupportBundleExporter`](../launcher/platform/src/au/galaxynexus/createmon/platform/SupportBundleExporter.kt) passes exported settings and logs through `LogRedactor` and generates a user-visible preview prior to writing any ZIP archive.

## 4. Discord Rich Presence Isolation

[`DiscordPresenceAdapter`](../integrations/network-routing/src/au/galaxynexus/createmon/network/DiscordPresenceAdapter.kt):

- Does **not** open any IPC pipe or socket when `discordRichPresenceEnabled == false`.
- Uses public Discord Application ID `1574893413541613799` (validated against Snowflake regex `^\d{17,20}$`).
- Communicates only with the local Discord desktop IPC socket/pipe (no Discord REST API token or OAuth login).
- Sends an explicit `SET_ACTIVITY` payload with `activity: null` before closing the pipe when disabled or closed.
- Applies a 30-second cooldown after IPC connection failures to avoid busy-looping when Discord is not running.
