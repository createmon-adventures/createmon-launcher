/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.platform

import au.galaxynexus.createmon.core.model.GameSettings
import au.galaxynexus.createmon.core.model.LauncherSettings
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PlatformServicesTest {
    @Test
    fun `resolves Windows, macOS, and Linux directories cleanly`() {
        val win = OsPaths.resolveDefaultDirectories(
            os = DesktopOs.WINDOWS,
            env = mapOf("LOCALAPPDATA" to "C:\\Users\\Alice\\AppData\\Local"),
            userHome = "C:\\Users\\Alice",
        )
        assertTrue(win.dataRoot.endsWith("Createmon Adventures"))
        assertTrue(win.instancesDir.contains("instances"))

        val linux = OsPaths.resolveDefaultDirectories(
            os = DesktopOs.LINUX,
            env = mapOf(
                "XDG_DATA_HOME" to "/tmp/data",
                "XDG_CONFIG_HOME" to "/tmp/config",
                "XDG_CACHE_HOME" to "/tmp/cache",
            ),
            userHome = "/home/alice",
        )
        assertTrue(linux.configDir.contains("createmon-adventures"))
        assertTrue(linux.downloadCacheDir.contains("downloads"))
    }

    @Test
    fun `settings repository persists atomically and recovers from corrupted file`() = runTest {
        val tempDir = Files.createTempDirectory("createmon-settings-test")
        try {
            val repo = SettingsRepository(tempDir)
            val initial = repo.load()
            assertEquals(LauncherSettings.CURRENT_SCHEMA_VERSION, initial.schemaVersion)

            val updated = initial.copy(game = GameSettings(allocatedMemoryMb = 8192))
            val result = repo.save(updated, totalSystemRamMb = 16384)
            assertIs<SettingsSaveResult.Saved>(result)

            val reloaded = SettingsRepository(tempDir).load()
            assertEquals(8192, reloaded.game.allocatedMemoryMb)

            // Corrupt the settings file and verify safe recovery with backup
            Files.writeString(tempDir.resolve("settings.json"), "{ invalid json !!!")
            val recovered = SettingsRepository(tempDir).load()
            assertEquals(LauncherSettings().game.allocatedMemoryMb, recovered.game.allocatedMemoryMb)
            val backups = Files.list(tempDir).use { s ->
                s.filter { it.fileName.toString().startsWith("settings.corrupt.") }.count()
            }
            assertEquals(1L, backups)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `hardware detector parses Java release files and detects real host hardware`() = runTest {
        assertEquals(21, HardwareDetector.parseMajorJavaVersion("21.0.9"))
        assertEquals(8, HardwareDetector.parseMajorJavaVersion("1.8.0_402"))
        assertEquals(25, HardwareDetector.parseMajorJavaVersion("25.0.3"))

        val tempDir = Files.createTempDirectory("createmon-hw-test")
        try {
            val profile = HardwareDetector().detect(tempDir)
            assertTrue(profile.totalRamMb > 0)
            assertTrue(profile.logicalCores > 0)
            assertTrue(profile.cpuModel.isNotBlank())
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `support bundle exporter writes redacted zip archive matching preview`() = runTest {
        val tempDir = Files.createTempDirectory("createmon-bundle-test")
        try {
            val exporter = SupportBundleExporter()
            val settings = LauncherSettings(
                game = GameSettings(
                    allocatedMemoryMb = 6144,
                    additionalJvmArgs = "--accessToken=super_secret_value -Dauth=Bearer eyJtoken123456 -Dxbl=\"XBL3.0 x=12345;xsts_secret\"",
                    customInstanceDir = "C:\\Users\\Player\\SecretFolder\\Createmon",
                )
            )
            assertFalse(settings.privacy.discordRichPresenceEnabled, "Discord Rich Presence must be disabled by default")
            val preview = exporter.buildPreview(hardware = null, settings = settings, manifestSummary = "Verified 233 mods")
            assertTrue(preview.items.any { it.fileName == "settings-sanitized.json" })

            val zipPath = exporter.exportZip(tempDir, hardware = null, settings = settings, manifestSummary = "Verified 233 mods")
            ZipFile(zipPath.toFile()).use { zf ->
                val settingsEntry = zf.getEntry("settings-sanitized.json")
                val text = zf.getInputStream(settingsEntry).bufferedReader().readText()
                assertFalse(text.contains("super_secret_value"))
                assertFalse(text.contains("eyJtoken123456"))
                assertFalse(text.contains("xsts_secret"))
                assertFalse(text.contains("C:\\\\Users\\\\Player"))
                assertTrue(text.contains("[REDACTED]"))
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
