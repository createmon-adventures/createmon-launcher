/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.minecraft

import au.galaxynexus.createmon.platform.DesktopOs
import au.galaxynexus.createmon.platform.OsPaths
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class MojangVersionManifest(
    val latest: LatestVersions,
    val versions: List<VersionSummary>,
)

@Serializable
data class LatestVersions(
    val release: String,
    val snapshot: String,
)

@Serializable
data class VersionSummary(
    val id: String,
    val type: String,
    val url: String,
    val sha1: String? = null,
)

@Serializable
data class MinecraftVersionMetadata(
    val id: String,
    val inheritsFrom: String? = null,
    val type: String = "release",
    val mainClass: String,
    val assets: String? = null,
    val assetIndex: AssetIndexRef? = null,
    val downloads: VersionDownloads? = null,
    val libraries: List<LibraryEntry> = emptyList(),
    val arguments: VersionArguments? = null,
)

@Serializable
data class AssetIndexRef(
    val id: String,
    val sha1: String,
    val size: Long,
    val totalSize: Long = 0L,
    val url: String,
)

@Serializable
data class VersionDownloads(
    val client: ArtifactDownload? = null,
)

@Serializable
data class ArtifactDownload(
    val path: String? = null,
    val sha1: String? = null,
    val size: Long = 0L,
    val url: String,
)

@Serializable
data class LibraryDownloads(
    val artifact: ArtifactDownload? = null,
    val classifiers: Map<String, ArtifactDownload> = emptyMap(),
)

@Serializable
data class LibraryEntry(
    val name: String,
    val url: String? = null,
    val downloads: LibraryDownloads? = null,
    val rules: List<RuleEntry> = emptyList(),
    val natives: Map<String, String> = emptyMap(),
)

@Serializable
data class RuleEntry(
    val action: String, // "allow" or "disallow"
    val os: OsRuleMatcher? = null,
    val features: Map<String, Boolean> = emptyMap(),
)

@Serializable
data class OsRuleMatcher(
    val name: String? = null, // "windows", "osx", "linux"
    val arch: String? = null,
)

@Serializable
data class VersionArguments(
    val game: List<JsonElement> = emptyList(),
    val jvm: List<JsonElement> = emptyList(),
)

@Serializable
data class AssetIndexFile(
    val objects: Map<String, AssetObject>,
)

@Serializable
data class AssetObject(
    val hash: String,
    val size: Long,
)

object MojangRuleEvaluator {
    fun mojangOsName(os: DesktopOs = OsPaths.currentOs()): String = when (os) {
        DesktopOs.WINDOWS -> "windows"
        DesktopOs.MACOS -> "osx"
        DesktopOs.LINUX -> "linux"
        DesktopOs.OTHER -> "linux"
    }

    fun isAllowed(
        rules: List<RuleEntry>,
        os: DesktopOs = OsPaths.currentOs(),
        arch: String = System.getProperty("os.arch").orEmpty(),
        enabledFeatures: Set<String> = emptySet(),
    ): Boolean {
        if (rules.isEmpty()) return true
        val currentOsName = mojangOsName(os)
        var allowed = false

        for (rule in rules) {
            val osMatches = rule.os == null || (
                (rule.os.name == null || rule.os.name.equals(currentOsName, ignoreCase = true)) &&
                    (rule.os.arch == null || arch.contains(rule.os.arch, ignoreCase = true))
                )
            val featuresMatch = rule.features.all { (feat, requiredVal) ->
                (feat in enabledFeatures) == requiredVal
            }
            if (osMatches && featuresMatch) {
                allowed = rule.action.equals("allow", ignoreCase = true)
            }
        }
        return allowed
    }

    /**
     * Extracts active string arguments from Mojang's polymorphic `arguments.jvm` / `arguments.game` arrays.
     */
    fun resolveArguments(
        elements: List<JsonElement>,
        os: DesktopOs = OsPaths.currentOs(),
        arch: String = System.getProperty("os.arch").orEmpty(),
        enabledFeatures: Set<String> = emptySet(),
    ): List<String> {
        val result = mutableListOf<String>()
        for (elem in elements) {
            when (elem) {
                is JsonPrimitive -> elem.contentOrNull?.let { result += it }
                is JsonObject -> {
                    val rules = elem["rules"]?.jsonArray?.mapNotNull { r ->
                        val ro = r.jsonObject
                        val action = ro["action"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        val osObj = ro["os"]?.jsonObject
                        val featObj = ro["features"]?.jsonObject
                        RuleEntry(
                            action = action,
                            os = osObj?.let {
                                OsRuleMatcher(
                                    name = it["name"]?.jsonPrimitive?.contentOrNull,
                                    arch = it["arch"]?.jsonPrimitive?.contentOrNull,
                                )
                            },
                            features = featObj?.entries?.associate { (k, v) ->
                                k to (v.jsonPrimitive.contentOrNull?.toBooleanStrictOrNull() ?: false)
                            }.orEmpty(),
                        )
                    }.orEmpty()

                    if (isAllowed(rules, os, arch, enabledFeatures)) {
                        when (val value = elem["value"]) {
                            is JsonPrimitive -> value.contentOrNull?.let { result += it }
                            is JsonArray -> value.forEach { item ->
                                item.jsonPrimitive.contentOrNull?.let { result += it }
                            }
                            else -> Unit
                        }
                    }
                }
                else -> Unit
            }
        }
        return result
    }

    /**
     * Converts Maven coordinate `group:artifact:version[:classifier][@ext]` into a clean relative path.
     */
    fun mavenCoordinateToRelativePath(coordinate: String): String {
        val (coordPart, ext) = if ('@' in coordinate) {
            coordinate.substringBefore('@') to coordinate.substringAfter('@')
        } else {
            coordinate to "jar"
        }
        val parts = coordPart.split(':')
        require(parts.size in 3..4) { "Invalid Maven coordinate: '$coordinate'" }
        val groupPath = parts[0].replace('.', '/')
        val artifact = parts[1]
        val version = parts[2]
        val classifier = parts.getOrNull(3)
        val fileName = if (classifier.isNullOrBlank()) {
            "$artifact-$version.$ext"
        } else {
            "$artifact-$version-$classifier.$ext"
        }
        return "$groupPath/$artifact/$version/$fileName"
    }
}
