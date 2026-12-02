/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.minecraft

import au.galaxynexus.createmon.core.model.GameSettings
import au.galaxynexus.createmon.core.model.LauncherBuildInfo
import au.galaxynexus.createmon.core.model.MemoryRecommendationEngine
import au.galaxynexus.createmon.core.security.LogRedactor
import au.galaxynexus.createmon.distribution.security.SafePaths
import au.galaxynexus.createmon.platform.DesktopOs
import au.galaxynexus.createmon.platform.OsPaths
import java.io.File
import java.nio.file.Path

data class LaunchContext(
    val javaExecutable: Path,
    val gameDir: Path,
    val librariesDir: Path,
    val assetsDir: Path,
    val nativesDir: Path,
    val clientJar: Path,
    val vanillaMetadata: MinecraftVersionMetadata,
    val loaderMetadata: MinecraftVersionMetadata? = null,
    val playerUsername: String,
    val playerUuid: String,
    val minecraftAccessToken: String,
    val clientId: String = "",
    val xuid: String = "0",
    val gameSettings: GameSettings = GameSettings(),
    val os: DesktopOs = OsPaths.currentOs(),
    val arch: String = System.getProperty("os.arch").orEmpty(),
)

data class BuiltLaunchCommand(
    val command: List<String>,
    val workingDirectory: Path,
    val mainClass: String,
) {
    /**
     * Redacted display string safe for logs and diagnostic bundles (never leaks tokens).
     */
    fun toRedactedString(): String = LogRedactor.redact(command.joinToString(" "), redactUserPaths = false)
}

/**
 * Merges official Mojang 1.21.1 metadata with NeoForge 21.1.266 metadata and constructs
 * a strictly structured argument list for [ProcessBuilder] without shell interpolation.
 */
object LaunchCommandBuilder {
    private val uuidRegex = Regex("^[a-fA-F0-9]{32}$|^[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}$")
    private val disallowedPlaceholderTokens = setOf(
        "0",
        "null",
        "none",
        "offline",
        "demo",
        "fake",
        "placeholder",
        "invalid",
    )

    fun mergeProfiles(
        vanilla: MinecraftVersionMetadata,
        loader: MinecraftVersionMetadata?,
    ): MinecraftVersionMetadata {
        if (loader == null) return vanilla
        return MinecraftVersionMetadata(
            id = loader.id,
            inheritsFrom = vanilla.id,
            type = loader.type.ifBlank { vanilla.type },
            mainClass = loader.mainClass.ifBlank { vanilla.mainClass },
            assets = loader.assets ?: vanilla.assets,
            assetIndex = loader.assetIndex ?: vanilla.assetIndex,
            downloads = vanilla.downloads,
            libraries = loader.libraries + vanilla.libraries,
            arguments = VersionArguments(
                jvm = vanilla.arguments?.jvm.orEmpty() + loader.arguments?.jvm.orEmpty(),
                game = vanilla.arguments?.game.orEmpty() + loader.arguments?.game.orEmpty(),
            ),
        )
    }

