## Summary

<!-- Briefly describe what this change does and why. -->

## Verification

- [ ] `.\kotlin.bat test -m core -p jvm` (or `./kotlin test -m core -p jvm`)
- [ ] `.\kotlin.bat test -m platform -m distribution -m authentication -m minecraft -m createmon-api -m network-routing -m updater -m desktopApp`
- [ ] `.\kotlin.bat build -m design-system -m desktopApp -m manifest-generator`

## Security & Compliance Checklist

- [ ] No authentication, entitlement, or launch authorization checks were weakened or bypassed.
- [ ] No secrets, tokens, private keys, `.idea/` files, or personal workstation paths were added.
- [ ] New log/error outputs scrub sensitive data via `LogRedactor`.
- [ ] Telemetry remains off by default and Discord Rich Presence remains strictly opt-in.
- [ ] Documentation under `docs/` was updated if architecture, auth, privacy, or compliance behavior changed.
