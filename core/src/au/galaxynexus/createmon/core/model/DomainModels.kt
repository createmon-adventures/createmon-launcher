/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

object LauncherBuildInfo {
    const val APP_NAME: String = "Createmon Adventures"
    const val LAUNCHER_VERSION: String = "0.1.0-alpha.1"
    const val TARGET_MINECRAFT_VERSION: String = "1.21.1"
    const val TARGET_NEOFORGE_VERSION: String = "21.1.266"
    const val TARGET_JAVA_MAJOR: Int = 21
    const val LICENSE_SPDX: String = "GPL-3.0-or-later"
    const val LICENSE_NAME: String = "GNU General Public License v3.0 or later"
    const val SOURCE_REPOSITORY_URL: String = "https://github.com/createmon-adventures/createmon-launcher"
    const val MINECRAFT_DISCLAIMER: String =
        "NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT."
    const val CREATEMON_PROMISE: String =
        "A community worth being part of. A world worth exploring. An adventure worth returning to."
}

@Serializable
enum class ReleaseChannel(
    val id: String,
    val displayName: String,
    val summary: String,
    val requiresExplicitOptIn: Boolean,
) {
    @SerialName("stable")
    STABLE(
        id = "stable",
        displayName = "Stable",
        summary = "Official production releases tested for the main Createmon Adventures server.",
        requiresExplicitOptIn = false,
    ),

    @SerialName("beta")
    BETA(
        id = "beta",
        displayName = "Beta",
        summary = "Upcoming modpack updates and features for preview testing. May not match production.",
        requiresExplicitOptIn = true,
    ),

    @SerialName("experimental")
    EXPERIMENTAL(
        id = "experimental",
        displayName = "Experimental",
        summary = "Developer and tester builds. Expect frequent changes and server incompatibilities.",
        requiresExplicitOptIn = true,
    );

    companion object {
        fun fromId(id: String): ReleaseChannel? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

@Serializable
enum class GameLifecycleState(
    val displayName: String,
    val isBusy: Boolean,
) {
    UNINSTALLED("Not Installed", false),
    INSTALLING("Installing", true),
    READY("Ready", false),
    UPDATING("Updating", true),
    VERIFYING("Verifying", true),
    REPAIRING("Repairing", true),
    LAUNCHING("Launching", true),
    RUNNING("Running", false),
    STOPPING("Stopping", true),
    FAILED("Failed", false);

    val canModifyFiles: Boolean
        get() = this == UNINSTALLED || this == READY || this == FAILED
}

/**
 * Official Createmon Adventures trainer progression ranks.
 * Thresholds and requirements are intentionally omitted here; the Createmon server
 * and platform API are authoritative for progression rules.
 */
@Serializable
enum class TrainerRank(
    val order: Int,
    val displayName: String,
) {
    @SerialName("new_adventurer")
    NEW_ADVENTURER(1, "New Adventurer"),

    @SerialName("createmon_trainer")
    CREATEMON_TRAINER(2, "Createmon Trainer"),

    @SerialName("experienced_trainer")
    EXPERIENCED_TRAINER(3, "Experienced Trainer"),

    @SerialName("veteran_trainer")
    VETERAN_TRAINER(4, "Veteran Trainer"),

    @SerialName("elite_trainer")
    ELITE_TRAINER(5, "Elite Trainer"),

    @SerialName("createmon_champion")
    CREATEMON_CHAMPION(6, "Createmon Champion"),
}

@Serializable
data class AppDirectories(
    val dataRoot: String,
    val configDir: String,
    val instancesDir: String,
    val downloadCacheDir: String,
    val runtimeCacheDir: String,
    val logsDir: String,
    val backupsDir: String,
)

@Serializable
enum class PlatformApiStatus(val displayName: String) {
    NOT_CONFIGURED("Offline · Platform API Not Connected"),
    OFFLINE("Offline · Platform Unreachable"),
    AVAILABLE("Connected"),
}
