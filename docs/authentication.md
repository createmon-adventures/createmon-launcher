# Authentication Architecture & Microsoft/Mojang Review Reference

> **Status Notice**
> **Microsoft/Mojang Minecraft Services AppID approval is pending. Production authentication availability has not yet been verified.**
> All authentication flows in this repository have been verified against deterministic local mock HTTP servers (`AuthenticationTest.kt`). Live end-to-end authentication with a real Microsoft/Minecraft account will be validated only after AppID approval is granted.

---

## 1. Public Client Identity

Createmon Adventures Launcher is a **public native desktop OAuth 2.0 client** ([RFC 8252](https://datatracker.ietf.org/doc/html/rfc8252)):

- **Microsoft Entra Application (Client) ID**: `14d2899e-135a-421a-baa2-c8e9e8d995b7`
- **Registered Redirect URI (Entra App Registration)**: `http://localhost/callback`
- **Runtime Loopback Redirect URI**: `http://localhost:<ephemeral-port>/callback` (RFC 8252 §7.3 permits dynamic ephemeral ports on loopback redirects)
- **OAuth Scope**: `XboxLive.signin offline_access`
- **Client Secret**: **None.** Desktop applications cannot keep a client secret confidential because every end user has access to the distributed binary. Accordingly, Createmon Adventures Launcher uses **OAuth 2.0 Authorization Code Flow with PKCE (`S256`)** ([RFC 7636](https://datatracker.ietf.org/doc/html/rfc7636)) and never embeds or distributes a Microsoft client secret.

Source: [`AuthConfig`](../launcher/authentication/src/au/galaxynexus/createmon/auth/AuthModels.kt)

---

## 2. End-to-End Authentication Sequence

```mermaid
sequenceDiagram
    autonumber
    participant User as Player (Desktop)
    participant UI as Launcher UI / AccountManager
    participant CB as LoopbackOAuthCallbackServer<br/>(127.0.0.1 / ::1 ephemeral port)
    participant Browser as OS Default Browser
    participant MS as Microsoft Identity<br/>(login.microsoftonline.com)
    participant XBL as Xbox Live & XSTS<br/>(user/xsts.auth.xboxlive.com)
    participant MC as Minecraft Services<br/>(api.minecraftservices.com)
    participant Vault as OS Credential Vault<br/>(DPAPI / libsecret / Keychain)

    User->>UI: Click "Sign In with Microsoft"
    UI->>UI: Single-flight lock + generate PKCE verifier, S256 challenge, random state
    UI->>CB: Bind loopback HTTP listener on ephemeral port
    UI->>Browser: Open https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize
    Browser->>MS: Player authenticates directly on Microsoft's site (no password seen by launcher)
    MS-->>Browser: 302 Redirect to http://localhost:<port>/callback?code=...&state=...
    Browser->>CB: GET /callback?code=...&state=...
    CB->>CB: Verify loopback IP & Host header, GET, exact /callback, query limit, expiry, single-use replay guard, constant-time state
    CB-->>Browser: Static HTML (CSP default-src 'none', Cache-Control: no-store)
    CB-->>UI: Authorization code (listener immediately closed)
    UI->>MS: POST /consumers/oauth2/v2.0/token (code + code_verifier, no client_secret)
    MS-->>UI: Microsoft access & refresh credentials
    UI->>XBL: POST /user/authenticate (RpsTicket: d=<ms_access>)
    XBL-->>UI: XBL assertion + userHash (uhs)
    UI->>XBL: POST /xsts/authorize (RelyingParty: rp://api.minecraftservices.com/)
    XBL-->>UI: XSTS assertion + uhs (or explicit XErr account/age/region error)
    UI->>MC: POST /authentication/login_with_xbox (identityToken: XBL3.0 x=<uhs>;<xsts>)
    MC-->>UI: Short-lived Minecraft session credential (or 403 AppRegistrationPending)
    UI->>MC: GET /entitlements/mcstore (Bearer <mc_session>)
    MC-->>UI: Verified game_minecraft / product_minecraft entitlement
    UI->>MC: GET /minecraft/profile (Bearer <mc_session>)
    MC-->>UI: Minecraft UUID + username
    UI->>Vault: Encrypt & store credentials (entitlementVerified = true)
    UI-->>User: Account ready to launch
```

---

## 3. Source-to-Requirement Mapping

| Stage / Control | Implementation File | Key Symbol(s) |
| --- | --- | --- |
| OAuth models, `StoredAccountTokens.isValidForLaunch`, error taxonomy | [`AuthModels.kt`](../launcher/authentication/src/au/galaxynexus/createmon/auth/AuthModels.kt) | `AuthConfig`, `AuthEndpoints`, `StoredAccountTokens`, `AuthStage`, `AuthError`, `AccountManagerState` |
| PKCE (`S256`) generator, anti-CSRF state, hardened loopback HTTP server | [`PkceOAuthFlow.kt`](../launcher/authentication/src/au/galaxynexus/createmon/auth/PkceOAuthFlow.kt) | `PkceGenerator`, `PkceSession`, `LoopbackOAuthCallbackServer` |
| 6-stage MS → XBL → XSTS → Minecraft Services → Entitlement → Profile client | [`MicrosoftAuthService.kt`](../launcher/authentication/src/au/galaxynexus/createmon/auth/MicrosoftAuthService.kt) | `MicrosoftAuthService`, `completeFromAuthorizationCode`, `refreshSession` |
| OS credential encryption & buffer zeroing | [`CredentialVault.kt`](../launcher/authentication/src/au/galaxynexus/createmon/auth/CredentialVault.kt) | `WindowsDpapiCredentialVault`, `LinuxSecretServiceVault`, `MacOsKeychainCredentialVault`, `SessionOnlyCredentialVault`, `CredentialVaultFactory` |
| Account lifecycle, single-flight sign-in, fail-closed launch gate, logout, bulk wipe | [`AccountManager.kt`](../launcher/authentication/src/au/galaxynexus/createmon/auth/AccountManager.kt) | `AccountManager`, `signInInteractive`, `acquireValidLaunchToken`, `logout`, `clearAllAccounts` |
| Fail-closed Minecraft command builder | [`LaunchCommandBuilder.kt`](../launcher/minecraft/src/au/galaxynexus/createmon/minecraft/LaunchCommandBuilder.kt) | `LaunchCommandBuilder.build` |
| Automated security & error-handling regression suite | [`AuthenticationTest.kt`](../launcher/authentication/test/au/galaxynexus/createmon/auth/AuthenticationTest.kt) | 8 test suites covering 6-stage flow, loopback security, DNS rebinding, macOS Keychain, UUID mismatch, and account wipe |

---

## 4. Loopback Callback Hardening

[`LoopbackOAuthCallbackServer`](../launcher/authentication/src/au/galaxynexus/createmon/auth/PkceOAuthFlow.kt) implements strict defenses against local callback abuse:

- **Loopback-only binding**: Binds exclusively to `127.0.0.1` on an OS-assigned ephemeral port (`0`), plus best-effort paired `::1` bind on the exact same port so browsers resolving `localhost` to IPv4 or IPv6 succeed cleanly without binding `0.0.0.0`.
- **DNS-rebinding & remote IP enforcement**: Verifies `exchange.remoteAddress?.address?.isLoopbackAddress == true` and requires the HTTP `Host` header to be a loopback host (`localhost`, `127.0.0.1`, or `[::1]` with optional matching port); forged hosts receive `403 Forbidden` without consuming the active callback slot.
- **Authorize endpoint scheme enforcement**: `PkceGenerator.buildAuthorizeUrl` requires `https://` (allowing `http://` only for loopback hosts during automated tests).
- **Exact path & method enforcement**: Rejects non-`/callback` paths with `404` and non-`GET` methods with `405` without consuming the active flow.
- **Query size & encoding checks**: Rejects queries exceeding `8192` characters with `414` and malformed URL encoding with `400`.
- **Flow expiry**: Enforces session expiration (`410 Gone`).
- **Single-use replay rejection**: Uses an `AtomicBoolean` so any second callback request receives `409 Conflict`.
- **Constant-time CSRF protection**: Compares `state` using `MessageDigest.isEqual` over UTF-8 bytes; missing or mismatched state returns `400` and aborts the flow with `AuthError.InvalidState`.
- **XSS & caching protection**: Escapes any reflected OAuth error code, strips unsafe characters, and sets `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'`, `Cache-Control: no-store, max-age=0`, `Pragma: no-cache`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, and `Referrer-Policy: no-referrer`.

---

## 5. Ownership Verification & Launch Authorization

- `MicrosoftAuthService` sets `StoredAccountTokens.entitlementVerified = true` **only** after both:
  1. `GET /entitlements/mcstore` returns a valid Minecraft: Java Edition ownership item (`product_minecraft` or `game_minecraft`), **and**
  2. `GET /minecraft/profile` returns a valid non-blank profile `id` (UUID) and `name` (username).
- `AccountManager.acquireValidLaunchToken` checks `StoredAccountTokens.isValidForLaunch(now)` (`entitlementVerified && minecraftAccessToken.isNotBlank() && now < minecraftExpiresAtEpochSeconds - skewSeconds`). If expired, it runs a full refresh through Microsoft → XBL → XSTS → Minecraft Services → Entitlement → Profile.
- **Account UUID consistency**: During refresh, `AccountManager` verifies that the returned profile UUID matches the target account UUID (`refreshed.account.uuid.equals(targetUuid, ignoreCase = true)`). On mismatch, stored vault credentials for that account are immediately purged and launch fails closed.
- If refresh fails due to revoked or invalid credentials (`AuthError.TokenRefreshFailed(isRevoked = true)`), cached credentials are immediately purged from the OS vault.
- `LaunchCommandBuilder.build` independently rejects blank/invalid usernames, non-UUID player IDs, and blank, short, or placeholder access credentials (`0`, `offline`, `null`, `none`, `demo`, `invalid`).

---

## 6. Credential Storage, Logout & Multi-Account Isolation

- **Windows**: `WindowsDpapiCredentialVault` encrypts credential JSON per-user via `Crypt32Util.cryptProtectData` and zeroes temporary plaintext/decrypted `ByteArray` buffers in `finally` blocks.
- **Linux**: `LinuxSecretServiceVault` validates account identifiers (`^[a-fA-F0-9\-]{8,64}$`), delegates storage to `secret-tool` (libsecret / GNOME Keyring / KWallet) with a 10-second timeout, and zeroes sensitive buffers in `finally`.
- **macOS**: `MacOsKeychainCredentialVault` uses `/usr/bin/security -i` (interactive mode) and writes Base64-encoded JSON over stdin so credentials never appear in `argv`/`ps`, zeroing plaintext, Base64, and stdout byte buffers in `finally`.
- **Session-only fallback**: `SessionOnlyCredentialVault` holds credentials strictly in process memory for the current session when no OS secure vault is available (never falls back to plaintext files).
- **Single-account sign-out & bulk wipe**: `AccountManager.logout(uuid)` deletes that account's vault entry via `CredentialVault.deleteTokens` and updates `accounts.json`. `AccountManager.clearAllAccounts()` wipes every stored account's vault entry and deletes `accounts.json`.
- **Sign-in cancellation**: In-progress interactive sign-in jobs can be cancelled directly from the UI (`LauncherAppController.cancelSignIn()`), closing the loopback listener cleanly.
- **Multi-account switching**: Each account's credentials are keyed strictly by its Minecraft UUID; switching active accounts never leaks credentials across accounts. When `activeAccountUuid` is `null`, `AccountManagerState.activeAccount` returns `null` rather than implicitly selecting another account.

---

## 7. Error Handling & Pending AppID Approval

- `403` from `POST /authentication/login_with_xbox` is classified as `AuthError.AppRegistrationPending` **only** when the response body matches Mojang's application registration rejection indicators (`"invalid app registration"`, `"appreginfo"`, `"aka.ms/mce-reviewappid"`). Generic `403` responses map to `AuthError.InvalidCredentials`.
- XSTS `XErr` codes are explicitly handled:
  - `2148916233` → `AuthError.XboxNoProfile`
  - `2148916235` → `AuthError.XboxRegionUnavailable`
  - `2148916236` / `2148916237` → `AuthError.XboxAdultVerificationRequired`
  - `2148916238` → `AuthError.XboxChildAccount`
  - `2148916227` → `AuthError.XboxAccountSuspended`
- HTTP `429` maps to `AuthError.RateLimited`; `5xx` maps to `AuthError.ServiceUnavailable`; malformed JSON maps to `AuthError.InvalidServiceResponse`; concurrent sign-in attempts fail fast with `AuthError.AlreadyInProgress`.
- All exception messages pass through [`LogRedactor`](../core/src/au/galaxynexus/createmon/core/security/LogRedactor.kt) before logging or surfacing to UI state.
