/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.state

import au.galaxynexus.createmon.api.CommunityEventDto
import au.galaxynexus.createmon.api.NetworkEndpointDto
import au.galaxynexus.createmon.api.NewsArticleDto
import au.galaxynexus.createmon.api.ServerStatusDto
import au.galaxynexus.createmon.auth.AccountManagerState
import au.galaxynexus.createmon.auth.AuthStage
import au.galaxynexus.createmon.core.model.AppDirectories
import au.galaxynexus.createmon.core.model.GameLifecycleState
import au.galaxynexus.createmon.core.model.HardwareProfile
import au.galaxynexus.createmon.core.model.LauncherSettings
import au.galaxynexus.createmon.core.model.MemoryRecommendation
import au.galaxynexus.createmon.core.model.PlatformApiStatus
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.core.model.SettingValidationIssue
import au.galaxynexus.createmon.distribution.cache.CacheStats
import au.galaxynexus.createmon.distribution.download.DownloadProgress
import au.galaxynexus.createmon.distribution.install.InstalledInstanceState
import au.galaxynexus.createmon.distribution.modpack.ProfileInspectionReport
import au.galaxynexus.createmon.minecraft.GameInstanceRuntimeState
import au.galaxynexus.createmon.minecraft.GameLogLine
import au.galaxynexus.createmon.network.DiscordPresenceStatus
import au.galaxynexus.createmon.network.RouteRecommendation
import au.galaxynexus.createmon.platform.RedactedLogEntry
import au.galaxynexus.createmon.platform.SupportBundlePreview
import au.galaxynexus.createmon.updater.LauncherUpdatePlatform

enum class NavDestination(val title: String) {
    HOME("Home"),
    NEWS("News"),
    SETTINGS("Settings"),
}

enum class SettingsSection(val title: String) {
    GENERAL("General"),
    ACCOUNTS("Accounts"),
    MINECRAFT("Minecraft"),
    INSTALLATIONS("Installations"),
    DOWNLOADS("Downloads"),
    NETWORK("Network"),
    PRIVACY("Privacy"),
    ADVANCED("Advanced"),
    ABOUT("About"),
}

sealed interface ProfileScanState {
    data object Idle : ProfileScanState
    data class Scanning(
        val scanned: Int,
        val total: Int,
        val currentPath: String,
    ) : ProfileScanState

    data class Completed(val report: ProfileInspectionReport) : ProfileScanState
    data class Failed(val message: String) : ProfileScanState
}

data class ActiveOperationStatus(
    val title: String,
    val fraction: Float,
    val transferredText: String,
    val speedText: String? = null,
    val etaText: String? = null,
    val currentItem: String = "",
    val cancellable: Boolean = true,
) {
    val percentage: Int get() = (fraction.coerceIn(0f, 1f) * 100f).toInt()
}

