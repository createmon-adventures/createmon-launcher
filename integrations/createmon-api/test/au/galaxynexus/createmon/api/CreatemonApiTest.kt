/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.api

import au.galaxynexus.createmon.core.manifest.DistributionRightsStatus
import au.galaxynexus.createmon.core.manifest.LoaderSpec
import au.galaxynexus.createmon.core.manifest.ManifestFile
import au.galaxynexus.createmon.core.manifest.ModAttribution
import au.galaxynexus.createmon.core.manifest.ModpackManifest
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CreatemonApiTest {
    @Test
    fun `platform API caches live responses and serves cached fallback during backend outage`() = runTest {
        val tempDir = Files.createTempDirectory("createmon-api-test")
        val serverOnline = AtomicBoolean(true)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/news") { ex ->
            if (!serverOnline.get()) {
                ex.sendResponseHeaders(503, -1)
                ex.close()
            } else {
                val body = """[{"id":"n1","title":"Cobblemon Season 2","summary":"New frontier","category":"Update","publishedAtEpochSeconds":1750000000,"isPatchNote":true}]"""
                    .toByteArray(StandardCharsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
        }
        server.start()

        val cache = OfflinePlatformCache(tempDir.resolve("platform-cache.json"))
        val api = HttpCreatemonPlatformApi(
            baseUrl = "http://127.0.0.1:${server.address.port}",
            cache = cache,
            allowInsecureLocalUrl = true,
            maxRetries = 0,
        )

        try {
            val live = api.fetchNews()
            assertIs<ApiResult.Live<List<NewsArticleDto>>>(live)
            assertEquals("Cobblemon Season 2", live.data.single().title)

            // Simulate backend outage -> must degrade gracefully to local cached news
            serverOnline.set(false)
            val fallback = api.fetchNews()
            assertIs<ApiResult.CachedFallback<List<NewsArticleDto>>>(fallback)
            assertEquals("Cobblemon Season 2", fallback.data.single().title)
        } finally {
            api.close()
            server.stop(0)
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `unconfigured platform API returns NotConfigured without fabricating data`() = runTest {
        val tempDir = Files.createTempDirectory("createmon-api-noconf")
        val api = HttpCreatemonPlatformApi(baseUrl = null, cache = OfflinePlatformCache(tempDir.resolve("c.json")))
        try {
            assertIs<ApiResult.NotConfigured>(api.fetchServerStatus())
            assertIs<ApiResult.NotConfigured>(api.fetchNews())
        } finally {
            api.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `Modrinth hash resolver enriches manifest files with verified upstream URLs`() = runTest {
        val tempDir = Files.createTempDirectory("createmon-modrinth-test")
        val modBytes = "fake-cobblemon-jar-content".toByteArray(StandardCharsets.UTF_8)
        val modsDir = tempDir.resolve("mods")
        Files.createDirectories(modsDir)
        Files.write(modsDir.resolve("cobblemon.jar"), modBytes)

        val sha512 = MessageDigest.getInstance("SHA-512").digest(modBytes).joinToString("") { "%02x".format(it) }
        val sha256 = MessageDigest.getInstance("SHA-256").digest(modBytes).joinToString("") { "%02x".format(it) }

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v2/version_files") { ex ->
            val resp = """
                {
                  "$sha512": {
                    "id": "ver123",
                    "project_id": "MdwFAVRL",
                    "files": [
                      {
                        "url": "https://cdn.modrinth.com/data/MdwFAVRL/versions/ver123/cobblemon.jar",
                        "hashes": { "sha512": "$sha512" }
                      }
                    ]
                  }
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.start()

        val resolver = ModrinthHashResolver(apiBaseUrl = "http://127.0.0.1:${server.address.port}/v2")
        try {
            val manifest = ModpackManifest(
                id = "createmon-adventures",
                version = "1.0.0",
                publishedAtEpochSeconds = 1_750_000_000L,
                minecraftVersion = "1.21.1",
                loader = LoaderSpec(version = "21.1.266"),
                files = listOf(
                    ManifestFile(
                        path = "mods/cobblemon.jar",
                        size = modBytes.size.toLong(),
                        sha256 = sha256,
                        attribution = ModAttribution(
                            modId = "cobblemon",
                            rightsStatus = DistributionRightsStatus.UNKNOWN_REQUIRES_REVIEW,
                        ),
                    )
                ),
            )
            val summary = resolver.enrichManifestFromProfile(tempDir, manifest)
            assertEquals(1, summary.resolvedFromModrinthCount)
            assertEquals(0, summary.unresolvedRemainingCount)
            val file = summary.enrichedManifest.files.single()
            assertEquals(DistributionRightsStatus.UPSTREAM_PLATFORM_VERIFIED, file.attribution?.rightsStatus)
            assertTrue(file.sources.single().url.startsWith("https://cdn.modrinth.com/"))
        } finally {
            resolver.close()
            server.stop(0)
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `platform API refuses 302 redirects, spoofing local hostnames, and invalid UUIDs`() = runTest {
        val tempDir = Files.createTempDirectory("createmon-api-sec-test")
        val targetHit = AtomicBoolean(false)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        server.createContext("/v1/trainers/") { ex ->
            ex.responseHeaders.add("Location", "$base/steal-token")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/steal-token") { ex ->
            targetHit.set(true)
            ex.sendResponseHeaders(200, -1)
            ex.close()
        }
        server.start()

        val cache = OfflinePlatformCache(tempDir.resolve("cache.json"))
        try {
            // 1. Must NOT follow 302 redirects (protects Authorization bearer token)
            HttpCreatemonPlatformApi(baseUrl = base, cache = cache, allowInsecureLocalUrl = true, maxRetries = 0).use { api ->
                val res = api.fetchTrainerProfile(
                    minecraftUuid = "0123456789abcdef0123456789abcdef",
                    bearerToken = "sensitive-bearer-token",
                )
                assertIs<ApiResult.Offline>(res)
                assertEquals(false, targetHit.get(), "Platform API must never follow 302 redirects")

                // 2. Invalid UUID rejected before any HTTP request
                val badUuid = api.fetchTrainerProfile(minecraftUuid = "../../admin", bearerToken = null)
                assertIs<ApiResult.Offline>(badUuid)
            }

            // 3. Spoofed local hostname http://localhost.evil.com must be rejected even with allowInsecureLocalUrl=true
            HttpCreatemonPlatformApi(
                baseUrl = "http://localhost.evil.com",
                cache = cache,
                allowInsecureLocalUrl = true,
                maxRetries = 0,
            ).use { spoofApi ->
                assertIs<ApiResult.NotConfigured>(spoofApi.fetchNews())
            }
        } finally {
            server.stop(0)
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `Modrinth hash resolver blocks path traversal, wrong-file hash fallback, and untrusted URLs`() = runTest {
        val tempDir = Files.createTempDirectory("createmon-modrinth-sec-test")
        val modBytes = "secure-mod-bytes".toByteArray(StandardCharsets.UTF_8)
        val modsDir = tempDir.resolve("mods")
        Files.createDirectories(modsDir)
        Files.write(modsDir.resolve("safe.jar"), modBytes)

        val sha512 = MessageDigest.getInstance("SHA-512").digest(modBytes).joinToString("") { "%02x".format(it) }
        val sha256 = MessageDigest.getInstance("SHA-256").digest(modBytes).joinToString("") { "%02x".format(it) }
        val wrongSha512 = "0".repeat(128)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v2/version_files") { ex ->
            // Returns a file with a mismatched SHA-512 AND an untrusted URL
            val resp = """
                {
                  "$sha512": {
                    "id": "ver999",
                    "project_id": "EvilProj",
                    "files": [
                      {
                        "url": "https://cdn.modrinth.com/data/EvilProj/versions/ver999/wrong.jar",
                        "hashes": { "sha512": "$wrongSha512" }
                      },
                      {
                        "url": "https://untrusted.evil.example/payload.jar",
                        "hashes": { "sha512": "$sha512" }
                      }
                    ]
                  }
                }
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.start()

        val resolver = ModrinthHashResolver(apiBaseUrl = "http://127.0.0.1:${server.address.port}/v2")
        try {
            val manifest = ModpackManifest(
                id = "createmon-adventures",
                version = "1.0.0",
                publishedAtEpochSeconds = 1_750_000_000L,
                minecraftVersion = "1.21.1",
                loader = LoaderSpec(version = "21.1.266"),
                files = listOf(
                    ManifestFile(
                        path = "mods/../../escape.jar",
                        size = 10L,
                        sha256 = sha256,
                        attribution = ModAttribution(modId = "escape", rightsStatus = DistributionRightsStatus.UNKNOWN_REQUIRES_REVIEW),
                    ),
                    ManifestFile(
                        path = "mods/safe.jar",
                        size = modBytes.size.toLong(),
                        sha256 = sha256,
                        attribution = ModAttribution(modId = "safe", rightsStatus = DistributionRightsStatus.UNKNOWN_REQUIRES_REVIEW),
                    ),
                ),
            )
            val summary = resolver.enrichManifestFromProfile(tempDir, manifest)
            assertEquals(0, summary.resolvedFromModrinthCount, "Traversal, mismatched SHA-512, and untrusted URLs must never resolve")
            assertEquals(2, summary.unresolvedRemainingCount)
        } finally {
            resolver.close()
            server.stop(0)
            tempDir.toFile().deleteRecursively()
        }
    }
}
