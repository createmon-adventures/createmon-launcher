/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.api

import au.galaxynexus.createmon.core.manifest.DistributionRightsStatus
import au.galaxynexus.createmon.core.manifest.DownloadSource
import au.galaxynexus.createmon.core.manifest.DownloadSourceType
import au.galaxynexus.createmon.core.manifest.ManifestFile
import au.galaxynexus.createmon.core.manifest.ModpackManifest
import au.galaxynexus.createmon.core.model.LauncherBuildInfo
import au.galaxynexus.createmon.core.security.LogRedactor
import au.galaxynexus.createmon.distribution.download.DownloadOriginPolicy
import au.galaxynexus.createmon.distribution.security.SafePaths
import au.galaxynexus.createmon.distribution.security.UnsafePathException
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

data class ModrinthResolutionSummary(
    val enrichedManifest: ModpackManifest,
    val resolvedFromModrinthCount: Int,
    val unresolvedRemainingCount: Int,
)

/**
 * Resolves local mod JAR SHA-512 hashes against Modrinth's official `/v2/version_files` API
 * to attach official Modrinth download URLs and project/version IDs without redistributing
 * third-party mods through Createmon infrastructure.
 */
class ModrinthHashResolver(
    private val apiBaseUrl: String = "https://api.modrinth.com/v2",
    private val originPolicy: DownloadOriginPolicy = DownloadOriginPolicy(),
    private val httpClient: HttpClient = HttpClient(CIO) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 12_000
            socketTimeoutMillis = 25_000
            requestTimeoutMillis = 30_000
        }
    },
    private val ownsClient: Boolean = true,
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(ModrinthHashResolver::class.java)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class HashLookupRequest(
        val hashes: List<String>,
        val algorithm: String = "sha512",
    )

    private fun validateApiBaseUrl(): String {
        val trimmed = apiBaseUrl.trim().trimEnd('/')
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
        if (scheme == "https" || (scheme == "http" && isLoopback)) {
            return trimmed
        }
        throw SecurityException("Rejected non-HTTPS Modrinth API base URL: ${LogRedactor.redact(trimmed)}")
    }

    suspend fun enrichManifestFromProfile(
        profileDir: Path,
        manifest: ModpackManifest,
    ): ModrinthResolutionSummary = withContext(Dispatchers.IO) {
        val safeApiBase = validateApiBaseUrl()
        val pathBySha512 = mutableMapOf<String, String>()

        for (file in manifest.files) {
            if (file.attribution?.rightsStatus == DistributionRightsStatus.CREATEMON_OWNED) continue
            if (!file.path.startsWith("mods/")) continue
            val abs = try {
                SafePaths.resolveWithinRoot(profileDir, file.path)
            } catch (e: UnsafePathException) {
                logger.warn("Skipped unsafe manifest path during Modrinth resolution: {}", file.path)
                continue
            }
            if (!Files.isRegularFile(abs)) continue
            val sha512 = sha512File(abs)
            pathBySha512[sha512] = file.path
        }

        val resolvedSources = mutableMapOf<String, DownloadSource>()

        // Batch in chunks of 100 to stay polite to Modrinth API limits
        for (chunk in pathBySha512.keys.chunked(100)) {
            val responseText = try {
                val resp = httpClient.post("$safeApiBase/version_files") {
                    contentType(ContentType.Application.Json)
                    header(
                        HttpHeaders.UserAgent,
                        "CreatemonAdventuresLauncher/${LauncherBuildInfo.LAUNCHER_VERSION} (${LauncherBuildInfo.SOURCE_REPOSITORY_URL})",
                    )
                    setBody(json.encodeToString(HashLookupRequest(hashes = chunk, algorithm = "sha512")))
                }
                if (!resp.status.isSuccess()) {
                    logger.warn("Modrinth batch hash lookup returned HTTP {}", resp.status.value)
                    continue
                }
                readBoundedText(resp.bodyAsChannel(), MAX_RESPONSE_BYTES)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                logger.warn(
                    "Modrinth batch hash lookup failed: {}",
                    LogRedactor.redact(e.message ?: e::class.simpleName.orEmpty()),
                )
                continue
            }

            val rootObj = runCatching { json.parseToJsonElement(responseText).jsonObject }.getOrNull() ?: continue
            for ((hashKey, elem) in rootObj) {
                val versionObj = runCatching { elem.jsonObject }.getOrNull() ?: continue
                val projectId = versionObj["project_id"]?.jsonPrimitive?.contentOrNull
                val versionId = versionObj["id"]?.jsonPrimitive?.contentOrNull
                val filesArr = versionObj["files"]?.jsonArray.orEmpty()
                // Strict exact SHA-512 match only — never fall back to an unrelated file in the version
                val matchedFile = filesArr.firstOrNull { f ->
                    f.jsonObject["hashes"]?.jsonObject?.get("sha512")?.jsonPrimitive?.contentOrNull
                        ?.equals(hashKey, ignoreCase = true) == true
                } ?: continue
                val url = matchedFile.jsonObject["url"]?.jsonPrimitive?.contentOrNull ?: continue
                val validatedUrl = runCatching { originPolicy.validateUrl(url).toString() }.getOrElse {
                    logger.warn("Rejected unapproved Modrinth download URL for hash {}", hashKey.take(12))
                    continue
                }
                val relPath = pathBySha512[hashKey.lowercase()] ?: continue

                resolvedSources[relPath] = DownloadSource(
                    type = DownloadSourceType.MODRINTH,
                    url = validatedUrl,
                    projectId = projectId,
                    versionId = versionId,
                )
            }
        }

        var resolvedCount = 0
        var unresolvedCount = 0

        val updatedFiles = manifest.files.map { file: ManifestFile ->
            val modrinthSource = resolvedSources[file.path]
            if (modrinthSource != null) {
                resolvedCount++
                file.copy(
                    sources = (listOf(modrinthSource) + file.sources).distinctBy { it.url },
                    attribution = file.attribution?.copy(
                        rightsStatus = DistributionRightsStatus.UPSTREAM_PLATFORM_VERIFIED
                    ),
                )
            } else {
                if (file.attribution?.rightsStatus == DistributionRightsStatus.UNKNOWN_REQUIRES_REVIEW) {
                    unresolvedCount++
                }
                file
            }
        }

        ModrinthResolutionSummary(
            enrichedManifest = manifest.copy(files = updatedFiles),
            resolvedFromModrinthCount = resolvedCount,
            unresolvedRemainingCount = unresolvedCount,
        )
    }

    private suspend fun readBoundedText(channel: io.ktor.utils.io.ByteReadChannel, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (!channel.isClosedForRead) {
            val read = channel.readAvailable(buf, 0, buf.size)
            if (read <= 0) continue
            total += read
            if (total > maxBytes) {
                throw IOException("Modrinth response exceeded maximum allowed size ($maxBytes bytes)")
            }
            out.write(buf, 0, read)
        }
        return out.toString(StandardCharsets.UTF_8)
    }

    private fun sha512File(path: Path): String {
        val md = MessageDigest.getInstance("SHA-512")
        val buf = ByteArray(64 * 1024)
        Files.newInputStream(path).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    override fun close() {
        if (ownsClient) httpClient.close()
    }

    companion object {
        private const val MAX_RESPONSE_BYTES: Int = 4 * 1024 * 1024 // 4 MiB
    }
}
