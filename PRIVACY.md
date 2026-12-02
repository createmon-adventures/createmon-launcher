# Privacy Policy — Createmon Adventures Launcher

> **Notice**: This document describes the **actual implemented behavior** of the Createmon Adventures Launcher source code in this repository.
>
> **Owner Action Required Before Public Binary Release**: The formal legal operator entity name, jurisdiction, and privacy contact email address have not yet been finalized by the project owner and must be populated here prior to distributing public binaries.

---

## 1. Who Operates the Launcher

Createmon Adventures Launcher is developed and maintained for the **Createmon Adventures** community (`https://github.com/createmon-adventures/createmon-launcher`).

- **Operator / Legal Entity**: `[Owner action required before public binary release]`
- **Privacy Contact**: `[Owner action required before public binary release]`

## 2. Principles

- **Zero background telemetry**: The launcher collects no analytics, advertising identifiers, or behavioral tracking data.
- **No passwords handled**: Microsoft account sign-in happens exclusively in your operating system's default web browser. The launcher never sees or stores your Microsoft password.
- **Local-first storage**: Settings, game instances, caches, logs, and encrypted account credentials remain on your local machine.
- **Explicit opt-in for optional integrations**: Discord Rich Presence is disabled by default (`PrivacySettings.discordRichPresenceEnabled = false`).

## 3. Information Processed Locally

| Data Category | Purpose | Storage Location & Protection |
| --- | --- | --- |
| Minecraft UUID, Username & optional skin/cape URL | Display signed-in profile and pass required launch arguments to Minecraft | Local account index (`accounts.json`); no credentials stored in this file |
| Microsoft Refresh & Short-Lived Minecraft Session Credentials | Authenticate with Minecraft Services and refresh expired sessions without frequent re-login | Encrypted via Windows DPAPI (`CryptProtectData`) on Windows, system keyring (`secret-tool` / libsecret) on Linux, macOS Keychain (`/usr/bin/security -i` via stdin) on macOS, or session-only in-memory storage (`SessionOnlyCredentialVault`) when no OS vault is available |
| Launcher Settings & Memory Preferences | Remember RAM allocation, release channel, window preferences, and privacy toggles | Local `settings.json` inside your OS user config/data directory |
| Hardware Summary (CPU, RAM, GPU, OS, Java version) | Recommend safe RAM allocation and diagnose launch issues locally | Computed locally on demand; never transmitted automatically |
| Diagnostic Logs & Exported Support Bundles | Help you troubleshoot crashes or share redacted diagnostics voluntarily | Written locally; credentials, JWTs, XBL headers, OAuth codes/states, and user home paths are scrubbed via `LogRedactor` |

## 4. External Services Contacted

The launcher only communicates with the following external services when needed for explicit user actions:

1. **Microsoft Identity Platform (`login.microsoftonline.com`)** — OAuth 2.0 + PKCE authorization and session refresh during sign-in.
2. **Xbox Live & XSTS (`user.auth.xboxlive.com`, `xsts.auth.xboxlive.com`)** — Exchange Microsoft credentials for Xbox Live/XSTS assertions required by Mojang.
3. **Mojang / Minecraft Services (`api.minecraftservices.com`, `piston-meta.mojang.com`, `libraries.minecraft.net`, `resources.download.minecraft.net`)** — Verify Minecraft: Java Edition ownership, fetch player profile, and download official game files.
4. **NeoForge Maven (`maven.neoforged.net`)** — Download and verify the official NeoForge mod loader installer.
5. **Eclipse Adoptium (`api.adoptium.net`, `github.com` / Adoptium CDN)** — Download a managed Java 21 runtime when requested.
6. **Modrinth / Approved Modpack Content Hosts (`cdn.modrinth.com`, `api.modrinth.com`, `edge.forgecdn.net`, `mediafilez.forgecdn.net`)** — Download hash-verified modpack files declared in signed manifests, or resolve local mod SHA-512 hashes during optional profile import.
7. **Createmon Platform & Update Services (Optional, when configured)** — Server status, news/events, signed manifests, signed launcher update feed, and optional regional edge proxy routing. When unconfigured, no requests are sent.
8. **Minecraft Server Endpoints (User-triggered diagnostics / launch)** — TCP latency probes when you click **Run test** in Network settings (skipped automatically when the server is known offline).
9. **Discord Desktop Client (Strictly Opt-In, Local IPC Only)** — Disabled by default. When explicitly enabled by the user, sends only `"Createmon Adventures"` and your active release channel to the locally running Discord client over OS IPC (Windows named pipe or Linux/macOS Unix domain socket) using Application ID `1574893413541613799` — never credentials, Microsoft identity, or world saves. Disabling immediately clears presence and closes the IPC connection.

## 5. Telemetry & Diagnostics

- **Zero automated telemetry**: No automated analytics or crash-report upload endpoint is implemented or enabled.
- **Support Bundle Export** is strictly user-initiated. Before writing the ZIP archive, `SupportBundleExporter` shows a preview of every included file and redacts credentials and user home directory paths.

## 6. Data Retention & Local Deletion

- **Sign Out (Single Account)**: Signing out immediately deletes the account's credentials from the OS credential vault (`CredentialVault.deleteTokens`) and removes the account metadata entry.
- **Remove All Accounts**: Within **Settings → Accounts** or **Settings → Privacy**, **Remove all** calls `AccountManager.clearAllAccounts()`, which deletes every stored account's vault entry and removes `accounts.json` from disk.
- **Revoked / Expired / Mismatched Sessions**: If Microsoft rejects a refresh grant as revoked/invalid, or if a refresh returns a mismatched Minecraft UUID, the launcher automatically purges the stored credentials from the vault.
- **Full Local Deletion**: Because launcher state is stored locally in your standard OS application directories (`%LOCALAPPDATA%\Createmon Adventures` on Windows, XDG data/config/cache directories on Linux, `~/Library/Application Support/Createmon Adventures` and `~/Library/Caches/Createmon Adventures` on macOS), deleting those directories removes all local launcher data.

## 7. Your Controls

Within **Settings → Privacy** and **Settings → Accounts**, you can:

- Enable or disable **Discord Rich Presence** (disabled by default).
- Review and control crash report prompts.
- Cancel an in-progress Microsoft sign-in, sign out of an individual account, or remove all local accounts and wipe all stored credentials at any time.

See [`docs/privacy.md`](docs/privacy.md) for the complete technical outbound data-flow inventory.
