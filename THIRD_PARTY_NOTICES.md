# Third-Party Notices

Createmon Adventures Launcher uses the following third-party open-source libraries, tools, and platform components. Each component remains subject to its respective license and copyright notice.

> **Minecraft & Mojang Notice**
> This repository does **not** contain or redistribute any Minecraft JAR files, Mojang game assets, or Mojang proprietary code. Official Minecraft files are downloaded at runtime directly from Mojang's official servers by legitimately licensed users.
> **NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**

---

## Direct Libraries & Frameworks

| Component | Group / Artifact | Version | License | Usage |
| --- | --- | --- | --- | --- |
| Kotlin Standard Library & Compiler | `org.jetbrains.kotlin:*` | Managed by JetBrains Amper `0.14.1` | Apache License 2.0 | Application & library implementation |
| Compose Multiplatform (Desktop / Skiko) | `org.jetbrains.compose.*` / `org.jetbrains.skiko:*` | Managed by JetBrains Amper `0.14.1` | Apache License 2.0 | Desktop UI rendering |
| Kotlinx Coroutines | `org.jetbrains.kotlinx:kotlinx-coroutines-{core,swing,test}` | `1.11.0` | Apache License 2.0 | Structured concurrency & desktop event loop |
| Kotlinx Serialization | `org.jetbrains.kotlinx:kotlinx-serialization-json` | Managed by JetBrains Amper `0.14.1` | Apache License 2.0 | JSON manifest, settings, and API serialization |
| Ktor Client & Server | `io.ktor:*` | `3.6.1` | Apache License 2.0 | HTTP client for OAuth, Mojang/NeoForge/Modrinth downloads, and APIs |
| Logback Classic | `ch.qos.logback:logback-classic` | `1.6.8` | EPL 1.0 / LGPL 2.1 (dual-licensed) | Structured logging |
| SLF4J API | `org.slf4j:slf4j-api` | Transitive via Logback | MIT License | Logging facade |
| OSHI Core | `com.github.oshi:oshi-core` | `6.6.5` | MIT License | Local hardware (RAM/CPU/OS) inspection |
| JNA / JNA Platform | `net.java.dev.jna:jna-platform` | `5.15.0` | Apache License 2.0 / LGPL 2.1 (dual-licensed) | Windows DPAPI (`CryptProtectData`) credential encryption |
| AndroidX Lifecycle / Activity (unused KMP scaffold modules) | `org.jetbrains.androidx.lifecycle:*`, `androidx.activity:activity-compose` | `2.11.0` / `1.13.0` | Apache License 2.0 | Present in unused starter KMP modules (`app/shared`, `app/androidApp`) |
| JUnit Jupiter (test scope) | `org.junit.jupiter:*` | Managed by Amper | Eclipse Public License 2.0 | Automated unit & integration tests |

---

## Build Tooling

| Tool | Version | License | Notes |
| --- | --- | --- | --- |
| JetBrains Amper Wrapper (`./kotlin`, `.\kotlin.bat`) | `0.14.1` | Apache License 2.0 | Build & test orchestration wrapper |
| Eclipse Temurin JDK 21 (recommended build/runtime JDK) | `21` | GPL v2 with Classpath Exception | Required to compile and run the desktop launcher and Minecraft 1.21.1 |

---

## Artwork & Visual Assets in Repository

| Asset Path | Origin | Status |
| --- | --- | --- |
| `app/desktopApp/composeResources/drawable/createmon_emblem.jpg` | Original Createmon Adventures artwork created for this project | Original project asset (no Mojang/Pokémon proprietary assets) |
| `app/desktopApp/composeResources/drawable/createmon_hero_banner.jpg` | Original Createmon Adventures artwork created for this project | Original project asset (no Mojang/Pokémon proprietary assets) |
| `app/shared/composeResources/drawable/compose-multiplatform.xml` | JetBrains Compose Multiplatform project template | Apache License 2.0 (unused KMP scaffold) |
| `app/androidApp/res/*` & `app/iosApp/src/Assets.xcassets/*` | JetBrains KMP project wizard template placeholders | Unused KMP scaffold |

---

## Compliance Note on Dual-Licensed Dependencies

- **Logback (`1.6.8`)** is dual-licensed under EPL 1.0 and LGPL 2.1.
- **JNA (`5.15.0`)** is dual-licensed under Apache License 2.0 and LGPL 2.1.

When selecting a source license for Createmon Adventures Launcher (see `README.md`), the project owner should verify compatibility with EPL 1.0 / LGPL 2.1 requirements for Logback when distributing compiled binary bundles (e.g., preserving notices and unaltered library jars or documenting source availability).
