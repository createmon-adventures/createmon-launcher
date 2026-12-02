/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.distribution.modpack

import au.galaxynexus.createmon.core.manifest.ConfigPolicy
import au.galaxynexus.createmon.core.manifest.DistributionRightsStatus
import au.galaxynexus.createmon.core.manifest.FileOwnership
import au.galaxynexus.createmon.core.manifest.LoaderSpec
import au.galaxynexus.createmon.core.manifest.LoaderType
import au.galaxynexus.createmon.core.manifest.ManifestDiff
import au.galaxynexus.createmon.core.manifest.ManifestDiffer
import au.galaxynexus.createmon.core.manifest.ManifestFile
import au.galaxynexus.createmon.core.manifest.ModAttribution
import au.galaxynexus.createmon.core.manifest.ModpackManifest
import au.galaxynexus.createmon.core.model.LauncherBuildInfo
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.distribution.hash.Hashing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext

data class ProfileInspectionOptions(
    val modpackId: String = "createmon-adventures",
    val version: String = "1.0.0",
    val releaseSequence: Long = 1L,
    val channel: ReleaseChannel = ReleaseChannel.STABLE,
    val includeResourcePacks: Boolean = true,
    val includeDefaultConfigs: Boolean = true,
    val includeModpackConfigs: Boolean = false,
    val expirationDays: Long = 90L,
    val previousManifest: ModpackManifest? = null,
)

data class ProfileInspectionReport(
    val sourceDirectory: Path,
    val manifest: ModpackManifest,
    val totalModJars: Int,
    val createmonOwnedMods: List<String>,
    val unknownRightsFiles: List<String>,
    val excludedEntriesCount: Int,
    val diffFromPrevious: ManifestDiff,
)

/**
 * Inspects an existing Modrinth Createmon profile (read-only) to produce a deterministic,
 * privacy-clean [ModpackManifest] while excluding personal worlds, screenshots, logs,
 * crash reports, local account files, and machine-specific data.
 */
class ModrinthProfileInspector {
    private val excludedTopLevelDirs = setOf(
        "saves",
        "screenshots",
        "logs",
        "crash-reports",
        "debug",
        "downloads",
        "cache",
        ".cache",
        ".mixin.out",
        "xaero",
        "dynamic-data-pack-cache",
        "dynamic-resource-pack-cache",
        "catchrate-logs",
        "local",
        "schematics",
    )

    private val excludedFilePrefixes = listOf(
        "hs_err_",
        "replay_pid",
        "servers",
        "command_history",
    )

    private val excludedExactFiles = setOf(
        "options.txt",
        "usercache.json",
        "usernamecache.json",
        "launcher_accounts.json",
    )

