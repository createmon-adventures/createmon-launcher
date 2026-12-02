/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.updater

import au.galaxynexus.createmon.core.manifest.DownloadSource
import au.galaxynexus.createmon.core.manifest.DownloadSourceType
import au.galaxynexus.createmon.core.manifest.ManifestSignature
import au.galaxynexus.createmon.core.manifest.ManifestValidator
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.distribution.cache.ContentAddressableCache
import au.galaxynexus.createmon.distribution.download.DownloadEngine
import au.galaxynexus.createmon.distribution.download.DownloadItem
import au.galaxynexus.createmon.distribution.download.DownloadOptions
import au.galaxynexus.createmon.distribution.download.DownloadProgress
import au.galaxynexus.createmon.distribution.hash.Hashing
import au.galaxynexus.createmon.distribution.security.ManifestCrypto
import au.galaxynexus.createmon.distribution.security.SafePaths
import au.galaxynexus.createmon.distribution.security.TrustedRootKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant

@Serializable
enum class LauncherUpdatePlatform(val id: String, val displayName: String) {
    @SerialName("windows-x64")
    WINDOWS_X64("windows-x64", "Windows (x64)"),

    @SerialName("linux-x64")
    LINUX_X64("linux-x64", "Linux (x64)"),

    @SerialName("macos-arm64")
    MACOS_ARM64("macos-arm64", "macOS (Apple Silicon)"),

    @SerialName("macos-x64")
    MACOS_X64("macos-x64", "macOS (Intel)"),
    ;

    companion object {
        fun detectCurrent(): LauncherUpdatePlatform {
            val os = System.getProperty("os.name").lowercase()
            val arch = System.getProperty("os.arch").lowercase()
            return when {
                os.contains("win") -> WINDOWS_X64
                os.contains("mac") || os.contains("darwin") ->
                    if (arch.contains("aarch64") || arch.contains("arm64")) MACOS_ARM64 else MACOS_X64
                else -> LINUX_X64
            }
        }
    }
}

@Serializable
data class LauncherUpdateArtifact(
    val platform: LauncherUpdatePlatform,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val packagingType: String, // e.g. "msi", "exe", "tar.gz", "AppImage", "dmg"
    val downloadUrls: List<String>,
)

@Serializable
data class LauncherUpdateManifest(
    val schemaVersion: Int = 1,
    val launcherVersion: String,
    val releaseSequence: Long,
    val channel: ReleaseChannel = ReleaseChannel.STABLE,
    val publishedAtEpochSeconds: Long,
    val expiresAtEpochSeconds: Long,
    val minimumSupportedLauncherVersion: String = "0.1.0",
    val releaseNotes: String = "",
    val artifacts: List<LauncherUpdateArtifact>,
)

@Serializable
data class SignedLauncherUpdateEnvelope(
    val formatVersion: Int = 1,
    val payloadJson: String,
    val signatures: List<ManifestSignature>,
)

data class LauncherUpdateTrustPolicy(
    val trustedKeys: List<TrustedRootKey>,
    val signatureThreshold: Int = 1,
    val minimumReleaseSequence: Long? = null,
    val allowInsecureLocalUrls: Boolean = false,
)

sealed interface LauncherUpdateVerificationResult {
    data class Verified(
        val manifest: LauncherUpdateManifest,
        val verifiedKeyIds: List<String>,
    ) : LauncherUpdateVerificationResult

    data class Rejected(val reason: String) : LauncherUpdateVerificationResult
}

sealed interface LauncherUpdateCheckResult {
    data object NotConfigured : LauncherUpdateCheckResult
    data class UpToDate(val currentVersion: String) : LauncherUpdateCheckResult
    data class UpdateAvailable(
        val manifest: LauncherUpdateManifest,
        val artifact: LauncherUpdateArtifact,
        val isMandatory: Boolean,
    ) : LauncherUpdateCheckResult

    data class UnsupportedPlatform(
        val manifest: LauncherUpdateManifest,
        val platform: LauncherUpdatePlatform,
    ) : LauncherUpdateCheckResult

