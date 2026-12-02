/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.distribution.security

import au.galaxynexus.createmon.core.manifest.ManifestJson
import au.galaxynexus.createmon.core.manifest.ManifestSignature
import au.galaxynexus.createmon.core.manifest.ManifestValidationError
import au.galaxynexus.createmon.core.manifest.ManifestValidator
import au.galaxynexus.createmon.core.manifest.ModpackManifest
import au.galaxynexus.createmon.core.manifest.SignedManifestEnvelope
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.util.Base64

data class ManifestKeyPair(
    val keyId: String,
    val publicKeyBase64: String,
    val privateKeyBase64: String,
)

data class TrustedRootKey(
    val keyId: String,
    val publicKeyBase64: String,
    val description: String = "",
    val revoked: Boolean = false,
)

data class ManifestTrustPolicy(
    val trustedKeys: List<TrustedRootKey>,
    val minimumReleaseSequence: Long? = null,
    val currentLauncherVersion: String? = null,
    val allowInsecureLocalUrls: Boolean = false,
    val requireDownloadSources: Boolean = false,
)

sealed interface ManifestVerificationResult {
    data class Verified(
        val manifest: ModpackManifest,
        val verifiedByKeyId: String,
    ) : ManifestVerificationResult

    data class Rejected(
        val reason: String,
        val validationErrors: List<ManifestValidationError> = emptyList(),
    ) : ManifestVerificationResult
}

/**
 * Ed25519 manifest signing and verification using standard JDK JCA cryptography.
 * Enforces authentic signatures from trusted root keys, key revocation, rollback
 * sequence monotonicity, manifest expiration, and full schema validation.
 */
object ManifestCrypto {
    private const val ALGORITHM = "Ed25519"

    fun generateEd25519KeyPair(keyId: String): ManifestKeyPair {
        val kpg = KeyPairGenerator.getInstance(ALGORITHM)
        val kp = kpg.generateKeyPair()
        val encoder = Base64.getEncoder()
        return ManifestKeyPair(
            keyId = keyId,
            publicKeyBase64 = encoder.encodeToString(kp.public.encoded),
            privateKeyBase64 = encoder.encodeToString(kp.private.encoded),
        )
    }

    fun signManifest(
        manifest: ModpackManifest,
        keyId: String,
        privateKeyBase64: String,
    ): SignedManifestEnvelope {
        val canonicalPayload = ManifestJson.canonical.encodeToString(manifest)
        val signature = signBytes(
            payload = canonicalPayload.toByteArray(StandardCharsets.UTF_8),
            privateKeyBase64 = privateKeyBase64,
        )
        return SignedManifestEnvelope(
            formatVersion = 1,
            payloadJson = canonicalPayload,
            signatures = listOf(
                ManifestSignature(
                    keyId = keyId,
                    algorithm = ALGORITHM,
                    signatureBase64 = signature,
                )
            ),
        )
    }

    fun verifyEnvelope(
        envelope: SignedManifestEnvelope,
        policy: ManifestTrustPolicy,
        nowEpochSeconds: Long = Instant.now().epochSecond,
    ): ManifestVerificationResult {
        if (envelope.signatures.isEmpty()) {
            return ManifestVerificationResult.Rejected("Manifest envelope contains no signatures.")
        }

        val payloadBytes = envelope.payloadJson.toByteArray(StandardCharsets.UTF_8)
        val keysById = policy.trustedKeys.associateBy { it.keyId }
        var matchedKeyId: String? = null

        for (sig in envelope.signatures) {
            if (!sig.algorithm.equals(ALGORITHM, ignoreCase = true)) continue
            val trusted = keysById[sig.keyId] ?: continue
            if (trusted.revoked) continue
            if (verifyBytes(payloadBytes, sig.signatureBase64, trusted.publicKeyBase64)) {
                matchedKeyId = trusted.keyId
                break
            }
        }

        if (matchedKeyId == null) {
            return ManifestVerificationResult.Rejected(
                "Manifest signature verification failed: no valid non-revoked trusted root key matched."
            )
        }

        val manifest = try {
            ManifestJson.canonical.decodeFromString<ModpackManifest>(envelope.payloadJson)
        } catch (e: Exception) {
            return ManifestVerificationResult.Rejected("Signed manifest payload could not be parsed: ${e.message}")
        }

        // Rollback / downgrade protection via monotonic releaseSequence
        val minSeq = policy.minimumReleaseSequence
        if (minSeq != null && manifest.releaseSequence < minSeq) {
            return ManifestVerificationResult.Rejected(
                "Rollback attack or downgrade blocked: manifest sequence ${manifest.releaseSequence} is lower than trusted floor $minSeq."
            )
        }

        val validation = ManifestValidator.validate(
            manifest = manifest,
            currentEpochSeconds = nowEpochSeconds,
            currentLauncherVersion = policy.currentLauncherVersion,
            allowInsecureLocalUrls = policy.allowInsecureLocalUrls,
            requireDownloadSources = policy.requireDownloadSources,
        )
        if (!validation.isValid) {
            return ManifestVerificationResult.Rejected(
                reason = "Signed manifest failed validation (${validation.errors.size} errors).",
                validationErrors = validation.errors,
            )
        }

        return ManifestVerificationResult.Verified(
            manifest = manifest,
            verifiedByKeyId = matchedKeyId,
        )
    }

    fun signBytes(payload: ByteArray, privateKeyBase64: String): String {
        val keyBytes = Base64.getDecoder().decode(privateKeyBase64)
        val privateKey = KeyFactory.getInstance(ALGORITHM).generatePrivate(PKCS8EncodedKeySpec(keyBytes))
        val sig = Signature.getInstance(ALGORITHM)
        sig.initSign(privateKey)
        sig.update(payload)
        return Base64.getEncoder().encodeToString(sig.sign())
    }

    fun verifyBytes(payload: ByteArray, signatureBase64: String, publicKeyBase64: String): Boolean {
        return runCatching {
            val keyBytes = Base64.getDecoder().decode(publicKeyBase64)
            val sigBytes = Base64.getDecoder().decode(signatureBase64)
            val publicKey = KeyFactory.getInstance(ALGORITHM).generatePublic(X509EncodedKeySpec(keyBytes))
            val sig = Signature.getInstance(ALGORITHM)
            sig.initVerify(publicKey)
            sig.update(payload)
            sig.verify(sigBytes)
        }.getOrDefault(false)
    }
}