    suspend fun inspect(
        profileDir: Path,
        options: ProfileInspectionOptions = ProfileInspectionOptions(),
        onFileScanned: (scanned: Int, total: Int, currentPath: String) -> Unit = { _, _, _ -> },
    ): ProfileInspectionReport = withContext(Dispatchers.IO) {
        require(Files.isDirectory(profileDir)) { "Profile directory does not exist: $profileDir" }

        val detectedLoader = detectVersionsFromLatestLog(profileDir)
        val candidateFiles = mutableListOf<Pair<Path, FileOwnership>>()
        var excludedCount = 0

        // Count excluded top-level entries for transparency
        Files.list(profileDir).use { topStream ->
            topStream.forEach { entry ->
                val name = entry.fileName.toString()
                val lower = name.lowercase()
                if (lower in excludedTopLevelDirs ||
                    lower.startsWith("xaerowaypoints") ||
                    lower in excludedExactFiles ||
                    excludedFilePrefixes.any { lower.startsWith(it) }
                ) {
                    excludedCount++
                }
            }
        }

        // 1. Discover mods/*.jar
        val modsDir = profileDir.resolve("mods")
        if (Files.isDirectory(modsDir)) {
            Files.list(modsDir).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".jar", ignoreCase = true) }
                    .forEach { candidateFiles += it to FileOwnership.MANAGED }
            }
        }

        // 2. Discover resourcepacks/* (optional)
        val resourcePacksDir = profileDir.resolve("resourcepacks")
        if (options.includeResourcePacks && Files.isDirectory(resourcePacksDir)) {
            Files.list(resourcePacksDir).use { stream ->
                stream.filter { Files.isRegularFile(it) }
                    .forEach { candidateFiles += it to FileOwnership.MANAGED }
            }
        }

        // 3. Discover defaultconfigs/** (optional)
        val defaultConfigsDir = profileDir.resolve("defaultconfigs")
        if (options.includeDefaultConfigs && Files.isDirectory(defaultConfigsDir)) {
            Files.walk(defaultConfigsDir).use { stream ->
                stream.filter { Files.isRegularFile(it) }
                    .forEach { candidateFiles += it to FileOwnership.MODPACK_CONFIG }
            }
        }

        // 4. Optional config/** (marked as player-editable unless curated)
        val configDir = profileDir.resolve("config")
        if (options.includeModpackConfigs && Files.isDirectory(configDir)) {
            Files.walk(configDir).use { stream ->
                stream.filter { Files.isRegularFile(it) }
                    .forEach { candidateFiles += it to FileOwnership.PLAYER_EDITABLE_CONFIG }
            }
        }

        // Sort deterministically by normalized relative path
        val sortedCandidates = candidateFiles.map { (path, ownership) ->
            val rel = profileDir.relativize(path).toString().replace('\\', '/')
            Triple(path, rel, ownership)
        }.sortedBy { it.second }

        val manifestFiles = mutableListOf<ManifestFile>()
        val createmonOwned = mutableListOf<String>()
        val unknownRights = mutableListOf<String>()
        var modJarCount = 0

        sortedCandidates.forEachIndexed { idx, (absPath, relPath, ownership) ->
            coroutineContext.ensureActive()
            onFileScanned(idx + 1, sortedCandidates.size, relPath)

            val size = Files.size(absPath)
            val sha256 = Hashing.sha256File(absPath)

            val isModJar = relPath.startsWith("mods/") && relPath.endsWith(".jar", ignoreCase = true)
            val attribution = if (isModJar) {
                modJarCount++
                inspectModJarMetadata(absPath, relPath)
            } else {
                null
            }

            if (attribution != null) {
                when (attribution.rightsStatus) {
                    DistributionRightsStatus.CREATEMON_OWNED -> createmonOwned += relPath
                    DistributionRightsStatus.UNKNOWN_REQUIRES_REVIEW -> unknownRights += relPath
                    DistributionRightsStatus.UPSTREAM_PLATFORM_VERIFIED -> Unit
                }
            }

            val configPolicy = when (ownership) {
                FileOwnership.PLAYER_EDITABLE_CONFIG -> ConfigPolicy.CREATE_IF_MISSING
                FileOwnership.MODPACK_CONFIG -> ConfigPolicy.OVERWRITE_WITH_BACKUP
                else -> ConfigPolicy.OVERWRITE_WITH_BACKUP
            }

            manifestFiles += ManifestFile(
                path = relPath,
                size = size,
                sha256 = sha256,
                sources = emptyList(), // Populated once Modrinth/R2 publication mapping is verified
                ownership = ownership,
                configPolicy = configPolicy,
                required = true,
                attribution = attribution,
            )
        }

        val nowEpoch = Instant.now().epochSecond
        val manifest = ModpackManifest(
            schemaVersion = ModpackManifest.CURRENT_SCHEMA_VERSION,
            id = options.modpackId,
            name = LauncherBuildInfo.APP_NAME,
            version = options.version,
            releaseSequence = options.releaseSequence,
            channel = options.channel,
            publishedAtEpochSeconds = nowEpoch,
            expiresAtEpochSeconds = nowEpoch + (options.expirationDays * 86_400L),
            minecraftVersion = detectedLoader.mcVersion,
            javaVersion = LauncherBuildInfo.TARGET_JAVA_MAJOR,
            loader = LoaderSpec(
                type = LoaderType.NEOFORGE,
                version = detectedLoader.neoForgeVersion,
                fmlVersion = detectedLoader.fmlVersion,
                neoFormVersion = detectedLoader.neoFormVersion,
            ),
            minimumLauncherVersion = "0.1.0",
            files = manifestFiles,
        )

        val diff = ManifestDiffer.diff(options.previousManifest, manifest)

        ProfileInspectionReport(
            sourceDirectory = profileDir,
            manifest = manifest,
            totalModJars = modJarCount,
            createmonOwnedMods = createmonOwned.sorted(),
            unknownRightsFiles = unknownRights.sorted(),
            excludedEntriesCount = excludedCount,
            diffFromPrevious = diff,
        )
    }

    private data class DetectedLoaderInfo(
        val mcVersion: String,
        val neoForgeVersion: String,
        val fmlVersion: String?,
        val neoFormVersion: String?,
    )

    private fun detectVersionsFromLatestLog(profileDir: Path): DetectedLoaderInfo {
        val latestLog = profileDir.resolve("logs").resolve("latest.log")
        if (Files.isRegularFile(latestLog)) {
            runCatching {
                Files.newBufferedReader(latestLog, StandardCharsets.UTF_8).use { reader ->
                    repeat(25) {
                        val line = reader.readLine() ?: return@repeat
                        if (line.contains("--fml.neoForgeVersion")) {
                            val mc = extractArg(line, "--fml.mcVersion") ?: LauncherBuildInfo.TARGET_MINECRAFT_VERSION
                            val nf = extractArg(line, "--fml.neoForgeVersion") ?: LauncherBuildInfo.TARGET_NEOFORGE_VERSION
                            val fml = extractArg(line, "--fml.fmlVersion")
                            val neoForm = extractArg(line, "--fml.neoFormVersion")
                            return DetectedLoaderInfo(mc, nf, fml, neoForm)
                        }
                    }
                }
            }
        }
        return DetectedLoaderInfo(
            mcVersion = LauncherBuildInfo.TARGET_MINECRAFT_VERSION,
            neoForgeVersion = LauncherBuildInfo.TARGET_NEOFORGE_VERSION,
            fmlVersion = null,
            neoFormVersion = null,
        )
    }

    private fun extractArg(line: String, flag: String): String? {
        val regex = Regex("""${Regex.escape(flag)},?\s+([^\s,\]]+)""")
        return regex.find(line)?.groupValues?.getOrNull(1)
    }

    internal fun inspectModJarMetadata(jarPath: Path, relPath: String): ModAttribution {
        val fileNameLower = jarPath.fileName.toString().lowercase()
        var modId: String? = null
        var displayName: String? = null
        var modVersion: String? = null
        var license: String? = null
        var authors: String? = null

        runCatching {
            ZipFile(jarPath.toFile()).use { zf ->
                val tomlEntry = zf.getEntry("META-INF/neoforge.mods.toml")
                    ?: zf.getEntry("META-INF/mods.toml")
                if (tomlEntry != null) {
                    val text = zf.getInputStream(tomlEntry).bufferedReader(StandardCharsets.UTF_8).readText()
                    modId = parseTomlValue(text, "modId")
                    displayName = parseTomlValue(text, "displayName")
                    modVersion = parseTomlValue(text, "version")
                    license = parseTomlValue(text, "license")
                    authors = parseTomlValue(text, "authors")
                }
            }
        }

        val isCreatemonOwned = fileNameLower.contains("createmon") ||
            (modId?.lowercase()?.contains("createmon") == true) ||
            (authors?.lowercase()?.contains("createmon") == true) ||
            (authors?.lowercase()?.contains("galaxynexus") == true)

        return ModAttribution(
            modId = modId,
            displayName = displayName,
            modVersion = modVersion,
            license = license,
            authors = authors,
            rightsStatus = if (isCreatemonOwned) {
                DistributionRightsStatus.CREATEMON_OWNED
            } else {
                DistributionRightsStatus.UNKNOWN_REQUIRES_REVIEW
            },
        )
    }

    private fun parseTomlValue(toml: String, key: String): String? {
        val regex = Regex("""^\s*${Regex.escape(key)}\s*=\s*"([^"]*)"""", RegexOption.MULTILINE)
        return regex.find(toml)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("\${") }
    }
}