    data class RejectedOrFailed(val reason: String) : LauncherUpdateCheckResult
}

data class StagedLauncherUpdate(
    val launcherVersion: String,
    val platform: LauncherUpdatePlatform,
    val stagedArtifactPath: Path,
    val verifiedSha256: String,
    val requiresUserConfirmationToLaunchInstaller: Boolean = true,
)

/**
 * Cryptographically verified launcher self-update service.
 *
 * Security invariants:
 * 1. Launcher update manifests are strictly separate from modpack manifests.
 * 2. Every manifest requires valid Ed25519 signature(s) from non-revoked trusted keys meeting threshold.
 * 3. Rollback / downgrade and expired manifests are rejected before any download starts.
 * 4. Downloaded binaries are SHA-256 verified against the signed manifest.
 * 5. Never overwrites a running executable in-place and never executes arbitrary server-supplied commands.
 */
class SelfUpdateService(
    private val updateFeedUrl: String? = System.getenv("CREATEMON_UPDATE_FEED_URL")?.takeIf { it.isNotBlank() },
    private val httpClient: HttpClient = createDefaultHttpClient(),
    private val ownsClient: Boolean = true,
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(SelfUpdateService::class.java)
    private val canonicalJson = Json {
        encodeDefaults = true
        prettyPrint = false
        ignoreUnknownKeys = false
    }

    val isConfigured: Boolean
        get() = !updateFeedUrl.isNullOrBlank()

    fun signUpdateManifest(
        manifest: LauncherUpdateManifest,
        signers: List<Pair<String, String>>, // (keyId, privateKeyBase64)
    ): SignedLauncherUpdateEnvelope {
        val payload = canonicalJson.encodeToString(manifest)
        val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)
        val signatures = signers.map { (keyId, privateKeyBase64) ->
            ManifestSignature(
                keyId = keyId,
                algorithm = "Ed25519",
                signatureBase64 = ManifestCrypto.signBytes(payloadBytes, privateKeyBase64),
            )
        }
        return SignedLauncherUpdateEnvelope(
            formatVersion = 1,
            payloadJson = payload,
            signatures = signatures,
        )
    }

    fun verifySignedUpdateManifest(
        envelope: SignedLauncherUpdateEnvelope,
        policy: LauncherUpdateTrustPolicy,
        nowEpochSeconds: Long = Instant.now().epochSecond,
        expectedChannel: ReleaseChannel? = null,
    ): LauncherUpdateVerificationResult {
        if (policy.signatureThreshold < 1) {
            return LauncherUpdateVerificationResult.Rejected("Invalid trust policy threshold.")
        }
        if (envelope.signatures.isEmpty()) {
            return LauncherUpdateVerificationResult.Rejected("Update envelope contains no signatures.")
        }

        val keysById = policy.trustedKeys.filterNot { it.revoked }.associateBy { it.keyId }
        val payloadBytes = envelope.payloadJson.toByteArray(StandardCharsets.UTF_8)
        val matchedKeys = mutableSetOf<String>()

        for (sig in envelope.signatures) {
            if (!sig.algorithm.equals("Ed25519", ignoreCase = true)) continue
            if (sig.keyId in matchedKeys) continue
            val trusted = keysById[sig.keyId] ?: continue
            if (ManifestCrypto.verifyBytes(payloadBytes, sig.signatureBase64, trusted.publicKeyBase64)) {
                matchedKeys.add(trusted.keyId)
            }
        }

        if (matchedKeys.size < policy.signatureThreshold) {
            return LauncherUpdateVerificationResult.Rejected(
                "Launcher update signature threshold not met (${matchedKeys.size}/${policy.signatureThreshold}).",
            )
        }

        val manifest = runCatching {
            canonicalJson.decodeFromString<LauncherUpdateManifest>(envelope.payloadJson)
        }.getOrElse {
            return LauncherUpdateVerificationResult.Rejected("Update manifest JSON could not be parsed: ${it.message}")
        }

        if (manifest.schemaVersion != 1) {
            return LauncherUpdateVerificationResult.Rejected("Unsupported update schema version: ${manifest.schemaVersion}")
        }
        if (expectedChannel != null && manifest.channel != expectedChannel) {
            return LauncherUpdateVerificationResult.Rejected(
                "Launcher update channel mismatch: expected '${expectedChannel.id}', got '${manifest.channel.id}'.",
            )
        }
        if (manifest.expiresAtEpochSeconds <= nowEpochSeconds) {
            return LauncherUpdateVerificationResult.Rejected("Launcher update manifest has expired.")
        }
        val minSeq = policy.minimumReleaseSequence
        if (minSeq != null && manifest.releaseSequence < minSeq) {
            return LauncherUpdateVerificationResult.Rejected(
                "Launcher update rollback blocked (sequence ${manifest.releaseSequence} < floor $minSeq).",
            )
        }
        if (manifest.artifacts.isEmpty()) {
            return LauncherUpdateVerificationResult.Rejected("Launcher update manifest lists no platform artifacts.")
        }
        for (artifact in manifest.artifacts) {
            if (!Regex("^[a-fA-F0-9]{64}$").matches(artifact.sha256)) {
                return LauncherUpdateVerificationResult.Rejected("Invalid SHA-256 on artifact ${artifact.fileName}.")
            }
            if (artifact.sizeBytes <= 0L) {
                return LauncherUpdateVerificationResult.Rejected("Invalid file size on artifact ${artifact.fileName}.")
            }
            if (artifact.fileName.contains('/') || artifact.fileName.contains('\\') || artifact.fileName.contains("..")) {
                return LauncherUpdateVerificationResult.Rejected("Unsafe artifact file name: ${artifact.fileName}")
            }
            if (artifact.downloadUrls.isEmpty()) {
                return LauncherUpdateVerificationResult.Rejected("Artifact ${artifact.fileName} has no download URLs.")
            }
            for (url in artifact.downloadUrls) {
                if (!isAllowedUpdateUrl(url, policy.allowInsecureLocalUrls)) {
                    return LauncherUpdateVerificationResult.Rejected("Rejected non-HTTPS launcher update URL: $url")
                }
            }
        }

        return LauncherUpdateVerificationResult.Verified(
            manifest = manifest,
            verifiedKeyIds = matchedKeys.toList(),
        )
    }

    fun evaluateUpdate(
        currentLauncherVersion: String,
        envelope: SignedLauncherUpdateEnvelope,
        policy: LauncherUpdateTrustPolicy,
        platform: LauncherUpdatePlatform = LauncherUpdatePlatform.detectCurrent(),
        nowEpochSeconds: Long = Instant.now().epochSecond,
        expectedChannel: ReleaseChannel? = null,
    ): LauncherUpdateCheckResult {
        val verified = when (val result = verifySignedUpdateManifest(envelope, policy, nowEpochSeconds, expectedChannel)) {
            is LauncherUpdateVerificationResult.Verified -> result.manifest
            is LauncherUpdateVerificationResult.Rejected -> return LauncherUpdateCheckResult.RejectedOrFailed(result.reason)
        }

        val isMandatory = ManifestValidator.compareSemver(currentLauncherVersion, verified.minimumSupportedLauncherVersion) < 0
        val isNewer = ManifestValidator.compareSemver(verified.launcherVersion, currentLauncherVersion) > 0
        if (!isNewer && !isMandatory) {
            return LauncherUpdateCheckResult.UpToDate(currentLauncherVersion)
        }

        val artifact = verified.artifacts.firstOrNull { it.platform == platform }
            ?: return LauncherUpdateCheckResult.UnsupportedPlatform(verified, platform)

        return LauncherUpdateCheckResult.UpdateAvailable(
            manifest = verified,
            artifact = artifact,
            isMandatory = isMandatory,
        )
    }

    suspend fun checkForRemoteUpdate(
        currentLauncherVersion: String,
        channel: ReleaseChannel,
        policy: LauncherUpdateTrustPolicy,
        platform: LauncherUpdatePlatform = LauncherUpdatePlatform.detectCurrent(),
    ): LauncherUpdateCheckResult {
        val rawBase = updateFeedUrl?.trim()?.trimEnd('/') ?: return LauncherUpdateCheckResult.NotConfigured
        if (policy.trustedKeys.none { !it.revoked } || policy.signatureThreshold < 1) {
            return LauncherUpdateCheckResult.NotConfigured
        }
        if (!isAllowedUpdateUrl(rawBase, policy.allowInsecureLocalUrls)) {
            return LauncherUpdateCheckResult.RejectedOrFailed("Rejected non-HTTPS launcher update feed URL.")
        }

        val url = "$rawBase/launcher/${channel.id}/latest.signed.json"
        return withContext(Dispatchers.IO) {
            try {
                val resp = httpClient.get(url)
                if (!resp.status.isSuccess()) {
                    return@withContext LauncherUpdateCheckResult.RejectedOrFailed("Update feed returned HTTP ${resp.status.value}")
                }
                val envelope = canonicalJson.decodeFromString<SignedLauncherUpdateEnvelope>(resp.bodyAsText())
                evaluateUpdate(
                    currentLauncherVersion = currentLauncherVersion,
                    envelope = envelope,
                    policy = policy,
                    platform = platform,
                    expectedChannel = channel,
                )
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                val safeMsg = au.galaxynexus.createmon.core.security.LogRedactor.redact(
                    e.message ?: "Unable to reach launcher update feed"
                )
                logger.warn("Unable to check for launcher updates: {}", safeMsg)
                LauncherUpdateCheckResult.RejectedOrFailed(safeMsg)
            }
        }
    }

    private fun isAllowedUpdateUrl(rawUrl: String, allowInsecureLocalUrls: Boolean): Boolean {
        val uri = runCatching { java.net.URI(rawUrl) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (uri.userInfo != null) return false
        if (scheme == "https") return true
        val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
        return allowInsecureLocalUrls && scheme == "http" && isLoopback
    }

    suspend fun stageVerifiedUpdate(
        manifest: LauncherUpdateManifest,
        artifact: LauncherUpdateArtifact,
        stagingDirectory: Path,
        downloadEngine: DownloadEngine,
        onProgress: (DownloadProgress) -> Unit = {},
    ): StagedLauncherUpdate = withContext(Dispatchers.IO) {
        Files.createDirectories(stagingDirectory)
        val safeTarget = SafePaths.resolveWithinRoot(stagingDirectory, artifact.fileName)

        val item = DownloadItem(
            logicalPath = artifact.fileName,
            expectedSize = artifact.sizeBytes,
            expectedSha256 = artifact.sha256,
            sources = artifact.downloadUrls.map { url ->
                DownloadSource(type = DownloadSourceType.CREATEMON_R2, url = url)
            },
        )

        val result = downloadEngine.downloadAll(
            items = listOf(item),
            options = DownloadOptions(maxConcurrency = 1),
            onProgress = onProgress,
        )
        val cachedBinary = result.cachedPathsByLogicalPath.getValue(artifact.fileName)

        val verifiedHash = Hashing.sha256File(cachedBinary)
        if (!verifiedHash.equals(artifact.sha256, ignoreCase = true)) {
            throw SecurityException("Staged launcher update failed final SHA-256 verification.")
        }

        val tempTarget = stagingDirectory.resolve("${artifact.fileName}.staging")
        Files.copy(cachedBinary, tempTarget, StandardCopyOption.REPLACE_EXISTING)
        Files.move(tempTarget, safeTarget, StandardCopyOption.REPLACE_EXISTING)

        logger.info("Staged verified Createmon Launcher {} update at {}", manifest.launcherVersion, safeTarget)
        StagedLauncherUpdate(
            launcherVersion = manifest.launcherVersion,
            platform = artifact.platform,
            stagedArtifactPath = safeTarget,
            verifiedSha256 = verifiedHash,
        )
    }

    override fun close() {
        if (ownsClient) httpClient.close()
    }

    companion object {
        fun createDefaultHttpClient(): HttpClient = HttpClient(CIO) {
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 8_000
                socketTimeoutMillis = 15_000
                requestTimeoutMillis = 20_000
            }
        }
    }
}
