/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.updater

import au.galaxynexus.createmon.core.manifest.ManifestSignature
import au.galaxynexus.createmon.distribution.hash.Hashing
import au.galaxynexus.createmon.distribution.security.ManifestCrypto
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.time.Instant

@Serializable
enum class TufRole {
    @SerialName("root")
    ROOT,

    @SerialName("timestamp")
    TIMESTAMP,

    @SerialName("snapshot")
    SNAPSHOT,

    @SerialName("targets")
    TARGETS,
}

@Serializable
data class TufPublicKey(
    val keyId: String,
    val algorithm: String = "Ed25519",
    val publicKeyBase64: String,
)

@Serializable
data class TufRoleDefinition(
    val keyIds: List<String>,
    val threshold: Int,
)

@Serializable
data class TufSignedEnvelope(
    val payloadJson: String,
    val signatures: List<ManifestSignature>,
)

@Serializable
data class TufRootMetadata(
    val version: Int,
    val expiresAtEpochSeconds: Long,
    val keys: Map<String, TufPublicKey>,
    val roles: Map<TufRole, TufRoleDefinition>,
)

@Serializable
data class TufTimestampMetadata(
    val version: Int,
    val expiresAtEpochSeconds: Long,
    val snapshotVersion: Int,
    val snapshotSha256: String,
)

@Serializable
data class TufSnapshotMetadata(
    val version: Int,
    val expiresAtEpochSeconds: Long,
    val targetsVersion: Int,
    val targetsSha256: String,
)

@Serializable
data class TufTargetDescriptor(
    val length: Long,
    val sha256: String,
)

@Serializable
data class TufTargetsMetadata(
    val version: Int,
    val expiresAtEpochSeconds: Long,
    val targets: Map<String, TufTargetDescriptor>,
)

sealed interface TufRootRotationResult {
    data class Rotated(val newRoot: TufRootMetadata) : TufRootRotationResult
    data class Rejected(val reason: String) : TufRootRotationResult
}

sealed interface TufChainVerificationResult {
    data class Verified(
        val targets: TufTargetsMetadata,
        val timestampVersion: Int,
        val snapshotVersion: Int,
        val targetsVersion: Int,
    ) : TufChainVerificationResult

    data class Rejected(val reason: String) : TufChainVerificationResult
}

/**
 * TUF-aligned (The Update Framework) multi-role cryptographic metadata verifier.
 *
 * Defends against:
 * - Compromised single signing key (role separation + M-of-N distinct key thresholds)
 * - Key compromise recovery (verified chained Root metadata rotation)
 * - Freeze attacks (strict metadata expiration across Root, Timestamp, Snapshot, Targets)
 * - Rollback / downgrade attacks (monotonic version floors)
 * - Mix-and-match attacks (cryptographic SHA-256 chain Timestamp -> Snapshot -> Targets)
 */
object TufTrustVerifier {
    val canonicalJson: Json = Json {
        encodeDefaults = true
        prettyPrint = false
        ignoreUnknownKeys = false
    }

