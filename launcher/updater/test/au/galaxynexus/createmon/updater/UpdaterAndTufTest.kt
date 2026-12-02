/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.updater

import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.distribution.cache.ContentAddressableCache
import au.galaxynexus.createmon.distribution.download.DownloadEngine
import au.galaxynexus.createmon.distribution.hash.Hashing
import au.galaxynexus.createmon.distribution.security.ManifestCrypto
import au.galaxynexus.createmon.distribution.security.TrustedRootKey
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class UpdaterAndTufTest {

    @Test
    fun `TUF verifies multi-role threshold chain, detects rollback and hash tampering, and supports root rotation`() {
        val now = Instant.now().epochSecond
        val future = now + 3_600L

        val rootKey1 = ManifestCrypto.generateEd25519KeyPair("root-1")
        val rootKey2 = ManifestCrypto.generateEd25519KeyPair("root-2")
        val rootKey3 = ManifestCrypto.generateEd25519KeyPair("root-3")
        val tsKey = ManifestCrypto.generateEd25519KeyPair("ts-1")
        val snapKey = ManifestCrypto.generateEd25519KeyPair("snap-1")
        val targetsKey = ManifestCrypto.generateEd25519KeyPair("targets-1")

        val rootV1 = TufRootMetadata(
            version = 1,
            expiresAtEpochSeconds = future,
            keys = listOf(rootKey1, rootKey2, tsKey, snapKey, targetsKey).associate { kp ->
                kp.keyId to TufPublicKey(kp.keyId, "Ed25519", kp.publicKeyBase64)
            },
            roles = mapOf(
                TufRole.ROOT to TufRoleDefinition(listOf(rootKey1.keyId, rootKey2.keyId), threshold = 2),
                TufRole.TIMESTAMP to TufRoleDefinition(listOf(tsKey.keyId), threshold = 1),
                TufRole.SNAPSHOT to TufRoleDefinition(listOf(snapKey.keyId), threshold = 1),
                TufRole.TARGETS to TufRoleDefinition(listOf(targetsKey.keyId), threshold = 1),
            ),
        )

        val targets = TufTargetsMetadata(
            version = 4,
            expiresAtEpochSeconds = future,
            targets = mapOf("launcher-0.2.0.msi" to TufTargetDescriptor(1024L, "a".repeat(64))),
        )
        val targetsEnv = TufTrustVerifier.signMetadata(targets, listOf(targetsKey.keyId to targetsKey.privateKeyBase64))
        val targetsSha = Hashing.sha256Bytes(targetsEnv.payloadJson.toByteArray(StandardCharsets.UTF_8))

        val snapshot = TufSnapshotMetadata(
            version = 4,
            expiresAtEpochSeconds = future,
            targetsVersion = 4,
            targetsSha256 = targetsSha,
        )
        val snapshotEnv = TufTrustVerifier.signMetadata(snapshot, listOf(snapKey.keyId to snapKey.privateKeyBase64))
        val snapshotSha = Hashing.sha256Bytes(snapshotEnv.payloadJson.toByteArray(StandardCharsets.UTF_8))

        val timestamp = TufTimestampMetadata(
            version = 10,
            expiresAtEpochSeconds = future,
            snapshotVersion = 4,
            snapshotSha256 = snapshotSha,
        )
        val timestampEnv = TufTrustVerifier.signMetadata(timestamp, listOf(tsKey.keyId to tsKey.privateKeyBase64))

        val verified = TufTrustVerifier.verifyMetadataChain(
            trustedRoot = rootV1,
            timestampEnvelope = timestampEnv,
            snapshotEnvelope = snapshotEnv,
            targetsEnvelope = targetsEnv,
            minTimestampVersion = 10,
            nowEpochSeconds = now,
        )
        assertIs<TufChainVerificationResult.Verified>(verified)
        assertEquals(4, verified.targetsVersion)

        // Rollback blocked when floor > version
        val rollback = TufTrustVerifier.verifyMetadataChain(
            trustedRoot = rootV1,
            timestampEnvelope = timestampEnv,
            snapshotEnvelope = snapshotEnv,
            targetsEnvelope = targetsEnv,
            minTimestampVersion = 11,
            nowEpochSeconds = now,
        )
        assertIs<TufChainVerificationResult.Rejected>(rollback)

        // Mix-and-match tampered targets rejected via snapshot hash mismatch
        val tamperedTargetsEnv = targetsEnv.copy(payloadJson = targetsEnv.payloadJson.replace("1024", "2048"))
        val tampered = TufTrustVerifier.verifyMetadataChain(
            trustedRoot = rootV1,
            timestampEnvelope = timestampEnv,
            snapshotEnvelope = snapshotEnv,
            targetsEnvelope = tamperedTargetsEnv,
            nowEpochSeconds = now,
        )
        assertIs<TufChainVerificationResult.Rejected>(tampered)

        // Key rotation: rotate rootKey2 -> rootKey3; requires BOTH old threshold (root1+root2) AND new threshold (root1+root3)
        val rootV2 = rootV1.copy(
            version = 2,
            keys = rootV1.keys - rootKey2.keyId + (rootKey3.keyId to TufPublicKey(rootKey3.keyId, "Ed25519", rootKey3.publicKeyBase64)),
            roles = rootV1.roles + (TufRole.ROOT to TufRoleDefinition(listOf(rootKey1.keyId, rootKey3.keyId), threshold = 2)),
        )
        // Only signing with root1+root2 fails new root's own threshold!
        val insufficientRotation = TufTrustVerifier.signMetadata(
            rootV2,
            listOf(rootKey1.keyId to rootKey1.privateKeyBase64, rootKey2.keyId to rootKey2.privateKeyBase64),
        )
        assertIs<TufRootRotationResult.Rejected>(TufTrustVerifier.verifyRootRotation(rootV1, insufficientRotation, now))

        // Signing with root1+root2+root3 satisfies both old and new thresholds!
        val validRotation = TufTrustVerifier.signMetadata(
            rootV2,
            listOf(
                rootKey1.keyId to rootKey1.privateKeyBase64,
                rootKey2.keyId to rootKey2.privateKeyBase64,
                rootKey3.keyId to rootKey3.privateKeyBase64,
            ),
        )
        val rotated = TufTrustVerifier.verifyRootRotation(rootV1, validRotation, now)
        assertIs<TufRootRotationResult.Rotated>(rotated)
        assertEquals(2, rotated.newRoot.version)
    }

    @Test
    fun `SelfUpdateService verifies signed manifest, blocks downgrades, and stages SHA-256 verified binary`() = runTest {
        val tempRoot = Files.createTempDirectory("createmon-updater-test-")
        val installerPayload = "CREATEMON-LAUNCHER-INSTALLER-PAYLOAD-V0.2.0".toByteArray(StandardCharsets.UTF_8)
        val payloadSha = Hashing.sha256Bytes(installerPayload)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/createmon-launcher-0.2.0-win-x64.msi") { ex ->
            ex.sendResponseHeaders(200, installerPayload.size.toLong())
            ex.responseBody.use { it.write(installerPayload) }
        }
        server.start()

        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val key1 = ManifestCrypto.generateEd25519KeyPair("release-key-1")
            val key2 = ManifestCrypto.generateEd25519KeyPair("release-key-2")
            val now = Instant.now().epochSecond

            val manifest = LauncherUpdateManifest(
                launcherVersion = "0.2.0",
                releaseSequence = 20L,
                channel = ReleaseChannel.STABLE,
                publishedAtEpochSeconds = now,
                expiresAtEpochSeconds = now + 86_400L,
                minimumSupportedLauncherVersion = "0.1.5",
                releaseNotes = "Wave E self-update verification build",
                artifacts = listOf(
                    LauncherUpdateArtifact(
                        platform = LauncherUpdatePlatform.WINDOWS_X64,
                        fileName = "createmon-launcher-0.2.0-win-x64.msi",
                        sizeBytes = installerPayload.size.toLong(),
                        sha256 = payloadSha,
                        packagingType = "msi",
                        downloadUrls = listOf("$baseUrl/createmon-launcher-0.2.0-win-x64.msi"),
                    ),
                ),
            )

            SelfUpdateService(updateFeedUrl = null).use { updater ->
                val envelope = updater.signUpdateManifest(
                    manifest = manifest,
                    signers = listOf(
                        key1.keyId to key1.privateKeyBase64,
                        key2.keyId to key2.privateKeyBase64,
                    ),
                )

                val policy = LauncherUpdateTrustPolicy(
                    trustedKeys = listOf(
                        TrustedRootKey(key1.keyId, key1.publicKeyBase64),
                        TrustedRootKey(key2.keyId, key2.publicKeyBase64),
                    ),
                    signatureThreshold = 2,
                    minimumReleaseSequence = 15L,
                    allowInsecureLocalUrls = true,
                )

                val check = updater.evaluateUpdate(
                    currentLauncherVersion = "0.1.0",
                    envelope = envelope,
                    policy = policy,
                    platform = LauncherUpdatePlatform.WINDOWS_X64,
                    nowEpochSeconds = now,
                )
                assertIs<LauncherUpdateCheckResult.UpdateAvailable>(check)
                assertTrue(check.isMandatory)
                assertEquals("0.2.0", check.manifest.launcherVersion)

                // Downgrade sequence floor blocks rollback
                val rollbackCheck = updater.evaluateUpdate(
                    currentLauncherVersion = "0.1.0",
                    envelope = envelope,
                    policy = policy.copy(minimumReleaseSequence = 25L),
                    platform = LauncherUpdatePlatform.WINDOWS_X64,
                    nowEpochSeconds = now,
                )
                assertIs<LauncherUpdateCheckResult.RejectedOrFailed>(rollbackCheck)

                // Stage the verified binary safely
                val cache = ContentAddressableCache(tempRoot.resolve("cache"))
                DownloadEngine(
                    cache = cache,
                    originPolicy = au.galaxynexus.createmon.distribution.download.DownloadOriginPolicy.localTesting(),
                ).use { downloadEngine ->
                    val staged = updater.stageVerifiedUpdate(
                        manifest = check.manifest,
                        artifact = check.artifact,
                        stagingDirectory = tempRoot.resolve("staging"),
                        downloadEngine = downloadEngine,
                    )
                    assertTrue(Files.isRegularFile(staged.stagedArtifactPath))
                    assertEquals(payloadSha, staged.verifiedSha256)
                }
            }

            // Remote update check short-circuits to NotConfigured with zero outbound HTTP when no trusted keys exist
            SelfUpdateService(updateFeedUrl = "https://updates.createmonadventures.com").use { configuredFeedUpdater ->
                val result = configuredFeedUpdater.checkForRemoteUpdate(
                    currentLauncherVersion = "0.1.0",
                    channel = ReleaseChannel.STABLE,
                    policy = LauncherUpdateTrustPolicy(trustedKeys = emptyList()),
                )
                assertIs<LauncherUpdateCheckResult.NotConfigured>(result)
            }
        } finally {
            server.stop(0)
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun `SelfUpdateService enforces release channel isolation and rejects spoofed local URLs`() = runTest {
        val key = ManifestCrypto.generateEd25519KeyPair("release-channel-key")
        val now = Instant.now().epochSecond
        val betaManifest = LauncherUpdateManifest(
            launcherVersion = "0.3.0-beta.1",
            releaseSequence = 30L,
            channel = ReleaseChannel.BETA,
            publishedAtEpochSeconds = now,
            expiresAtEpochSeconds = now + 86_400L,
            releaseNotes = "Beta build",
            artifacts = listOf(
                LauncherUpdateArtifact(
                    platform = LauncherUpdatePlatform.WINDOWS_X64,
                    fileName = "createmon-launcher-0.3.0-beta.1.msi",
                    sizeBytes = 128L,
                    sha256 = "a".repeat(64),
                    packagingType = "msi",
                    downloadUrls = listOf("https://updates.createmonadventures.com/createmon.msi"),
                ),
            ),
        )
        val policy = LauncherUpdateTrustPolicy(
            trustedKeys = listOf(TrustedRootKey(key.keyId, key.publicKeyBase64)),
            signatureThreshold = 1,
            allowInsecureLocalUrls = true,
        )

        SelfUpdateService(updateFeedUrl = "http://localhost.evil.com").use { updater ->
            val envelope = updater.signUpdateManifest(betaManifest, listOf(key.keyId to key.privateKeyBase64))

            // Cross-channel Beta manifest must be rejected when expecting STABLE
            val crossChannel = updater.evaluateUpdate(
                currentLauncherVersion = "0.1.0",
                envelope = envelope,
                policy = policy,
                platform = LauncherUpdatePlatform.WINDOWS_X64,
                expectedChannel = ReleaseChannel.STABLE,
                nowEpochSeconds = now,
            )
            assertIs<LauncherUpdateCheckResult.RejectedOrFailed>(crossChannel)

            // Spoofed local hostname http://localhost.evil.com must be rejected
            val spoofCheck = updater.checkForRemoteUpdate(
                currentLauncherVersion = "0.1.0",
                channel = ReleaseChannel.STABLE,
                policy = policy,
                platform = LauncherUpdatePlatform.WINDOWS_X64,
            )
            assertIs<LauncherUpdateCheckResult.RejectedOrFailed>(spoofCheck)
        }
    }
}
