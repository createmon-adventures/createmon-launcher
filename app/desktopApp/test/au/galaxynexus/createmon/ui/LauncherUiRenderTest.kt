/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import au.galaxynexus.createmon.api.ServerStatusDto
import au.galaxynexus.createmon.auth.AccountManagerState
import au.galaxynexus.createmon.auth.MinecraftAccount
import au.galaxynexus.createmon.core.model.AppDirectories
import au.galaxynexus.createmon.core.model.GameLifecycleState
import au.galaxynexus.createmon.core.model.HardwareProfile
import au.galaxynexus.createmon.core.model.JavaRuntimeInfo
import au.galaxynexus.createmon.core.model.MemoryRecommendationEngine
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.distribution.cache.CacheStats
import au.galaxynexus.createmon.distribution.download.DownloadProgress
import au.galaxynexus.createmon.distribution.install.InstalledInstanceState
import au.galaxynexus.createmon.platform.RedactedLogEntry
import au.galaxynexus.createmon.platform.SupportBundleItem
import au.galaxynexus.createmon.platform.SupportBundlePreview
import au.galaxynexus.createmon.state.LauncherUiState
import au.galaxynexus.createmon.state.NavDestination
import au.galaxynexus.createmon.state.SettingsSection
import org.jetbrains.skia.EncodedImageFormat
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertTrue

class LauncherUiRenderTest {

    private fun sampleHardware(): HardwareProfile = HardwareProfile(
        totalRamMb = 32768L,
        availableRamMb = 18432L,
        cpuModel = "AMD Ryzen 7 7800X3D",
        logicalCores = 16,
        osName = "Windows 11",
        osVersion = "10.0",
        osArch = "amd64",
        gpus = listOf("NVIDIA GeForce RTX 4070"),
        installVolumeFreeMb = 248_000L,
        installVolumeTotalMb = 953_000L,
        detectedJavaRuntimes = listOf(
            JavaRuntimeInfo(
                path = "C:\\Program Files\\Eclipse Adoptium\\jdk-21.0.5\\bin\\java.exe",
                version = "21.0.5",
                majorVersion = 21,
                vendor = "Eclipse Adoptium",
                architecture = "amd64",
                isManaged = false,
            ),
        ),
    )

    private fun sampleDirs(): AppDirectories = AppDirectories(
        dataRoot = "C:\\Users\\Player\\AppData\\Roaming\\CreatemonLauncher",
        configDir = "C:\\Users\\Player\\AppData\\Roaming\\CreatemonLauncher\\config",
        instancesDir = "C:\\Users\\Player\\AppData\\Roaming\\CreatemonLauncher\\instances",
        downloadCacheDir = "C:\\Users\\Player\\AppData\\Roaming\\CreatemonLauncher\\cache\\downloads",
        runtimeCacheDir = "C:\\Users\\Player\\AppData\\Roaming\\CreatemonLauncher\\runtimes",
        logsDir = "C:\\Users\\Player\\AppData\\Roaming\\CreatemonLauncher\\logs",
        backupsDir = "C:\\Users\\Player\\AppData\\Roaming\\CreatemonLauncher\\backups",
    )

    private fun baseState(): LauncherUiState {
        val hw = sampleHardware()
        return LauncherUiState(
            initialized = true,
            directories = sampleDirs(),
            hardware = hw,
            memoryRecommendation = MemoryRecommendationEngine.recommend(hw.totalRamMb),
            java21Summary = "Java 21.0.5 (Eclipse Adoptium)",
            accountState = AccountManagerState(
                vaultBackendName = "Windows DPAPI",
                isPersistentVaultAvailable = true,
                isClientIdConfigured = false,
            ),
            cacheStats = CacheStats(blobCount = 214, totalBytes = 684_000_000L),
            profileScanPath = "C:\\Users\\Player\\AppData\\Roaming\\ModrinthApp\\profiles\\Createmon",
            supportBundlePreview = SupportBundlePreview(
                items = listOf(
                    SupportBundleItem("system-summary.json", "Hardware and Java runtime info", 1420),
                    SupportBundleItem("settings-redacted.json", "Launcher settings", 980),
                    SupportBundleItem("launcher-session.log", "Redacted launcher logs", 18_420),
                ),
                redactionSummary = "Tokens and local profile paths are redacted.",
            ),
            recentLogs = listOf(
                RedactedLogEntry("11:30:01", "INFO", "Launcher", "Starting Createmon Adventures Launcher v0.1.0-alpha.1"),
                RedactedLogEntry("11:30:02", "INFO", "Hardware", "Detected AMD Ryzen 7 7800X3D (16 threads), 32768 MB RAM"),
                RedactedLogEntry("11:30:03", "INFO", "Runtime", "Found compatible Java 21.0.5 runtime"),
            ),
        )
    }

    private fun renderPng(
        width: Int,
        height: Int,
        density: Float = 1f,
        outputPath: Path?,
        state: LauncherUiState,
        initialAccountMenuOpen: Boolean = false,
    ): ByteArray {
        val scene = ImageComposeScene(
            width = width,
            height = height,
            density = Density(density),
        ) {
            CreatemonLauncherShell(
                state = state,
                callbacks = LauncherShellCallbacks(),
                initialAccountMenuOpen = initialAccountMenuOpen,
            )
        }
        return try {
            var nanos = 0L
            // Pump several frames so composeResources finishes async image decoding
            repeat(8) {
                scene.render(nanos)
                nanos += 16_000_000L
                Thread.sleep(35)
            }
            val img = scene.render(nanos)
            val data = img.encodeToData(EncodedImageFormat.PNG)
                ?: error("Failed to encode rendered Compose frame to PNG")
            val bytes = data.bytes
            if (outputPath != null) {
                Files.createDirectories(outputPath.parent)
                Files.write(outputPath, bytes)
            }
            bytes
        } finally {
            scene.close()
        }
    }

