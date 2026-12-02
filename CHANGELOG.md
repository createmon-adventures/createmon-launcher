# Changelog

All notable changes to the **Createmon Adventures Launcher** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and releases use [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added
- Adopted **GNU General Public License v3.0 or later (`GPL-3.0-or-later`)** with canonical root [LICENSE](LICENSE), SPDX headers across all first-party Kotlin source files, updated [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) with verified dependency graph and GPL compatibility analysis, and [TRADEMARKS.md](TRADEMARKS.md).
- Added [GOVERNANCE.md](GOVERNANCE.md) and [`docs/release-process.md`](docs/release-process.md).
- Implemented `MacOsKeychainCredentialVault` using `/usr/bin/security -i` via stdin (Base64 payload, zero secrets on `argv`, buffer zeroing) and wired macOS support in `CredentialVaultFactory`.
- Implemented cross-platform Unix domain socket IPC transport in `DiscordPresenceAdapter` for Linux and macOS (pure JDK 21) alongside Windows named pipes.
- Added **Settings → Accounts** section, sign-in cancellation (`Cancel sign-in`), and **Remove all local accounts** confirmation workflow (`AccountManager.clearAllAccounts`).
- Added GPL-3.0-or-later licence, source repository, third-party notice references, AppID approval status, and official Minecraft disclaimer to **Settings → About**.
- Added Corresponding Source archive generation (`git archive`) and legal file bundling (`LICENSE`, `THIRD_PARTY_NOTICES.md`, `TRADEMARKS.md`) to Windows, Linux, and macOS packaging scripts and `.github/workflows/release.yml`.
- Added automated CI verification for `LICENSE`, first-party `SPDX-License-Identifier: GPL-3.0-or-later` headers, and macOS test coverage (`macos-14`).
- Added expanded security regression tests across `core`, `authentication`, `createmon-api`, `network-routing`, `updater`, and `desktopApp`.

### Changed
- Improved desktop accessibility and contrast: raised `textMuted` to `#8E929B` (WCAG AA), added `.toggleable` / `.selectable` / `.focusable` / `ProgressBarRangeInfo` semantics on custom controls, deduplicated slider drag settings writes, and removed non-functional settings toggles (`minimizeToTray`, `checkUpdatesOnStartup`, `anonymousDiagnosticsOptIn`).
- Clarified **Settings → Privacy** with an honest read-only zero-telemetry indicator and explicit Discord IPC data-sharing description.
- Renamed `TrainerRank.POKEMON_TRAINER` to `TrainerRank.CREATEMON_TRAINER` for distinct brand identity.
- Updated `ModrinthHashResolver` to require exact SHA-512 file matches, validate returned URLs against `DownloadOriginPolicy`, block path traversal via `SafePaths.resolveWithinRoot`, disable redirects, and bound response sizes.
- Hardened `manifest-generator` CLI with key-id validation, overwrite protection (`--force`), POSIX `0600` private key permissions, strict sequence monotonicity, and atomic output writes.

### Security
- Hardened `LoopbackOAuthCallbackServer` against DNS rebinding by validating loopback remote address and HTTP `Host` header before consuming callback state, and enforced HTTPS (or loopback HTTP for tests) on `PkceGenerator.buildAuthorizeUrl`.
- Enforced strict account UUID matching during `AccountManager.acquireValidLaunchToken` session refresh, purging vault credentials and failing closed on mismatch.
- Extended `LogRedactor` to redact OAuth `state=` query parameters.
- Disabled automatic HTTP redirect following (`followRedirects = false`) in `HttpCreatemonPlatformApi`, `ModrinthHashResolver`, `ManagedRuntimeManager`, and `SelfUpdateService`, and replaced prefix-based URL checks with strict `URI`-based host validation (blocking spoofed hosts like `http://localhost.evil.com`).
- Enforced release channel isolation in `SelfUpdateService.verifySignedUpdateManifest` and `evaluateUpdate`.
- Hardened `SafePaths.resolveWithinRoot` against broken symlinks and Windows NTFS junctions (`LinkOption.NOFOLLOW_LINKS` + `isSymbolicLink || isOther`).
- Added pre-flight disk space verification and bounded unknown-size download ceiling (2 GiB) in `DownloadEngine`, and switched `MojangAndNeoForgeInstaller` to streaming hash-verified downloads with atomic counters.
- Synchronized `EdgeProxyOrchestrator` with a mutex and UUID/credential validation, and skipped `NetworkRoutingEngine` TCP probes when the game server is known offline.
