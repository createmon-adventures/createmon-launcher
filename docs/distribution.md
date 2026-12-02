# Modpack Distribution & Integrity

Createmon Adventures Launcher installs and updates modpack files through cryptographically verified manifests, a hardened download engine, content-addressed local caching, and transactional instance application.

## 1. Signed Manifests

- **Schema**: [`ModpackManifest`](../core/src/au/galaxynexus/createmon/core/manifest/ManifestModels.kt) declares the Minecraft version (`1.21.1`), Java version (`21`), NeoForge loader version (`21.1.266`), monotonic `releaseSequence`, expiry timestamp, and list of managed files with exact byte sizes, SHA-256 hashes, and upstream download sources.
- **Verification**: [`ManifestCrypto`](../launcher/distribution/src/au/galaxynexus/createmon/distribution/security/ManifestSigning.kt) verifies Ed25519 signatures against pinned trusted root keys, checks key revocation status, rejects expired manifests, enforces launcher version compatibility, and blocks downgrade/rollback attacks via `minimumReleaseSequence`.
- **Tooling**: [`tools/manifest-generator`](../tools/manifest-generator) provides a CLI to hash modpack directories and sign manifest envelopes offline. Private signing keys are never stored in this repository.

## 2. Download Security & Content-Addressed Cache

- **Origin Allowlist**: [`DownloadOriginPolicy`](../launcher/distribution/src/au/galaxynexus/createmon/distribution/download/DownloadEngine.kt) enforces HTTPS and approved hosts in production (`piston-meta.mojang.com`, `libraries.minecraft.net`, `resources.download.minecraft.net`, `maven.neoforged.net`, `cdn.modrinth.com`, `api.modrinth.com`, `api.adoptium.net`, and explicitly configured Createmon hosts).
- **Redirect Safety**: Automatic redirect following is disabled in Ktor (`followRedirects = false`). Redirects are resolved manually (maximum 5 hops), and every target URL is re-validated against `DownloadOriginPolicy`.
- **Streaming Integrity**: Downloads stream to `.part` files with HTTP `Range` resume support, abort immediately if the stream exceeds the declared file size, and verify the SHA-256 digest before promoting the artifact into [`ContentAddressableCache`](../launcher/distribution/src/au/galaxynexus/createmon/distribution/cache/ContentAddressableCache.kt).

## 3. Transactional Updates & Player Data Protection

- **Atomic Apply & Rollback**: [`TransactionalInstaller`](../launcher/distribution/src/au/galaxynexus/createmon/distribution/install/TransactionalInstaller.kt) stages all files first, backs up replaced managed files, moves staged files into place, and automatically rolls back the prior state if an I/O failure occurs mid-apply.
- **Protected Player Paths**: Both [`ManifestValidator`](../core/src/au/galaxynexus/createmon/core/manifest/ManifestValidator.kt) and `TransactionalInstaller` reject any manifest attempting to overwrite or delete player-owned paths (`saves/`, `screenshots/`, `logs/`, `crash-reports/`, `resourcepacks/`, `shaderpacks/`, `xaero/`, `journeymap/`, `options.txt`, `servers.dat`, `optionsof.txt`, `optionsshaders.txt`).
- **Path & Archive Containment**: [`SafePaths`](../launcher/distribution/src/au/galaxynexus/createmon/distribution/security/SafePaths.kt) prevents `..` traversal, absolute paths, backslashes, Windows reserved device names, zip-slip archive entries, zip-bomb uncompressed byte overflow, and symlink escapes.

## 4. Third-Party Mod Rights Policy

- Official Minecraft and NeoForge files are downloaded directly from Mojang and NeoForge servers.
- Third-party mods are referenced by upstream Modrinth/approved URLs and SHA-256 hashes rather than committed into this repository.
- Before adding any third-party mod to a production Createmon Adventures manifest, the pack maintainer must confirm that the mod's license permits automated distribution/downloading through a third-party launcher.
