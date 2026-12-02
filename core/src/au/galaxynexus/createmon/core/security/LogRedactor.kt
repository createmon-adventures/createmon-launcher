/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.core.security

/**
 * Scrubs authentication tokens, session secrets, credentials, and optionally
 * personal user-profile directory names from logs and exported diagnostics.
 */
object LogRedactor {
    private const val REDACTED = "[REDACTED]"
    private const val USER_HOME_PLACEHOLDER = "<USER_HOME>"

    private val cliFlagPattern = Regex(
        """(--(?:accessToken|refreshToken|clientId|xuid|uuid|sessionToken|authToken)(?:\s+|=))(\S+)""",
        RegexOption.IGNORE_CASE,
    )

    private val bearerPattern = Regex(
        """(Bearer\s+)([A-Za-z0-9\-._~+/]+=*)""",
        RegexOption.IGNORE_CASE,
    )

    private val xblIdentityPattern = Regex(
        """(XBL3\.0\s+x=)([^\s"'`]+)""",
        RegexOption.IGNORE_CASE,
    )

    private val rpsTicketPattern = Regex(
        """(\bd=)([A-Za-z0-9\-._~+/=]{16,})""",
    )

    private val jsonSecretPattern = Regex(
        """("(?:access_token|refresh_token|id_token|client_secret|password|token|xbl_token|xsts_token|minecraft_token|session_id|api_key|identityToken|RpsTicket|code_verifier|authorization_code|code)"\s*:\s*")([^"]*)(")""",
        RegexOption.IGNORE_CASE,
    )

    private val keyValueSecretPattern = Regex(
        """(\b(?:access_token|refresh_token|client_secret|password|api_key|minecraft_token|code_verifier|authorization_code|identityToken|RpsTicket)\s*[=:]\s*)([^\s&"'`]+)""",
        RegexOption.IGNORE_CASE,
    )

    private val oauthQueryParamPattern = Regex(
        """([?&](?:code|state|access_token|refresh_token|id_token|code_verifier)=)([^&\s"'`]+)""",
        RegexOption.IGNORE_CASE,
    )

    private val jwtPattern = Regex(
        """\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b"""
    )

    private val windowsUserPathPattern = Regex(
        """[A-Za-z]:\\{1,2}Users\\{1,2}[^\\/\s"']+""",
        RegexOption.IGNORE_CASE,
    )

    private val unixUserPathPattern = Regex(
        """/(?:Users|home)/[^/\s"']+"""
    )

    fun redact(input: String, redactUserPaths: Boolean = false): String {
        if (input.isEmpty()) return input

        var result = input
        result = cliFlagPattern.replace(result) { "${it.groupValues[1]}$REDACTED" }
        result = bearerPattern.replace(result) { "${it.groupValues[1]}$REDACTED" }
        result = xblIdentityPattern.replace(result) { "${it.groupValues[1]}$REDACTED" }
        result = rpsTicketPattern.replace(result) { "${it.groupValues[1]}$REDACTED" }
        result = jsonSecretPattern.replace(result) { "${it.groupValues[1]}$REDACTED${it.groupValues[3]}" }
        result = keyValueSecretPattern.replace(result) { "${it.groupValues[1]}$REDACTED" }
        result = oauthQueryParamPattern.replace(result) { "${it.groupValues[1]}$REDACTED" }
        result = jwtPattern.replace(result, REDACTED)

        if (redactUserPaths) {
            result = windowsUserPathPattern.replace(result, USER_HOME_PLACEHOLDER)
            result = unixUserPathPattern.replace(result, USER_HOME_PLACEHOLDER)
        }
        return result
    }
}
