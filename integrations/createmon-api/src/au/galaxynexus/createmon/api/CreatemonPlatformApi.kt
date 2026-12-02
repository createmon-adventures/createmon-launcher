package au.galaxynexus.createmon.api

import au.galaxynexus.createmon.core.manifest.SignedManifestEnvelope
import au.galaxynexus.createmon.core.model.ReleaseChannel
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant

interface CreatemonPlatformApi : AutoCloseable {
    val isConfigured: Boolean
    val isSimulatedDevData: Boolean

    suspend fun fetchServerStatus(): ApiResult<ServerStatusDto>
    suspend fun fetchNews(): ApiResult<List<NewsArticleDto>>
    suspend fun fetchEvents(): ApiResult<List<CommunityEventDto>>
    suspend fun fetchNetworkEndpoints(): ApiResult<List<NetworkEndpointDto>>
    suspend fun fetchTrainerProfile(minecraftUuid: String, bearerToken: String? = null): ApiResult<TrainerProfileDto>
    suspend fun fetchLatestSignedManifest(channel: ReleaseChannel): ApiResult<SignedManifestEnvelope>
    suspend fun requestEdgeProxyRoute(request: ProxyRouteRequestDto, bearerToken: String): ApiResult<ProxyRouteResponseDto>
}

class OfflinePlatformCache(
    private val cacheFile: Path,
) {
    private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true }

    fun read(): CachedPlatformSnapshot? {
        if (!Files.isRegularFile(cacheFile)) return null
        return runCatching {
            json.decodeFromString<CachedPlatformSnapshot>(Files.readString(cacheFile, StandardCharsets.UTF_8))
        }.getOrNull()
    }

    fun update(transform: (CachedPlatformSnapshot) -> CachedPlatformSnapshot) {
        val current = read() ?: CachedPlatformSnapshot(cachedAtEpochSeconds = Instant.now().epochSecond)
        val updated = transform(current).copy(cachedAtEpochSeconds = Instant.now().epochSecond)
        Files.createDirectories(cacheFile.parent)
        val tmp = cacheFile.parent.resolve("${cacheFile.fileName}.tmp")
        Files.writeString(tmp, json.encodeToString(updated), StandardCharsets.UTF_8)
        try {
            Files.move(tmp, cacheFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, cacheFile, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

/**
 * Production HTTP client for the Createmon Platform API with HTTPS enforcement,
 * bounded retries, and automatic offline fallback to [OfflinePlatformCache].
 * When [baseUrl] is null/blank, returns [ApiResult.NotConfigured] without making requests.
 */
class HttpCreatemonPlatformApi(
    private val baseUrl: String? = System.getenv("CREATEMON_API_BASE_URL")?.takeIf { it.isNotBlank() },
    private val cache: OfflinePlatformCache,
    private val allowInsecureLocalUrl: Boolean = false,
    private val maxRetries: Int = 2,
    private val httpClient: HttpClient = createDefaultHttpClient(),
    private val ownsClient: Boolean = true,
) : CreatemonPlatformApi {
    private val logger = LoggerFactory.getLogger(HttpCreatemonPlatformApi::class.java)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override val isConfigured: Boolean
        get() = !validatedBaseUrl().isNullOrBlank()

    override val isSimulatedDevData: Boolean = false

    private fun validatedBaseUrl(): String? {
        val raw = baseUrl?.trim()?.trimEnd('/') ?: return null
        if (raw.isBlank()) return null
        val isHttps = raw.startsWith("https://", ignoreCase = true)
        val isLocal = allowInsecureLocalUrl &&
            (raw.startsWith("http://127.0.0.1", ignoreCase = true) || raw.startsWith("http://localhost", ignoreCase = true))
        if (!isHttps && !isLocal) {
            logger.error("Rejected non-HTTPS Createmon Platform API URL: {}", raw)
            return null
        }
        return raw
    }

    override suspend fun fetchServerStatus(): ApiResult<ServerStatusDto> =
        getWithCache(
            path = "/v1/servers/status",
            decode = { json.decodeFromString<ServerStatusDto>(it) },
            onLive = { data -> cache.update { it.copy(serverStatus = data) } },
            fallback = { it.serverStatus },
        )

    override suspend fun fetchNews(): ApiResult<List<NewsArticleDto>> =
        getWithCache(
            path = "/v1/news",
            decode = { json.decodeFromString<List<NewsArticleDto>>(it) },
            onLive = { data -> cache.update { it.copy(news = data) } },
            fallback = { it.news.takeIf { list -> list.isNotEmpty() } },
        )

    override suspend fun fetchEvents(): ApiResult<List<CommunityEventDto>> =
        getWithCache(
            path = "/v1/events",
            decode = { json.decodeFromString<List<CommunityEventDto>>(it) },
            onLive = { data -> cache.update { it.copy(events = data) } },
            fallback = { it.events.takeIf { list -> list.isNotEmpty() } },
        )

    override suspend fun fetchNetworkEndpoints(): ApiResult<List<NetworkEndpointDto>> =
        getWithCache(
            path = "/v1/network/endpoints",
            decode = { json.decodeFromString<List<NetworkEndpointDto>>(it) },
            onLive = { data -> cache.update { it.copy(endpoints = data) } },
            fallback = { it.endpoints.takeIf { list -> list.isNotEmpty() } },
        )

    override suspend fun fetchTrainerProfile(minecraftUuid: String, bearerToken: String?): ApiResult<TrainerProfileDto> {
        val base = validatedBaseUrl() ?: return ApiResult.NotConfigured
        return executeJsonGet("$base/v1/trainers/$minecraftUuid", bearerToken) {
            json.decodeFromString<TrainerProfileDto>(it)
        }
    }

    override suspend fun fetchLatestSignedManifest(channel: ReleaseChannel): ApiResult<SignedManifestEnvelope> {
        val base = validatedBaseUrl() ?: return ApiResult.NotConfigured
        return executeJsonGet("$base/v1/manifests/${channel.id}/latest", bearerToken = null) {
            json.decodeFromString<SignedManifestEnvelope>(it)
        }
    }

    override suspend fun requestEdgeProxyRoute(
        request: ProxyRouteRequestDto,
        bearerToken: String,
    ): ApiResult<ProxyRouteResponseDto> {
        val base = validatedBaseUrl() ?: return ApiResult.NotConfigured
        return withContext(Dispatchers.IO) {
            try {
                val resp = httpClient.post("$base/v1/network/proxy/request") {
                    contentType(ContentType.Application.Json)
                    header(HttpHeaders.Authorization, "Bearer $bearerToken")
                    setBody(json.encodeToString(request))
                }
                if (!resp.status.isSuccess()) {
                    ApiResult.Offline("Proxy orchestration API returned HTTP ${resp.status.value}")
                } else {
                    ApiResult.Live(json.decodeFromString<ProxyRouteResponseDto>(resp.bodyAsText()))
                }
            } catch (e: Exception) {
                ApiResult.Offline(e.message ?: "Unable to reach proxy orchestration API")
            }
        }
    }

    private suspend fun <T> getWithCache(
        path: String,
        decode: (String) -> T,
        onLive: (T) -> Unit,
        fallback: (CachedPlatformSnapshot) -> T?,
    ): ApiResult<T> {
        val base = validatedBaseUrl() ?: return ApiResult.NotConfigured
        return when (val live = executeJsonGet("$base$path", bearerToken = null, decode = decode)) {
            is ApiResult.Live -> {
                withContext(Dispatchers.IO) { runCatching { onLive(live.data) } }
                live
            }

            is ApiResult.Offline -> {
                val snap = withContext(Dispatchers.IO) { cache.read() }
                val cached = snap?.let(fallback)
                if (cached != null) {
                    ApiResult.CachedFallback(cached, snap.cachedAtEpochSeconds, live.reason)
                } else {
                    live
                }
            }

            else -> live
        }
    }

    private suspend fun <T> executeJsonGet(
        url: String,
        bearerToken: String?,
        decode: (String) -> T,
    ): ApiResult<T> = withContext(Dispatchers.IO) {
        var lastError: String = "Unreachable"
        for (attempt in 0..maxRetries) {
            try {
                val resp = httpClient.get(url) {
                    if (!bearerToken.isNullOrBlank()) {
                        header(HttpHeaders.Authorization, "Bearer $bearerToken")
                    }
                }
                if (!resp.status.isSuccess()) {
                    throw IOException("HTTP ${resp.status.value}")
                }
                return@withContext ApiResult.Live(decode(resp.bodyAsText()))
            } catch (e: Exception) {
                lastError = e.message ?: "Network error"
                if (attempt < maxRetries) {
                    delay(200L * (attempt + 1))
                }
            }
        }
        ApiResult.Offline(lastError)
    }

    override fun close() {
        if (ownsClient) httpClient.close()
    }

    companion object {
        fun createDefaultHttpClient(): HttpClient = HttpClient(CIO) {
            install(HttpTimeout) {
                connectTimeoutMillis = 8_000
                socketTimeoutMillis = 12_000
                requestTimeoutMillis = 15_000
            }
        }
    }
}
