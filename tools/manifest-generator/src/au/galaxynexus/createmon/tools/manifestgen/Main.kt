/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.tools.manifestgen

import au.galaxynexus.createmon.api.ModrinthHashResolver
import au.galaxynexus.createmon.core.manifest.ManifestJson
import au.galaxynexus.createmon.core.manifest.ManifestValidator
import au.galaxynexus.createmon.core.manifest.ModpackManifest
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.distribution.modpack.ModrinthProfileInspector
import au.galaxynexus.createmon.distribution.modpack.ProfileInspectionOptions
import au.galaxynexus.createmon.distribution.security.ManifestCrypto
import kotlinx.coroutines.runBlocking
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import kotlin.system.exitProcess

private val SAFE_KEY_ID_REGEX = Regex("^[A-Za-z0-9._-]{1,64}$")

fun main(args: Array<String>) {
    if (args.isEmpty() || "--help" in args || "-h" in args) {
        printUsage()
        return
    }

    val flags = parseArgs(args)

    // Key generation mode
    flags["--keygen"]?.let { keyDirStr ->
        val keyId = flags["--key-id"] ?: "createmon-root-2026"
        if (!SAFE_KEY_ID_REGEX.matches(keyId)) {
            System.err.println("ERROR: Invalid --key-id '$keyId'. Use 1-64 characters matching [A-Za-z0-9._-].")
            exitProcess(1)
        }
        val force = flags.containsKey("--force")
        val keyDir = Paths.get(keyDirStr)
        Files.createDirectories(keyDir)
        val pubFile = keyDir.resolve("$keyId.pub.b64")
        val privFile = keyDir.resolve("$keyId.key.b64")
        if (!force && (Files.exists(pubFile) || Files.exists(privFile))) {
            System.err.println("ERROR: Key files for '$keyId' already exist in $keyDir. Pass --force to overwrite.")
            exitProcess(1)
        }

        val kp = ManifestCrypto.generateEd25519KeyPair(keyId)
        writeAtomicString(pubFile, kp.publicKeyBase64)
        writeAtomicString(privFile, kp.privateKeyBase64)
        runCatching {
            Files.setPosixFilePermissions(privFile, PosixFilePermissions.fromString("rw-------"))
        }
        println("Generated Ed25519 keypair '$keyId':")
        println("  Public key : $pubFile")
        println("  Private key: $privFile  (KEEP SECRET — never commit to version control)")
        return
    }

    val sourceStr = flags["--source"] ?: run {
        System.err.println("ERROR: --source <profileDir> is required.")
        printUsage()
        exitProcess(1)
    }

    val sourceDir = Paths.get(sourceStr)
    if (!Files.isDirectory(sourceDir)) {
        System.err.println("ERROR: Source directory does not exist: $sourceDir")
        exitProcess(1)
    }

    val outputPath = flags["--output"]?.let { Paths.get(it) }
    val dryRun = flags.containsKey("--dry-run") || outputPath == null
    val version = flags["--version"] ?: "1.0.0"
    val sequence = if (flags.containsKey("--sequence")) {
        flags["--sequence"]?.toLongOrNull()?.takeIf { it >= 1L } ?: run {
            System.err.println("ERROR: --sequence must be a positive integer >= 1 (got '${flags["--sequence"]}').")
            exitProcess(1)
        }
    } else {
        1L
    }
    val channel = ReleaseChannel.fromId(flags["--channel"] ?: "stable") ?: run {
        System.err.println("ERROR: Unknown release channel '${flags["--channel"]}'. Use stable, beta, or experimental.")
        exitProcess(1)
    }
    val includeConfigs = flags.containsKey("--include-configs")
    val resolveModrinth = flags.containsKey("--resolve-modrinth")
    val previousManifest = flags["--previous"]?.let { prevPathStr ->
        val prevPath = Paths.get(prevPathStr)
        if (!Files.isRegularFile(prevPath)) {
            System.err.println("ERROR: Previous manifest not found: $prevPath")
            exitProcess(1)
        }
        ManifestJson.lenientReader.decodeFromString<ModpackManifest>(
            Files.readString(prevPath, StandardCharsets.UTF_8)
        )
    }
    if (previousManifest != null && sequence <= previousManifest.releaseSequence) {
        System.err.println(
            "ERROR: --sequence ($sequence) must be strictly greater than previous manifest releaseSequence (${previousManifest.releaseSequence})."
        )
        exitProcess(1)
    }

    val inspector = ModrinthProfileInspector()
    val report = runBlocking {
        inspector.inspect(
            profileDir = sourceDir,
            options = ProfileInspectionOptions(
                version = version,
                releaseSequence = sequence,
                channel = channel,
                includeResourcePacks = true,
                includeDefaultConfigs = true,
                includeModpackConfigs = includeConfigs,
                previousManifest = previousManifest,
            ),
        )
    }

    var finalManifest = report.manifest
    var resolvedFromModrinthCount = 0
    var unresolvedAfterModrinth = report.unknownRightsFiles.size
    if (resolveModrinth) {
        val summary = runBlocking {
            ModrinthHashResolver().use { resolver ->
                resolver.enrichManifestFromProfile(sourceDir, finalManifest)
            }
        }
        finalManifest = summary.enrichedManifest
        resolvedFromModrinthCount = summary.resolvedFromModrinthCount
        unresolvedAfterModrinth = summary.unresolvedRemainingCount
    }

    val validation = ManifestValidator.validate(finalManifest)
    println("============================================================")
    println("Createmon Adventures — Manifest Generator Report")
    println("============================================================")
    println("Mode                 : ${if (dryRun) "DRY RUN (no files written)" else "WRITE -> $outputPath"}")
    println("Source profile       : ${report.sourceDirectory}")
    println("Modpack version      : ${finalManifest.version} (seq=${finalManifest.releaseSequence}, channel=${finalManifest.channel.id})")
    println("Minecraft / Loader   : ${finalManifest.minecraftVersion} / NeoForge ${finalManifest.loader.version}")
    println("Total manifest files : ${finalManifest.files.size}")
    println("Mod JARs discovered  : ${report.totalModJars}")
    println("Createmon custom mods: ${report.createmonOwnedMods.size}")
    report.createmonOwnedMods.forEach { println("   [CREATEMON] $it") }
    if (resolveModrinth) {
        println("Modrinth resolved    : $resolvedFromModrinthCount file(s) matched official Modrinth upstream URLs")
    }
    println("Unknown rights review: $unresolvedAfterModrinth file(s) require upstream Modrinth/CurseForge source mapping")
    println("Excluded personal/env: ${report.excludedEntriesCount} top-level entries skipped (saves, screenshots, logs, options, etc.)")
    println("Schema validation    : ${if (validation.isValid) "PASSED" else "FAILED (${validation.errors.size} errors)"}")
    validation.errors.forEach { err ->
        println("   [ERR ${err.code}] ${err.field}: ${err.message}")
    }

    val diff = report.diffFromPrevious
    if (diff.previousVersion != null) {
        println("Release diff (${diff.previousVersion} -> ${diff.newVersion}): +${diff.added.size} added, ~${diff.updated.size} updated, -${diff.removed.size} removed, ${diff.unchangedCount} unchanged")
    }
    println("============================================================")

    if (!validation.isValid) {
        exitProcess(2)
    }

    if (!dryRun) {
        val out = requireNotNull(outputPath)
        out.parent?.let { Files.createDirectories(it) }
        val signKeyPath = flags["--sign-key"]
        if (signKeyPath != null) {
            val keyId = flags["--key-id"] ?: "createmon-root-2026"
            if (!SAFE_KEY_ID_REGEX.matches(keyId)) {
                System.err.println("ERROR: Invalid --key-id '$keyId'. Use 1-64 characters matching [A-Za-z0-9._-].")
                exitProcess(1)
            }
            val privateKeyB64 = Files.readString(Paths.get(signKeyPath), StandardCharsets.UTF_8).trim()
            val envelope = ManifestCrypto.signManifest(finalManifest, keyId, privateKeyB64)
            writeAtomicString(out, ManifestJson.canonical.encodeToString(envelope))
            println("Wrote signed manifest envelope (keyId=$keyId) to $out")
        } else {
            writeAtomicString(out, ManifestJson.canonical.encodeToString(finalManifest))
            println("Wrote unsigned deterministic manifest to $out (sign before publishing!)")
        }
    }
}

