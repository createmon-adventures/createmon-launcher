# Security Policy

## Scope

This policy covers the **Createmon Adventures Launcher** desktop application and its supporting libraries in this repository (`https://github.com/createmon-adventures/createmon-launcher`).

## Supported Versions

The launcher is currently in pre-release development pending Microsoft/Mojang Minecraft Services Application ID approval. Security fixes are applied to the default branch (`main`).

| Version | Supported |
| --- | --- |
| `main` (pre-release) | Active development |
| Packaged public releases | None published yet |

## Reporting a Vulnerability

**Do not report security vulnerabilities, exposed credentials, authentication bypasses, or exploitable update/manifest bugs in public GitHub Issues or Pull Requests.**

Please report security issues privately using **GitHub Private Vulnerability Reporting** (the **Security → Advisories → Report a vulnerability** flow on `https://github.com/createmon-adventures/createmon-launcher`), if enabled for the repository.

> **Owner Action Required Before Public Binary Release**
> A dedicated private security contact email address and formal acknowledgement/remediation SLA have not yet been published by the project owner. Once provisioned, they will be added here.

### High-Priority Report Categories

Please report any issue affecting:

- **Authentication & Launch Authorization**: Any way to bypass Microsoft OAuth, Xbox Live/XSTS checks, Minecraft ownership (`entitlementVerified`) verification, or fail-closed launch checks.
- **Credential Exposure or Vault Weaknesses**: Plaintext token persistence, unredacted tokens in logs/exceptions/support bundles, CSRF or replay flaws in the loopback OAuth callback handler, or cross-account token leakage.
- **Download, Archive, or Update Security**: Signature verification bypasses (Ed25519 / TUF metadata), download origin/redirect allowlist bypasses, SHA-256 verification bypasses, path traversal / zip-slip / symlink escapes, or unauthorized overwriting of player data (`saves/`, `options.txt`, etc.).
- **Repository & CI Supply Chain**: Exposed secrets in commits, unsafe GitHub Actions permissions, or script injection risks.

### What to Include in a Report

To help reproduce and resolve the issue safely:

1. A clear description of the vulnerability and affected file(s) or module(s).
2. Steps to reproduce or a minimal proof of concept.
3. Potential impact (e.g., local privilege escalation, token disclosure, arbitrary file write).
4. **Never include real user access tokens, refresh tokens, passwords, or private signing keys** in a report. Use synthetic/mocked values instead.

## Public Identifiers vs. Secrets

The following values committed in source code are **public OAuth / RPC application identifiers**, not secrets:

- Microsoft Entra public client ID: `14d2899e-135a-421a-baa2-c8e9e8d995b7`
- Discord Application ID: `1574893413541613799`

No Microsoft client secret, private Ed25519 signing key, or user credential is ever embedded in this repository or distributed with the desktop client.

## Responsible Disclosure

We appreciate coordinated disclosure that gives maintainers a reasonable opportunity to investigate, fix, and test vulnerabilities before public details are shared.
