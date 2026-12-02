/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.core.manifest

import au.galaxynexus.createmon.core.model.ReleaseChannel
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class LoaderType {
    @SerialName("neoforge")
    NEOFORGE,
}

@Serializable
data class LoaderSpec(
    val type: LoaderType = LoaderType.NEOFORGE,
    val version: String,
    val fmlVersion: String? = null,
    val neoFormVersion: String? = null,
)

@Serializable
enum class DownloadSourceType {
    @SerialName("modrinth")
    MODRINTH,

    @SerialName("curseforge")
    CURSEFORGE,

    @SerialName("createmon_r2")
    CREATEMON_R2,

    @SerialName("approved_external")
    APPROVED_EXTERNAL,
}

@Serializable
data class DownloadSource(
    val type: DownloadSourceType,
    val url: String,
    val projectId: String? = null,
    val versionId: String? = null,
)

/**
 * Explicit ownership boundary ensuring player saves, screenshots, options,
 * and keybindings are never overwritten or deleted by launcher updates.
 */
@Serializable
enum class FileOwnership {
    @SerialName("managed")
    MANAGED,

    @SerialName("modpack_config")
    MODPACK_CONFIG,

    @SerialName("player_editable_config")
    PLAYER_EDITABLE_CONFIG,

    @SerialName("player_created")
    PLAYER_CREATED,

    @SerialName("runtime_immutable")
    RUNTIME_IMMUTABLE,
}

@Serializable
enum class ConfigPolicy {
    @SerialName("overwrite_with_backup")
    OVERWRITE_WITH_BACKUP,

    @SerialName("create_if_missing")
    CREATE_IF_MISSING,

    @SerialName("keep_player_changes")
    KEEP_PLAYER_CHANGES,
}

@Serializable
enum class DistributionRightsStatus {
    @SerialName("createmon_owned")
    CREATEMON_OWNED,

    @SerialName("upstream_platform_verified")
    UPSTREAM_PLATFORM_VERIFIED,

    @SerialName("unknown_requires_review")
    UNKNOWN_REQUIRES_REVIEW,
}

@Serializable
data class ModAttribution(
    val modId: String? = null,
    val displayName: String? = null,
    val modVersion: String? = null,
    val license: String? = null,
    val authors: String? = null,
    val rightsStatus: DistributionRightsStatus = DistributionRightsStatus.UNKNOWN_REQUIRES_REVIEW,
)

@Serializable
data class PlatformRestriction(
    val operatingSystems: List<String> = emptyList(), // e.g. ["windows", "linux", "macos"]
    val architectures: List<String> = emptyList(), // e.g. ["x64", "arm64"]
)

@Serializable
data class ManifestFile(
    val path: String,
    val size: Long,
    val sha256: String,
    val sources: List<DownloadSource> = emptyList(),
    val ownership: FileOwnership = FileOwnership.MANAGED,
    val configPolicy: ConfigPolicy = ConfigPolicy.OVERWRITE_WITH_BACKUP,
    val required: Boolean = true,
    val platformRestriction: PlatformRestriction? = null,
    val attribution: ModAttribution? = null,
)

@Serializable
data class ModpackManifest(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String,
    val name: String = "Createmon Adventures",
    val version: String,
    val releaseSequence: Long = 1L,
    val channel: ReleaseChannel = ReleaseChannel.STABLE,
    val publishedAtEpochSeconds: Long,
    val expiresAtEpochSeconds: Long? = null,
    val minecraftVersion: String,
    val javaVersion: Int = 21,
    val loader: LoaderSpec,
    val minimumLauncherVersion: String = "0.1.0",
    val changelogSummary: String = "",
    val files: List<ManifestFile> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

@Serializable
data class ManifestSignature(
    val keyId: String,
    val algorithm: String = "Ed25519",
    val signatureBase64: String,
)

/**
 * Signed wrapper holding canonical serialized manifest bytes (as UTF-8 JSON string)
 * alongside detached Ed25519 signature(s). Signing the exact serialized payload
 * eliminates JSON canonicalization drift between publisher and launcher.
 */
@Serializable
data class SignedManifestEnvelope(
    val formatVersion: Int = 1,
    val payloadJson: String,
    val signatures: List<ManifestSignature>,
)

@Serializable
data class ManifestDiff(
    val previousVersion: String?,
    val newVersion: String,
    val added: List<ManifestFile>,
    val updated: List<ManifestFile>,
    val removed: List<ManifestFile>,
    val unchangedCount: Int,
) {
    val totalChanges: Int
        get() = added.size + updated.size + removed.size
}

object ManifestDiffer {
    fun diff(previous: ModpackManifest?, current: ModpackManifest): ManifestDiff {
        if (previous == null) {
            return ManifestDiff(
                previousVersion = null,
                newVersion = current.version,
                added = current.files.sortedBy { it.path },
                updated = emptyList(),
                removed = emptyList(),
                unchangedCount = 0,
            )
        }

        val prevByPath = previous.files.associateBy { it.path }
        val currByPath = current.files.associateBy { it.path }

        val added = mutableListOf<ManifestFile>()
        val updated = mutableListOf<ManifestFile>()
        val removed = mutableListOf<ManifestFile>()
        var unchanged = 0

        for ((path, file) in currByPath) {
            val old = prevByPath[path]
            when {
                old == null -> added += file
                old.sha256.lowercase() != file.sha256.lowercase() || old.size != file.size -> updated += file
                else -> unchanged++
            }
        }

        for ((path, file) in prevByPath) {
            if (path !in currByPath) {
                removed += file
            }
        }

        return ManifestDiff(
            previousVersion = previous.version,
            newVersion = current.version,
            added = added.sortedBy { it.path },
            updated = updated.sortedBy { it.path },
            removed = removed.sortedBy { it.path },
            unchangedCount = unchanged,
        )
    }
}
