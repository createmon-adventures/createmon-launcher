/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.network

import au.galaxynexus.createmon.api.EdgeProxyState
import au.galaxynexus.createmon.api.NetworkEndpointDto
import au.galaxynexus.createmon.core.model.EndpointSelectionMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.net.InetSocketAddress
import java.net.Socket
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

data class EndpointProbeResult(
    val endpoint: NetworkEndpointDto,
    val reachable: Boolean,
    val medianRttMs: Long?,
    val samplesMs: List<Long>,
    val packetLossPercent: Int,
    val errorReason: String? = null,
    val probedAtEpochSeconds: Long = Instant.now().epochSecond,
)

enum class RouteReason(val displayTitle: String) {
    DIRECT_HEALTHY("Direct Brisbane route healthy"),
    DIRECT_PREFERRED_MANUAL("Manual direct route selected"),
    DIRECT_DEGRADED_PROXY_RECOMMENDED("Direct route degraded — regional edge proxy recommended"),
    DIRECT_UNREACHABLE_PROXY_FALLBACK("Direct route unreachable — failing over to edge proxy"),
    DIRECT_UNREACHABLE_PROXY_WAKE_NEEDED("Direct route unreachable — regional proxy can be woken"),
    MANUAL_ENDPOINT_SELECTED("Manual endpoint selected"),
    GAME_SERVER_OFFLINE("Game server offline or in maintenance"),
    NO_ENDPOINTS_AVAILABLE("No network endpoints configured"),
    ALL_ROUTES_UNREACHABLE("All configured routes unreachable"),
}

data class RouteRecommendation(
    val selectedEndpoint: NetworkEndpointDto?,
    val reason: RouteReason,
    val summary: String,
    val directProbe: EndpointProbeResult?,
    val allProbes: List<EndpointProbeResult>,
    val requiresProxyActivation: Boolean = false,
)

fun interface TcpConnector {
    /**
     * Attempts a TCP connect to [host]:[port] with [timeoutMs].
     * Returns elapsed latency in milliseconds on success, or throws on failure.
     */
    fun connectAndMeasureMs(host: String, port: Int, timeoutMs: Int): Long
}

object SystemTcpConnector : TcpConnector {
    override fun connectAndMeasureMs(host: String, port: Int, timeoutMs: Int): Long {
        val startNanos = System.nanoTime()
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
        }
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
        return elapsedMs.coerceAtLeast(1L)
    }
}

/**
 * Non-blocking TCP latency prober and smart route selector for Createmon's Brisbane primary server
 * and regional AWS edge proxies.
 *
 * Explicitly distinguishes game-server downtime from direct-path reachability issues so edge
 * proxies are never spun up unnecessarily when the Brisbane game server is offline for maintenance.
 */
