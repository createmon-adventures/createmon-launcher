# Contributing to Createmon Adventures Launcher

Thank you for your interest in improving the **Createmon Adventures Launcher**.

## Project Principles

All contributions must uphold the **Createmon Promise** and our compliance commitments:

- **Legitimate ownership only**: Never propose or submit code that bypasses Microsoft OAuth, Xbox Live/XSTS validation, Minecraft entitlement/profile verification, or launch authorization.
- **No proprietary assets**: Never commit Minecraft JARs, Mojang assets, third-party mod JARs, or copyrighted artwork without documented rights.
- **No secrets or personal paths**: Never commit client secrets, private signing keys, credentials, `.env` files, `.idea/` settings, or personal machine file paths.
- **Privacy by default**: Keep zero background telemetry, keep Discord Rich Presence strictly opt-in, and ensure all new log/error surfaces scrub sensitive values via `LogRedactor`.
- **Distinct brand identity**: Respect [TRADEMARKS.md](TRADEMARKS.md) and never imply official endorsement by Mojang, Microsoft, Nintendo, or The Pokémon Company.

## Local Setup & Verification

You need **JDK 21** (e.g., Eclipse Temurin 21) installed locally.

Run the full test suite and build before opening a pull request:

```powershell
# Windows (PowerShell)
.\kotlin.bat test -m core -p jvm
.\kotlin.bat test -m platform -m distribution -m authentication -m minecraft -m createmon-api -m network-routing -m updater -m desktopApp
.\kotlin.bat build -m design-system -m desktopApp -m manifest-generator
```

```bash
# Linux / macOS
chmod +x ./kotlin
./kotlin test -m core -p jvm
./kotlin test -m platform -m distribution -m authentication -m minecraft -m createmon-api -m network-routing -m updater -m desktopApp
./kotlin build -m design-system -m desktopApp -m manifest-generator
```

## Licensing & Developer Certificate of Origin (DCO)

Createmon Adventures Launcher is licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`). See [LICENSE](LICENSE).

1. **Outbound = Inbound (`GPL-3.0-or-later`)**: By submitting a contribution to this repository, you agree that your original work is licensed under `GPL-3.0-or-later` (no Contributor License Agreement or copyright assignment is required).
2. **SPDX Headers**: Every new first-party Kotlin source file under `au/galaxynexus/createmon/` must include the header:
   ```kotlin
   /*
    * SPDX-License-Identifier: GPL-3.0-or-later
    */
   ```
   CI verifies this header automatically on every pull request.
3. **Third-Party Code & Dependencies**: Do not add dependencies whose licences are incompatible with `GPL-3.0-or-later`. Update [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) whenever adding, removing, or changing a direct dependency. Never overwrite third-party copyright notices.
4. **DCO Sign-Off**: Please sign off your commits using `git commit -s` to certify the [Developer Certificate of Origin 1.1](https://developercertificate.org/) (`Signed-off-by: Your Name <your.email@example.com>`).

## Pull Request Expectations

- Keep changes small, focused, and well-tested.
- Add regression tests for security fixes, authentication edge cases, download/path validation, or installer behavior.
- Update documentation under `docs/` if your change alters architecture, authentication, privacy, or compliance behavior.
- Use clear, conventional commit messages (e.g., `fix(auth): ...`, `test(distribution): ...`, `docs: ...`).

## Security Issues

If you discover a security vulnerability, do **not** open a public issue or pull request. Follow [SECURITY.md](SECURITY.md).
