/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.network

import au.galaxynexus.createmon.api.ApiResult
import au.galaxynexus.createmon.api.CreatemonPlatformApi
import au.galaxynexus.createmon.api.CommunityEventDto
import au.galaxynexus.createmon.api.EdgeProxyState
import au.galaxynexus.createmon.api.NetworkEndpointDto
import au.galaxynexus.createmon.api.NewsArticleDto
import au.galaxynexus.createmon.api.ProxyRouteRequestDto
import au.galaxynexus.createmon.api.ProxyRouteResponseDto
import au.galaxynexus.createmon.api.ServerStatusDto
import au.galaxynexus.createmon.api.TrainerProfileDto
import au.galaxynexus.createmon.core.manifest.SignedManifestEnvelope
import au.galaxynexus.createmon.core.model.EndpointSelectionMode
import au.galaxynexus.createmon.core.model.ReleaseChannel
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetworkRoutingTest {

    private val brisbaneDirect = NetworkEndpointDto(
        id = "brisbane-direct",
        label = "Brisbane Direct",
        region = "ap-southeast-2",
        host = "127.0.0.1",
        port = 25565,
        isDirect = true,
        isAwsEdgeProxy = false,
        proxyState = EdgeProxyState.READY,
    )

    private val sydneyProxy = NetworkEndpointDto(
        id = "aws-sydney-edge",
        label = "Sydney AWS Edge Proxy",
        region = "ap-southeast-2",
        host = "127.0.0.1",
        port = 25566,
        isDirect = false,
        isAwsEdgeProxy = true,
        proxyState = EdgeProxyState.READY,
    )

    private val singaporeOfflineProxy = NetworkEndpointDto(
        id = "aws-sg-edge",
        label = "Singapore AWS Edge Proxy",
        region = "ap-southeast-1",
        host = "127.0.0.1",
        port = 25567,
        isDirect = false,
        isAwsEdgeProxy = true,
        proxyState = EdgeProxyState.OFFLINE,
    )

    @Test
    fun `real TCP prober measures local ServerSocket and caches result within TTL`() = runTest {
        ServerSocket(0).use { serverSocket ->
            val endpoint = brisbaneDirect.copy(port = serverSocket.localPort)
            var now = 1_000L
            val engine = NetworkRoutingEngine(
                tcpConnector = SystemTcpConnector,
                sampleCount = 3,
                connectTimeoutMs = 1_500,
                cacheTtlSeconds = 60L,
                clockEpochSeconds = { now },
            )

            val first = engine.probeEndpoint(endpoint)
            assertTrue(first.reachable)
            assertNotNull(first.medianRttMs)
            assertEquals(3, first.samplesMs.size)
            assertEquals(0, first.packetLossPercent)

            now = 1_030L
            val cached = engine.probeEndpoint(endpoint)
            assertEquals(1_000L, cached.probedAtEpochSeconds)
        }
    }

    @Test
    fun `routing engine distinguishes game server offline from direct path failure`() = runTest {
        val engine = NetworkRoutingEngine(
            tcpConnector = { _, _, _ -> throw IOException("Connection refused") },
            sampleCount = 1,
        )

        val offlineRecommendation = engine.recommendRoute(
            endpoints = listOf(brisbaneDirect, singaporeOfflineProxy),
            knownGameServerOnline = false,
        )
        assertEquals(RouteReason.GAME_SERVER_OFFLINE, offlineRecommendation.reason)
        assertNull(offlineRecommendation.selectedEndpoint)
        assertFalse(offlineRecommendation.requiresProxyActivation)

        val wakeRecommendation = engine.recommendRoute(
            endpoints = listOf(brisbaneDirect, singaporeOfflineProxy),
            knownGameServerOnline = true,
            forceRefresh = true,
        )
        assertEquals(RouteReason.DIRECT_UNREACHABLE_PROXY_WAKE_NEEDED, wakeRecommendation.reason)
        assertEquals("aws-sg-edge", wakeRecommendation.selectedEndpoint?.id)
        assertTrue(wakeRecommendation.requiresProxyActivation)
    }

    @Test
    fun `routing engine prefers healthy direct route and fails over when direct is degraded or unreachable`() = runTest {
        val healthyEngine = NetworkRoutingEngine(
            tcpConnector = { _, port, _ ->
                if (port == 25565) 28L else 45L
            },
            sampleCount = 3,
        )
        val healthy = healthyEngine.recommendRoute(
            endpoints = listOf(brisbaneDirect, sydneyProxy),
            knownGameServerOnline = true,
        )
        assertEquals(RouteReason.DIRECT_HEALTHY, healthy.reason)
        assertEquals("brisbane-direct", healthy.selectedEndpoint?.id)

        val degradedEngine = NetworkRoutingEngine(
            tcpConnector = { _, port, _ ->
                if (port == 25565) 240L else 42L
            },
            sampleCount = 3,
        )
        val degraded = degradedEngine.recommendRoute(
            endpoints = listOf(brisbaneDirect, sydneyProxy),
            knownGameServerOnline = true,
        )
        assertEquals(RouteReason.DIRECT_DEGRADED_PROXY_RECOMMENDED, degraded.reason)
        assertEquals("aws-sydney-edge", degraded.selectedEndpoint?.id)

        val manual = degradedEngine.recommendRoute(
            endpoints = listOf(brisbaneDirect, sydneyProxy),
            mode = EndpointSelectionMode.MANUAL,
            manualEndpointId = "brisbane-direct",
            knownGameServerOnline = true,
        )
        assertEquals(RouteReason.DIRECT_PREFERRED_MANUAL, manual.reason)
        assertEquals("brisbane-direct", manual.selectedEndpoint?.id)
    }

    @Test
    fun `edge proxy orchestrator polls transitions from STARTING to READY via Createmon API`() = runTest {
        val states = ArrayDeque(
            listOf(
                ProxyRouteResponseDto(sydneyProxy.copy(proxyState = EdgeProxyState.STARTING), EdgeProxyState.STARTING, "Provisioning proxy", 20),
                ProxyRouteResponseDto(sydneyProxy.copy(proxyState = EdgeProxyState.INITIALISING), EdgeProxyState.INITIALISING, "Warming tunnel", 8),
                ProxyRouteResponseDto(sydneyProxy.copy(proxyState = EdgeProxyState.READY), EdgeProxyState.READY, "Edge proxy ready", 0),
            ),
        )

        val fakeApi = object : CreatemonPlatformApi {
            override val isConfigured: Boolean = true
            override val isSimulatedDevData: Boolean = false
            override suspend fun fetchServerStatus(): ApiResult<ServerStatusDto> = ApiResult.NotConfigured
            override suspend fun fetchNews(): ApiResult<List<NewsArticleDto>> = ApiResult.NotConfigured
            override suspend fun fetchEvents(): ApiResult<List<CommunityEventDto>> = ApiResult.NotConfigured
            override suspend fun fetchNetworkEndpoints(): ApiResult<List<NetworkEndpointDto>> = ApiResult.NotConfigured
            override suspend fun fetchTrainerProfile(minecraftUuid: String, bearerToken: String?): ApiResult<TrainerProfileDto> = ApiResult.NotConfigured
            override suspend fun fetchLatestSignedManifest(channel: ReleaseChannel): ApiResult<SignedManifestEnvelope> = ApiResult.NotConfigured
            override suspend fun requestEdgeProxyRoute(request: ProxyRouteRequestDto, bearerToken: String): ApiResult<ProxyRouteResponseDto> {
                return ApiResult.Live(states.removeFirst())
            }
            override fun close() = Unit
        }

        val orchestrator = EdgeProxyOrchestrator(
            platformApi = fakeApi,
            pollIntervalMs = 1L,
            maxPollAttempts = 5,
        )

        val finalState = orchestrator.requestEdgeProxy(
            minecraftUuid = "00000000-0000-0000-0000-000000000001",
            bearerToken = "test-session-token",
            preferredRegion = "ap-southeast-2",
        )

        assertEquals(EdgeProxyState.READY, finalState.state)
        assertEquals("aws-sydney-edge", finalState.endpoint?.id)
        assertEquals(EdgeProxyState.READY, orchestrator.sessionState.value.state)
    }

    @Test
    fun `routing engine rejects invalid hosts and ports without dialing`() = runTest {
        var dialAttempts = 0
        val engine = NetworkRoutingEngine(
            tcpConnector = { _, _, _ ->
                dialAttempts++
                10L
            },
            sampleCount = 2,
        )

        val invalidPort = engine.probeEndpoint(brisbaneDirect.copy(port = 0))
        assertFalse(invalidPort.reachable)
        assertEquals(100, invalidPort.packetLossPercent)

        val overflowPort = engine.probeEndpoint(brisbaneDirect.copy(port = 70_000))
        assertFalse(overflowPort.reachable)

        val blankHost = engine.probeEndpoint(brisbaneDirect.copy(host = "   "))
        assertFalse(blankHost.reachable)

        assertEquals(0, dialAttempts, "Invalid endpoint host/port should never invoke TCP connector")
    }

    @Test
    fun `routing engine handles connection timeouts and respects retry bounds`() = runTest {
        var attempts = 0
        val engine = NetworkRoutingEngine(
            tcpConnector = { _, _, _ ->
                attempts++
                throw java.net.SocketTimeoutException("connect timed out")
            },
            sampleCount = 2,
        )

        val result = engine.probeEndpoint(brisbaneDirect)
        assertFalse(result.reachable)
        assertEquals(100, result.packetLossPercent)
        assertEquals(2, attempts, "Prober should strictly bound attempts to sampleCount")
        assertTrue(result.errorReason?.contains("timed out", ignoreCase = true) == true)
    }

    @Test
    fun `discord presence adapter respects privacy toggle, validates app id, and reports NotConfigured when unset`() = runTest {
        assertEquals("1574893413541613799", DiscordPresenceAdapter.DEFAULT_APPLICATION_ID)
        DiscordPresenceAdapter(applicationId = null).use { adapter ->
            adapter.updatePresence(enabled = false, details = "In Launcher", state = "Idle")
            assertEquals(DiscordPresenceStatus.DisabledByUser, adapter.status.value)

            adapter.updatePresence(enabled = true, details = "In Launcher", state = "Idle")
            assertEquals(DiscordPresenceStatus.NotConfigured, adapter.status.value)
        }

        DiscordPresenceAdapter(applicationId = "not-a-snowflake").use { adapter ->
            adapter.updatePresence(enabled = true, details = "In Launcher", state = "Idle")
            assertEquals(DiscordPresenceStatus.NotConfigured, adapter.status.value)
        }
    }

    @Test
    fun `routing engine skips TCP probes when server is known offline and separates cache by host and port`() = runTest {
        var dialCount = 0
        val engine = NetworkRoutingEngine(
            tcpConnector = { _, port, _ ->
                dialCount++
                port.toLong() % 100L
            },
            sampleCount = 1,
        )

        val offline = engine.recommendRoute(
            endpoints = listOf(brisbaneDirect, sydneyProxy),
            knownGameServerOnline = false,
        )
        assertEquals(RouteReason.GAME_SERVER_OFFLINE, offline.reason)
        assertEquals(0, dialCount, "No TCP probes should run when game server is known offline")

        // Same endpoint ID with different ports must not collide in probeCache
        val probeA = engine.probeEndpoint(brisbaneDirect.copy(port = 25565))
        val probeB = engine.probeEndpoint(brisbaneDirect.copy(port = 25575))
        assertEquals(2, dialCount, "Different host:port with same endpoint id must use separate cache entries")
        assertEquals(65L, probeA.medianRttMs)
        assertEquals(75L, probeB.medianRttMs)
    }

    @Test
    fun `edge proxy orchestrator rejects invalid UUID and blank bearer token without calling API`() = runTest {
        var apiCalls = 0
        val fakeApi = object : CreatemonPlatformApi {
            override val isConfigured: Boolean = true
            override val isSimulatedDevData: Boolean = false
            override suspend fun fetchServerStatus(): ApiResult<ServerStatusDto> = ApiResult.NotConfigured
            override suspend fun fetchNews(): ApiResult<List<NewsArticleDto>> = ApiResult.NotConfigured
            override suspend fun fetchEvents(): ApiResult<List<CommunityEventDto>> = ApiResult.NotConfigured
            override suspend fun fetchNetworkEndpoints(): ApiResult<List<NetworkEndpointDto>> = ApiResult.NotConfigured
            override suspend fun fetchTrainerProfile(minecraftUuid: String, bearerToken: String?): ApiResult<TrainerProfileDto> = ApiResult.NotConfigured
            override suspend fun fetchLatestSignedManifest(channel: ReleaseChannel): ApiResult<SignedManifestEnvelope> = ApiResult.NotConfigured
            override suspend fun requestEdgeProxyRoute(request: ProxyRouteRequestDto, bearerToken: String): ApiResult<ProxyRouteResponseDto> {
                apiCalls++
                return ApiResult.NotConfigured
            }
            override fun close() = Unit
        }
        val orchestrator = EdgeProxyOrchestrator(platformApi = fakeApi, pollIntervalMs = 1L, maxPollAttempts = 1)

        val badUuid = orchestrator.requestEdgeProxy(minecraftUuid = "not-a-uuid", bearerToken = "valid-token")
        assertEquals(EdgeProxyState.UNAVAILABLE, badUuid.state)

        val blankToken = orchestrator.requestEdgeProxy(
            minecraftUuid = "00000000-0000-0000-0000-000000000001",
            bearerToken = "   ",
        )
        assertEquals(EdgeProxyState.UNAVAILABLE, blankToken.state)
        assertEquals(0, apiCalls, "Invalid UUID or blank token must never call platform API")
    }
}
