package au.galaxynexus.createmon.api

import au.galaxynexus.createmon.core.manifest.DistributionRightsStatus
import au.galaxynexus.createmon.core.manifest.DownloadSource
import au.galaxynexus.createmon.core.manifest.DownloadSourceType
import au.galaxynexus.createmon.core.manifest.ManifestFile
import au.galaxynexus.createmon.core.manifest.ModpackManifest
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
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
    private val httpClient: HttpClient = HttpClient(CIO) {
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

    suspend fun enrichManifestFromProfile(
        profileDir: Path,
        manifest: ModpackManifest,
    ): ModrinthResolutionSummary = withContext(Dispatchers.IO) {
        val pathBySha512 = mutableMapOf<String, String>()
        val sha512ByRelPath = mutableMapOf<String, String>()

        for (file in manifest.files) {
            if (file.attribution?.rightsStatus == DistributionRightsStatus.CREATEMON_OWNED) continue
            if (!file.path.startsWith("mods/")) continue
            val abs = profileDir.resolve(file.path)
            if (!Files.isRegularFile(abs)) continue
            val sha512 = sha512File(abs)
            pathBySha512[sha512] = file.path
            sha512ByRelPath[file.path] = sha512
        }

        val resolvedSources = mutableMapOf<String, DownloadSource>()

        // Batch in chunks of 100 to stay polite to Modrinth API limits
        for (chunk in pathBySha512.keys.chunked(100)) {
            val resp = httpClient.post("$apiBaseUrl/version_files") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.UserAgent, "CreatemonAdventuresLauncher/0.1.0 (https://galaxynexus.au)")
                setBody(json.encodeToString(HashLookupRequest(hashes = chunk, algorithm = "sha512")))
            }
            if (!resp.status.isSuccess()) {
                logger.warn("Modrinth batch hash lookup returned HTTP {}", resp.status.value)
                continue
            }

            val rootObj = json.parseToJsonElement(resp.bodyAsText()).jsonObject
            for ((hashKey, elem) in rootObj) {
                val versionObj = elem.jsonObject
                val projectId = versionObj["project_id"]?.jsonPrimitive?.contentOrNull
                val versionId = versionObj["id"]?.jsonPrimitive?.contentOrNull
                val filesArr = versionObj["files"]?.jsonArray.orEmpty()
                val matchedFile = filesArr.firstOrNull { f ->
                    f.jsonObject["hashes"]?.jsonObject?.get("sha512")?.jsonPrimitive?.contentOrNull
                        ?.equals(hashKey, ignoreCase = true) == true
                } ?: filesArr.firstOrNull()
                val url = matchedFile?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull ?: continue
                val relPath = pathBySha512[hashKey.lowercase()] ?: continue

                resolvedSources[relPath] = DownloadSource(
                    type = DownloadSourceType.MODRINTH,
                    url = url,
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
}