    @Test
    fun rendersAllPrimaryScreensAndResolutionsCleanly() {
        val outDirStr = System.getProperty("createmon.screenshotDir")
            ?: System.getenv("CREATEMON_SCREENSHOT_DIR")
        val outDir = outDirStr?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }

        val base = baseState()

        // 1. Default Home (Uninstalled, signed out) at 1280x720, 1024x640, 1440x900, and 1.5x DPI
        val homeBytes = renderPng(1280, 720, 1f, outDir?.resolve("01_home_1280x720.png"), base)
        assertTrue(homeBytes.size > 5_000, "Home PNG should render full content")

        renderPng(1024, 640, 1f, outDir?.resolve("02_home_1024x640.png"), base)
        renderPng(1440, 900, 1f, outDir?.resolve("03_home_1440x900.png"), base)
        renderPng(1920, 1080, 1.5f, outDir?.resolve("04_home_1920x1080_150dpi.png"), base)

        // 2. Home ready to Play with signed-in account + online server status + Account menu open
        val signedInReady = base.copy(
            lifecycleState = GameLifecycleState.READY,
            installedState = InstalledInstanceState(
                modpackId = "createmon-adventures",
                installedVersion = "1.4.2",
                releaseSequence = 14,
                channel = ReleaseChannel.STABLE,
                minecraftVersion = "1.21.1",
                loaderVersion = "21.1.266",
                installedAtEpochSeconds = 1_760_000_000L,
                managedPaths = emptyList(),
            ),
            serverStatus = ServerStatusDto(
                online = true,
                onlineTrainers = 24,
                maxTrainers = 100,
                minecraftVersion = "1.21.1",
                compatibleModpackVersion = "1.4.2",
                updatedAtEpochSeconds = 1_760_000_000L,
            ),
            accountState = AccountManagerState(
                accounts = listOf(
                    MinecraftAccount("uuid-1", "TimTrainer", addedAtEpochSeconds = 1_760_000_000L),
                    MinecraftAccount("uuid-2", "BuilderAlt", addedAtEpochSeconds = 1_760_000_000L),
                ),
                activeAccountUuid = "uuid-1",
                vaultBackendName = "Windows DPAPI",
                isPersistentVaultAvailable = true,
                isClientIdConfigured = true,
            ),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("05_home_ready_account_menu.png"),
            signedInReady,
            initialAccountMenuOpen = true,
        )

        // 3. Home with active download progress & expanded details drawer
        val downloadingState = base.copy(
            lifecycleState = GameLifecycleState.INSTALLING,
            isProgressDetailsExpanded = true,
            activeDownloadProgress = DownloadProgress(
                totalFiles = 238,
                completedFiles = 152,
                failedFiles = 0,
                totalBytes = 740_000_000L,
                downloadedBytes = 472_000_000L,
                bytesPerSecond = 18_400_000L,
                etaSeconds = 15L,
                activeFiles = listOf("mods/cobblemon-neoforge-1.6.1+1.21.1.jar"),
            ),
        )
        renderPng(1280, 720, 1f, outDir?.resolve("06_home_downloading_details.png"), downloadingState)

        // 4. Settings: General, Minecraft, Installations, Advanced, About
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("07_settings_general.png"),
            base.copy(selectedDestination = NavDestination.SETTINGS, selectedSettingsSection = SettingsSection.GENERAL),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("08_settings_minecraft.png"),
            base.copy(selectedDestination = NavDestination.SETTINGS, selectedSettingsSection = SettingsSection.MINECRAFT),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("09_settings_installations.png"),
            base.copy(selectedDestination = NavDestination.SETTINGS, selectedSettingsSection = SettingsSection.INSTALLATIONS),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("10_settings_advanced.png"),
            base.copy(selectedDestination = NavDestination.SETTINGS, selectedSettingsSection = SettingsSection.ADVANCED),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("11_settings_about.png"),
            base.copy(selectedDestination = NavDestination.SETTINGS, selectedSettingsSection = SettingsSection.ABOUT),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("12_settings_downloads.png"),
            base.copy(selectedDestination = NavDestination.SETTINGS, selectedSettingsSection = SettingsSection.DOWNLOADS),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("13_settings_accounts.png"),
            signedInReady.copy(selectedDestination = NavDestination.SETTINGS, selectedSettingsSection = SettingsSection.ACCOUNTS),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("14_settings_privacy.png"),
            signedInReady.copy(selectedDestination = NavDestination.SETTINGS, selectedSettingsSection = SettingsSection.PRIVACY),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("15_dialog_clear_accounts.png"),
            signedInReady.copy(showClearAllAccountsDialog = true),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("16_home_signing_in.png"),
            base.copy(
                accountState = base.accountState.copy(
                    stage = au.galaxynexus.createmon.auth.AuthStage.AWAITING_BROWSER_LOGIN,
                ),
            ),
        )
        renderPng(
            1280,
            720,
            1f,
            outDir?.resolve("17_dialog_install_guidance.png"),
            base.copy(showInstallGuidanceDialog = true),
        )
    }
}
