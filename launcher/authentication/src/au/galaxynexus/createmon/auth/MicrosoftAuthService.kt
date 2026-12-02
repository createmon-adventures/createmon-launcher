/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.auth

import au.galaxynexus.createmon.core.security.LogRedactor
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import java.awt.Desktop
import java.net.URI
import java.time.Instant

/**
 * Six-stage official Microsoft -> Xbox Live -> XSTS -> Minecraft Java Edition authentication client.
 * Never collects Microsoft passwords, never embeds client secrets, and strictly verifies ownership.
 */
class MicrosoftAuthService(
    private val config: AuthConfig = AuthConfig(),
    private val httpClient: HttpClient = createDefaultClient(),
    private val ownsClient: Boolean = true,
    private val callbackTimeoutMillis: Long = 180_000L,
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(MicrosoftAuthService::class.java)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun signInInteractive(
        isSessionOnly: Boolean,
        onStageChanged: (AuthStage) -> Unit = {},
        browserLauncher: (String) -> Unit = ::openSystemBrowser,
    ): AuthResult {
        val clientId = config.microsoftClientId?.takeIf { it.isNotBlank() }
            ?: return AuthResult.Failure(AuthError.NotConfigured)

        val pkce = PkceGenerator.generate()
        return LoopbackOAuthCallbackServer(
            expectedState = pkce.state,
            expiresAtEpochMillis = pkce.expiresAtEpochMillis,
        ).use { callbackServer ->
            try {
                onStageChanged(AuthStage.AWAITING_BROWSER_LOGIN)
                val authorizeUrl = PkceGenerator.buildAuthorizeUrl(
                    authorizeEndpoint = config.endpoints.msAuthorizeUrl,
                    clientId = clientId,
                    redirectUri = callbackServer.redirectUri,
                    pkce = pkce,
                )
                withContext(Dispatchers.IO) {
                    browserLauncher(authorizeUrl)
                }

                val callback = try {
                    callbackServer.awaitCallback(timeoutMillis = callbackTimeoutMillis)
                } catch (_: TimeoutCancellationException) {
                    onStageChanged(AuthStage.FAILED)
                    return AuthResult.Failure(AuthError.CallbackTimeout)
                }

                val authCode = when (callback) {
                    is OAuthCallbackResult.AuthorizationCode -> callback.code
                    is OAuthCallbackResult.InvalidState -> {
                        onStageChanged(AuthStage.FAILED)
                        return AuthResult.Failure(AuthError.InvalidState)
                    }
                    is OAuthCallbackResult.Expired -> {
                        onStageChanged(AuthStage.FAILED)
                        return AuthResult.Failure(AuthError.FlowExpired)
                    }
                    is OAuthCallbackResult.Denied -> {
                        onStageChanged(AuthStage.FAILED)
                        return AuthResult.Failure(AuthError.Cancelled)
                    }
                }

                if (pkce.isExpired()) {
                    onStageChanged(AuthStage.FAILED)
                    return AuthResult.Failure(AuthError.FlowExpired)
                }

                completeFromAuthorizationCode(
                    clientId = clientId,
                    authCode = authCode,
                    redirectUri = callbackServer.redirectUri,
                    codeVerifier = pkce.codeVerifier,
                    isSessionOnly = isSessionOnly,
                    onStageChanged = onStageChanged,
                )
            } catch (ce: CancellationException) {
                onStageChanged(AuthStage.IDLE)
                throw ce
            } catch (e: Exception) {
                val safeMsg = LogRedactor.redact(e.message ?: "Unexpected failure")
                logger.error("Interactive Microsoft sign-in failed: {}", safeMsg)
                onStageChanged(AuthStage.FAILED)
                AuthResult.Failure(AuthError.NetworkFailure(safeMsg))
            }
        }
    }

    suspend fun completeFromAuthorizationCode(
        clientId: String,
        authCode: String,
        redirectUri: String,
        codeVerifier: String,
        isSessionOnly: Boolean,
        onStageChanged: (AuthStage) -> Unit = {},
    ): AuthResult {
        if (clientId.isBlank()) {
            onStageChanged(AuthStage.FAILED)
            return AuthResult.Failure(AuthError.NotConfigured)
        }
        if (authCode.isBlank() || !PkceGenerator.isValidVerifier(codeVerifier)) {
            onStageChanged(AuthStage.FAILED)
            return AuthResult.Failure(AuthError.InvalidCredentials)
        }

        return try {
            // Stage 1: Microsoft OAuth PKCE code -> tokens
            onStageChanged(AuthStage.EXCHANGING_OAUTH_TOKEN)
            val msTokens = exchangeAuthorizationCode(clientId, authCode, redirectUri, codeVerifier)
            completeFromMicrosoftToken(
                msAccessToken = msTokens.accessToken,
                msRefreshToken = msTokens.refreshToken,
                msExpiresIn = msTokens.expiresIn,
                isSessionOnly = isSessionOnly,
                onStageChanged = onStageChanged,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: AuthStageException) {
            onStageChanged(AuthStage.FAILED)
            AuthResult.Failure(e.error)
        } catch (e: Exception) {
            val safeMsg = LogRedactor.redact(e.message ?: "OAuth token exchange failed")
            logger.error("Microsoft authorization code exchange failed: {}", safeMsg)
            onStageChanged(AuthStage.FAILED)
            AuthResult.Failure(AuthError.NetworkFailure(safeMsg))
        }
    }

    suspend fun refreshSession(
        refreshToken: String,
        isSessionOnly: Boolean,
        onStageChanged: (AuthStage) -> Unit = {},
    ): AuthResult {
        val clientId = config.microsoftClientId?.takeIf { it.isNotBlank() }
            ?: return AuthResult.Failure(AuthError.NotConfigured)
        if (refreshToken.isBlank()) {
            return AuthResult.Failure(AuthError.TokenRefreshFailed("Missing refresh token", isRevoked = true))
        }

        return try {
            onStageChanged(AuthStage.EXCHANGING_OAUTH_TOKEN)
            val response = httpClient.submitForm(
                url = config.endpoints.msTokenUrl,
                formParameters = Parameters.build {
                    append("client_id", clientId)
                    append("grant_type", "refresh_token")
                    append("refresh_token", refreshToken)
                    append("scope", "XboxLive.signin offline_access")
                },
            )
            val body = response.bodyAsText()
            if (!response.status.isSuccess()) {
                val statusCode = response.status.value
                val mapped = when {
                    statusCode == 429 -> AuthError.RateLimited
                    statusCode in 500..599 -> AuthError.ServiceUnavailable
                    statusCode == 400 || statusCode == 401 -> {
                        val oauthError = parseOAuthErrorCode(body)
                        val isRevoked = oauthError in REVOKED_OAUTH_ERRORS || oauthError == null
                        AuthError.TokenRefreshFailed(
                            detail = oauthError ?: "HTTP $statusCode",
                            isRevoked = isRevoked,
                        )
                    }
                    else -> AuthError.TokenRefreshFailed("HTTP $statusCode", isRevoked = false)
                }
                onStageChanged(AuthStage.FAILED)
                return AuthResult.Failure(mapped)
            }
            val ms = decodeJsonOrThrow<MsTokenResponse>(body, "Microsoft token refresh")
            if (ms.accessToken.isBlank()) {
                throw AuthStageException(AuthError.InvalidServiceResponse("Microsoft token refresh returned blank access_token"))
            }
            completeFromMicrosoftToken(
                msAccessToken = ms.accessToken,
                msRefreshToken = ms.refreshToken ?: refreshToken,
                msExpiresIn = ms.expiresIn,
                isSessionOnly = isSessionOnly,
                onStageChanged = onStageChanged,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: AuthStageException) {
            onStageChanged(AuthStage.FAILED)
            AuthResult.Failure(e.error)
        } catch (e: Exception) {
            onStageChanged(AuthStage.FAILED)
            AuthResult.Failure(
                AuthError.TokenRefreshFailed(LogRedactor.redact(e.message ?: "Refresh failed"), isRevoked = false)
            )
        }
    }

    private suspend fun completeFromMicrosoftToken(
        msAccessToken: String,
        msRefreshToken: String?,
        msExpiresIn: Long,
        isSessionOnly: Boolean,
        onStageChanged: (AuthStage) -> Unit,
    ): AuthResult {
        val now = Instant.now().epochSecond

        // Stage 2: Xbox Live Authentication
        onStageChanged(AuthStage.AUTHENTICATING_XBOX_LIVE)
        val (xblToken, userHash) = authenticateXboxLive(msAccessToken)

        // Stage 3: XSTS Token Authorization
        onStageChanged(AuthStage.AUTHENTICATING_XSTS)
        val xstsToken = authenticateXsts(xblToken)

        // Stage 4: Minecraft Access Token Exchange
        onStageChanged(AuthStage.EXCHANGING_MINECRAFT_TOKEN)
        val mcTokenResp = authenticateMinecraft(userHash, xstsToken)

        // Stage 5: Minecraft Java Edition Entitlement Verification
        onStageChanged(AuthStage.VERIFYING_ENTITLEMENT)
        verifyEntitlement(mcTokenResp.accessToken)

        // Stage 6: Minecraft Profile Retrieval
        onStageChanged(AuthStage.FETCHING_PROFILE)
        val profile = fetchProfile(mcTokenResp.accessToken)

        val account = MinecraftAccount(
            uuid = profile.id,
            username = profile.name,
            skinUrl = profile.skins.firstOrNull { it.state.equals("ACTIVE", ignoreCase = true) }?.url
                ?: profile.skins.firstOrNull()?.url,
            capeUrl = profile.capes.firstOrNull { it.state.equals("ACTIVE", ignoreCase = true) }?.url,
            xuid = null,
            addedAtEpochSeconds = now,
            isSessionOnly = isSessionOnly,
        )

        val tokens = StoredAccountTokens(
            msAccessToken = msAccessToken,
            msRefreshToken = msRefreshToken,
            msExpiresAtEpochSeconds = now + msExpiresIn.coerceAtLeast(60L),
            minecraftAccessToken = mcTokenResp.accessToken,
            minecraftExpiresAtEpochSeconds = now + mcTokenResp.expiresIn.coerceAtLeast(60L),
            entitlementVerified = true,
        )

        onStageChanged(AuthStage.COMPLETED)
        return AuthResult.Success(account, tokens)
    }

    private suspend fun exchangeAuthorizationCode(
        clientId: String,
        authCode: String,
        redirectUri: String,
        codeVerifier: String,
    ): MsTokenResponse {
        val resp = httpClient.submitForm(
            url = config.endpoints.msTokenUrl,
            formParameters = Parameters.build {
                append("client_id", clientId)
                append("grant_type", "authorization_code")
                append("code", authCode)
                append("redirect_uri", redirectUri)
                append("code_verifier", codeVerifier)
                append("scope", "XboxLive.signin offline_access")
            },
        )
        val body = resp.bodyAsText()
        if (!resp.status.isSuccess()) {
            throw AuthStageException(classifyStandardHttpFailure("Microsoft token endpoint", resp.status.value, body))
        }
        val parsed = decodeJsonOrThrow<MsTokenResponse>(body, "Microsoft token endpoint")
        if (parsed.accessToken.isBlank()) {
            throw AuthStageException(AuthError.InvalidServiceResponse("Microsoft token endpoint returned blank access_token"))
        }
        return parsed
    }

    private suspend fun authenticateXboxLive(msAccessToken: String): Pair<String, String> {
        val payload = buildJsonObject {
            putJsonObject("Properties") {
                put("AuthMethod", "RPS")
                put("SiteName", "user.auth.xboxlive.com")
                put("RpsTicket", "d=$msAccessToken")
            }
            put("RelyingParty", "http://auth.xboxlive.com")
            put("TokenType", "JWT")
        }.toString()

        val resp = httpClient.post(config.endpoints.xboxLiveAuthUrl) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Accept, "application/json")
            setBody(payload)
        }
        val body = resp.bodyAsText()
        if (!resp.status.isSuccess()) {
            throw AuthStageException(classifyStandardHttpFailure("Xbox Live", resp.status.value, body))
        }
        val obj = parseJsonObjectOrThrow(body, "Xbox Live")
        val token = obj["Token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw AuthStageException(AuthError.InvalidServiceResponse("Xbox Live response missing Token"))
        val uhs = runCatching {
            obj["DisplayClaims"]?.jsonObject?.get("xui")?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("uhs")?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: throw AuthStageException(AuthError.InvalidServiceResponse("Xbox Live response missing user hash (uhs)"))
        return token to uhs
    }

    private suspend fun authenticateXsts(xblToken: String): String {
        val payload = buildJsonObject {
            putJsonObject("Properties") {
                put("SandboxId", "RETAIL")
                putJsonArray("UserTokens") {
                    add(xblToken)
                }
            }
            put("RelyingParty", "rp://api.minecraftservices.com/")
            put("TokenType", "JWT")
        }.toString()

        val resp = httpClient.post(config.endpoints.xstsAuthUrl) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Accept, "application/json")
            setBody(payload)
        }
        val body = resp.bodyAsText()
        if (!resp.status.isSuccess()) {
            val statusCode = resp.status.value
            if (statusCode == 429) throw AuthStageException(AuthError.RateLimited)
            if (statusCode in 500..599) throw AuthStageException(AuthError.ServiceUnavailable)

            val xErr = runCatching {
                json.parseToJsonElement(body).jsonObject["XErr"]?.jsonPrimitive?.longOrNull
            }.getOrNull()
            val mapped = when (xErr) {
                2148916227L -> AuthError.XboxAccountSuspended
                2148916233L -> AuthError.XboxNoProfile
                2148916235L -> AuthError.XboxRegionUnavailable
                2148916236L, 2148916237L -> AuthError.XboxAdultVerificationRequired
                2148916238L -> AuthError.XboxChildAccount
                else -> AuthError.NetworkFailure("XSTS rejected authentication (HTTP $statusCode, XErr=$xErr)")
            }
            throw AuthStageException(mapped)
        }
        val obj = parseJsonObjectOrThrow(body, "XSTS")
        return obj["Token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw AuthStageException(AuthError.InvalidServiceResponse("XSTS response missing Token"))
    }

    private suspend fun authenticateMinecraft(userHash: String, xstsToken: String): MinecraftAuthResponse {
        val payload = buildJsonObject {
            put("identityToken", "XBL3.0 x=$userHash;$xstsToken")
        }.toString()

        val resp = httpClient.post(config.endpoints.minecraftLoginUrl) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Accept, "application/json")
            setBody(payload)
        }
        val body = resp.bodyAsText()
        if (!resp.status.isSuccess()) {
            val statusCode = resp.status.value
            val mapped = when {
                statusCode == 429 -> AuthError.RateLimited
                statusCode in 500..599 -> AuthError.ServiceUnavailable
                statusCode == 403 && isAppRegistrationRejection(body) -> AuthError.AppRegistrationPending
                statusCode == 401 || statusCode == 403 -> AuthError.InvalidCredentials
                else -> AuthError.NetworkFailure("Minecraft auth returned HTTP $statusCode")
            }
            throw AuthStageException(mapped)
        }
        val parsed = decodeJsonOrThrow<MinecraftAuthResponse>(body, "Minecraft login")
        if (parsed.accessToken.isBlank()) {
            throw AuthStageException(AuthError.InvalidServiceResponse("Minecraft login returned blank access_token"))
        }
        return parsed
    }

    private suspend fun verifyEntitlement(minecraftAccessToken: String) {
        val resp = httpClient.get(config.endpoints.minecraftEntitlementsUrl) {
            header(HttpHeaders.Authorization, "Bearer $minecraftAccessToken")
        }
        val body = resp.bodyAsText()
        if (!resp.status.isSuccess()) {
            throw AuthStageException(classifyStandardHttpFailure("Entitlement verification", resp.status.value, body))
        }
        val root = parseJsonObjectOrThrow(body, "Entitlement verification")
        val items = runCatching { root["items"]?.jsonArray }.getOrNull()
            ?: throw AuthStageException(AuthError.InvalidServiceResponse("Entitlement response missing items array"))
        val hasOwnership = items.any { elem ->
            val name = runCatching { elem.jsonObject["name"]?.jsonPrimitive?.contentOrNull }.getOrNull().orEmpty()
            name.equals("product_minecraft", ignoreCase = true) ||
                name.equals("game_minecraft", ignoreCase = true)
        }
        if (!hasOwnership) {
            throw AuthStageException(AuthError.NoMinecraftOwnership)
        }
    }

    private suspend fun fetchProfile(minecraftAccessToken: String): MinecraftProfileResponse {
        val resp = httpClient.get(config.endpoints.minecraftProfileUrl) {
            header(HttpHeaders.Authorization, "Bearer $minecraftAccessToken")
        }
        val body = resp.bodyAsText()
        if (!resp.status.isSuccess()) {
            val statusCode = resp.status.value
            val mapped = when {
                statusCode == 404 -> AuthError.NoMinecraftOwnership
                statusCode == 429 -> AuthError.RateLimited
                statusCode in 500..599 -> AuthError.ServiceUnavailable
                statusCode == 401 || statusCode == 403 -> AuthError.InvalidCredentials
                else -> AuthError.NetworkFailure("Minecraft profile returned HTTP $statusCode")
            }
            throw AuthStageException(mapped)
        }
        val profile = decodeJsonOrThrow<MinecraftProfileResponse>(body, "Minecraft profile")
        if (profile.id.isBlank() || profile.name.isBlank()) {
            throw AuthStageException(AuthError.InvalidServiceResponse("Minecraft profile missing id or name"))
        }
        return profile
    }

    private fun classifyStandardHttpFailure(stage: String, statusCode: Int, body: String): AuthError = when {
        statusCode == 429 -> AuthError.RateLimited
        statusCode in 500..599 -> AuthError.ServiceUnavailable
        statusCode == 400 || statusCode == 401 || statusCode == 403 -> {
            val oauthErr = parseOAuthErrorCode(body)
            if (oauthErr != null && oauthErr in REVOKED_OAUTH_ERRORS) {
                AuthError.InvalidCredentials
            } else if (statusCode == 401 || statusCode == 403) {
                AuthError.InvalidCredentials
            } else {
                AuthError.InvalidCredentials
            }
        }
        else -> AuthError.NetworkFailure("$stage returned HTTP $statusCode")
    }

    private fun parseOAuthErrorCode(body: String): String? = runCatching {
        json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    private fun isAppRegistrationRejection(body: String): Boolean {
        val lower = body.lowercase()
        return lower.contains("invalid app registration") ||
            lower.contains("appreginfo") ||
            lower.contains("aka.ms/mce-reviewappid")
    }

    private fun parseJsonObjectOrThrow(body: String, stage: String): JsonObject = try {
        json.parseToJsonElement(body).jsonObject
    } catch (_: Exception) {
        throw AuthStageException(AuthError.InvalidServiceResponse("$stage returned malformed JSON"))
    }

    private inline fun <reified T> decodeJsonOrThrow(body: String, stage: String): T = try {
        json.decodeFromString<T>(body)
    } catch (_: Exception) {
        throw AuthStageException(AuthError.InvalidServiceResponse("$stage returned malformed JSON"))
    }

    override fun close() {
        if (ownsClient) httpClient.close()
    }

    private class AuthStageException(val error: AuthError) : Exception(error.userMessage)

    @Serializable
    private data class MsTokenResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long = 3600L,
    )

    @Serializable
    private data class MinecraftAuthResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("expires_in") val expiresIn: Long = 86400L,
    )

    @Serializable
    private data class MinecraftProfileResponse(
        val id: String,
        val name: String,
        val skins: List<ProfileTexture> = emptyList(),
        val capes: List<ProfileTexture> = emptyList(),
    )

    @Serializable
    private data class ProfileTexture(
        val url: String? = null,
        val state: String? = null,
    )

    companion object {
        private val REVOKED_OAUTH_ERRORS = setOf(
            "invalid_grant",
            "interaction_required",
            "consent_required",
            "unauthorized_client",
            "invalid_client",
        )

        fun openSystemBrowser(url: String) {
            val uri = URI(url)
            require(uri.scheme.equals("https", ignoreCase = true)) {
                "Refusing to open non-HTTPS authorization URL"
            }
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(uri)
            } else {
                throw IllegalStateException("System browser launch is not supported on this desktop environment")
            }
        }

        fun createDefaultClient(): HttpClient = HttpClient(CIO) {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 25_000
                requestTimeoutMillis = 30_000
            }
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }
    }
}
