/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.distribution.install

import au.galaxynexus.createmon.core.manifest.ConfigPolicy
import au.galaxynexus.createmon.core.manifest.FileOwnership
import au.galaxynexus.createmon.core.manifest.ManifestFile
import au.galaxynexus.createmon.core.manifest.ManifestJson
import au.galaxynexus.createmon.core.manifest.ManifestValidator
import au.galaxynexus.createmon.core.manifest.ModpackManifest
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.distribution.cache.ContentAddressableCache
import au.galaxynexus.createmon.distribution.download.DownloadEngine
import au.galaxynexus.createmon.distribution.download.DownloadItem
import au.galaxynexus.createmon.distribution.download.DownloadOptions
import au.galaxynexus.createmon.distribution.download.DownloadProgress
import au.galaxynexus.createmon.distribution.hash.Hashing
import au.galaxynexus.createmon.distribution.security.SafePaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import kotlin.coroutines.coroutineContext

@Serializable
data class InstalledInstanceState(
    val schemaVersion: Int = 1,
    val modpackId: String,
    val installedVersion: String,
    val releaseSequence: Long,
    val channel: ReleaseChannel,
    val minecraftVersion: String,
    val loaderVersion: String,
    val installedAtEpochSeconds: Long,
    val managedPaths: List<String>,
    val previousVersion: String? = null,
    val lastBackupDir: String? = null,
)

data class InstanceVerificationReport(
    val totalManifestFiles: Int,
    val healthyFiles: Int,
    val missingFiles: List<ManifestFile>,
    val corruptedFiles: List<ManifestFile>,
    val preservedPlayerConfigs: List<String>,
) {
    val isHealthy: Boolean
        get() = missingFiles.isEmpty() && corruptedFiles.isEmpty()
}

data class InstallExecutionResult(
    val installedState: InstalledInstanceState,
    val downloadedFiles: Int,
    val cacheHits: Int,
    val updatedFiles: Int,
    val removedStaleManagedFiles: Int,
    val preservedPlayerConfigFiles: Int,
    val backupDirectory: Path?,
)

enum class InstallPhase {
    PREFLIGHT,
    DOWNLOADING,
    BACKING_UP,
    APPLYING,
    COMMITTING,
    ROLLING_BACK,
    COMPLETED,
}

data class InstallProgressUpdate(
    val phase: InstallPhase,
    val message: String,
    val downloadProgress: DownloadProgress? = null,
    val appliedFiles: Int = 0,
    val totalFilesToApply: Int = 0,
)

class InsufficientDiskSpaceException(
    val requiredBytes: Long,
    val availableBytes: Long,
) : IOException("Insufficient disk space: required ${requiredBytes / (1024 * 1024)} MB, available ${availableBytes / (1024 * 1024)} MB")

/**
 * Transactional, ownership-aware modpack installer.
 *
 * Key invariants:
 * 1. Never deletes or overwrites player-owned files (`saves/`, `screenshots/`, `options.txt`, etc.).
 * 2. Respects [FileOwnership] and [ConfigPolicy] on every file.
 * 3. Verifies disk space and downloads/hashes all required blobs before mutating the live instance.
 * 4. Backs up replaced/removed files before mutation and automatically rolls back on failure.
 */
