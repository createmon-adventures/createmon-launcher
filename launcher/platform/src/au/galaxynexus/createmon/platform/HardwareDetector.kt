/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.platform

import au.galaxynexus.createmon.core.model.HardwareProfile
import au.galaxynexus.createmon.core.model.JavaRuntimeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import oshi.SystemInfo
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Properties

class HardwareDetector {
    private val logger = LoggerFactory.getLogger(HardwareDetector::class.java)

    suspend fun detect(installVolumePath: Path): HardwareProfile = withContext(Dispatchers.IO) {
        val si = SystemInfo()
        val hardware = si.hardware
        val os = si.operatingSystem

        val totalRamMb = hardware.memory.total / (1024L * 1024L)
        val availableRamMb = hardware.memory.available / (1024L * 1024L)
        val cpuModel = hardware.processor.processorIdentifier.name.trim().ifBlank { "Unknown CPU" }
        val logicalCores = hardware.processor.logicalProcessorCount.coerceAtLeast(
            Runtime.getRuntime().availableProcessors()
        )
        val gpus = runCatching {
            hardware.graphicsCards.mapNotNull { card ->
                card.name?.trim()?.takeIf { it.isNotBlank() }
            }.distinct()
        }.getOrElse {
            logger.warn("Unable to query GPU list", it)
            emptyList()
        }

        val (freeMb, totalMb) = detectDiskSpace(installVolumePath)
        val javas = discoverJavaRuntimes()

        HardwareProfile(
            totalRamMb = totalRamMb,
            availableRamMb = availableRamMb,
            cpuModel = cpuModel,
            logicalCores = logicalCores,
            osName = "${os.family} ${os.versionInfo.version}".trim(),
            osVersion = System.getProperty("os.version").orEmpty(),
            osArch = System.getProperty("os.arch").orEmpty(),
            gpus = gpus.ifEmpty { listOf("Undetected GPU") },
            installVolumeFreeMb = freeMb,
            installVolumeTotalMb = totalMb,
            detectedJavaRuntimes = javas,
        )
    }

    private fun detectDiskSpace(targetPath: Path): Pair<Long, Long> {
        return runCatching {
            var existing = targetPath.toAbsolutePath().normalize()
            while (!Files.exists(existing) && existing.parent != null) {
                existing = existing.parent
            }
            val store = Files.getFileStore(existing)
            val freeMb = store.usableSpace / (1024L * 1024L)
            val totalMb = store.totalSpace / (1024L * 1024L)
            freeMb to totalMb
        }.getOrElse {
            logger.warn("Unable to inspect disk space for {}", targetPath, it)
            0L to 0L
        }
    }

    fun discoverJavaRuntimes(extraSearchRoots: List<Path> = emptyList()): List<JavaRuntimeInfo> {
        val candidateHomes = linkedSetOf<Path>()

        System.getenv("JAVA_HOME")?.takeIf { it.isNotBlank() }?.let {
            candidateHomes.add(Paths.get(it))
        }
        System.getProperty("java.home")?.takeIf { it.isNotBlank() }?.let {
            candidateHomes.add(Paths.get(it))
        }

        val roots = buildList {
            addAll(extraSearchRoots)
            when (OsPaths.currentOs()) {
                DesktopOs.WINDOWS -> {
                    val programFiles = System.getenv("ProgramFiles")?.let { Paths.get(it) }
                    if (programFiles != null) {
                        add(programFiles.resolve("Java"))
                        add(programFiles.resolve("Eclipse Adoptium"))
                        add(programFiles.resolve("AdoptOpenJDK"))
                        add(programFiles.resolve("Zulu"))
                        add(programFiles.resolve("Microsoft"))
                        add(programFiles.resolve("BellSoft"))
                        add(programFiles.resolve("Amazon Corretto"))
                    }
                    System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let { appData ->
                        add(Paths.get(appData).resolve("ModrinthApp").resolve("meta").resolve("java_versions"))
                    }
                }

                DesktopOs.MACOS -> {
                    add(Paths.get("/Library/Java/JavaVirtualMachines"))
                    add(Paths.get(System.getProperty("user.home"), "Library/Java/JavaVirtualMachines"))
                }

                DesktopOs.LINUX, DesktopOs.OTHER -> {
                    add(Paths.get("/usr/lib/jvm"))
                    add(Paths.get("/usr/java"))
                }
            }
        }

        for (root in roots) {
            if (!Files.isDirectory(root)) continue
            runCatching {
                Files.list(root).use { stream ->
                    stream.filter { Files.isDirectory(it) }.forEach { child ->
                        candidateHomes.add(child)
                        // macOS bundle layout: *.jdk/Contents/Home
                        val macHome = child.resolve("Contents").resolve("Home")
                        if (Files.isDirectory(macHome)) {
                            candidateHomes.add(macHome)
                        }
                    }
                }
            }
        }

        val isWindows = OsPaths.currentOs() == DesktopOs.WINDOWS
        val exeName = if (isWindows) "java.exe" else "java"

        val results = mutableListOf<JavaRuntimeInfo>()
        val seenExecutables = mutableSetOf<String>()

        for (home in candidateHomes) {
            val normalizedHome = home.toAbsolutePath().normalize()
            val javaExe = normalizedHome.resolve("bin").resolve(exeName)
            if (!Files.isRegularFile(javaExe)) continue

            val canonicalExe = runCatching { javaExe.toRealPath().toString() }.getOrElse { javaExe.toString() }
            if (!seenExecutables.add(canonicalExe.lowercase())) continue

            val parsed = parseReleaseFile(normalizedHome.resolve("release"))
            if (parsed != null) {
                results += JavaRuntimeInfo(
                    path = canonicalExe,
                    version = parsed.version,
                    majorVersion = parsed.major,
                    vendor = parsed.vendor,
                    architecture = parsed.arch,
                )
            }
        }

        return results.sortedWith(
            compareByDescending<JavaRuntimeInfo> { it.isCompatibleWithMinecraft121 }
                .thenByDescending { it.majorVersion }
                .thenBy { it.vendor }
        )
    }

    internal data class ParsedRelease(
        val version: String,
        val major: Int,
        val vendor: String,
        val arch: String,
    )

    internal fun parseReleaseFile(releaseFile: Path): ParsedRelease? {
        if (!Files.isRegularFile(releaseFile)) return null
        return runCatching {
            val props = Properties()
            Files.newBufferedReader(releaseFile).use { props.load(it) }
            val rawVersion = props.getProperty("JAVA_VERSION")?.trim('"', ' ') ?: return null
            val vendor = props.getProperty("IMPLEMENTOR")?.trim('"', ' ')?.ifBlank { "Unknown" } ?: "Unknown"
            val arch = props.getProperty("OS_ARCH")?.trim('"', ' ')?.ifBlank { "unknown" } ?: "unknown"
            val major = parseMajorJavaVersion(rawVersion) ?: return null
            ParsedRelease(version = rawVersion, major = major, vendor = vendor, arch = arch)
        }.getOrNull()
    }

    companion object {
        fun parseMajorJavaVersion(versionString: String): Int? {
            val cleaned = versionString.trim().removePrefix("\"")
            val parts = cleaned.split('.', '-', '_', '+')
            val first = parts.firstOrNull()?.toIntOrNull() ?: return null
            return if (first == 1 && parts.size > 1) {
                parts[1].toIntOrNull()
            } else {
                first
            }
        }
    }
}
