/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.platform

import au.galaxynexus.createmon.core.model.HardwareProfile
import au.galaxynexus.createmon.core.model.LauncherBuildInfo
import au.galaxynexus.createmon.core.model.LauncherSettings
import au.galaxynexus.createmon.core.security.LogRedactor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class SupportBundleItem(
    val fileName: String,
    val description: String,
    val estimatedBytes: Int,
)

data class SupportBundlePreview(
    val items: List<SupportBundleItem>,
    val redactionSummary: String,
)

class SupportBundleExporter {
    private val json = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = true
    }

    fun buildPreview(
        hardware: HardwareProfile?,
        settings: LauncherSettings,
        manifestSummary: String? = null,
    ): SupportBundlePreview {
        val files = buildContents(hardware, settings, manifestSummary)
        val items = files.map { (name, desc, content) ->
            SupportBundleItem(
                fileName = name,
                description = desc,
                estimatedBytes = content.toByteArray(StandardCharsets.UTF_8).size,
            )
        }
        return SupportBundlePreview(
            items = items,
            redactionSummary = "Automatically redacts OAuth/access/refresh tokens, Bearer headers, JWTs, API keys, and local user-profile home paths.",
        )
    }

    suspend fun exportZip(
        destinationDir: Path,
        hardware: HardwareProfile?,
        settings: LauncherSettings,
        manifestSummary: String? = null,
    ): Path = withContext(Dispatchers.IO) {
        Files.createDirectories(destinationDir)
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .withZone(ZoneOffset.UTC)
            .format(Instant.now())
        val targetZip = destinationDir.resolve("createmon-support-bundle-$stamp.zip")
        val tempZip = destinationDir.resolve("createmon-support-bundle-$stamp.zip.tmp")

        val files = buildContents(hardware, settings, manifestSummary)
        ZipOutputStream(Files.newOutputStream(tempZip)).use { zos ->
            for ((name, _, content) in files) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        Files.move(tempZip, targetZip)
        targetZip
    }

    private fun buildContents(
        hardware: HardwareProfile?,
        settings: LauncherSettings,
        manifestSummary: String?,
    ): List<Triple<String, String, String>> {
        val out = mutableListOf<Triple<String, String, String>>()

        val summary = buildString {
            appendLine("Createmon Adventures Support Bundle")
            appendLine("Generated (UTC): ${Instant.now()}")
            appendLine("Launcher Version: ${LauncherBuildInfo.LAUNCHER_VERSION}")
            appendLine("Target Minecraft: ${LauncherBuildInfo.TARGET_MINECRAFT_VERSION} (NeoForge ${LauncherBuildInfo.TARGET_NEOFORGE_VERSION})")
            appendLine("Launcher JVM: ${System.getProperty("java.version")} (${System.getProperty("java.vendor")})")
        }
        out += Triple("summary.txt", "Launcher version and environment header", LogRedactor.redact(summary, redactUserPaths = true))

        if (hardware != null) {
            val hwJson = LogRedactor.redact(json.encodeToString(hardware), redactUserPaths = true)
            out += Triple("hardware-report.json", "CPU, RAM, GPU, disk space, and detected Java runtimes (paths redacted)", hwJson)
        }

        val sanitizedSettings = LogRedactor.redact(json.encodeToString(settings), redactUserPaths = true)
        out += Triple("settings-sanitized.json", "Launcher configuration with local paths and secrets redacted", sanitizedSettings)

        val logsText = LauncherLogging.exportRedactedText(redactUserPaths = true)
            .ifBlank { "(No in-memory launcher log entries recorded in this session)" }
        out += Triple("launcher-logs.txt", "Recent launcher logs with tokens and paths scrubbed", logsText)

        if (!manifestSummary.isNullOrBlank()) {
            out += Triple(
                "manifest-report.txt",
                "Local modpack manifest verification summary",
                LogRedactor.redact(manifestSummary, redactUserPaths = true),
            )
        }

        return out
    }
}