private fun writeAtomicString(target: Path, content: String) {
    val parent = target.toAbsolutePath().parent ?: Paths.get(".")
    Files.createDirectories(parent)
    val tmp = Files.createTempFile(parent, ".manifestgen-", ".tmp")
    try {
        Files.writeString(tmp, content, StandardCharsets.UTF_8)
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        }
    } catch (e: Exception) {
        runCatching { Files.deleteIfExists(tmp) }
        throw e
    }
}

private fun parseArgs(args: Array<String>): Map<String, String> {
    val map = mutableMapOf<String, String>()
    var i = 0
    while (i < args.size) {
        val arg = args[i]
        if (arg.startsWith("--")) {
            val next = args.getOrNull(i + 1)
            if (next != null && !next.startsWith("--")) {
                map[arg] = next
                i += 2
            } else {
                map[arg] = "true"
                i += 1
            }
        } else {
            i += 1
        }
    }
    return map
}

private fun printUsage() {
    println(
        """
        Createmon Adventures Manifest Generator (Headless CLI)
        Never automatically uploads or publishes manifests.

        Usage:
          manifest-generator --source <modrinth-profile-dir> [options]
          manifest-generator --keygen <output-dir> [--key-id <id>] [--force]

        Options:
          --source <dir>          Path to Modrinth Createmon profile directory (read-only)
          --output <file>         Output path for generated JSON manifest
          --previous <file>       Optional previous manifest JSON for change summary diff
          --version <semver>      Release version (default: 1.0.0)
          --sequence <number>     Monotonic release sequence >= 1 (default: 1)
          --channel <name>        stable | beta | experimental (default: stable)
          --include-configs       Include config/ files as player-editable (CREATE_IF_MISSING)
          --resolve-modrinth      Batch-lookup mod SHA-512 hashes via official Modrinth API for upstream URLs
          --sign-key <file>       Path to base64 PKCS8 Ed25519 private key to emit SignedManifestEnvelope
          --key-id <id>           Key identifier for signing/keygen (default: createmon-root-2026)
          --force                 Allow overwriting existing key files in --keygen mode
          --dry-run               Inspect and validate without writing output files
        """.trimIndent()
    )
}
