/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.distribution

import au.galaxynexus.createmon.core.manifest.ConfigPolicy
import au.galaxynexus.createmon.core.manifest.DownloadSource
import au.galaxynexus.createmon.core.manifest.DownloadSourceType
import au.galaxynexus.createmon.core.manifest.FileOwnership
import au.galaxynexus.createmon.core.manifest.LoaderSpec
import au.galaxynexus.createmon.core.manifest.ManifestFile
import au.galaxynexus.createmon.core.manifest.ModpackManifest
import au.galaxynexus.createmon.distribution.cache.ContentAddressableCache
import au.galaxynexus.createmon.distribution.download.DownloadEngine
import au.galaxynexus.createmon.distribution.download.DownloadItem
import au.galaxynexus.createmon.distribution.download.DownloadOptions
import au.galaxynexus.createmon.distribution.download.DownloadOriginPolicy
import au.galaxynexus.createmon.distribution.hash.Hashing
import au.galaxynexus.createmon.distribution.install.TransactionalInstaller
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadEngineAndInstallerIntegrationTest {
    private fun startTestServer(handler: (HttpServer) -> Unit): Pair<HttpServer, String> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        handler(server)
        server.start()
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        return server to baseUrl
    }

    @Test
    fun `download engine retries transient failures, resumes partial files via Range, and rejects hash mismatches`() = runTest {
        val tempRoot = Files.createTempDirectory("createmon-dl-test")
        val payloadA = ByteArray(16_384) { (it % 251).toByte() }
        val hashA = Hashing.sha256Bytes(payloadA)

        val payloadB = "Createmon Mod B payload content".repeat(64).toByteArray(StandardCharsets.UTF_8)
        val hashB = Hashing.sha256Bytes(payloadB)

        val flakyAttempts = AtomicInteger(0)
        val rangeRequestsSeen = AtomicInteger(0)

        val (server, baseUrl) = startTestServer { srv ->
            srv.createContext("/flaky.jar") { exchange ->
                if (flakyAttempts.incrementAndGet() == 1) {
                    exchange.sendResponseHeaders(500, -1)
                    exchange.close()
                } else {
                    exchange.sendResponseHeaders(200, payloadA.size.toLong())
                    exchange.responseBody.use { it.write(payloadA) }
                }
            }
            srv.createContext("/resume.jar") { exchange ->
                val range = exchange.requestHeaders.getFirst("Range")
                if (range != null && range.startsWith("bytes=")) {
                    rangeRequestsSeen.incrementAndGet()
                    val start = range.removePrefix("bytes=").substringBefore("-").toInt()
                    val slice = payloadB.copyOfRange(start, payloadB.size)
                    exchange.responseHeaders.add("Content-Range", "bytes $start-${payloadB.size - 1}/${payloadB.size}")
                    exchange.sendResponseHeaders(206, slice.size.toLong())
                    exchange.responseBody.use { it.write(slice) }
                } else {
                    exchange.sendResponseHeaders(200, payloadB.size.toLong())
                    exchange.responseBody.use { it.write(payloadB) }
                }
            }
            srv.createContext("/corrupt.jar") { exchange ->
                val wrong = "tampered content".toByteArray(StandardCharsets.UTF_8)
                exchange.sendResponseHeaders(200, wrong.size.toLong())
                exchange.responseBody.use { it.write(wrong) }
            }
            srv.createContext("/redirect-evil.jar") { exchange ->
                exchange.responseHeaders.add("Location", "https://evil.example.invalid/malware.jar")
                exchange.sendResponseHeaders(302, -1)
                exchange.close()
            }
            srv.createContext("/oversized.jar") { exchange ->
                val big = ByteArray(2048) { 0x42 }
                exchange.sendResponseHeaders(200, big.size.toLong())
                exchange.responseBody.use { it.write(big) }
            }
        }

        val cache = ContentAddressableCache(tempRoot.resolve("cache"))
        val engine = DownloadEngine(cache, originPolicy = DownloadOriginPolicy.localTesting())
        val strictEngine = DownloadEngine(cache)
        try {
            // Pre-seed a half-downloaded .part file for resume.jar
            val stagingDir = cache.rootDir.resolve(".staging")
            Files.createDirectories(stagingDir)
            val partFile = stagingDir.resolve("$hashB.part")
            Files.write(partFile, payloadB.copyOfRange(0, payloadB.size / 2))

            val batch = engine.downloadAll(
                items = listOf(
                    DownloadItem(
                        logicalPath = "mods/flaky.jar",
                        expectedSize = payloadA.size.toLong(),
                        expectedSha256 = hashA,
                        sources = listOf(DownloadSource(DownloadSourceType.APPROVED_EXTERNAL, "$baseUrl/flaky.jar")),
                    ),
                    DownloadItem(
                        logicalPath = "mods/resume.jar",
                        expectedSize = payloadB.size.toLong(),
                        expectedSha256 = hashB,
                        sources = listOf(DownloadSource(DownloadSourceType.APPROVED_EXTERNAL, "$baseUrl/resume.jar")),
                    ),
                ),
                options = DownloadOptions(maxConcurrency = 2, maxRetriesPerSource = 3, initialBackoffMs = 20L),
            )

            assertEquals(2, batch.downloadedCount)
            assertEquals(0, batch.cacheHitCount)
            assertEquals(2, flakyAttempts.get())
            assertEquals(1, rangeRequestsSeen.get(), "Expected HTTP Range resume request")

            // Second run hits content-addressable cache with zero network downloads
            val cachedBatch = engine.downloadAll(
                items = listOf(
                    DownloadItem(
                        logicalPath = "mods/flaky.jar",
                        expectedSize = payloadA.size.toLong(),
                        expectedSha256 = hashA,
                        sources = listOf(DownloadSource(DownloadSourceType.APPROVED_EXTERNAL, "$baseUrl/flaky.jar")),
                    )
                )
            )
            assertEquals(1, cachedBatch.cacheHitCount)
            assertEquals(0, cachedBatch.downloadedCount)

            // Hash mismatch is rejected
            assertFailsWith<IOException> {
                engine.downloadAll(
                    items = listOf(
                        DownloadItem(
                            logicalPath = "mods/corrupt.jar",
                            expectedSize = "tampered content".length.toLong(),
                            expectedSha256 = "f".repeat(64),
                            sources = listOf(DownloadSource(DownloadSourceType.APPROVED_EXTERNAL, "$baseUrl/corrupt.jar")),
                        )
                    ),
                    options = DownloadOptions(maxRetriesPerSource = 1, initialBackoffMs = 10L),
                )
            }

            // Default strict origin policy blocks non-HTTPS and unapproved hosts
            assertFailsWith<SecurityException> {
                strictEngine.downloadAll(
                    items = listOf(
                        DownloadItem(
                            logicalPath = "mods/untrusted.jar",
                            expectedSize = 10L,
                            expectedSha256 = "e".repeat(64),
                            sources = listOf(DownloadSource(DownloadSourceType.APPROVED_EXTERNAL, "https://untrusted.example.com/mod.jar")),
                        )
                    ),
                    options = DownloadOptions(maxRetriesPerSource = 1),
                )
            }

            // Redirect to an unapproved host is blocked fail-closed
            assertFailsWith<SecurityException> {
                engine.downloadAll(
                    items = listOf(
                        DownloadItem(
                            logicalPath = "mods/redirect.jar",
                            expectedSize = 10L,
                            expectedSha256 = "d".repeat(64),
                            sources = listOf(DownloadSource(DownloadSourceType.APPROVED_EXTERNAL, "$baseUrl/redirect-evil.jar")),
                        )
                    ),
                    options = DownloadOptions(maxRetriesPerSource = 1),
                )
            }

            // Streaming byte-ceiling aborts oversized payloads before caching
            assertFailsWith<IOException> {
                engine.downloadAll(
                    items = listOf(
                        DownloadItem(
                            logicalPath = "mods/oversized.jar",
                            expectedSize = 64L,
                            expectedSha256 = "c".repeat(64),
                            sources = listOf(DownloadSource(DownloadSourceType.APPROVED_EXTERNAL, "$baseUrl/oversized.jar")),
                        )
                    ),
                    options = DownloadOptions(maxRetriesPerSource = 1, initialBackoffMs = 10L),
                )
            }
        } finally {
            strictEngine.close()
            engine.close()
            server.stop(0)
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun `transactional installer preserves player data, removes stale managed mods, and repairs corruption`() = runTest {
        val tempRoot = Files.createTempDirectory("createmon-install-test")
        val mod1Bytes = "mod-one-v1".toByteArray(StandardCharsets.UTF_8)
        val mod2Bytes = "mod-two-v1".toByteArray(StandardCharsets.UTF_8)
        val mod3Bytes = "mod-three-v2".toByteArray(StandardCharsets.UTF_8)
        val cfgDefaultBytes = "difficulty=normal".toByteArray(StandardCharsets.UTF_8)

        val (server, baseUrl) = startTestServer { srv ->
            srv.createContext("/mod1.jar") { ex ->
                ex.sendResponseHeaders(200, mod1Bytes.size.toLong())
                ex.responseBody.use { it.write(mod1Bytes) }
            }
            srv.createContext("/mod2.jar") { ex ->
                ex.sendResponseHeaders(200, mod2Bytes.size.toLong())
                ex.responseBody.use { it.write(mod2Bytes) }
            }
            srv.createContext("/mod3.jar") { ex ->
                ex.sendResponseHeaders(200, mod3Bytes.size.toLong())
                ex.responseBody.use { it.write(mod3Bytes) }
            }
            srv.createContext("/cfg.toml") { ex ->
                ex.sendResponseHeaders(200, cfgDefaultBytes.size.toLong())
                ex.responseBody.use { it.write(cfgDefaultBytes) }
            }
        }

        val cache = ContentAddressableCache(tempRoot.resolve("cache"))
        val engine = DownloadEngine(cache, originPolicy = DownloadOriginPolicy.localTesting())
        val installer = TransactionalInstaller(
            cache = cache,
            downloadEngine = engine,
            backupsRootDir = tempRoot.resolve("backups"),
            diskHeadroomBytes = 1024L,
        )

        try {
            val instanceDir = tempRoot.resolve("instance")
            // Pre-existing player data that MUST NEVER be touched
            val saveFile = instanceDir.resolve("saves/MyAdventure/level.dat")
            val optionsFile = instanceDir.resolve("options.txt")
            val screenshot = instanceDir.resolve("screenshots/shiny.png")
            Files.createDirectories(saveFile.parent)
            Files.createDirectories(screenshot.parent)
            Files.writeString(saveFile, "precious-world-data")
            Files.writeString(optionsFile, "fov:1.0")
            Files.writeString(screenshot, "png-bytes")

            val manifestV1 = ModpackManifest(
                id = "createmon-adventures",
                version = "1.0.0",
                releaseSequence = 1L,
                publishedAtEpochSeconds = 1_750_000_000L,
                minecraftVersion = "1.21.1",
                loader = LoaderSpec(version = "21.1.266"),
                files = listOf(
                    ManifestFile(
                        path = "mods/mod1.jar",
                        size = mod1Bytes.size.toLong(),
                        sha256 = Hashing.sha256Bytes(mod1Bytes),
                        sources = listOf(DownloadSource(DownloadSourceType.MODRINTH, "$baseUrl/mod1.jar")),
                        ownership = FileOwnership.MANAGED,
                    ),
                    ManifestFile(
                        path = "mods/mod2.jar",
                        size = mod2Bytes.size.toLong(),
                        sha256 = Hashing.sha256Bytes(mod2Bytes),
                        sources = listOf(DownloadSource(DownloadSourceType.MODRINTH, "$baseUrl/mod2.jar")),
                        ownership = FileOwnership.MANAGED,
                    ),
                    ManifestFile(
                        path = "config/player-tweakable.toml",
                        size = cfgDefaultBytes.size.toLong(),
                        sha256 = Hashing.sha256Bytes(cfgDefaultBytes),
                        sources = listOf(DownloadSource(DownloadSourceType.CREATEMON_R2, "$baseUrl/cfg.toml")),
                        ownership = FileOwnership.PLAYER_EDITABLE_CONFIG,
                        configPolicy = ConfigPolicy.CREATE_IF_MISSING,
                    ),
                ),
            )

            // Install v1
            val res1 = installer.installOrUpdate(instanceDir, manifestV1, allowInsecureLocalUrls = true)
            assertEquals("1.0.0", res1.installedState.installedVersion)
            assertTrue(Files.exists(instanceDir.resolve("mods/mod1.jar")))
            assertTrue(Files.exists(instanceDir.resolve("mods/mod2.jar")))

            // Player edits their player-editable config!
            Files.writeString(instanceDir.resolve("config/player-tweakable.toml"), "difficulty=custom-player-setting")

            // Update to v2: removes mod2, adds mod3, keeps mod1 and player-editable config
            val manifestV2 = manifestV1.copy(
                version = "1.1.0",
                releaseSequence = 2L,
                files = listOf(
                    manifestV1.files[0],
                    ManifestFile(
                        path = "mods/mod3.jar",
                        size = mod3Bytes.size.toLong(),
                        sha256 = Hashing.sha256Bytes(mod3Bytes),
                        sources = listOf(DownloadSource(DownloadSourceType.MODRINTH, "$baseUrl/mod3.jar")),
                        ownership = FileOwnership.MANAGED,
                    ),
                    manifestV1.files[2],
                ),
            )

            val res2 = installer.installOrUpdate(instanceDir, manifestV2, allowInsecureLocalUrls = true)
            assertEquals("1.1.0", res2.installedState.installedVersion)
            assertEquals(1, res2.removedStaleManagedFiles)
            assertEquals(1, res2.preservedPlayerConfigFiles)
            assertFalse(Files.exists(instanceDir.resolve("mods/mod2.jar")))
            assertTrue(Files.exists(instanceDir.resolve("mods/mod3.jar")))

            // Verify player files and edited config are completely untouched!
            assertEquals("precious-world-data", Files.readString(saveFile))
            assertEquals("fov:1.0", Files.readString(optionsFile))
            assertEquals("png-bytes", Files.readString(screenshot))
            assertEquals("difficulty=custom-player-setting", Files.readString(instanceDir.resolve("config/player-tweakable.toml")))

            // Corrupt mod1.jar and verify repair detects & fixes it
            Files.writeString(instanceDir.resolve("mods/mod1.jar"), "corrupted-bytes")
            val verifyBefore = installer.verifyInstance(instanceDir, manifestV2)
            assertFalse(verifyBefore.isHealthy)
            assertEquals(listOf("mods/mod1.jar"), verifyBefore.corruptedFiles.map { it.path })

            // Re-run installOrUpdate acts as repair from CAS
            installer.installOrUpdate(instanceDir, manifestV2, allowInsecureLocalUrls = true)
            val verifyAfter = installer.verifyInstance(instanceDir, manifestV2)
            assertTrue(verifyAfter.isHealthy)

            // Manifest attempting to overwrite protected player data (saves/ or options.txt) is rejected fail-closed
            val maliciousManifest = manifestV2.copy(
                version = "1.2.0",
                releaseSequence = 3L,
                files = manifestV2.files + ManifestFile(
                    path = "saves/MyAdventure/level.dat",
                    size = mod1Bytes.size.toLong(),
                    sha256 = Hashing.sha256Bytes(mod1Bytes),
                    sources = listOf(DownloadSource(DownloadSourceType.MODRINTH, "$baseUrl/mod1.jar")),
                    ownership = FileOwnership.MANAGED,
                ),
            )
            val err = assertFailsWith<IllegalArgumentException> {
                installer.installOrUpdate(instanceDir, maliciousManifest, allowInsecureLocalUrls = true)
            }
            assertTrue(err.message?.contains("PLAYER_DATA_PROTECTION_VIOLATION") == true)
            assertEquals("precious-world-data", Files.readString(saveFile))
        } finally {
            engine.close()
            server.stop(0)
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun `transactional installer rolls back prior version intact if apply phase fails mid-update`() = runTest {
        val tempRoot = Files.createTempDirectory("createmon-rollback-test")
        val modV1 = "mod-stable-v1".toByteArray(StandardCharsets.UTF_8)
        val modV2 = "mod-upgraded-v2".toByteArray(StandardCharsets.UTF_8)
        val blockingBytes = "blocking-file".toByteArray(StandardCharsets.UTF_8)

        val (server, baseUrl) = startTestServer { srv ->
            srv.createContext("/v1.jar") { ex ->
                ex.sendResponseHeaders(200, modV1.size.toLong())
                ex.responseBody.use { it.write(modV1) }
            }
            srv.createContext("/v2.jar") { ex ->
                ex.sendResponseHeaders(200, modV2.size.toLong())
                ex.responseBody.use { it.write(modV2) }
            }
            srv.createContext("/blocked.jar") { ex ->
                ex.sendResponseHeaders(200, blockingBytes.size.toLong())
                ex.responseBody.use { it.write(blockingBytes) }
            }
        }

        val cache = ContentAddressableCache(tempRoot.resolve("cache"))
        val engine = DownloadEngine(cache, originPolicy = DownloadOriginPolicy.localTesting())
        val installer = TransactionalInstaller(
            cache = cache,
            downloadEngine = engine,
            backupsRootDir = tempRoot.resolve("backups"),
            diskHeadroomBytes = 1024L,
        )

        try {
            val instanceDir = tempRoot.resolve("instance")
            val manifestV1 = ModpackManifest(
                id = "createmon-adventures",
                version = "1.0.0",
                releaseSequence = 1L,
                publishedAtEpochSeconds = 1_750_000_000L,
                minecraftVersion = "1.21.1",
                loader = LoaderSpec(version = "21.1.266"),
                files = listOf(
                    ManifestFile(
                        path = "mods/core.jar",
                        size = modV1.size.toLong(),
                        sha256 = Hashing.sha256Bytes(modV1),
                        sources = listOf(DownloadSource(DownloadSourceType.MODRINTH, "$baseUrl/v1.jar")),
                    )
                ),
            )
            installer.installOrUpdate(instanceDir, manifestV1, allowInsecureLocalUrls = true)
            assertEquals("mod-stable-v1", Files.readString(instanceDir.resolve("mods/core.jar")))

            // Create a non-empty directory at mods/blocked.jar so atomic apply fails AFTER overwriting mods/core.jar
            val obstructingDir = instanceDir.resolve("mods/blocked.jar")
            Files.createDirectories(obstructingDir)
            Files.writeString(obstructingDir.resolve("lock.txt"), "keep")

            val manifestV2 = manifestV1.copy(
                version = "2.0.0",
                releaseSequence = 2L,
                files = listOf(
                    ManifestFile(
                        path = "mods/core.jar",
                        size = modV2.size.toLong(),
                        sha256 = Hashing.sha256Bytes(modV2),
                        sources = listOf(DownloadSource(DownloadSourceType.MODRINTH, "$baseUrl/v2.jar")),
                    ),
                    ManifestFile(
                        path = "mods/blocked.jar",
                        size = blockingBytes.size.toLong(),
                        sha256 = Hashing.sha256Bytes(blockingBytes),
                        sources = listOf(DownloadSource(DownloadSourceType.MODRINTH, "$baseUrl/blocked.jar")),
                    ),
                ),
            )

            assertFailsWith<Exception> {
                installer.installOrUpdate(instanceDir, manifestV2, allowInsecureLocalUrls = true)
            }

            // Rollback must have restored v1 mods/core.jar and state!
            assertEquals("mod-stable-v1", Files.readString(instanceDir.resolve("mods/core.jar")))
            assertEquals("1.0.0", installer.readState(instanceDir)?.installedVersion)
        } finally {
            engine.close()
            server.stop(0)
            tempRoot.toFile().deleteRecursively()
        }
    }
}
