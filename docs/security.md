# Security Architecture & Controls

This document summarizes the defense-in-depth controls implemented in **Createmon Adventures Launcher**.

## 1. Authentication & Launch Integrity

- **System browser OAuth 2.0 + PKCE (`S256`)**: No embedded WebView, no password handling, no distributed Microsoft client secret. `PkceGenerator.buildAuthorizeUrl` enforces `https://` (allowing `http://` only for loopback hosts in local tests).
- **Hardened loopback callback server**: Loopback-only (`127.0.0.1` / paired `::1`), loopback remote IP and HTTP `Host` header validation (`403` on DNS-rebinding attempts without consuming the callback), exact `/callback`, `GET`-only, `8192`-char query cap, expiry (`410`), single-use `AtomicBoolean` replay guard (`409`), constant-time `state` verification, XSS escaping, and strict `CSP`/`Cache-Control: no-store` headers.
- **Fail-closed entitlement, UUID consistency & launch validation**: `AccountManager.acquireValidLaunchToken` requires `entitlementVerified == true`, non-expired Minecraft credentials, and strict UUID equality on refresh (purging vault credentials and failing closed on mismatch); `LaunchCommandBuilder.build` independently rejects blank, short, malformed, or placeholder credentials.
- **Single-flight sign-in & cancellation**: Concurrent sign-in requests are rejected cleanly (`AuthError.AlreadyInProgress`), and in-progress interactive sign-in jobs can be cancelled directly from the UI.

## 2. Credential Protection & Redaction

- **OS-backed credential vaults**: Windows DPAPI (`CryptProtectData`), Linux Secret Service (`secret-tool`), and macOS Keychain (`/usr/bin/security -i` with Base64 stdin payload so credentials never appear in `argv`/`ps`), with `SessionOnlyCredentialVault` in-memory fallback (zero plaintext credential files).
- **Sensitive buffer clearing**: Plaintext, Base64, and decrypted byte arrays are zeroed in `finally` blocks after vault operations. *(Note: standard JVM `String` immutability means memory clearing is best-effort for heap strings created during JSON parsing; OS-level process isolation remains the primary memory boundary.)*
- **Single-account sign-out & bulk wipe**: `AccountManager.logout(uuid)` wipes a single account via `CredentialVault.deleteTokens`; `AccountManager.clearAllAccounts()` wipes all vault entries and deletes `accounts.json`.
- **Centralized `LogRedactor`**: Scrubs CLI `--accessToken` / `--flag=value`, Bearer headers, JWTs, `XBL3.0 x=...` headers, `d=<RpsTicket>`, OAuth query parameters (`code`, `state`, `code_verifier`, `access_token`, `refresh_token`, `id_token`), JSON secret keys, and user home directory paths across logs, redacted launch commands, exception messages, and support bundle exports.

## 3. Supply Chain, Download, API & Archive Security

- **Ed25519 manifest signing**: Modpack manifests are verified against pinned public keys, revocation lists, expiration timestamps, and a monotonic `releaseSequence` rollback floor (`ManifestCrypto`).
- **Hardened manifest generator CLI**: Validates `--key-id` (`^[A-Za-z0-9._-]{1,64}$`), enforces POSIX `0600` private key permissions, prevents silent overwrites unless `--force`, enforces strict `releaseSequence` monotonicity, and writes outputs atomically.
- **Download origin allowlist (`DownloadOriginPolicy`)**:
  - Production downloads require `https://` and an approved host (Mojang, NeoForge, Modrinth, Adoptium, or explicitly configured Createmon CDN).
  - Automatic Ktor redirect following is disabled (`followRedirects = false`) across `DownloadEngine`, `HttpCreatemonPlatformApi`, `ModrinthHashResolver`, `ManagedRuntimeManager`, and `SelfUpdateService`. Where redirects are supported (`DownloadEngine`), every hop (max 5) is validated against `DownloadOriginPolicy`.
  - `HttpCreatemonPlatformApi` and `SelfUpdateService` use strict `URI`-based host validation (blocking spoofed hosts such as `http://localhost.evil.com` and embedded `userInfo`), bounded response readers, and UUID path-segment validation.
  - `DownloadEngine` performs pre-flight disk-space checks (64 MiB headroom), enforces declared byte ceilings (plus a 2 GiB safety cap for unknown-size artifacts), and verifies SHA-256 digests before caching.
  - `MojangAndNeoForgeInstaller` streams downloads with a 512 MiB cap, streaming SHA-1/SHA-256 verification, atomic counters, and atomic moves.
- **NeoForge installer verification & execution bounds**: Before executing `neoforge-<version>-installer.jar`, the launcher fetches and verifies its Maven `.sha256`/`.sha1` checksum from `maven.neoforged.net` and bounds execution with a 5-minute timeout + forced process termination on expiry.
- **Safe filesystem containment (`SafePaths`)**: Rejects `..` traversal, absolute paths, backslashes, null bytes, Windows reserved device names (`CON`, `PRN`, `AUX`, `NUL`, `COM1`–`COM9`, `LPT1`–`LPT9`), zip-slip archive entries, zip-bomb uncompressed byte overflow, symlinks, broken symlinks, and Windows NTFS junctions (`LinkOption.NOFOLLOW_LINKS` + `isSymbolicLink || isOther`).
- **Player data protection**: Both `ManifestValidator` and `TransactionalInstaller` block manifests from claiming ownership over or deleting player-owned directories/files (`saves/`, `screenshots/`, `logs/`, `crash-reports/`, `resourcepacks/`, `shaderpacks/`, `xaero/`, `journeymap/`, `options.txt`, `servers.dat`).

## 4. Self-Update Safety

- `SelfUpdateService` uses multi-role TUF-style verification (`TufTrustVerifier`) with Ed25519 signature thresholds, rollback sequence floors, release channel isolation (`expectedChannel`), and SHA-256 binary staging.
- Until production signing root keys are provisioned, `checkForRemoteUpdate` short-circuits immediately to `LauncherUpdateCheckResult.NotConfigured` without performing any outbound HTTP request.

## 5. Dependency & CI Hygiene

- Ktor `3.6.1` across all Ktor modules and Logback Classic `1.6.8` in `libs.versions.toml` (verified in `.github/workflows/security.yml`).
- All GitHub Actions workflows pin third-party actions to full commit SHAs with top-level read-only permissions (`contents: read`), run SHA-256 verified Gitleaks `v8.30.1` secret scanning, verify `LICENSE` and `SPDX-License-Identifier: GPL-3.0-or-later` headers across all first-party `.kt` files, and test across Windows, Linux, and macOS.
