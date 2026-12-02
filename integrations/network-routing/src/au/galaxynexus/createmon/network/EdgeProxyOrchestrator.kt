/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.network

import au.galaxynexus.createmon.api.ApiResult
import au.galaxynexus.createmon.api.CreatemonPlatformApi
import au.galaxynexus.createmon.api.EdgeProxyState
import au.galaxynexus.createmon.api.NetworkEndpointDto
import au.galaxynexus.createmon.api.ProxyRouteRequestDto
import au.galaxynexus.createmon.core.security.LogRedactor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.time.Instant

data class EdgeProxySessionState(
    val state: EdgeProxyState = EdgeProxyState.OFFLINE,
    val endpoint: NetworkEndpointDto? = null,
    val statusMessage: String = "Edge proxy idle",
    val estimatedReadySeconds: Int? = null,
    val updatedAtEpochSeconds: Long = Instant.now().epochSecond,
)

/**
 * Client-side state machine for Createmon's on-demand AWS edge proxies.
 *
 * Security boundary: This class NEVER holds AWS credentials or invokes AWS APIs directly.
 * All proxy lifecycle orchestration is delegated to the authenticated Createmon Platform API.
 */
class EdgeProxyOrchestrator(
    private val platformApi: CreatemonPlatformApi,
    private val pollIntervalMs: Long = 2_000L,
    private val maxPollAttempts: Int = 15,
) {
    private val logger = LoggerFactory.getLogger(EdgeProxyOrchestrator::class.java)
    private val orchestrationMutex = Mutex()
    private val _sessionState = MutableStateFlow(EdgeProxySessionState())
    val sessionState: StateFlow<EdgeProxySessionState> = _sessionState.asStateFlow()

    suspend fun requestEdgeProxy(
        minecraftUuid: String,
        bearerToken: String,
        preferredRegion: String? = null,
    ): EdgeProxySessionState = orchestrationMutex.withLock {
        if (!UUID_REGEX.matches(minecraftUuid) || bearerToken.isBlank()) {
            val invalid = EdgeProxySessionState(
                state = EdgeProxyState.UNAVAILABLE,
                statusMessage = "A valid authenticated Minecraft account is required to request an edge proxy.",
            )
            _sessionState.value = invalid
            return@withLock invalid
        }

        if (!platformApi.isConfigured) {
            val unavailable = EdgeProxySessionState(
                state = EdgeProxyState.UNAVAILABLE,
                statusMessage = "Createmon Platform API is not configured; cannot request an on-demand edge proxy.",
            )
            _sessionState.value = unavailable
            return@withLock unavailable
        }

        val request = ProxyRouteRequestDto(
            preferredRegion = preferredRegion,
            minecraftUuid = minecraftUuid,
        )

        repeat(maxPollAttempts.coerceAtLeast(1)) { attempt ->
            when (val response = platformApi.requestEdgeProxyRoute(request, bearerToken)) {
                is ApiResult.Live -> {
                    val data = response.data
                    val safeStatusMessage = LogRedactor.redact(data.statusMessage)
                    val updated = EdgeProxySessionState(
                        state = data.state,
                        endpoint = data.endpoint,
                        statusMessage = safeStatusMessage,
                        estimatedReadySeconds = data.estimatedReadySeconds,
                        updatedAtEpochSeconds = Instant.now().epochSecond,
                    )
                    _sessionState.value = updated
                    logger.info(
                        "Edge proxy state transition -> {} ({}): {}",
                        data.state,
                        data.endpoint.id,
                        safeStatusMessage,
                    )

                    if (data.state in setOf(
                            EdgeProxyState.READY,
                            EdgeProxyState.ACTIVE,
                            EdgeProxyState.UNAVAILABLE,
                            EdgeProxyState.DRAINING,
                        )
                    ) {
                        return@withLock updated
                    }
                }

                is ApiResult.Offline -> {
                    val safeReason = LogRedactor.redact(response.reason)
                    val failed = EdgeProxySessionState(
                        state = EdgeProxyState.UNAVAILABLE,
                        statusMessage = "Unable to reach proxy orchestrator: $safeReason",
                    )
                    _sessionState.value = failed
                    return@withLock failed
                }

                is ApiResult.NotConfigured -> {
                    val unconfigured = EdgeProxySessionState(
                        state = EdgeProxyState.UNAVAILABLE,
                        statusMessage = "Proxy orchestration API is not configured.",
                    )
                    _sessionState.value = unconfigured
                    return@withLock unconfigured
                }

                is ApiResult.CachedFallback -> {
                    val stale = EdgeProxySessionState(
                        state = EdgeProxyState.UNAVAILABLE,
                        statusMessage = "Live orchestration response required; cached fallback cannot start proxies.",
                    )
                    _sessionState.value = stale
                    return@withLock stale
                }
            }

            if (attempt < maxPollAttempts - 1) {
                delay(pollIntervalMs)
            }
        }

        val timedOut = _sessionState.value.copy(
            state = EdgeProxyState.UNAVAILABLE,
            statusMessage = "Timed out waiting for regional edge proxy to become ready.",
            updatedAtEpochSeconds = Instant.now().epochSecond,
        )
        _sessionState.value = timedOut
        return@withLock timedOut
    }

    fun reset() {
        _sessionState.value = EdgeProxySessionState()
    }

    companion object {
        private val UUID_REGEX = Regex(
            "^[0-9a-fA-F]{32}$|^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
        )
    }
}
