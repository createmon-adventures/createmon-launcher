/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.platform

import au.galaxynexus.createmon.core.model.AppDirectories
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

enum class DesktopOs {
    WINDOWS,
    MACOS,
    LINUX,
    OTHER,
}

object OsPaths {
    fun currentOs(osName: String = System.getProperty("os.name").orEmpty()): DesktopOs {
        val lower = osName.lowercase()
        return when {
            lower.contains("win") -> DesktopOs.WINDOWS
            lower.contains("mac") || lower.contains("darwin") -> DesktopOs.MACOS
            lower.contains("nux") || lower.contains("nix") -> DesktopOs.LINUX
            else -> DesktopOs.OTHER
        }
    }

    fun resolveDefaultDirectories(
        os: DesktopOs = currentOs(),
        env: Map<String, String> = System.getenv(),
        userHome: String = System.getProperty("user.home").orEmpty(),
    ): AppDirectories {
        val home = Paths.get(userHome.ifBlank { "." }).toAbsolutePath().normalize()
        return when (os) {
            DesktopOs.WINDOWS -> {
                val localAppData = env["LOCALAPPDATA"]?.takeIf { it.isNotBlank() }
                    ?.let { Paths.get(it) }
                    ?: home.resolve("AppData").resolve("Local")
                val root = localAppData.resolve("Createmon Adventures")
                buildUnderRoot(root)
            }

            DesktopOs.MACOS -> {
                val root = home.resolve("Library").resolve("Application Support").resolve("Createmon Adventures")
                val cacheRoot = home.resolve("Library").resolve("Caches").resolve("Createmon Adventures")
                AppDirectories(
                    dataRoot = root.toString(),
                    configDir = root.resolve("config").toString(),
                    instancesDir = root.resolve("instances").toString(),
                    downloadCacheDir = cacheRoot.resolve("downloads").toString(),
                    runtimeCacheDir = cacheRoot.resolve("runtimes").toString(),
                    logsDir = home.resolve("Library").resolve("Logs").resolve("Createmon Adventures").toString(),
                    backupsDir = root.resolve("backups").toString(),
                )
            }

            DesktopOs.LINUX, DesktopOs.OTHER -> {
                val dataHome = env["XDG_DATA_HOME"]?.takeIf { it.isNotBlank() }
                    ?.let { Paths.get(it) }
                    ?: home.resolve(".local").resolve("share")
                val configHome = env["XDG_CONFIG_HOME"]?.takeIf { it.isNotBlank() }
                    ?.let { Paths.get(it) }
                    ?: home.resolve(".config")
                val cacheHome = env["XDG_CACHE_HOME"]?.takeIf { it.isNotBlank() }
                    ?.let { Paths.get(it) }
                    ?: home.resolve(".cache")

                val dataRoot = dataHome.resolve("createmon-adventures")
                val configRoot = configHome.resolve("createmon-adventures")
                val cacheRoot = cacheHome.resolve("createmon-adventures")
                AppDirectories(
                    dataRoot = dataRoot.toString(),
                    configDir = configRoot.toString(),
                    instancesDir = dataRoot.resolve("instances").toString(),
                    downloadCacheDir = cacheRoot.resolve("downloads").toString(),
                    runtimeCacheDir = cacheRoot.resolve("runtimes").toString(),
                    logsDir = dataRoot.resolve("logs").toString(),
                    backupsDir = dataRoot.resolve("backups").toString(),
                )
            }
        }
    }

    fun buildUnderRoot(root: Path): AppDirectories {
        val normalized = root.toAbsolutePath().normalize()
        return AppDirectories(
            dataRoot = normalized.toString(),
            configDir = normalized.resolve("config").toString(),
            instancesDir = normalized.resolve("instances").toString(),
            downloadCacheDir = normalized.resolve("cache").resolve("downloads").toString(),
            runtimeCacheDir = normalized.resolve("cache").resolve("runtimes").toString(),
            logsDir = normalized.resolve("logs").toString(),
            backupsDir = normalized.resolve("backups").toString(),
        )
    }

    fun ensureCreated(dirs: AppDirectories): AppDirectories {
        listOf(
            dirs.dataRoot,
            dirs.configDir,
            dirs.instancesDir,
            dirs.downloadCacheDir,
            dirs.runtimeCacheDir,
            dirs.logsDir,
            dirs.backupsDir,
        ).forEach { dir ->
            Files.createDirectories(Paths.get(dir))
        }
        return dirs
    }
}
