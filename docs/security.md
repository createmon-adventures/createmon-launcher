# Security Architecture & Controls

This document summarizes the defense-in-depth controls implemented in **Createmon Adventures Launcher**.

## 1. Authentication & Launch Integrity

- **System browser OAuth 2.0 + PKCE (`S256`)**: No embedded WebView, no password handling, no distributed Microsoft client secret.
- **Hardened loopback callback server**: Loopback-only (`127.0.0.1` / paired `::1`), exact `/callback`, `GET`-only, `8192`-char query cap, expiry (`410`), single-use `AtomicBoolean` replay guard (`409`), constant-time `state` verification, XSS escaping, and strict `CSP`/`Cache-Control: no-store` headers.
- **Fail-closed entitlement & launch validation**: Launch requires `entitlementVerified == true`, valid non-expired Minecraft token, valid UUID/username, and passes secondary checks in `LaunchCommandBuilder.build`.
- **Single-flight sign-in**: Concurrent sign-in requests are rejected cleanly (`AuthError.AlreadyInProgress`).

## 2. Credential Protection & Redaction

- **OS-backed credential vaults**: Windows DPAPI (`CryptProtectData`) and Linux Secret Service (`secret-tool`), with in-memory session-only fallback (zero plaintext token files).
- **Sensitive buffer clearing**: Plaintext/decrypted byte buffers are zeroed in `finally` blocks after DPAPI/libsecret operations.
- **Centralized `LogRedactor`**: Scrubs CLI `--accessToken` / `--flag=value`, Bearer tokens, JWTs, `XBL3.0 x=...` headers, `d=<RpsTicket>`, OAuth query parameters (`code`, `state`, `code_verifier`, `access_token`, `refresh_token`), JSON secret keys, and user home directory paths across logs, redacted launch commands, exception messages, and support bundle exports.

## 3. Supply Chain, Download & Archive Security

- **Ed25519 manifest signing**: Modpack manifests are verified against pinned public keys, revocation lists, expiration timestamps, and a monotonic `releaseSequence` rollback floor (`ManifestCrypto`).
- **Download origin allowlist (`DownloadOriginPolicy`)**:
  - Production downloads require `https://` and an approved host (Mojang, NeoForge, Modrinth, Adoptium, or explicitly configured Createmon CDN).
  - Automatic Ktor redirect following is disabled (`followRedirects = false`); every redirect hop (maximum 5) is validated against `DownloadOriginPolicy` before following.
  - Streaming writes enforce the declared byte ceiling and abort immediately if an upstream server sends more bytes than expected.
  - Every downloaded artifact is verified by SHA-256 (modpack files, updater binaries) or SHA-1/SHA-256 (Mojang assets, libraries, NeoForge installer).
- **NeoForge installer verification & execution bounds**: Before executing `neoforge-<version>-installer.jar`, the launcher fetches and verifies its Maven `.sha256`/`.sha1` checksum from `maven.neoforged.net` and bounds execution with a 5-minute timeout + forced process termination on expiry.
- **Safe filesystem containment (`SafePaths`)**: Rejects `..` traversal, absolute paths, backslashes, null bytes, Windows reserved device names (`CON`, `PRN`, `AUX`, `NUL`, `COM1`–`COM9`, `LPT1`–`LPT9`), zip-slip archive entries, zip-bomb uncompressed byte overflow, and symlink escapes via `toRealPath()`.
- **Player data protection**: Both `ManifestValidator` and `TransactionalInstaller` block manifests from claiming ownership over or deleting player-owned directories/files (`saves/`, `screenshots/`, `logs/`, `crash-reports/`, `resourcepacks/`, `shaderpacks/`, `xaero/`, `journeymap/`, `options.txt`, `servers.dat`, etc.).

## 4. Self-Update Safety

- `SelfUpdateService` uses multi-role TUF-style verification (`TufVerifier`) with Ed25519 signatures, rollback protection, and SHA-256 binary verification.
- Until production signing root keys are provisioned, `checkForRemoteUpdate` short-circuits immediately to `UpdateCheckResult.NotConfigured` without performing any outbound HTTP request.

## 5. Dependency Hygiene

- Ktor upgraded to `3.6.1` across all Ktor modules (eliminating CVE-2026-123318 and CVE-2026-123319).
- Logback Classic upgraded to `1.6.8` in `libs.versions.toml` (eliminating CVE-2026-19880 and CVE-2026-104721).
- All GitHub Actions workflows pin third-party actions to full commit SHAs with top-level read-only permissions (`contents: read`).
