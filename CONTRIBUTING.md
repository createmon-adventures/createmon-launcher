# Contributing to Createmon Adventures Launcher

Thank you for your interest in improving the **Createmon Adventures Launcher**.

## Project Principles

All contributions must uphold the **Createmon Promise** and our compliance commitments:

- **Legitimate ownership only**: Never propose or submit code that bypasses Microsoft OAuth, Xbox Live/XSTS validation, Minecraft entitlement/profile verification, or launch authorization.
- **No proprietary assets**: Never commit Minecraft JARs, Mojang assets, third-party mod JARs, or copyrighted artwork without documented rights.
- **No secrets or personal paths**: Never commit client secrets, private signing keys, tokens, `.env` files, `.idea/` settings, or personal machine file paths.
- **Privacy by default**: Keep telemetry off by default, keep Discord Rich Presence strictly opt-in, and ensure all new log/error surfaces scrub sensitive values via `LogRedactor`.

## Local Setup & Verification

You need **JDK 21** installed locally.

Run the full test suite before opening a pull request:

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

## Pull Request Expectations

- Keep changes small, focused, and well-tested.
- Add regression tests for security fixes, authentication edge cases, download/path validation, or installer behavior.
- Update documentation under `docs/` if your change alters architecture, authentication, privacy, or compliance behavior.
- Use clear, conventional commit messages (e.g. `fix(auth): ...`, `test(distribution): ...`, `docs: ...`).

## Licensing Note

Until an explicit open-source `LICENSE` file is adopted by the project owner, please confirm contribution terms with the maintainers before submitting substantial changes.

## Security Issues

If you discover a security vulnerability, do **not** open a public issue or pull request. Follow [SECURITY.md](SECURITY.md).
