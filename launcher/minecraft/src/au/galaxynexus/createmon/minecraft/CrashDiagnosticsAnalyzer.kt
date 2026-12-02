/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.minecraft

import java.nio.file.Files
import java.nio.file.Path

enum class CrashCategory {
    OUT_OF_MEMORY,
    WRONG_JAVA_VERSION,
    MOD_OR_MIXIN_CONFLICT,
    GRAPHICS_DRIVER,
    MISSING_DEPENDENCY,
    UNKNOWN,
}

data class CrashDiagnosis(
    val category: CrashCategory,
    val exitCode: Int,
    val title: String,
    val summary: String,
    val recommendations: List<String>,
    val latestCrashReport: Path? = null,
)

object CrashDiagnosticsAnalyzer {
    private val suspectedModRegex = Regex("""(?:Mod File:|Mod ID:|suspected mod[s]?:)\s*([A-Za-z0-9_.\-]+)""", RegexOption.IGNORE_CASE)

    fun analyze(
        exitCode: Int,
        recentLogLines: List<String>,
        gameDir: Path? = null,
    ): CrashDiagnosis {
        val combined = recentLogLines.joinToString("\n")
        val latestCrashFile = gameDir?.let { findLatestCrashReport(it) }
        val crashText = latestCrashFile?.let { runCatching { Files.readString(it) }.getOrNull() }.orEmpty()
        val corpus = "$combined\n$crashText"

        return when {
            corpus.contains("java.lang.OutOfMemoryError", ignoreCase = true) -> CrashDiagnosis(
                category = CrashCategory.OUT_OF_MEMORY,
                exitCode = exitCode,
                title = "Minecraft ran out of memory",
                summary = "The Java heap was exhausted while loading Createmon Adventures (200+ mods).",
                recommendations = listOf(
                    "Open Settings -> Game and increase memory allocation to the recommended preset (6-10 GB).",
                    "Close memory-heavy background applications before launching.",
                ),
                latestCrashReport = latestCrashFile,
            )

            corpus.contains("UnsupportedClassVersionError", ignoreCase = true) ||
                corpus.contains("compiled by a more recent version of the Java Runtime", ignoreCase = true) -> CrashDiagnosis(
                category = CrashCategory.WRONG_JAVA_VERSION,
                exitCode = exitCode,
                title = "Incompatible Java runtime version",
                summary = "Minecraft 1.21.1 with NeoForge requires Java 21 LTS.",
                recommendations = listOf(
                    "Open Settings -> Game and select a Java 21 runtime marked 'MC 1.21.1 Ready'.",
                    "Avoid launching Minecraft 1.21.1 with Java 17 or Java 8.",
                ),
                latestCrashReport = latestCrashFile,
            )

            corpus.contains("MixinApplyError", ignoreCase = true) ||
                corpus.contains("ModLoadingException", ignoreCase = true) ||
                corpus.contains("MixinTransformerError", ignoreCase = true) -> {
                val modHint = suspectedModRegex.find(corpus)?.groupValues?.getOrNull(1)
                CrashDiagnosis(
                    category = CrashCategory.MOD_OR_MIXIN_CONFLICT,
                    exitCode = exitCode,
                    title = "Mod or Mixin loading failure" + (modHint?.let { " ($it)" } ?: ""),
                    summary = "One or more mods failed to initialize during NeoForge startup.",
                    recommendations = listOf(
                        "Run Verify & Repair in Play & Modpack to ensure no mod JARs are corrupted.",
                        "If you manually added extra mods, test removing them first.",
                        "Export a redacted Support Bundle from Support & Diagnostics to share with staff.",
                    ),
                    latestCrashReport = latestCrashFile,
                )
            }

            corpus.contains("GLFW error", ignoreCase = true) ||
                corpus.contains("WGL: The driver does not appear to support OpenGL", ignoreCase = true) ||
                corpus.contains("EXCEPTION_ACCESS_VIOLATION", ignoreCase = true) -> CrashDiagnosis(
                category = CrashCategory.GRAPHICS_DRIVER,
                exitCode = exitCode,
                title = "Graphics driver / OpenGL error",
                summary = "The native graphics subsystem crashed while initializing the Minecraft window.",
                recommendations = listOf(
                    "Update your NVIDIA, AMD, or Intel graphics driver.",
                    "If using a laptop with hybrid graphics, assign Java 21 to the dedicated GPU.",
                ),
                latestCrashReport = latestCrashFile,
            )

            corpus.contains("ClassNotFoundException", ignoreCase = true) ||
                corpus.contains("NoClassDefFoundError", ignoreCase = true) -> CrashDiagnosis(
                category = CrashCategory.MISSING_DEPENDENCY,
                exitCode = exitCode,
                title = "Missing runtime library or mod dependency",
                summary = "A required NeoForge or Minecraft library class could not be found on the classpath.",
                recommendations = listOf(
                    "Run Verify & Repair to re-download any missing or damaged libraries.",
                ),
                latestCrashReport = latestCrashFile,
            )

            else -> CrashDiagnosis(
                category = CrashCategory.UNKNOWN,
                exitCode = exitCode,
                title = "Minecraft exited unexpectedly (code $exitCode)",
                summary = "The game process terminated with a non-zero exit status.",
                recommendations = listOf(
                    "Inspect the redacted game log output for errors near the end of the session.",
                    "Export a redacted Support Bundle from Support & Diagnostics if the issue persists.",
                ),
                latestCrashReport = latestCrashFile,
            )
        }
    }

    private fun findLatestCrashReport(gameDir: Path): Path? {
        val dir = gameDir.resolve("crash-reports")
        if (!Files.isDirectory(dir)) return null
        return runCatching {
            Files.list(dir).use { stream ->
                stream.filter { Files.isRegularFile(it) }
                    .max(Comparator.comparingLong { Files.getLastModifiedTime(it).toMillis() })
                    .orElse(null)
            }
        }.getOrNull()
    }
}