data class LauncherUiState(
    val initialized: Boolean = false,
    val selectedDestination: NavDestination = NavDestination.HOME,
    val selectedSettingsSection: SettingsSection = SettingsSection.GENERAL,
    val directories: AppDirectories? = null,
    val settings: LauncherSettings = LauncherSettings(),
    val settingsIssues: List<SettingValidationIssue> = emptyList(),
    val settingsNotice: String? = null,
    val hardware: HardwareProfile? = null,
    val memoryRecommendation: MemoryRecommendation? = null,
    val lifecycleState: GameLifecycleState = GameLifecycleState.UNINSTALLED,
    val installedState: InstalledInstanceState? = null,
    val platformApiStatus: PlatformApiStatus = PlatformApiStatus.NOT_CONFIGURED,
    val serverStatus: ServerStatusDto? = null,
    val newsArticles: List<NewsArticleDto> = emptyList(),
    val communityEvents: List<CommunityEventDto> = emptyList(),
    val networkEndpoints: List<NetworkEndpointDto> = emptyList(),
    val cacheStats: CacheStats = CacheStats(0, 0L),
    val profileScanPath: String = "",
    val profileScanState: ProfileScanState = ProfileScanState.Idle,
    val activeDownloadProgress: DownloadProgress? = null,
    val isProgressDetailsExpanded: Boolean = false,
    val pendingChannelOptIn: ReleaseChannel? = null,
    val showSignInUnavailableDialog: Boolean = false,
    val showAppApprovalPendingDialog: Boolean = false,
    val showInstallGuidanceDialog: Boolean = false,
    val showClearAllAccountsDialog: Boolean = false,
    val supportBundlePreview: SupportBundlePreview? = null,
    val lastExportedBundlePath: String? = null,
    val recentLogs: List<RedactedLogEntry> = emptyList(),
    val transientMessage: String? = null,
    // Authentication & Minecraft Engine
    val accountState: AccountManagerState = AccountManagerState(),
    val gameRuntimeState: GameInstanceRuntimeState? = null,
    val gameLogs: List<GameLogLine> = emptyList(),
    val java21Summary: String? = null,
    // Network & Discord Rich Presence
    val diagnosticProbeHost: String = "",
    val isProbingNetwork: Boolean = false,
    val routeRecommendation: RouteRecommendation? = null,
    val discordPresenceStatus: DiscordPresenceStatus = DiscordPresenceStatus.DisabledByUser,
    // Self-Updater
    val currentPlatform: LauncherUpdatePlatform = LauncherUpdatePlatform.detectCurrent(),
    val isCheckingLauncherUpdate: Boolean = false,
    val launcherUpdateStatus: String = "Up to date check unavailable until update feed is configured",
) {
    val isSigningIn: Boolean
        get() = accountState.stage != AuthStage.IDLE &&
            accountState.stage != AuthStage.COMPLETED &&
            accountState.stage != AuthStage.FAILED

    val hasNewsContent: Boolean
        get() = newsArticles.isNotEmpty() || communityEvents.isNotEmpty()

    val lowDiskSpaceWarning: String?
        get() {
            val freeGb = hardware?.installVolumeFreeGb ?: return null
            return if (freeGb < 4.0) {
                "Low disk space on install drive (%.1f GB free). At least 4 GB is recommended.".format(freeGb)
            } else {
                null
            }
        }

    val activeOperation: ActiveOperationStatus?
        get() {
            activeDownloadProgress?.let { dl ->
                val speed = if (dl.bytesPerSecond > 0L) "${formatBytes(dl.bytesPerSecond)}/s" else null
                val eta = dl.etaSeconds?.let { formatDuration(it) }
                return ActiveOperationStatus(
                    title = when (lifecycleState) {
                        GameLifecycleState.UPDATING -> "Updating Createmon Adventures"
                        GameLifecycleState.REPAIRING -> "Repairing installation"
                        else -> "Installing Createmon Adventures"
                    },
                    fraction = dl.fraction,
                    transferredText = if (dl.totalBytes > 0L) {
                        "${formatBytes(dl.downloadedBytes)} / ${formatBytes(dl.totalBytes)}"
                    } else {
                        "${dl.completedFiles} / ${dl.totalFiles} files"
                    },
                    speedText = speed,
                    etaText = eta,
                    currentItem = dl.activeFiles.firstOrNull().orEmpty(),
                    cancellable = true,
                )
            }
            val scan = profileScanState as? ProfileScanState.Scanning
            if (scan != null) {
                val frac = if (scan.total > 0) scan.scanned.toFloat() / scan.total.toFloat() else 0f
                return ActiveOperationStatus(
                    title = "Importing local installation",
                    fraction = frac,
                    transferredText = if (scan.total > 0) "${scan.scanned} / ${scan.total} files" else "Preparing…",
                    currentItem = scan.currentPath,
                    cancellable = true,
                )
            }
            return null
        }
}

private fun formatDuration(seconds: Long): String {
    if (seconds < 60L) return "${seconds}s remaining"
    val mins = seconds / 60L
    val remSec = seconds % 60L
    return "${mins}m ${remSec}s remaining"
}