class NetworkRoutingEngine(
    private val tcpConnector: TcpConnector = SystemTcpConnector,
    private val sampleCount: Int = 3,
    private val connectTimeoutMs: Int = 2_500,
    private val cacheTtlSeconds: Long = 60L,
    private val directHighLatencyThresholdMs: Long = 180L,
    private val proxyImprovementMarginMs: Long = 35L,
    private val clockEpochSeconds: () -> Long = { Instant.now().epochSecond },
) {
    private val logger = LoggerFactory.getLogger(NetworkRoutingEngine::class.java)
    private val probeCache = ConcurrentHashMap<String, EndpointProbeResult>()

    suspend fun probeEndpoint(
        endpoint: NetworkEndpointDto,
        forceRefresh: Boolean = false,
    ): EndpointProbeResult {
        val now = clockEpochSeconds()
        if (endpoint.host.isBlank() || endpoint.host.any { it.isWhitespace() } || endpoint.port !in 1..65535) {
            return EndpointProbeResult(
                endpoint = endpoint,
                reachable = false,
                medianRttMs = null,
                samplesMs = emptyList(),
                packetLossPercent = 100,
                errorReason = "Invalid endpoint host or port",
                probedAtEpochSeconds = now,
            )
        }

        val cacheKey = "${endpoint.id}@${endpoint.host.lowercase()}:${endpoint.port}"
        if (!forceRefresh) {
            val cached = probeCache[cacheKey]
            if (cached != null && (now - cached.probedAtEpochSeconds) < cacheTtlSeconds) {
                return cached
            }
        }

        val samples = mutableListOf<Long>()
        var lastError: String? = null
        val attempts = sampleCount.coerceAtLeast(1)

        withContext(Dispatchers.IO) {
            repeat(attempts) {
                coroutineContext.ensureActive()
                try {
                    val rtt = tcpConnector.connectAndMeasureMs(endpoint.host, endpoint.port, connectTimeoutMs)
                    samples.add(rtt)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    lastError = e.message ?: e::class.simpleName ?: "Connection failed"
                }
            }
        }

        val sorted = samples.sorted()
        val median = if (sorted.isNotEmpty()) sorted[sorted.size / 2] else null
        val lost = attempts - samples.size
        val lossPct = ((lost * 100.0) / attempts).toInt().coerceIn(0, 100)

        val result = EndpointProbeResult(
            endpoint = endpoint,
            reachable = samples.isNotEmpty(),
            medianRttMs = median,
            samplesMs = samples,
            packetLossPercent = lossPct,
            errorReason = if (samples.isEmpty()) lastError else null,
            probedAtEpochSeconds = now,
        )
        if (probeCache.size >= MAX_CACHE_ENTRIES) {
            probeCache.entries.removeIf { (_, v) -> (now - v.probedAtEpochSeconds) >= cacheTtlSeconds }
        }
        probeCache[cacheKey] = result
        logger.debug(
            "Probed endpoint {} ({}:{}): reachable={}, median={}ms, loss={}%",
            endpoint.id,
            endpoint.host,
            endpoint.port,
            result.reachable,
            result.medianRttMs,
            result.packetLossPercent,
        )
        return result
    }

    suspend fun probeAll(
        endpoints: List<NetworkEndpointDto>,
        forceRefresh: Boolean = false,
    ): List<EndpointProbeResult> = coroutineScope {
        endpoints.map { endpoint ->
            async {
                if (endpoint.isAwsEdgeProxy && endpoint.proxyState == EdgeProxyState.OFFLINE) {
                    // Offline on-demand proxies are not expected to accept TCP connections until awakened.
                    EndpointProbeResult(
                        endpoint = endpoint,
                        reachable = false,
                        medianRttMs = null,
                        samplesMs = emptyList(),
                        packetLossPercent = 100,
                        errorReason = "Proxy is currently offline (on-demand)",
                        probedAtEpochSeconds = clockEpochSeconds(),
                    )
                } else {
                    probeEndpoint(endpoint, forceRefresh)
                }
            }
        }.awaitAll()
    }

    suspend fun recommendRoute(
        endpoints: List<NetworkEndpointDto>,
        mode: EndpointSelectionMode = EndpointSelectionMode.AUTOMATIC,
        manualEndpointId: String? = null,
        knownGameServerOnline: Boolean? = null,
        forceRefresh: Boolean = false,
    ): RouteRecommendation {
        if (endpoints.isEmpty()) {
            return RouteRecommendation(
                selectedEndpoint = null,
                reason = RouteReason.NO_ENDPOINTS_AVAILABLE,
                summary = "No server endpoints are configured yet.",
                directProbe = null,
                allProbes = emptyList(),
            )
        }

        // If the authoritative platform API confirms the Brisbane game server is offline/in maintenance,
        // skip unnecessary TCP probing and avoid triggering AWS edge proxy failovers.
        if (knownGameServerOnline == false) {
            return RouteRecommendation(
                selectedEndpoint = null,
                reason = RouteReason.GAME_SERVER_OFFLINE,
                summary = "The Createmon game server is currently offline or in maintenance. Edge proxy failover is paused.",
                directProbe = null,
                allProbes = emptyList(),
                requiresProxyActivation = false,
            )
        }

        val probes = probeAll(endpoints, forceRefresh)
        val directProbe = probes.firstOrNull { it.endpoint.isDirect }

        if (mode == EndpointSelectionMode.MANUAL && !manualEndpointId.isNullOrBlank()) {
            val manualProbe = probes.firstOrNull { it.endpoint.id == manualEndpointId }
            if (manualProbe != null) {
                val needsWake = manualProbe.endpoint.isAwsEdgeProxy &&
                    manualProbe.endpoint.proxyState == EdgeProxyState.OFFLINE
                val reason = if (manualProbe.endpoint.isDirect) {
                    RouteReason.DIRECT_PREFERRED_MANUAL
                } else {
                    RouteReason.MANUAL_ENDPOINT_SELECTED
                }
                val rttLabel = manualProbe.medianRttMs?.let { "${it} ms" } ?: manualProbe.errorReason ?: "not probed"
                return RouteRecommendation(
                    selectedEndpoint = manualProbe.endpoint,
                    reason = reason,
                    summary = "Manual route: ${manualProbe.endpoint.label} ($rttLabel).",
                    directProbe = directProbe,
                    allProbes = probes,
                    requiresProxyActivation = needsWake,
                )
            }
        }

        val healthyProxies = probes
            .filter { it.endpoint.isAwsEdgeProxy && it.reachable && it.medianRttMs != null }
            .sortedBy { it.medianRttMs }

        val bestHealthyProxy = healthyProxies.firstOrNull()

        if (directProbe != null && directProbe.reachable && directProbe.medianRttMs != null) {
            val directRtt = directProbe.medianRttMs
            val directDegraded = directRtt >= directHighLatencyThresholdMs || directProbe.packetLossPercent >= 34
            if (directDegraded && bestHealthyProxy != null && bestHealthyProxy.medianRttMs != null &&
                (directRtt - bestHealthyProxy.medianRttMs) >= proxyImprovementMarginMs
            ) {
                return RouteRecommendation(
                    selectedEndpoint = bestHealthyProxy.endpoint,
                    reason = RouteReason.DIRECT_DEGRADED_PROXY_RECOMMENDED,
                    summary = "Direct Brisbane route is elevated (${directRtt} ms, ${directProbe.packetLossPercent}% loss); " +
                        "${bestHealthyProxy.endpoint.label} offers ${bestHealthyProxy.medianRttMs} ms.",
                    directProbe = directProbe,
                    allProbes = probes,
                    requiresProxyActivation = false,
                )
            }

            return RouteRecommendation(
                selectedEndpoint = directProbe.endpoint,
                reason = RouteReason.DIRECT_HEALTHY,
                summary = "Direct Brisbane connection is healthy (${directRtt} ms median RTT).",
                directProbe = directProbe,
                allProbes = probes,
                requiresProxyActivation = false,
            )
        }

        // Direct route failed or is unavailable; prefer a healthy active proxy first.
        if (bestHealthyProxy != null) {
            return RouteRecommendation(
                selectedEndpoint = bestHealthyProxy.endpoint,
                reason = RouteReason.DIRECT_UNREACHABLE_PROXY_FALLBACK,
                summary = "Direct Brisbane route is unreachable; automatically routing via ${bestHealthyProxy.endpoint.label} (${bestHealthyProxy.medianRttMs} ms).",
                directProbe = directProbe,
                allProbes = probes,
                requiresProxyActivation = false,
            )
        }

        // Otherwise check if an on-demand regional AWS edge proxy can be requested via the Createmon API.
        val wakeableProxy = endpoints.firstOrNull {
            it.isAwsEdgeProxy && it.proxyState in setOf(
                EdgeProxyState.OFFLINE,
                EdgeProxyState.STARTING,
                EdgeProxyState.INITIALISING,
            )
        }
        if (wakeableProxy != null) {
            return RouteRecommendation(
                selectedEndpoint = wakeableProxy,
                reason = RouteReason.DIRECT_UNREACHABLE_PROXY_WAKE_NEEDED,
                summary = "Direct Brisbane route is unreachable. Requesting regional proxy ${wakeableProxy.label} via Createmon Platform API.",
                directProbe = directProbe,
                allProbes = probes,
                requiresProxyActivation = true,
            )
        }

        return RouteRecommendation(
            selectedEndpoint = null,
            reason = RouteReason.ALL_ROUTES_UNREACHABLE,
            summary = "Direct Brisbane route and all configured edge proxies are currently unreachable.",
            directProbe = directProbe,
            allProbes = probes,
            requiresProxyActivation = false,
        )
    }

    fun clearCache() {
        probeCache.clear()
    }

    companion object {
        private const val MAX_CACHE_ENTRIES: Int = 256
    }
}