    inline fun <reified T> signMetadata(
        metadata: T,
        signers: List<Pair<String, String>>, // (keyId, privateKeyBase64)
    ): TufSignedEnvelope {
        val payload = canonicalJson.encodeToString(metadata)
        val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)
        val signatures = signers.map { (keyId, privateKeyBase64) ->
            ManifestSignature(
                keyId = keyId,
                algorithm = "Ed25519",
                signatureBase64 = ManifestCrypto.signBytes(payloadBytes, privateKeyBase64),
            )
        }
        return TufSignedEnvelope(payloadJson = payload, signatures = signatures)
    }

    fun verifyRootRotation(
        trustedCurrentRoot: TufRootMetadata,
        nextRootEnvelope: TufSignedEnvelope,
        nowEpochSeconds: Long = Instant.now().epochSecond,
    ): TufRootRotationResult {
        // 1. Next root must satisfy the CURRENT trusted root's root-role threshold.
        val currentCheck = verifyRoleThreshold(
            role = TufRole.ROOT,
            root = trustedCurrentRoot,
            envelope = nextRootEnvelope,
        )
        if (currentCheck != null) {
            return TufRootRotationResult.Rejected("Current root threshold failed: $currentCheck")
        }

        val nextRoot = runCatching {
            canonicalJson.decodeFromString<TufRootMetadata>(nextRootEnvelope.payloadJson)
        }.getOrElse {
            return TufRootRotationResult.Rejected("Next root payload could not be parsed: ${it.message}")
        }

        if (nextRoot.version != trustedCurrentRoot.version + 1) {
            return TufRootRotationResult.Rejected(
                "Root rotation must increment version sequentially (expected ${trustedCurrentRoot.version + 1}, got ${nextRoot.version}).",
            )
        }

        // 2. Next root must ALSO satisfy its own newly declared root-role threshold.
        val selfCheck = verifyRoleThreshold(
            role = TufRole.ROOT,
            root = nextRoot,
            envelope = nextRootEnvelope,
        )
        if (selfCheck != null) {
            return TufRootRotationResult.Rejected("New root self-threshold failed: $selfCheck")
        }

        if (nextRoot.expiresAtEpochSeconds <= nowEpochSeconds) {
            return TufRootRotationResult.Rejected("Rotated root metadata is already expired.")
        }

        return TufRootRotationResult.Rotated(nextRoot)
    }

    fun verifyMetadataChain(
        trustedRoot: TufRootMetadata,
        timestampEnvelope: TufSignedEnvelope,
        snapshotEnvelope: TufSignedEnvelope,
        targetsEnvelope: TufSignedEnvelope,
        minTimestampVersion: Int = 1,
        minSnapshotVersion: Int = 1,
        minTargetsVersion: Int = 1,
        nowEpochSeconds: Long = Instant.now().epochSecond,
    ): TufChainVerificationResult {
        if (trustedRoot.expiresAtEpochSeconds <= nowEpochSeconds) {
            return TufChainVerificationResult.Rejected("Trusted root metadata has expired; root rotation required.")
        }

        // 1. Verify Timestamp
        verifyRoleThreshold(TufRole.TIMESTAMP, trustedRoot, timestampEnvelope)?.let {
            return TufChainVerificationResult.Rejected("Timestamp verification failed: $it")
        }
        val timestamp = runCatching {
            canonicalJson.decodeFromString<TufTimestampMetadata>(timestampEnvelope.payloadJson)
        }.getOrElse {
            return TufChainVerificationResult.Rejected("Invalid timestamp payload: ${it.message}")
        }
        if (timestamp.expiresAtEpochSeconds <= nowEpochSeconds) {
            return TufChainVerificationResult.Rejected("Timestamp metadata has expired (freeze attack protection).")
        }
        if (timestamp.version < minTimestampVersion) {
            return TufChainVerificationResult.Rejected("Timestamp rollback detected (v${timestamp.version} < v$minTimestampVersion).")
        }

        // 2. Verify Snapshot hash & signatures
        val actualSnapshotSha256 = Hashing.sha256Bytes(snapshotEnvelope.payloadJson.toByteArray(StandardCharsets.UTF_8))
        if (!actualSnapshotSha256.equals(timestamp.snapshotSha256, ignoreCase = true)) {
            return TufChainVerificationResult.Rejected("Snapshot hash does not match signed Timestamp metadata.")
        }
        verifyRoleThreshold(TufRole.SNAPSHOT, trustedRoot, snapshotEnvelope)?.let {
            return TufChainVerificationResult.Rejected("Snapshot verification failed: $it")
        }
        val snapshot = runCatching {
            canonicalJson.decodeFromString<TufSnapshotMetadata>(snapshotEnvelope.payloadJson)
        }.getOrElse {
            return TufChainVerificationResult.Rejected("Invalid snapshot payload: ${it.message}")
        }
        if (snapshot.version != timestamp.snapshotVersion) {
            return TufChainVerificationResult.Rejected("Snapshot version mismatch (timestamp expects v${timestamp.snapshotVersion}, got v${snapshot.version}).")
        }
        if (snapshot.expiresAtEpochSeconds <= nowEpochSeconds) {
            return TufChainVerificationResult.Rejected("Snapshot metadata has expired.")
        }
        if (snapshot.version < minSnapshotVersion) {
            return TufChainVerificationResult.Rejected("Snapshot rollback detected (v${snapshot.version} < v$minSnapshotVersion).")
        }

        // 3. Verify Targets hash & signatures
        val actualTargetsSha256 = Hashing.sha256Bytes(targetsEnvelope.payloadJson.toByteArray(StandardCharsets.UTF_8))
        if (!actualTargetsSha256.equals(snapshot.targetsSha256, ignoreCase = true)) {
            return TufChainVerificationResult.Rejected("Targets hash does not match signed Snapshot metadata.")
        }
        verifyRoleThreshold(TufRole.TARGETS, trustedRoot, targetsEnvelope)?.let {
            return TufChainVerificationResult.Rejected("Targets verification failed: $it")
        }
        val targets = runCatching {
            canonicalJson.decodeFromString<TufTargetsMetadata>(targetsEnvelope.payloadJson)
        }.getOrElse {
            return TufChainVerificationResult.Rejected("Invalid targets payload: ${it.message}")
        }
        if (targets.version != snapshot.targetsVersion) {
            return TufChainVerificationResult.Rejected("Targets version mismatch (snapshot expects v${snapshot.targetsVersion}, got v${targets.version}).")
        }
        if (targets.expiresAtEpochSeconds <= nowEpochSeconds) {
            return TufChainVerificationResult.Rejected("Targets metadata has expired.")
        }
        if (targets.version < minTargetsVersion) {
            return TufChainVerificationResult.Rejected("Targets rollback detected (v${targets.version} < v$minTargetsVersion).")
        }

        return TufChainVerificationResult.Verified(
            targets = targets,
            timestampVersion = timestamp.version,
            snapshotVersion = snapshot.version,
            targetsVersion = targets.version,
        )
    }

    private fun verifyRoleThreshold(
        role: TufRole,
        root: TufRootMetadata,
        envelope: TufSignedEnvelope,
    ): String? {
        val roleDef = root.roles[role] ?: return "Role $role is not defined in root metadata."
        if (roleDef.threshold < 1) {
            return "Role $role has invalid threshold ${roleDef.threshold}."
        }
        val authorizedIds = roleDef.keyIds.toSet()
        val payloadBytes = envelope.payloadJson.toByteArray(StandardCharsets.UTF_8)
        val validDistinctKeys = mutableSetOf<String>()

        for (sig in envelope.signatures) {
            if (sig.keyId !in authorizedIds) continue
            if (sig.keyId in validDistinctKeys) continue
            if (!sig.algorithm.equals("Ed25519", ignoreCase = true)) continue
            val pubKey = root.keys[sig.keyId] ?: continue
            if (ManifestCrypto.verifyBytes(payloadBytes, sig.signatureBase64, pubKey.publicKeyBase64)) {
                validDistinctKeys.add(sig.keyId)
            }
        }

        return if (validDistinctKeys.size >= roleDef.threshold) {
            null
        } else {
            "Insufficient valid distinct signatures for $role (${validDistinctKeys.size}/${roleDef.threshold})."
        }
    }
}
