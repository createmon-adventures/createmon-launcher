/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class OnGameLaunchBehavior(val displayName: String, val description: String) {
    @SerialName("keep_open")
    KEEP_OPEN("Keep launcher open", "Leave the launcher window open in the background."),

    @SerialName("minimize")
    MINIMIZE("Minimize launcher", "Minimize to the taskbar or tray while Minecraft runs."),

    @SerialName("exit_launcher")
    EXIT_LAUNCHER("Exit launcher completely", "Close the launcher after Minecraft starts to free all memory."),
}

@Serializable
enum class EndpointSelectionMode(val displayName: String) {
    @SerialName("automatic")
    AUTOMATIC("Automatic (best reachability & latency)"),

    @SerialName("manual")
    MANUAL("Manual endpoint selection"),
}

@Serializable
data class GeneralSettings(
    val launchOnStartup: Boolean = false,
    val minimizeToTray: Boolean = false,
    val onGameLaunchBehavior: OnGameLaunchBehavior = OnGameLaunchBehavior.MINIMIZE,
    val language: String = "en-AU",
    val notificationsEnabled: Boolean = true,
)

@Serializable
data class GameSettings(
    val allocatedMemoryMb: Int = 6144,
    val selectedJavaPath: String? = null,
    val additionalJvmArgs: String = "",
    val gameWidth: Int = 1280,
    val gameHeight: Int = 720,
    val fullscreen: Boolean = false,
    val customInstanceDir: String? = null,
)

@Serializable
data class DownloadSettings(
    val maxConcurrentDownloads: Int = 6,
    val bandwidthLimitKbps: Int = 0, // 0 = unlimited
    val customCacheDir: String? = null,
)

@Serializable
data class NetworkSettings(
    val endpointSelectionMode: EndpointSelectionMode = EndpointSelectionMode.AUTOMATIC,
    val manualEndpointId: String? = null,
)

@Serializable
data class PrivacySettings(
    val anonymousDiagnosticsOptIn: Boolean = false,
    val crashReportPromptEnabled: Boolean = true,
    val discordRichPresenceEnabled: Boolean = false,
)

@Serializable
data class AdvancedSettings(
    val releaseChannel: ReleaseChannel = ReleaseChannel.STABLE,
    val optedIntoNonStableChannels: Boolean = false,
    val debugLogging: Boolean = false,
    val developerFeaturesEnabled: Boolean = false,
    val localProfileInspectPath: String? = null,
)

@Serializable
data class LauncherSettings(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val general: GeneralSettings = GeneralSettings(),
    val game: GameSettings = GameSettings(),
    val downloads: DownloadSettings = DownloadSettings(),
    val network: NetworkSettings = NetworkSettings(),
    val privacy: PrivacySettings = PrivacySettings(),
    val advanced: AdvancedSettings = AdvancedSettings(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

enum class ValidationSeverity {
    ERROR,
    WARNING,
}

data class SettingValidationIssue(
    val field: String,
    val severity: ValidationSeverity,
    val message: String,
)

object LauncherSettingsValidator {
    fun validate(
        settings: LauncherSettings,
        totalSystemRamMb: Long? = null,
    ): List<SettingValidationIssue> {
        val issues = mutableListOf<SettingValidationIssue>()

        if (settings.game.allocatedMemoryMb < 2048) {
            issues += SettingValidationIssue(
                field = "game.allocatedMemoryMb",
                severity = ValidationSeverity.ERROR,
                message = "Memory allocation must be at least 2048 MB.",
            )
        } else if (totalSystemRamMb != null && totalSystemRamMb > 0) {
            val feedback = MemoryRecommendationEngine.evaluateAllocation(
                allocatedMb = settings.game.allocatedMemoryMb,
                totalSystemRamMb = totalSystemRamMb,
            )
            when (feedback.level) {
                MemoryAdviceLevel.CRITICAL -> issues += SettingValidationIssue(
                    field = "game.allocatedMemoryMb",
                    severity = ValidationSeverity.ERROR,
                    message = feedback.message,
                )

                MemoryAdviceLevel.WARNING -> issues += SettingValidationIssue(
                    field = "game.allocatedMemoryMb",
                    severity = ValidationSeverity.WARNING,
                    message = feedback.message,
                )

                MemoryAdviceLevel.OPTIMAL -> Unit
            }
        }

        if (settings.game.gameWidth !in 640..7680) {
            issues += SettingValidationIssue(
                field = "game.gameWidth",
                severity = ValidationSeverity.ERROR,
                message = "Game width must be between 640 and 7680 pixels.",
            )
        }
        if (settings.game.gameHeight !in 480..4320) {
            issues += SettingValidationIssue(
                field = "game.gameHeight",
                severity = ValidationSeverity.ERROR,
                message = "Game height must be between 480 and 4320 pixels.",
            )
        }

        if (settings.downloads.maxConcurrentDownloads !in 1..16) {
            issues += SettingValidationIssue(
                field = "downloads.maxConcurrentDownloads",
                severity = ValidationSeverity.ERROR,
                message = "Concurrent downloads must be between 1 and 16.",
            )
        }

        if (settings.downloads.bandwidthLimitKbps < 0) {
            issues += SettingValidationIssue(
                field = "downloads.bandwidthLimitKbps",
                severity = ValidationSeverity.ERROR,
                message = "Bandwidth limit cannot be negative (use 0 for unlimited).",
            )
        }

        val jvmArgs = settings.game.additionalJvmArgs
        if (jvmArgs.contains("-Xmx", ignoreCase = true) || jvmArgs.contains("-Xms", ignoreCase = true)) {
            issues += SettingValidationIssue(
                field = "game.additionalJvmArgs",
                severity = ValidationSeverity.WARNING,
                message = "Avoid setting -Xmx/-Xms manually here; use the dedicated memory slider instead.",
            )
        }

        if (settings.advanced.releaseChannel.requiresExplicitOptIn && !settings.advanced.optedIntoNonStableChannels) {
            issues += SettingValidationIssue(
                field = "advanced.releaseChannel",
                severity = ValidationSeverity.ERROR,
                message = "Switching to ${settings.advanced.releaseChannel.displayName} requires explicit player opt-in.",
            )
        }

        return issues
    }
}
