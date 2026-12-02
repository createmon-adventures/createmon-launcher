/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.platform

import au.galaxynexus.createmon.core.model.LauncherSettings
import au.galaxynexus.createmon.core.model.LauncherSettingsValidator
import au.galaxynexus.createmon.core.model.SettingValidationIssue
import au.galaxynexus.createmon.core.model.ValidationSeverity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant

sealed interface SettingsSaveResult {
    data class Saved(
        val settings: LauncherSettings,
        val warnings: List<SettingValidationIssue>,
    ) : SettingsSaveResult

    data class ValidationFailed(
        val issues: List<SettingValidationIssue>,
    ) : SettingsSaveResult
}

class SettingsRepository(
    private val configDir: Path,
    private val fileName: String = "settings.json",
) {
    private val logger = LoggerFactory.getLogger(SettingsRepository::class.java)
    private val mutex = Mutex()
    private val json = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val settingsFile: Path
        get() = configDir.resolve(fileName)

    private val _settings = MutableStateFlow(LauncherSettings())
    val settings: StateFlow<LauncherSettings> = _settings.asStateFlow()

    suspend fun load(): LauncherSettings = mutex.withLock {
        withContext(Dispatchers.IO) {
            Files.createDirectories(configDir)
            if (!Files.exists(settingsFile)) {
                val defaults = LauncherSettings()
                writeAtomically(defaults)
                _settings.value = defaults
                logger.info("Initialized default launcher settings at {}", settingsFile)
                return@withContext defaults
            }

            try {
                val raw = Files.readString(settingsFile, StandardCharsets.UTF_8)
                val parsed = json.decodeFromString<LauncherSettings>(raw)
                _settings.value = parsed
                parsed
            } catch (e: Exception) {
                val backupName = "settings.corrupt.${Instant.now().epochSecond}.json"
                val backupPath = configDir.resolve(backupName)
                runCatching {
                    Files.copy(settingsFile, backupPath, StandardCopyOption.REPLACE_EXISTING)
                }
                logger.error(
                    "Settings file was unreadable; backed up to {} and reset to safe defaults",
                    backupPath,
                    e,
                )
                val defaults = LauncherSettings()
                writeAtomically(defaults)
                _settings.value = defaults
                defaults
            }
        }
    }

    suspend fun save(
        candidate: LauncherSettings,
        totalSystemRamMb: Long? = null,
    ): SettingsSaveResult = mutex.withLock {
        val issues = LauncherSettingsValidator.validate(candidate, totalSystemRamMb)
        val errors = issues.filter { it.severity == ValidationSeverity.ERROR }
        if (errors.isNotEmpty()) {
            return@withLock SettingsSaveResult.ValidationFailed(issues)
        }

        withContext(Dispatchers.IO) {
            Files.createDirectories(configDir)
            writeAtomically(candidate)
        }
        _settings.value = candidate
        LauncherLogging.setDebugLogging(candidate.advanced.debugLogging)
        SettingsSaveResult.Saved(
            settings = candidate,
            warnings = issues.filter { it.severity == ValidationSeverity.WARNING },
        )
    }

    suspend fun resetToDefaults(): LauncherSettings = mutex.withLock {
        val defaults = LauncherSettings()
        withContext(Dispatchers.IO) {
            Files.createDirectories(configDir)
            writeAtomically(defaults)
        }
        _settings.value = defaults
        defaults
    }

    private fun writeAtomically(value: LauncherSettings) {
        val encoded = json.encodeToString(value)
        val tempFile = Files.createTempFile(configDir, ".$fileName.", ".tmp")
        try {
            Files.writeString(
                tempFile,
                encoded,
                StandardCharsets.UTF_8,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            )
            moveWithWindowsRetry(tempFile, settingsFile)
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(tempFile) }
            throw e
        }
    }

    private fun moveWithWindowsRetry(source: Path, target: Path) {
        var lastAccessDenied: java.nio.file.AccessDeniedException? = null
        for (attempt in 1..5) {
            try {
                try {
                    Files.move(
                        source,
                        target,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
                }
                return
            } catch (e: java.nio.file.AccessDeniedException) {
                lastAccessDenied = e
                if (attempt < 5) {
                    Thread.sleep(25L * attempt)
                }
            }
        }
        throw lastAccessDenied ?: IllegalStateException("Failed to move settings file into place")
    }
}
