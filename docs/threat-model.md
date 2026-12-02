# Threat Model

This threat model analyzes the **Createmon Adventures Launcher** desktop client, its trust boundaries, implemented mitigations, and residual risks.

## 1. Security Assets

1. **User credentials**: Microsoft OAuth refresh tokens, Xbox/XSTS tokens, and short-lived Minecraft session access tokens.
2. **Player data**: Minecraft worlds (`saves/`), screenshots, keybinds (`options.txt`), server lists (`servers.dat`), and user shader/resource packs.
3. **Execution integrity**: Downloaded JARs (Minecraft, NeoForge, mods), Java 21 runtime binaries, and future launcher self-update installers.
4. **Player privacy**: Local filesystem paths, username/UUID metadata, diagnostic exports, and Discord presence state.
5. **Repository & CI supply chain**: Source code, manifest signing workflow, and GitHub Actions pipelines.

## 2. Trust Boundaries

- **TB-1 (Local User Session ↔ External Identity Providers)**: Browser OAuth redirect over `localhost:<ephemeral-port>` and HTTPS APIs (`login.microsoftonline.com`, Xbox Live, `api.minecraftservices.com`).
- **TB-2 (Launcher Process ↔ Remote Content Origins)**: HTTPS fetches from Mojang, NeoForge, Adoptium, Modrinth, and optional Createmon manifest/API hosts.
- **TB-3 (Launcher Process ↔ Local Filesystem & Child Processes)**: Managed instance directory, OS credential vault, NeoForge installer JVM, and Minecraft game JVM.
- **TB-4 (Launcher Process ↔ Local Desktop IPC)**: Opt-in Discord IPC pipe/socket.
- **TB-5 (Source Repository ↔ CI/CD Runners)**: GitHub Actions workflows executing untrusted pull requests vs. maintainer releases.

## 3. Threat Matrix, Mitigations & Residual Risks

| Threat | Attack Vector | Implemented Mitigation | Residual Risk |
| --- | --- | --- | --- |
| **OAuth callback interception / CSRF / replay** | Malicious local page or browser tab triggers `/callback` with attacker code or replays a previous callback | Ephemeral loopback-only bind (`127.0.0.1`/paired `::1`), PKCE `S256`, constant-time `state` check, exact `/callback` + `GET`-only, `AtomicBoolean` single-use replay guard (`409`), expiry (`410`), strict CSP + `no-store` | A compromised local process running as the same OS user could still inspect local ports or user memory (standard native desktop threat boundary). |
| **Credential theft at rest or in logs** | Reading plaintext token files, scraping crash logs, or leaking tokens in support bundles | Windows DPAPI (`CryptProtectData`), Linux `secret-tool` (libsecret), zeroing plaintext byte arrays in `finally`, `LogRedactor` across logs/errors/support bundles | On macOS, native Keychain integration is not yet implemented (falls back to session-only in-memory storage, avoiding plaintext disk storage). Same-user malware can call DPAPI/libsecret as the logged-in user. |
| **Unauthorized gameplay / ownership bypass** | Launching with expired, missing, forged, or placeholder tokens, or skipping entitlement checks | `AccountManager.getValidSessionForLaunch` requires `entitlementVerified == true` + valid Minecraft token; `LaunchCommandBuilder` independently rejects invalid/placeholder tokens, UUIDs, and usernames; no offline mode exists | Live end-to-end verification with Mojang's servers awaits AppID approval; all checks are currently verified with deterministic mocks. |
| **Malicious or downgraded modpack manifest** | Compromised CDN serving tampered mod list or older vulnerable modpack version | Ed25519 signature verification against pinned root keys, key revocation list, expiration timestamp, and `releaseSequence` rollback floor | Production root key management and offline root key storage procedures remain an operational responsibility of the project owner prior to live feed deployment. |
| **Untrusted download origin / open redirect / stream DoS** | Manifest or HTTP redirect pointing to attacker host or unbounded response body | `DownloadOriginPolicy` HTTPS + host allowlist, `followRedirects = false` with manual per-hop origin validation (max 5 hops), streaming byte-ceiling abort, mandatory SHA-256/SHA-1 verification | Modrinth/external host compromise is mitigated by signed manifest SHA-256 hashes rather than transport trust alone. |
| **Archive traversal / symlink escape / player data wipe** | Zip-slip (`../../`), Windows device filenames (`CON`), symlink targets outside root, or manifest targeting `saves/` | `SafePaths.resolveWithinRoot` (normalization, reserved name check, `toRealPath` symlink check), `SafePaths.safeExtractZip` (zip-slip + uncompressed byte cap), `ManifestValidator` + `TransactionalInstaller` player-data protection | None identified within tested scope; OS-level unprivileged symlink testing depends on host permissions (covered on Linux CI). |
| **Remote self-update compromise** | Attacker hijacks update endpoint to deliver trojanized launcher installer | `TufVerifier` multi-role threshold + rollback checks + SHA-256 staging; `SelfUpdateService` short-circuits to `NotConfigured` with zero network calls when no trusted keys exist | Installer binaries are currently unsigned until Authenticode / Apple Developer ID certificates are provisioned; release workflow is manual-only and emits explicit unsigned warnings. |
| **Privacy leakage via Discord or telemetry** | Unwanted activity broadcast or background tracking | `discordRichPresenceEnabled = false` and `anonymousDiagnosticsOptIn = false` by default; Discord IPC validates Snowflake app ID, enforces failure cooldown, and clears activity on disable/close | User-initiated support bundles could still contain custom non-standard strings typed into JVM args if not matching secret patterns; preview dialog lets the user inspect files before sharing. |
| **Dependency or CI supply-chain compromise** | Vulnerable transitive libraries, untrusted PR running with secrets, or workflow script injection | Ktor `3.6.1` and Logback `1.6.8` remediate known CVEs; all GitHub Actions pinned to full commit SHAs; read-only default permissions; no `pull_request_target`; `release.yml` validates version via `env:` + strict semver regex; Gitleaks secret scanning + Dependabot | Amper (`0.14.1`) does not yet provide Gradle-style lockfiles/dependency verification metadata natively; dependency graph review relies on `kotlin show dependencies` and regular updates. |
