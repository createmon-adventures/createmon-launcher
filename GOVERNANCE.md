# Governance — Createmon Adventures Launcher

This document describes how the **Createmon Adventures Launcher** open-source project (`https://github.com/createmon-adventures/createmon-launcher`) is maintained, how decisions are made, and what standards govern releases and security.

---

## 1. Roles

- **Project Owner (`createmon-adventures`)**: Holds final stewardship over repository governance, official branding/trademarks ([TRADEMARKS.md](TRADEMARKS.md)), Microsoft Entra & Discord application registrations, official release signing keys, and public release approvals.
- **Maintainers**: Trusted contributors with merge and triage responsibilities who review pull requests, maintain CI/security checks, and uphold the project's technical, licensing, and compliance standards.
- **Contributors**: Community members who submit issues, documentation improvements, bug fixes, or feature pull requests under [`GPL-3.0-or-later`](LICENSE) and DCO 1.1 ([CONTRIBUTING.md](CONTRIBUTING.md)).

## 2. Decision-Making Process

1. **Routine bug fixes, tests, and documentation**: Reviewed and merged via Pull Request by a maintainer once all required CI and security checks pass.
2. **Architectural, security, privacy, or UX changes**: Discussed in a GitHub Issue or Pull Request with explicit rationale, security/privacy impact review, and automated tests before merge.
3. **Non-negotiable boundaries**: No contributor or maintainer may approve changes that:
   - Bypass Microsoft OAuth, Xbox Live/XSTS, Minecraft ownership verification, or fail-closed launch checks.
   - Commit proprietary Minecraft binaries, unauthorized third-party content, or secrets.
   - Introduce background telemetry without explicit opt-in consent.
   - Violate `GPL-3.0-or-later` licensing compatibility or [TRADEMARKS.md](TRADEMARKS.md).

## 3. Release Authority & Signing Custody

- Public binary releases require:
  1. All automated CI tests (`windows-latest`, `ubuntu-latest`, `macos-14`) and security workflows passing on the exact release commit.
  2. Microsoft/Mojang Minecraft Services Application ID approval for live interactive authentication.
  3. Valid platform code signing (Windows Authenticode certificate; Apple Developer ID + notarization for macOS) and Ed25519 release manifest signing keys stored strictly outside this repository.
  4. Publication of the exact tag's `GPL-3.0-or-later` Corresponding Source archive (`createmon-launcher-<version>-src.tar.gz`) and `SHA256SUMS.txt`.
- See [`docs/release-process.md`](docs/release-process.md) for the complete release checklist.

## 4. Security & Conduct

- Security reports are handled privately per [SECURITY.md](SECURITY.md).
- Community interactions are governed by [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).
- Licensing and third-party notices are governed by [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