class TransactionalInstaller(
    private val cache: ContentAddressableCache,
    private val downloadEngine: DownloadEngine,
    private val backupsRootDir: Path,
    private val diskHeadroomBytes: Long = 256L * 1024 * 1024,
) {
    private val logger = LoggerFactory.getLogger(TransactionalInstaller::class.java)

    fun readState(instanceDir: Path): InstalledInstanceState? {
        val stateFile = stateFilePath(instanceDir)
        if (!Files.isRegularFile(stateFile)) return null
        return runCatching {
            ManifestJson.lenientReader.decodeFromString<InstalledInstanceState>(
                Files.readString(stateFile, StandardCharsets.UTF_8)
            )
        }.onFailure {
            logger.warn("Unable to read instance state at {}", stateFile, it)
        }.getOrNull()
    }

    suspend fun verifyInstance(
        instanceDir: Path,
        manifest: ModpackManifest,
    ): InstanceVerificationReport = withContext(Dispatchers.IO) {
        val missing = mutableListOf<ManifestFile>()
        val corrupted = mutableListOf<ManifestFile>()
        val preserved = mutableListOf<String>()
        var healthy = 0

        for (file in manifest.files) {
            coroutineContext.ensureActive()
            if (file.ownership == FileOwnership.PLAYER_CREATED) {
                continue
            }
            val target = SafePaths.resolveWithinRoot(instanceDir, file.path)
            if (!Files.isRegularFile(target)) {
                if (file.required) {
                    missing += file
                }
                continue
            }

            if (file.ownership == FileOwnership.PLAYER_EDITABLE_CONFIG &&
                (file.configPolicy == ConfigPolicy.KEEP_PLAYER_CHANGES || file.configPolicy == ConfigPolicy.CREATE_IF_MISSING)
            ) {
                preserved += file.path
                healthy++
                continue
            }

            val sizeMatches = Files.size(target) == file.size
            val hashMatches = sizeMatches && Hashing.sha256File(target) == file.sha256.lowercase()
            if (hashMatches) {
                healthy++
            } else {
                corrupted += file
            }
        }

        InstanceVerificationReport(
            totalManifestFiles = manifest.files.size,
            healthyFiles = healthy,
            missingFiles = missing,
            corruptedFiles = corrupted,
            preservedPlayerConfigs = preserved,
        )
    }

    suspend fun installOrUpdate(
        instanceDir: Path,
        manifest: ModpackManifest,
        downloadOptions: DownloadOptions = DownloadOptions(),
        allowInsecureLocalUrls: Boolean = false,
        onProgress: (InstallProgressUpdate) -> Unit = {},
    ): InstallExecutionResult = withContext(Dispatchers.IO) {
        onProgress(InstallProgressUpdate(InstallPhase.PREFLIGHT, "Validating manifest and planning changes..."))

        val validation = ManifestValidator.validate(
            manifest = manifest,
            allowInsecureLocalUrls = allowInsecureLocalUrls,
            requireDownloadSources = false,
        )
        if (!validation.isValid) {
            throw IllegalArgumentException(
                "Manifest failed validation: ${validation.errors.joinToString("; ") { "${it.code}: ${it.message}" }}"
            )
        }

        Files.createDirectories(instanceDir)
        Files.createDirectories(backupsRootDir)

        val previousState = readState(instanceDir)
        val previousManagedPaths = previousState?.managedPaths?.toSet().orEmpty()

        val filesToDownload = mutableListOf<DownloadItem>()
        val filesToApply = mutableListOf<ManifestFile>()
        var preservedConfigCount = 0

        for (file in manifest.files) {
            coroutineContext.ensureActive()
            if (file.ownership == FileOwnership.PLAYER_CREATED) continue
            if (isProtectedPlayerPath(file.path)) {
                throw SecurityException("Refusing to manage protected player data path: '${file.path}'")
            }

            val target = SafePaths.resolveWithinRoot(instanceDir, file.path)
            val exists = Files.isRegularFile(target)

            // Preserve player-editable configs when policy protects player edits
            if (exists &&
                file.ownership == FileOwnership.PLAYER_EDITABLE_CONFIG &&
                (file.configPolicy == ConfigPolicy.KEEP_PLAYER_CHANGES || file.configPolicy == ConfigPolicy.CREATE_IF_MISSING)
            ) {
                preservedConfigCount++
                continue
            }

            val alreadyMatches = exists &&
                Files.size(target) == file.size &&
                Hashing.sha256File(target) == file.sha256.lowercase()

            if (!alreadyMatches) {
                filesToApply += file
                filesToDownload += DownloadItem(
                    logicalPath = file.path,
                    expectedSize = file.size,
                    expectedSha256 = file.sha256,
                    sources = file.sources,
                )
            }
        }

        // Only remove files that were explicitly tracked as launcher-managed in the previous release
        // and never touch protected player data paths.
        val newPaths = manifest.files.map { it.path }.toSet()
        val staleManagedPaths = previousManagedPaths.filter { it !in newPaths && !isProtectedPlayerPath(it) }

        // Pre-flight disk space check
        val requiredBytes = filesToDownload.sumOf { it.expectedSize.coerceAtLeast(0L) }
        checkDiskSpace(instanceDir, requiredBytes)

        // Phase 1: Download & verify all needed blobs into Content-Addressable Cache
        onProgress(
            InstallProgressUpdate(
                phase = InstallPhase.DOWNLOADING,
                message = "Downloading and verifying ${filesToDownload.size} file(s)...",
            )
        )
        val downloadResult = downloadEngine.downloadAll(
            items = filesToDownload,
            options = downloadOptions,
            onProgress = { dp ->
                onProgress(
                    InstallProgressUpdate(
                        phase = InstallPhase.DOWNLOADING,
                        message = "Downloaded ${dp.completedFiles}/${dp.totalFiles} files",
                        downloadProgress = dp,
                    )
                )
            },
        )

        // Phase 2: Transactional backup & atomic file application with rollback guarantee
        val txStamp = "${Instant.now().epochSecond}-${System.nanoTime() % 100_000}"
        val backupDir = backupsRootDir.resolve("tx-${manifest.id}-$txStamp")
        val backedUpPaths = mutableListOf<String>()
        val newlyCreatedPaths = mutableListOf<String>()

        try {
            onProgress(
                InstallProgressUpdate(
                    phase = InstallPhase.BACKING_UP,
                    message = "Creating rollback snapshot before modifying instance...",
                )
            )

            // Backup any files we will overwrite or remove
            val pathsToSnapshot = (filesToApply.map { it.path } + staleManagedPaths).distinct()
            for (relPath in pathsToSnapshot) {
                val live = SafePaths.resolveWithinRoot(instanceDir, relPath)
                if (Files.isRegularFile(live)) {
                    val backupTarget = SafePaths.resolveWithinRoot(backupDir, relPath)
                    Files.createDirectories(backupTarget.parent)
                    Files.copy(live, backupTarget, StandardCopyOption.REPLACE_EXISTING)
                    backedUpPaths += relPath
                }
            }

            // Also snapshot previous state file if present
            val liveStateFile = stateFilePath(instanceDir)
            val backupStateFile = backupDir.resolve(".createmon-prev-state.json")
            if (Files.isRegularFile(liveStateFile)) {
                Files.createDirectories(backupDir)
                Files.copy(liveStateFile, backupStateFile, StandardCopyOption.REPLACE_EXISTING)
            }

            onProgress(
                InstallProgressUpdate(
                    phase = InstallPhase.APPLYING,
                    message = "Applying ${filesToApply.size} verified file(s)...",
                    appliedFiles = 0,
                    totalFilesToApply = filesToApply.size,
                )
            )

            // Apply verified files via temp-file + atomic replace
            filesToApply.forEachIndexed { index, file ->
                coroutineContext.ensureActive()
                val blob = downloadResult.cachedPathsByLogicalPath[file.path]
                    ?: cache.getVerifiedBlob(file.sha256, file.size, verifyHash = false)
                    ?: throw IOException("Missing verified cached blob for '${file.path}'")

                val liveTarget = SafePaths.resolveWithinRoot(instanceDir, file.path)
                val existedBefore = Files.isRegularFile(liveTarget)
                Files.createDirectories(liveTarget.parent)

                val tempTarget = Files.createTempFile(liveTarget.parent, ".apply-", ".tmp")
                try {
                    Files.copy(blob, tempTarget, StandardCopyOption.REPLACE_EXISTING)
                    try {
                        Files.move(tempTarget, liveTarget, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(tempTarget, liveTarget, StandardCopyOption.REPLACE_EXISTING)
                    }
                    if (!existedBefore) {
                        newlyCreatedPaths += file.path
                    }
                } catch (e: Exception) {
                    Files.deleteIfExists(tempTarget)
                    throw e
                }

                onProgress(
                    InstallProgressUpdate(
                        phase = InstallPhase.APPLYING,
                        message = "Installed ${file.path}",
                        appliedFiles = index + 1,
                        totalFilesToApply = filesToApply.size,
                    )
                )
            }

            // Remove stale launcher-managed files ONLY
            var removedCount = 0
            for (stalePath in staleManagedPaths) {
                val target = SafePaths.resolveWithinRoot(instanceDir, stalePath)
                if (Files.deleteIfExists(target)) {
                    removedCount++
                }
            }

            // Commit new installed instance state atomically
            onProgress(InstallProgressUpdate(InstallPhase.COMMITTING, "Committing installation metadata..."))
            val managedPaths = manifest.files
                .filter { it.ownership == FileOwnership.MANAGED || it.ownership == FileOwnership.RUNTIME_IMMUTABLE }
                .map { it.path }
                .sorted()

            val newState = InstalledInstanceState(
                modpackId = manifest.id,
                installedVersion = manifest.version,
                releaseSequence = manifest.releaseSequence,
                channel = manifest.channel,
                minecraftVersion = manifest.minecraftVersion,
                loaderVersion = manifest.loader.version,
                installedAtEpochSeconds = Instant.now().epochSecond,
                managedPaths = managedPaths,
                previousVersion = previousState?.installedVersion,
                lastBackupDir = if (backedUpPaths.isNotEmpty()) backupDir.toString() else previousState?.lastBackupDir,
            )
            writeStateAtomically(instanceDir, newState)

            onProgress(InstallProgressUpdate(InstallPhase.COMPLETED, "Installation of v${manifest.version} complete."))

            InstallExecutionResult(
                installedState = newState,
                downloadedFiles = downloadResult.downloadedCount,
                cacheHits = downloadResult.cacheHitCount,
                updatedFiles = filesToApply.size,
                removedStaleManagedFiles = removedCount,
                preservedPlayerConfigFiles = preservedConfigCount,
                backupDirectory = if (Files.isDirectory(backupDir)) backupDir else null,
            )
        } catch (failure: Throwable) {
            logger.error("Installation failed during apply phase; rolling back instance changes", failure)
            onProgress(InstallProgressUpdate(InstallPhase.ROLLING_BACK, "Error encountered; rolling back changes..."))
            rollbackTransaction(
                instanceDir = instanceDir,
                backupDir = backupDir,
                backedUpPaths = backedUpPaths,
                newlyCreatedPaths = newlyCreatedPaths,
            )
            if (failure is CancellationException) throw failure
            throw failure
        }
    }

    private fun rollbackTransaction(
        instanceDir: Path,
        backupDir: Path,
        backedUpPaths: List<String>,
        newlyCreatedPaths: List<String>,
    ) {
        // Delete files newly introduced during the failed transaction
        for (relPath in newlyCreatedPaths) {
            runCatching {
                val target = SafePaths.resolveWithinRoot(instanceDir, relPath)
                Files.deleteIfExists(target)
            }
        }
        // Restore every backed-up file
        for (relPath in backedUpPaths) {
            runCatching {
                val backup = SafePaths.resolveWithinRoot(backupDir, relPath)
                val live = SafePaths.resolveWithinRoot(instanceDir, relPath)
                if (Files.isRegularFile(backup)) {
                    Files.createDirectories(live.parent)
                    Files.copy(backup, live, StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
        // Restore previous state file if it existed
        val backupState = backupDir.resolve(".createmon-prev-state.json")
        if (Files.isRegularFile(backupState)) {
            runCatching {
                val liveState = stateFilePath(instanceDir)
                Files.createDirectories(liveState.parent)
                Files.copy(backupState, liveState, StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    private fun checkDiskSpace(instanceDir: Path, requiredBytes: Long) {
        val store = Files.getFileStore(instanceDir)
        val available = store.usableSpace
        val needed = requiredBytes + diskHeadroomBytes
        if (available < needed) {
            throw InsufficientDiskSpaceException(requiredBytes = needed, availableBytes = available)
        }
    }

    private fun stateFilePath(instanceDir: Path): Path =
        instanceDir.resolve(".createmon").resolve("install-state.json")

    private fun writeStateAtomically(instanceDir: Path, state: InstalledInstanceState) {
        val stateFile = stateFilePath(instanceDir)
        Files.createDirectories(stateFile.parent)
        val tmp = stateFile.parent.resolve("install-state.json.tmp")
        Files.writeString(tmp, ManifestJson.canonical.encodeToString(state), StandardCharsets.UTF_8)
        try {
            Files.move(tmp, stateFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, stateFile, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private val PROTECTED_PREFIXES = listOf(
            "saves/",
            "screenshots/",
            "logs/",
            "crash-reports/",
            "resourcepacks/",
            "shaderpacks/",
            "xaero/",
            "journeymap/",
        )

        private val PROTECTED_EXACT_FILES = setOf(
            "options.txt",
            "servers.dat",
            "servers.dat_old",
            "usercache.json",
            "usernamecache.json",
            "realms_persistence.json",
        )

        fun isProtectedPlayerPath(relativePath: String): Boolean {
            val normalized = relativePath.trim().replace('\\', '/').lowercase()
            if (normalized in PROTECTED_EXACT_FILES) return true
            return PROTECTED_PREFIXES.any { prefix ->
                normalized == prefix.trimEnd('/') || normalized.startsWith(prefix)
            }
        }
    }
}