    fun build(context: LaunchContext): BuiltLaunchCommand {
        // Fail-closed authentication validation: never construct a Minecraft launch command without
        // an authenticated player username, valid UUID, and non-placeholder Minecraft access token.
        val trimmedUsername = context.playerUsername.trim()
        require(trimmedUsername.isNotEmpty() && trimmedUsername.length <= 32) {
            "Valid authenticated Minecraft username is required to launch"
        }
        val trimmedUuid = context.playerUuid.trim()
        require(uuidRegex.matches(trimmedUuid)) {
            "Valid authenticated Minecraft UUID is required to launch"
        }
        val trimmedToken = context.minecraftAccessToken.trim()
        require(
            trimmedToken.length >= 16 &&
                trimmedToken.lowercase() !in disallowedPlaceholderTokens &&
                !trimmedToken.any { it.isWhitespace() }
        ) {
            "Valid authenticated Minecraft access token is required to launch"
        }

        val merged = mergeProfiles(context.vanillaMetadata, context.loaderMetadata)
        val features = buildSet {
            if (context.gameSettings.gameWidth > 0 && context.gameSettings.gameHeight > 0) {
                add("has_custom_resolution")
            }
        }

        // Build deduplicated classpath from OS-allowed libraries + client JAR (containment enforced)
        val cpEntries = linkedSetOf<String>()
        for (lib in merged.libraries) {
            if (!MojangRuleEvaluator.isAllowed(lib.rules, context.os, context.arch, features)) continue
            val relPath = lib.downloads?.artifact?.path
                ?: MojangRuleEvaluator.mavenCoordinateToRelativePath(lib.name)
            val resolvedLib = SafePaths.resolveWithinRoot(context.librariesDir, relPath)
            cpEntries += resolvedLib.toAbsolutePath().normalize().toString()
        }
        cpEntries += context.clientJar.toAbsolutePath().normalize().toString()

        val cpSep = File.pathSeparator
        val classpathString = cpEntries.joinToString(cpSep)
        val assetIndexId = merged.assetIndex?.id ?: merged.assets ?: "17"

        val placeholders = mapOf(
            "auth_player_name" to trimmedUsername,
            "version_name" to merged.id,
            "game_directory" to context.gameDir.toAbsolutePath().normalize().toString(),
            "assets_root" to context.assetsDir.toAbsolutePath().normalize().toString(),
            "assets_index_name" to assetIndexId,
            "auth_uuid" to trimmedUuid.replace("-", ""),
            "auth_access_token" to trimmedToken,
            "clientid" to context.clientId,
            "auth_xuid" to context.xuid,
            "user_type" to "msa",
            "version_type" to merged.type,
            "natives_directory" to context.nativesDir.toAbsolutePath().normalize().toString(),
            "library_directory" to context.librariesDir.toAbsolutePath().normalize().toString(),
            "classpath_separator" to cpSep,
            "classpath" to classpathString,
            "launcher_name" to "CreatemonAdventures",
            "launcher_version" to LauncherBuildInfo.LAUNCHER_VERSION,
            "resolution_width" to context.gameSettings.gameWidth.toString(),
            "resolution_height" to context.gameSettings.gameHeight.toString(),
        )

        val command = mutableListOf<String>()
        command += context.javaExecutable.toAbsolutePath().normalize().toString()

        // Memory allocation & measured Java 21 G1GC baseline
        val memMb = context.gameSettings.allocatedMemoryMb.coerceAtLeast(2048)
        command += "-Xms${(memMb / 2).coerceAtLeast(1024)}M"
        command += "-Xmx${memMb}M"
        command += MemoryRecommendationEngine.BASELINE_JAVA_21_JVM_ARGS

        // User-supplied additional JVM arguments (tokenized safely without shell invocation)
        command += tokenizeJvmArgs(context.gameSettings.additionalJvmArgs)

        // Merged vanilla + NeoForge JVM arguments
        val resolvedJvmArgs = MojangRuleEvaluator.resolveArguments(
            elements = merged.arguments?.jvm.orEmpty(),
            os = context.os,
            arch = context.arch,
            enabledFeatures = features,
        ).map { substitute(it, placeholders) }

        if (resolvedJvmArgs.none { it == "-cp" || it == "-classpath" }) {
            command += "-Djava.library.path=${placeholders["natives_directory"]}"
            command += resolvedJvmArgs
            command += "-cp"
            command += classpathString
        } else {
            command += resolvedJvmArgs
        }

        command += merged.mainClass

        // Merged vanilla + NeoForge game arguments
        val resolvedGameArgs = MojangRuleEvaluator.resolveArguments(
            elements = merged.arguments?.game.orEmpty(),
            os = context.os,
            arch = context.arch,
            enabledFeatures = features,
        ).map { substitute(it, placeholders) }
        command += resolvedGameArgs

        if (context.gameSettings.fullscreen && "--fullscreen" !in resolvedGameArgs) {
            command += "--fullscreen"
        }

        return BuiltLaunchCommand(
            command = command,
            workingDirectory = context.gameDir.toAbsolutePath().normalize(),
            mainClass = merged.mainClass,
        )
    }

    private fun substitute(template: String, values: Map<String, String>): String {
        var result = template
        for ((k, v) in values) {
            result = result.replace("\${$k}", v)
        }
        return result
    }

    internal fun tokenizeJvmArgs(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var quoteChar = '"'
        for (ch in raw.trim()) {
            when {
                inQuotes -> {
                    if (ch == quoteChar) inQuotes = false else current.append(ch)
                }
                ch == '"' || ch == '\'' -> {
                    inQuotes = true
                    quoteChar = ch
                }
                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        tokens += current.toString()
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) tokens += current.toString()
        // Prevent user args from accidentally injecting duplicate -Xmx/-Xms overrides
        return tokens.filterNot { it.startsWith("-Xmx", ignoreCase = true) || it.startsWith("-Xms", ignoreCase = true) }
    }
}
