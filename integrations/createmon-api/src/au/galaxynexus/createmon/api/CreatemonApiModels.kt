/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.api

import au.galaxynexus.createmon.core.model.TrainerRank
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class EdgeProxyState(val displayName: String) {
    @SerialName("offline")
    OFFLINE("Offline"),

    @SerialName("starting")
    STARTING("Starting"),

    @SerialName("initialising")
    INITIALISING("Initialising"),

    @SerialName("ready")
    READY("Ready"),

    @SerialName("active")
    ACTIVE("Active"),

    @SerialName("draining")
    DRAINING("Draining"),

    @SerialName("unavailable")
    UNAVAILABLE("Unavailable"),
}

@Serializable
data class MaintenanceNoticeDto(
    val id: String,
    val title: String,
    val message: String,
    val startsAtEpochSeconds: Long? = null,
    val endsAtEpochSeconds: Long? = null,
)

@Serializable
data class ServerStatusDto(
    val serverId: String = "createmon-brisbane-main",
    val name: String = "Createmon Adventures",
    val online: Boolean,
    val onlineTrainers: Int,
    val maxTrainers: Int,
    val minecraftVersion: String,
    val compatibleModpackVersion: String,
    val motd: String = "",
    val maintenance: MaintenanceNoticeDto? = null,
    val updatedAtEpochSeconds: Long,
)

@Serializable
data class NewsArticleDto(
    val id: String,
    val title: String,
    val summary: String,
    val category: String = "Announcement",
    val publishedAtEpochSeconds: Long,
    val url: String? = null,
    val isPatchNote: Boolean = false,
)

@Serializable
data class CommunityEventDto(
    val id: String,
    val title: String,
    val description: String,
    val startsAtEpochSeconds: Long,
    val endsAtEpochSeconds: Long? = null,
)

@Serializable
data class TrainerProfileDto(
    val minecraftUuid: String,
    val username: String,
    val rank: TrainerRank,
    val totalPlaytimeMinutes: Long,
    val nextRank: TrainerRank? = null,
    val nextRankProgressFraction: Float? = null, // Server-authoritative; never invented client-side
    val pokedexDiscovered: Int = 0,
    val discordLinked: Boolean = false,
    val partySpecies: List<String> = emptyList(),
    val milestones: List<String> = emptyList(),
)

@Serializable
data class NetworkEndpointDto(
    val id: String,
    val label: String,
    val region: String,
    val host: String,
    val port: Int = 25565,
    val isDirect: Boolean = false,
    val isAwsEdgeProxy: Boolean = false,
    val proxyState: EdgeProxyState = EdgeProxyState.READY,
)

@Serializable
data class ProxyRouteRequestDto(
    val preferredRegion: String? = null,
    val minecraftUuid: String,
)

@Serializable
data class ProxyRouteResponseDto(
    val endpoint: NetworkEndpointDto,
    val state: EdgeProxyState,
    val statusMessage: String,
    val estimatedReadySeconds: Int? = null,
)

@Serializable
data class CachedPlatformSnapshot(
    val cachedAtEpochSeconds: Long,
    val serverStatus: ServerStatusDto? = null,
    val news: List<NewsArticleDto> = emptyList(),
    val events: List<CommunityEventDto> = emptyList(),
    val endpoints: List<NetworkEndpointDto> = emptyList(),
)

sealed interface ApiResult<out T> {
    data class Live<T>(val data: T) : ApiResult<T>
    data class CachedFallback<T>(val data: T, val cachedAtEpochSeconds: Long, val reason: String) : ApiResult<T>
    data class Offline(val reason: String) : ApiResult<Nothing>
    data object NotConfigured : ApiResult<Nothing>
}
