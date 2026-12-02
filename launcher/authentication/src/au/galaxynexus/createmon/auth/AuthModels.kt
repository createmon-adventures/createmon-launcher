/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.auth

import kotlinx.serialization.Serializable

data class AuthConfig(
    /**
     * Official registered Microsoft Entra ID / Azure public client ID for Createmon Adventures.
     * Public client identifier (uses OAuth 2.0 Authorization Code + PKCE; contains no client secret).
     * Overridable via `CREATEMON_MS_CLIENT_ID` for local testing.
     */
    val microsoftClientId: String? = System.getenv("CREATEMON_MS_CLIENT_ID")
        ?.takeIf { it.isNotBlank() }
        ?: DEFAULT_MICROSOFT_CLIENT_ID,
    val endpoints: AuthEndpoints = AuthEndpoints(),
) {
    val isConfigured: Boolean
        get() = !microsoftClientId.isNullOrBlank()

    companion object {
        const val DEFAULT_MICROSOFT_CLIENT_ID: String = "14d2899e-135a-421a-baa2-c8e9e8d995b7"
    }
}

data class AuthEndpoints(
    val msAuthorizeUrl: String = "https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize",
    val msTokenUrl: String = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token",
    val xboxLiveAuthUrl: String = "https://user.auth.xboxlive.com/user/authenticate",
    val xstsAuthUrl: String = "https://xsts.auth.xboxlive.com/xsts/authorize",
    val minecraftLoginUrl: String = "https://api.minecraftservices.com/authentication/login_with_xbox",
    val minecraftEntitlementsUrl: String = "https://api.minecraftservices.com/entitlements/mcstore",
    val minecraftProfileUrl: String = "https://api.minecraftservices.com/minecraft/profile",
)

@Serializable
data class MinecraftAccount(
    val uuid: String,
    val username: String,
    val skinUrl: String? = null,
    val capeUrl: String? = null,
    val xuid: String? = null,
    val addedAtEpochSeconds: Long,
    val isSessionOnly: Boolean = false,
)

@Serializable
data class StoredAccountTokens(
    val msAccessToken: String,
    val msRefreshToken: String? = null,
    val msExpiresAtEpochSeconds: Long,
    val minecraftAccessToken: String,
    val minecraftExpiresAtEpochSeconds: Long,
    val entitlementVerified: Boolean = false,
) {
    fun isMinecraftTokenValid(nowEpochSeconds: Long, skewSeconds: Long = 300L): Boolean =
        minecraftAccessToken.isNotBlank() && nowEpochSeconds < (minecraftExpiresAtEpochSeconds - skewSeconds)

    fun isValidForLaunch(nowEpochSeconds: Long, skewSeconds: Long = 300L): Boolean =
        entitlementVerified && isMinecraftTokenValid(nowEpochSeconds, skewSeconds)
}

enum class AuthStage(val displayName: String) {
    IDLE("Idle"),
    AWAITING_BROWSER_LOGIN("Waiting for Microsoft sign-in in browser..."),
    EXCHANGING_OAUTH_TOKEN("Exchanging Microsoft authorization code..."),
    AUTHENTICATING_XBOX_LIVE("Authenticating with Xbox Live..."),
    AUTHENTICATING_XSTS("Authorizing Xbox Security Token (XSTS)..."),
    EXCHANGING_MINECRAFT_TOKEN("Authenticating with Minecraft Services..."),
    VERIFYING_ENTITLEMENT("Verifying Minecraft Java Edition ownership..."),
    FETCHING_PROFILE("Loading Minecraft profile..."),
    COMPLETED("Signed in"),
    FAILED("Authentication failed"),
}

sealed class AuthError(val userMessage: String) {
    data object NotConfigured : AuthError(
        "Microsoft OAuth client ID is not configured yet. Register an official Createmon Adventures Azure public client app and set CREATEMON_MS_CLIENT_ID."
    )

    data object AlreadyInProgress : AuthError(
        "A Microsoft sign-in is already in progress. Complete or cancel the active browser sign-in first."
    )

    data object Cancelled : AuthError("Sign-in was cancelled before completion.")

    data object CallbackTimeout : AuthError(
        "Microsoft sign-in timed out before completing in your browser. Please try again."
    )

    data object FlowExpired : AuthError(
        "This sign-in session expired before completion. Please start sign-in again."
    )

    data object InvalidState : AuthError(
        "Sign-in security validation failed (state mismatch). Please close the browser tab and try signing in again."
    )

    data object InvalidCredentials : AuthError(
        "Microsoft or Minecraft rejected the authentication credentials. Please sign in again."
    )

    data object AppRegistrationPending : AuthError(
        "Createmon Adventures Launcher is currently awaiting Microsoft/Mojang Minecraft Services Application ID approval. Minecraft sign-in cannot complete until Mojang approves the application registration."
    )

    data object NoMinecraftOwnership : AuthError(
        "This Microsoft account does not own Minecraft: Java Edition. A legitimate license is required."
    )

    data object XboxNoProfile : AuthError(
        "This Microsoft account has no Xbox profile. Sign in at xbox.com once to create an Xbox Gamertag."
    )

    data object XboxChildAccount : AuthError(
        "This account is a child account and requires parental consent in Microsoft Family settings."
    )

    data object XboxRegionUnavailable : AuthError(
        "Xbox Live is not available in the account's region."
    )

    data object XboxAccountSuspended : AuthError(
        "This Xbox account is currently suspended or restricted by Xbox Live."
    )

    data object XboxAdultVerificationRequired : AuthError(
        "This Xbox account requires adult age verification before signing in."
    )

    data object RateLimited : AuthError(
        "Authentication services are temporarily rate-limiting requests. Please wait a moment and try again."
    )

    data object ServiceUnavailable : AuthError(
        "Microsoft, Xbox Live, or Minecraft authentication services are temporarily unavailable. Please try again shortly."
    )

    data class InvalidServiceResponse(val detail: String) : AuthError(
        "Received an invalid response from authentication services: $detail"
    )

    data class TokenRefreshFailed(
        val detail: String,
        val isRevoked: Boolean = false,
    ) : AuthError("Session expired and could not be refreshed: $detail")

    data class NetworkFailure(val detail: String) : AuthError("Authentication service communication failed: $detail")
    data class Unexpected(val detail: String) : AuthError(detail)
}

sealed interface AuthResult {
    data class Success(
        val account: MinecraftAccount,
        val tokens: StoredAccountTokens,
    ) : AuthResult

    data class Failure(val error: AuthError) : AuthResult
}

data class AccountManagerState(
    val accounts: List<MinecraftAccount> = emptyList(),
    val activeAccountUuid: String? = null,
    val stage: AuthStage = AuthStage.IDLE,
    val vaultBackendName: String = "",
    val isPersistentVaultAvailable: Boolean = false,
    val isClientIdConfigured: Boolean = false,
    val lastError: String? = null,
) {
    val activeAccount: MinecraftAccount?
        get() = activeAccountUuid?.let { id -> accounts.firstOrNull { it.uuid == id } }
}
