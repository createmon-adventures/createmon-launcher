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

- **Zero telemetry by default**: The launcher does not send analytics, advertising identifiers, or behavioral tracking data.
- **No passwords handled**: Microsoft account sign-in happens exclusively in your operating system's default web browser. The launcher never sees or stores your Microsoft password.
- **Local-first storage**: Settings, game instances, caches, logs, and encrypted account tokens remain on your local machine.

## 3. Information Processed Locally

| Data Category | Purpose | Storage Location & Protection |
| --- | --- | --- |
| Minecraft UUID & Username | Display signed-in profile and pass required launch arguments to Minecraft | Local account index (`accounts.json`); no tokens stored in this file |
| OAuth Refresh Token & Short-Lived Minecraft Access Token | Authenticate with Minecraft Services and refresh expired sessions without frequent re-login | Encrypted via Windows DPAPI (`CryptProtectData`) on Windows, system keyring (`secret-tool` / libsecret) on Linux, or session-only in-memory storage when no OS vault is available |
| Launcher Settings & Memory Preferences | Remember RAM allocation, release channel, window preferences, and privacy toggles | Local `settings.json` inside your OS user config/data directory |
| Hardware Summary (CPU, RAM, GPU, OS, Java version) | Recommend safe RAM allocation and diagnose launch issues locally | Computed locally on demand; never transmitted automatically |
| Diagnostic Logs & Exported Support Bundles | Help you troubleshoot crashes or share redacted diagnostics voluntarily | Written locally; tokens, JWTs, OAuth codes, XBL headers, and user home paths are scrubbed via `LogRedactor` |

## 4. External Services Contacted

The launcher only communicates with the following external services when needed for explicit user actions:

1. **Microsoft Identity Platform (`login.microsoftonline.com`)** — OAuth 2.0 + PKCE authorization and token refresh during sign-in.
2. **Xbox Live & XSTS (`user.auth.xboxlive.com`, `xsts.auth.xboxlive.com`)** — Exchange Microsoft tokens for Xbox Live/XSTS tokens required by Mojang.
3. **Mojang / Minecraft Services (`api.minecraftservices.com`, `piston-meta.mojang.com`, `libraries.minecraft.net`, `resources.download.minecraft.net`)** — Verify Minecraft: Java Edition ownership, fetch player profile, and download official game files.
4. **NeoForge Maven (`maven.neoforged.net`)** — Download and verify the official NeoForge mod loader installer.
5. **Eclipse Adoptium (`api.adoptium.net`, `github.com` / Adoptium CDN)** — Download a managed Java 21 runtime when requested.
6. **Modrinth / Approved Modpack Content Hosts (e.g., `cdn.modrinth.com`, `api.modrinth.com`)** — Download hash-verified modpack files declared in signed manifests.
7. **Createmon Platform Services (Optional, when configured)** — Server status, news/events, signed manifests, and optional regional edge proxy routing. When unconfigured, no requests are sent.
8. **Discord Desktop Client (Strictly Opt-In, Local IPC Only)** — Disabled by default (`PrivacySettings.discordRichPresenceEnabled = false`). When explicitly enabled by the user, sends local Rich Presence state (e.g., menu/in-game status) to the locally running Discord client over OS IPC using Application ID `1574893413541613799`. Clearing the toggle immediately clears presence and closes the local IPC pipe.

## 5. Telemetry & Diagnostics

- `PrivacySettings.anonymousDiagnosticsOptIn` defaults to `false`. Currently, no automated telemetry upload endpoint is implemented.
- **Support Bundle Export** is strictly user-initiated. Before writing the ZIP archive, `SupportBundleExporter` shows a preview of included files and redacts credentials and user home directory paths.

## 6. Data Retention & Local Deletion

- **Sign Out**: Signing out immediately removes the account's tokens from the OS credential vault (`CredentialVault.delete`) and removes the account metadata entry.
- **Revoked / Expired Sessions**: If Microsoft rejects a refresh token as revoked or invalid, the launcher automatically deletes the stored credentials from the vault.
- **Full Local Deletion**: Because launcher state is stored locally in your standard OS application directories (`%LOCALAPPDATA%\Createmon Adventures` on Windows, XDG data/config/cache directories on Linux, `~/Library/Application Support/Createmon Adventures` on macOS), deleting those directories removes all local launcher data.

## 7. Your Controls

Within **Settings → Privacy**, you can:

- Enable or disable **Discord Rich Presence** (disabled by default).
- Review and control crash report prompts.
- Sign out and wipe cached account credentials at any time.

See [`docs/privacy.md`](docs/privacy.md) for the technical data-flow inventory.
