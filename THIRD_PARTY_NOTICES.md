# Third-Party Notices & Licence Compatibility

**Createmon Adventures Launcher** is licensed under the **GNU General Public License v3.0 or later (`GPL-3.0-or-later`)**. See [LICENSE](./LICENSE) for the complete licence text.

**NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**

This document records the third-party software components, build tooling, separately downloaded software, and assets verified against the actual Amper dependency graph (`./kotlin show dependencies -m desktopApp` and resolved Maven POM files) as of **2026-12-03**.

---

## 1. GPL-3.0-or-later Compatibility Analysis

Under the GNU GPL v3.0, every library linked into distributed binary builds of the desktop launcher must be licensed under terms compatible with `GPL-3.0-or-later`:

- **`Apache-2.0`**: Compatible with `GPL-3.0-or-later` per the [FSF License Compatibility Matrix](https://www.gnu.org/licenses/gpl-faq.html#AllCompatibility).
- **`MIT`**: Compatible with `GPL-3.0-or-later`.
- **`EPL-2.0 OR LGPL-2.1-only`** (`ch.qos.logback:logback-classic` / `logback-core`): Under the dual licence declared in `ch.qos.logback:logback-parent:1.6.8`, downstream distributors may elect either licence. **Createmon Adventures elects `LGPL-2.1-only` for Logback.** Per LGPL-2.1 Section 3 and the [FSF GPL Compatibility Matrix](https://www.gnu.org/licenses/gpl-faq.html#AllCompatibility) (footnote 7), `LGPL-2.1-only` is compatible with `GPL-3.0-or-later` when combined into a GPLv3+ work.
- **`Apache-2.0 OR LGPL-2.1-or-later`** (`net.java.dev.jna:jna` / `jna-platform`): **Createmon Adventures elects `Apache-2.0` for JNA**, which is directly compatible with `GPL-3.0-or-later`.
- **Bundled Java Runtime (`jpackage` runtime image)**: When packaged with an OpenJDK / Eclipse Temurin runtime, OpenJDK is licensed under **`GPL-2.0-only WITH Classpath-exception-2.0`**, which permits linking and bundling with `GPL-3.0-or-later` applications without licence conflict, provided OpenJDK copyright notices and Corresponding Source offers (or upstream source references per the runtime distribution) are preserved.

No GPL-incompatible libraries (such as Apache-1.1, OpenSSL/SSLeay, CDDL, or proprietary SDKs) are linked into the active `desktopApp` or `manifest-generator` distributions.

---

## 2. Direct Runtime Dependencies (Distributed in `desktopApp`)

Verified from `libs.versions.toml`, module `module.yaml` files, and resolved Maven POMs:

| Component | Maven Coordinates / Version | Declared Licence (SPDX) | Elected Licence | Purpose |
|---|---|---|---|---|
| Kotlin Standard Library | `org.jetbrains.kotlin:kotlin-stdlib:2.4.20` | `Apache-2.0` | `Apache-2.0` | Core Kotlin language runtime |
| Kotlinx Coroutines | `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2`, `kotlinx-coroutines-swing:1.10.2` | `Apache-2.0` | `Apache-2.0` | Structured concurrency and Swing EDT dispatcher |
| Kotlinx Serialization | `org.jetbrains.kotlinx:kotlinx-serialization-json:1.10.0` | `Apache-2.0` | `Apache-2.0` | Manifest, settings, and API JSON parsing |
| Kotlinx Datetime | `org.jetbrains.kotlinx:kotlinx-datetime:0.7.1` | `Apache-2.0` | `Apache-2.0` | Timestamp handling |
| Compose Multiplatform Desktop | `org.jetbrains.compose.*:1.12.1` (runtime, foundation, ui, material3, components-resources, desktop) | `Apache-2.0` | `Apache-2.0` | Desktop UI rendering and resource loading |
| Ktor Client | `io.ktor:ktor-client-{core,cio,content-negotiation,logging}:3.6.1`, `ktor-serialization-kotlinx-json:3.6.1` | `Apache-2.0` | `Apache-2.0` | HTTPS client for authentication, downloads, and APIs |
| OSHI | `com.github.oshi:oshi-core:6.6.5` | `MIT` | `MIT` | Hardware capability detection (CPU, RAM, OS, GPU) |
| JNA & JNA Platform | `net.java.dev.jna:jna:5.15.0`, `jna-platform:5.15.0` | `Apache-2.0 OR LGPL-2.1-or-later` | `Apache-2.0` | Windows DPAPI credential storage (`Crypt32Util`) and OSHI native interop |
| SLF4J API | `org.slf4j:slf4j-api:2.0.19` | `MIT` | `MIT` | Logging facade |
| Logback | `ch.qos.logback:logback-classic:1.6.8`, `logback-core:1.6.8` | `EPL-2.0 OR LGPL-2.1-only` | `LGPL-2.1-only` | Rolling structured log files (`LauncherLogging`) |

---

## 3. Notable Transitive Runtime Dependencies (Distributed in `desktopApp`)

Verified from `./kotlin show dependencies -m desktopApp` and cached Maven POM files:

| Component | Maven Coordinates / Version | Declared Licence (SPDX) | Purpose |
|---|---|---|---|
| JetBrains Skiko | `org.jetbrains.skiko:skiko-awt:0.150.1` (+ OS/arch native bindings) | `Apache-2.0` | Skia-backed 2D graphics rendering for Compose Desktop |
| AndroidX Lifecycle & SavedState | `androidx.lifecycle:*`, `androidx.savedstate:*`, `androidx.collection:*`, `androidx.annotation:*` | `Apache-2.0` | Compose Multiplatform UI lifecycle primitives |
| JetBrains Runtime API | `org.jetbrains.runtime:jbr-api:1.9.0` | `Apache-2.0` | Desktop window interop used by Compose Desktop |
| Okio | `com.squareup.okio:okio-jvm:3.12.0` | `Apache-2.0` | Compose resource I/O |
| KAML | `com.charleskorn.kaml:kaml-jvm:0.79.0` | `Apache-2.0` | Transitive dependency pulled by Compose resources |
| SnakeYAML Engine KMP | `it.krzeminski:snakeyaml-engine-kmp-jvm:3.1.1` | `Apache-2.0` | YAML engine used by KAML |
| URL Encoder Lib | `net.thauvin.erik.urlencoder:urlencoder-lib-jvm:1.6.0` | `Apache-2.0` | Transitive dependency of Compose resources |
| JSpecify | `org.jspecify:jspecify:1.0.0` | `Apache-2.0` | Nullability annotations |
| Kotlinx IO | `org.jetbrains.kotlinx:kotlinx-io-core-jvm:0.9.0` | `Apache-2.0` | Ktor I/O buffers |
| Kotlinx Coroutines SLF4J | `org.jetbrains.kotlinx:kotlinx-coroutines-slf4j` (where present) | `Apache-2.0` | Coroutine logging context |

---

## 4. Build-Time & Development Dependencies (Not Distributed in Launcher Binaries)

| Component | Version / Coordinates | Licence | Role |
|---|---|---|---|
| JetBrains Amper | `0.14.1` (`kotlin`, `kotlin.bat`, `project.yaml`, `module.yaml`) | `Apache-2.0` | Build tool, dependency resolver, and packager |
| Kotlin Test / JUnit Platform | `kotlin-test:2.4.20`, JUnit Jupiter | `Apache-2.0` / `EPL-2.0` | Automated test execution only (not packaged) |
| Ktor Server (unused starter module `server/`) | `io.ktor:ktor-server-*:3.6.1` | `Apache-2.0` | Unused KMP starter template module; not linked into `desktopApp` |
| JDK `jpackage` | JDK 21+ | `GPL-2.0-only WITH Classpath-exception-2.0` | Native desktop installer/bundle packaging |
| Gitleaks | `8.30.1` (CI workflow) | `MIT` | Secret scanning in CI |

---

## 5. Separately Downloaded Software (Not Bundled in Source or Launcher Installers)

The Createmon Adventures Launcher **does not redistribute** proprietary Minecraft game binaries, assets, third-party mods, or unmanaged third-party runtimes in this repository or in launcher installers. At runtime, after the user authenticates with their own Microsoft account and initiates installation, the launcher fetches files directly from authoritative upstream origins:

| Software | Upstream Origin | Governing Terms |
|---|---|---|
| Minecraft: Java Edition (client JAR, libraries, assets) | `piston-meta.mojang.com`, `piston-data.mojang.com`, `libraries.minecraft.net`, `resources.download.minecraft.net` | [Minecraft EULA](https://www.minecraft.net/en-us/eula) & [Minecraft Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines) — proprietary software owned by Mojang Synergies AB / Microsoft Corporation |
| NeoForge Mod Loader | `maven.neoforged.net` | NeoForge open-source licences (`LGPL-2.1` / `Apache-2.0` depending on module) |
| Eclipse Temurin OpenJDK 21 Runtime | `api.adoptium.net`, `github.com/adoptium`, `objects.githubusercontent.com` | `GPL-2.0-only WITH Classpath-exception-2.0` |
| Modrinth-hosted Mods (opt-in / manifest-referenced) | `api.modrinth.com`, `cdn.modrinth.com` | Individual mod author licences as published on Modrinth |

---

## 6. First-Party & Third-Party Assets

| Asset | Path | Origin & Licence |
|---|---|---|
| Createmon Adventures Emblem | `app/desktopApp/composeResources/drawable/createmon_emblem.jpg` | Original Createmon Adventures artwork (`GPL-3.0-or-later` / see `TRADEMARKS.md` for brand usage) |
| Createmon Adventures Hero Banner | `app/desktopApp/composeResources/drawable/createmon_hero_banner.jpg` | Original Createmon Adventures artwork (`GPL-3.0-or-later` / see `TRADEMARKS.md` for brand usage) |
| Custom Vector Icons | `design-system/src/au/galaxynexus/createmon/designsystem/CreatemonIcons.kt` | Original vector icon paths authored for Createmon Adventures (`GPL-3.0-or-later`) |
| Typography | Compose Desktop system `FontFamily.SansSerif` / `FontFamily.Monospace` | Operating system default fonts; no proprietary font files are bundled |

No official Minecraft, Mojang, Microsoft, Nintendo, Creatures Inc., GAME FREAK, or The Pokémon Company artwork, logos, textures, audio, or trademarks are included in this repository.

---

## 7. Corresponding Source Offer

In accordance with Sections 4–6 of the GNU General Public License v3.0, every binary release of Createmon Adventures Launcher is accompanied by its exact tagged Corresponding Source archive (`createmon-launcher-<version>-src.tar.gz`) and build scripts on the GitHub Releases page at:

<https://github.com/createmon-adventures/createmon-launcher/releases>
