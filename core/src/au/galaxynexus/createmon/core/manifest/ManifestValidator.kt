/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.core.manifest

import kotlinx.serialization.json.Json

data class ManifestValidationError(
    val code: String,
    val field: String,
    val message: String,
)

data class ManifestValidationResult(
    val errors: List<ManifestValidationError>,
) {
    val isValid: Boolean
        get() = errors.isEmpty()
}

object ManifestJson {
    val canonical: Json = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = true
        ignoreUnknownKeys = false
    }

    val lenientReader: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
}

object ManifestValidator {
    private val sha256Regex = Regex("^[a-fA-F0-9]{64}$")
    private val semverLikeRegex = Regex("""^\d+\.\d+\.\d+([\-+][A-Za-z0-9.\-]+)?$""")
    private val windowsReservedNames = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

    /**
     * Player-owned paths that a modpack manifest must NEVER claim ownership of.
     */
    private val forbiddenManagedPrefixes = listOf(
        "saves/",
        "screenshots/",
        "logs/",
        "crash-reports/",
        "xaero/",
    )

    private val forbiddenExactFiles = setOf(
        "options.txt",
        "servers.dat",
        "usercache.json",
        "usernamecache.json",
        "launcher_accounts.json",
    )

    fun validate(
        manifest: ModpackManifest,
        currentEpochSeconds: Long? = null,
        currentLauncherVersion: String? = null,
        allowInsecureLocalUrls: Boolean = false,
        requireDownloadSources: Boolean = false,
    ): ManifestValidationResult {
        val errors = mutableListOf<ManifestValidationError>()

        if (manifest.schemaVersion != ModpackManifest.CURRENT_SCHEMA_VERSION) {
            errors += ManifestValidationError(
                code = "UNSUPPORTED_SCHEMA_VERSION",
                field = "schemaVersion",
                message = "Unsupported manifest schemaVersion ${manifest.schemaVersion}; expected ${ModpackManifest.CURRENT_SCHEMA_VERSION}.",
            )
        }

        if (manifest.id.isBlank()) {
            errors += ManifestValidationError("EMPTY_ID", "id", "Manifest id must not be blank.")
        }

        if (manifest.version.isBlank() || !semverLikeRegex.matches(manifest.version)) {
            errors += ManifestValidationError(
                code = "INVALID_VERSION",
                field = "version",
                message = "Manifest version '${manifest.version}' must follow semantic versioning (e.g. 1.0.0).",
            )
        }

        if (manifest.releaseSequence <= 0L) {
            errors += ManifestValidationError(
                code = "INVALID_SEQUENCE",
                field = "releaseSequence",
                message = "releaseSequence must be a positive monotonically increasing number.",
            )
        }

        if (manifest.minecraftVersion.isBlank()) {
            errors += ManifestValidationError("EMPTY_MC_VERSION", "minecraftVersion", "minecraftVersion is required.")
        }

        if (manifest.loader.version.isBlank()) {
            errors += ManifestValidationError("EMPTY_LOADER_VERSION", "loader.version", "loader.version is required.")
        }

        if (manifest.javaVersion < 17) {
            errors += ManifestValidationError("INVALID_JAVA_VERSION", "javaVersion", "javaVersion must be 17 or newer.")
        }

        if (currentEpochSeconds != null && manifest.expiresAtEpochSeconds != null) {
            if (currentEpochSeconds > manifest.expiresAtEpochSeconds) {
                errors += ManifestValidationError(
                    code = "MANIFEST_EXPIRED",
                    field = "expiresAtEpochSeconds",
                    message = "Manifest expired at epoch ${manifest.expiresAtEpochSeconds}.",
                )
            }
        }

        if (currentLauncherVersion != null && compareSemver(currentLauncherVersion, manifest.minimumLauncherVersion) < 0) {
            errors += ManifestValidationError(
                code = "LAUNCHER_TOO_OLD",
                field = "minimumLauncherVersion",
                message = "Launcher version $currentLauncherVersion is older than required minimum ${manifest.minimumLauncherVersion}.",
            )
        }

        val seenPaths = mutableSetOf<String>()
        manifest.files.forEachIndexed { idx, file ->
            val prefix = "files[$idx]"
            val normalized = file.path.replace('\\', '/')
            val lower = normalized.lowercase()

            if (!isSafeRelativePath(file.path)) {
                errors += ManifestValidationError(
                    code = "UNSAFE_PATH",
                    field = "$prefix.path",
                    message = "Unsafe file path '${file.path}' rejected (must be a clean relative path without traversal).",
                )
            }

            if (!seenPaths.add(lower)) {
                errors += ManifestValidationError(
                    code = "DUPLICATE_PATH",
                    field = "$prefix.path",
                    message = "Duplicate manifest file path '${file.path}'.",
                )
            }

            if (file.ownership == FileOwnership.MANAGED || file.ownership == FileOwnership.MODPACK_CONFIG) {
                if (forbiddenManagedPrefixes.any { lower.startsWith(it) } || lower in forbiddenExactFiles) {
                    errors += ManifestValidationError(
                        code = "PLAYER_DATA_PROTECTION_VIOLATION",
                        field = "$prefix.path",
                        message = "Manifest cannot claim managed ownership over player-owned path '${file.path}'.",
                    )
                }
            }

            if (file.size < 0L) {
                errors += ManifestValidationError(
                    code = "NEGATIVE_SIZE",
                    field = "$prefix.size",
                    message = "File size for '${file.path}' cannot be negative.",
                )
            }

            if (!sha256Regex.matches(file.sha256)) {
                errors += ManifestValidationError(
                    code = "INVALID_SHA256",
                    field = "$prefix.sha256",
                    message = "Invalid SHA-256 hex digest for '${file.path}'.",
                )
            }

            if (requireDownloadSources && file.sources.isEmpty()) {
                errors += ManifestValidationError(
                    code = "MISSING_SOURCES",
                    field = "$prefix.sources",
                    message = "File '${file.path}' has no approved download sources.",
                )
            }

            file.sources.forEachIndexed { sIdx, source ->
                val url = source.url.trim()
                val isHttps = url.startsWith("https://", ignoreCase = true)
                val isLocalHttp = allowInsecureLocalUrls &&
                    (url.startsWith("http://127.0.0.1", ignoreCase = true) ||
                        url.startsWith("http://localhost", ignoreCase = true))
                if (!isHttps && !isLocalHttp) {
                    errors += ManifestValidationError(
                        code = "INSECURE_SOURCE_URL",
                        field = "$prefix.sources[$sIdx].url",
                        message = "Download source URL must use HTTPS: '$url'.",
                    )
                }
            }
        }

        return ManifestValidationResult(errors)
    }

    fun isSafeRelativePath(path: String): Boolean {
        if (path.isBlank()) return false
        if (path.contains('\u0000')) return false
        if (path.contains('\\')) return false // Enforce canonical forward slashes in manifests
        if (path.startsWith("/") || path.endsWith("/")) return false
        if (path.length >= 2 && path[1] == ':') return false // Windows drive prefix

        val segments = path.split('/')
        for (segment in segments) {
            if (segment.isEmpty() || segment == "." || segment == "..") return false
            if (segment.any { it.code < 32 }) return false
            if (segment.endsWith('.') || segment.endsWith(' ')) return false
            val baseName = segment.substringBefore('.').uppercase()
            if (baseName in windowsReservedNames) return false
        }
        return true
    }

    fun compareSemver(a: String, b: String): Int {
        val partsA = a.substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: 0 }
        val partsB = b.substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until 3) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
