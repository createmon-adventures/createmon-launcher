/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.distribution

import au.galaxynexus.createmon.core.manifest.LoaderSpec
import au.galaxynexus.createmon.core.manifest.ManifestFile
import au.galaxynexus.createmon.core.manifest.ModpackManifest
import au.galaxynexus.createmon.distribution.security.ManifestCrypto
import au.galaxynexus.createmon.distribution.security.ManifestTrustPolicy
import au.galaxynexus.createmon.distribution.security.ManifestVerificationResult
import au.galaxynexus.createmon.distribution.security.SafePaths
import au.galaxynexus.createmon.distribution.security.TrustedRootKey
import au.galaxynexus.createmon.distribution.security.UnsafePathException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ManifestSigningAndSecurityTest {
    private val sampleManifest = ModpackManifest(
        id = "createmon-adventures",
        version = "1.2.0",
        releaseSequence = 10L,
        publishedAtEpochSeconds = 1_750_000_000L,
        expiresAtEpochSeconds = 2_000_000_000L,
        minecraftVersion = "1.21.1",
        javaVersion = 21,
        loader = LoaderSpec(version = "21.1.266"),
        files = listOf(
            ManifestFile(
                path = "mods/example.jar",
                size = 512,
                sha256 = "c".repeat(64),
            )
        ),
    )

    @Test
    fun `Ed25519 signing verifies valid manifest and blocks tampering, revocation, and rollback`() {
        val kp = ManifestCrypto.generateEd25519KeyPair("root-2026")
        val envelope = ManifestCrypto.signManifest(sampleManifest, kp.keyId, kp.privateKeyBase64)

        val trustPolicy = ManifestTrustPolicy(
            trustedKeys = listOf(TrustedRootKey(kp.keyId, kp.publicKeyBase64, "Primary Root")),
            minimumReleaseSequence = 10L,
            currentLauncherVersion = "0.1.0",
        )

        val ok = ManifestCrypto.verifyEnvelope(envelope, trustPolicy, nowEpochSeconds = 1_800_000_000L)
        assertIs<ManifestVerificationResult.Verified>(ok)
        assertEquals("root-2026", ok.verifiedByKeyId)

        // Tamper with payload
        val tampered = envelope.copy(payloadJson = envelope.payloadJson.replace("1.2.0", "1.2.1"))
        val tamperedRes = ManifestCrypto.verifyEnvelope(tampered, trustPolicy, nowEpochSeconds = 1_800_000_000L)
        assertIs<ManifestVerificationResult.Rejected>(tamperedRes)

        // Revoked key
        val revokedPolicy = trustPolicy.copy(
            trustedKeys = listOf(TrustedRootKey(kp.keyId, kp.publicKeyBase64, revoked = true))
        )
        assertIs<ManifestVerificationResult.Rejected>(
            ManifestCrypto.verifyEnvelope(envelope, revokedPolicy, nowEpochSeconds = 1_800_000_000L)
        )

        // Rollback / downgrade blocked when sequence floor is higher
        val rollbackPolicy = trustPolicy.copy(minimumReleaseSequence = 11L)
        val rollbackRes = ManifestCrypto.verifyEnvelope(envelope, rollbackPolicy, nowEpochSeconds = 1_800_000_000L)
        assertIs<ManifestVerificationResult.Rejected>(rollbackRes)
        assertTrue(rollbackRes.reason.contains("Rollback", ignoreCase = true))
    }

    @Test
    fun `safeExtractZip blocks zip-slip traversal and zip-bomb uncompressed overflow`() {
        val tempDir = Files.createTempDirectory("createmon-zipsec-test")
        try {
            // 1. Zip-slip archive
            val evilZip = tempDir.resolve("evil.zip")
            ZipOutputStream(Files.newOutputStream(evilZip)).use { zos ->
                zos.putNextEntry(ZipEntry("../../pwned.txt"))
                zos.write("bad".toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
            val destA = tempDir.resolve("destA")
            assertFailsWith<UnsafePathException> {
                SafePaths.safeExtractZip(evilZip, destA)
            }

            // 2. Zip-bomb size limit test
            val bigZip = tempDir.resolve("big.zip")
            ZipOutputStream(Files.newOutputStream(bigZip)).use { zos ->
                zos.putNextEntry(ZipEntry("mods/large.bin"))
                zos.write(ByteArray(4096) { 0x41 })
                zos.closeEntry()
            }
            val destB = tempDir.resolve("destB")
            assertFailsWith<UnsafePathException> {
                SafePaths.safeExtractZip(bigZip, destB, maxTotalBytes = 1024)
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `resolveWithinRoot blocks traversal, backslashes, absolute paths, Windows reserved names, and symlink escapes`() {
        val tempDir = Files.createTempDirectory("createmon-safepaths-test")
        try {
            val root = Files.createDirectories(tempDir.resolve("instance"))
            val outside = Files.createDirectories(tempDir.resolve("outside"))
            Files.writeString(outside.resolve("secret.txt"), "do-not-touch")

            listOf(
                "../outside/secret.txt",
                "mods/../../outside/secret.txt",
                "/etc/passwd",
                "mods\\evil.jar",
                "mods/CON.jar",
                "NUL",
                "",
                "   ",
            ).forEach { badPath ->
                assertFailsWith<UnsafePathException>("Expected UnsafePathException for '$badPath'") {
                    SafePaths.resolveWithinRoot(root, badPath)
                }
            }

            // Valid relative path resolves cleanly inside root
            val valid = SafePaths.resolveWithinRoot(root, "mods/createmon-core.jar")
            assertTrue(valid.startsWith(root.toAbsolutePath().normalize()))

            // Symlink escape check (skip gracefully if OS denies unprivileged symlink creation)
            val linkPath = root.resolve("mods").also { Files.createDirectories(it) }.resolve("escape.txt")
            val createdLink = runCatching {
                Files.createSymbolicLink(linkPath, outside.resolve("secret.txt"))
                true
            }.getOrDefault(false)
            if (createdLink) {
                assertFailsWith<UnsafePathException> {
                    SafePaths.resolveWithinRoot(root, "mods/escape.txt")
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
