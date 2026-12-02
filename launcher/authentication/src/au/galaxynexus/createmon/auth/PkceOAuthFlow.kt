/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.auth

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

data class PkceSession(
    val codeVerifier: String,
    val codeChallenge: String,
    val state: String,
    val createdAtEpochMillis: Long = System.currentTimeMillis(),
    val expiresAtEpochMillis: Long = createdAtEpochMillis + DEFAULT_FLOW_TTL_MILLIS,
) {
    fun isExpired(nowEpochMillis: Long = System.currentTimeMillis()): Boolean =
        nowEpochMillis >= expiresAtEpochMillis

    companion object {
        const val DEFAULT_FLOW_TTL_MILLIS: Long = 300_000L // 5 minutes
    }
}

object PkceGenerator {
    private val secureRandom = SecureRandom()
    private val base64Url = Base64.getUrlEncoder().withoutPadding()
    private val rfc7636VerifierRegex = Regex("^[A-Za-z0-9\\-._~]{43,128}$")

    fun isValidVerifier(verifier: String): Boolean = rfc7636VerifierRegex.matches(verifier)

    fun generate(
        nowEpochMillis: Long = System.currentTimeMillis(),
        ttlMillis: Long = PkceSession.DEFAULT_FLOW_TTL_MILLIS,
    ): PkceSession {
        val verifierBytes = ByteArray(48)
        secureRandom.nextBytes(verifierBytes)
        val verifier = base64Url.encodeToString(verifierBytes)

        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        val challenge = base64Url.encodeToString(digest)

        val stateBytes = ByteArray(24)
        secureRandom.nextBytes(stateBytes)
        val state = base64Url.encodeToString(stateBytes)

        return PkceSession(
            codeVerifier = verifier,
            codeChallenge = challenge,
            state = state,
            createdAtEpochMillis = nowEpochMillis,
            expiresAtEpochMillis = nowEpochMillis + ttlMillis,
        )
    }

    fun buildAuthorizeUrl(
        authorizeEndpoint: String,
        clientId: String,
        redirectUri: String,
        pkce: PkceSession,
    ): String {
        val endpointUri = java.net.URI.create(authorizeEndpoint)
        val scheme = endpointUri.scheme?.lowercase()
        val host = endpointUri.host?.lowercase()
        val isLoopback = host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"
        require(scheme == "https" || (scheme == "http" && isLoopback)) {
            "OAuth authorizeEndpoint must use HTTPS (or loopback HTTP for local testing)"
        }
        val params = linkedMapOf(
            "client_id" to clientId,
            "response_type" to "code",
            "redirect_uri" to redirectUri,
            "scope" to "XboxLive.signin offline_access",
            "state" to pkce.state,
            "code_challenge" to pkce.codeChallenge,
            "code_challenge_method" to "S256",
            "prompt" to "select_account",
        )
        val query = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, StandardCharsets.UTF_8)}=${URLEncoder.encode(v, StandardCharsets.UTF_8)}"
        }
        return "$authorizeEndpoint?$query"
    }
}

sealed interface OAuthCallbackResult {
    data class AuthorizationCode(val code: String) : OAuthCallbackResult
    data class Denied(val error: String, val description: String?) : OAuthCallbackResult
    data object InvalidState : OAuthCallbackResult
    data object Expired : OAuthCallbackResult
}

/**
 * Ephemeral loopback callback listener bound strictly to loopback interfaces (`127.0.0.1` and, when
 * available on the same ephemeral port, IPv6 `::1`) for system-browser OAuth 2.0 PKCE redirects.
 *
 * Security properties:
 * - Never binds wildcard addresses (`0.0.0.0` / `::`).
 * - Verifies remote peer address is loopback and validates HTTP `Host` header against loopback hosts (DNS-rebinding defense).
 * - Enforces exact path `/callback`, `GET`-only method, bounded query length, and single-use consumption.
 * - Uses constant-time comparison for anti-CSRF [expectedState].
 * - Escapes HTML output and sets strict CSP / `Cache-Control: no-store` / `X-Content-Type-Options: nosniff`.
 */
class LoopbackOAuthCallbackServer(
    private val expectedState: String,
    private val expiresAtEpochMillis: Long = System.currentTimeMillis() + PkceSession.DEFAULT_FLOW_TTL_MILLIS,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val ipv4Server: HttpServer = HttpServer.create(
        InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0),
        0,
    )
    private val ipv6Server: HttpServer? = runCatching {
        val loopbackV6 = InetAddress.getByName("::1")
        HttpServer.create(InetSocketAddress(loopbackV6, ipv4Server.address.port), 0)
    }.getOrNull()

    private val deferred = CompletableDeferred<OAuthCallbackResult>()
    private val consumed = AtomicBoolean(false)

    val port: Int
        get() = ipv4Server.address.port

    val redirectUri: String
        get() = "http://localhost:$port/callback"

    init {
        configureServer(ipv4Server)
        ipv4Server.start()
        ipv6Server?.let { server ->
            runCatching {
                configureServer(server)
                server.start()
            }.onFailure {
                runCatching { server.stop(0) }
            }
        }
    }

    private fun configureServer(server: HttpServer) {
        server.createContext("/") { exchange ->
            handleExchange(exchange)
        }
    }

    private fun isAllowedLoopbackHostHeader(hostHeader: String?): Boolean {
        val normalized = hostHeader?.trim()?.lowercase() ?: return false
        return normalized == "localhost" ||
            normalized == "localhost:$port" ||
            normalized == "127.0.0.1" ||
            normalized == "127.0.0.1:$port" ||
            normalized == "[::1]" ||
            normalized == "[::1]:$port"
    }

    private fun handleExchange(exchange: HttpExchange) {
        try {
            val remoteAddr = exchange.remoteAddress?.address
            if (remoteAddr == null || !remoteAddr.isLoopbackAddress) {
                sendTextResponse(exchange, 403, "Forbidden")
                return
            }

            val hostHeader = exchange.requestHeaders.getFirst("Host")
            if (!isAllowedLoopbackHostHeader(hostHeader)) {
                sendTextResponse(exchange, 403, "Forbidden: invalid Host header")
                return
            }

            val requestPath = exchange.requestURI.rawPath ?: exchange.requestURI.path.orEmpty()
            if (requestPath != CALLBACK_PATH) {
                sendTextResponse(exchange, 404, "Not Found")
                return
            }

            if (!exchange.requestMethod.equals("GET", ignoreCase = true)) {
                exchange.responseHeaders.add("Allow", "GET")
                sendTextResponse(exchange, 405, "Method Not Allowed")
                return
            }

            val rawQuery = exchange.requestURI.rawQuery.orEmpty()
            if (rawQuery.length > MAX_QUERY_LENGTH) {
                sendTextResponse(exchange, 414, "URI Too Long")
                return
            }

            val queryParams = try {
                parseQuery(rawQuery)
            } catch (_: IllegalArgumentException) {
                sendHtmlResponse(
                    exchange = exchange,
                    status = 400,
                    html = renderCompletionHtml(
                        title = "Malformed Callback",
                        body = "The sign-in callback parameters were malformed. Please close this tab and try again from Createmon Adventures Launcher.",
                        success = false,
                    ),
                )
                return
            }

            if (!consumed.compareAndSet(false, true)) {
                sendHtmlResponse(
                    exchange = exchange,
                    status = 409,
                    html = renderCompletionHtml(
                        title = "Callback Already Used",
                        body = "This sign-in callback has already been processed. Please return to Createmon Adventures Launcher.",
                        success = false,
                    ),
                )
                return
            }

            if (clockMillis() >= expiresAtEpochMillis) {
                deferred.complete(OAuthCallbackResult.Expired)
                sendHtmlResponse(
                    exchange = exchange,
                    status = 410,
                    html = renderCompletionHtml(
                        title = "Sign-In Expired",
                        body = "This sign-in session has expired. Please start sign-in again from Createmon Adventures Launcher.",
                        success = false,
                    ),
                )
                return
            }

            val returnedState = queryParams["state"]
            val code = queryParams["code"]
            val error = queryParams["error"]
            val errorDesc = queryParams["error_description"]

            val (status, html) = when {
                !constantTimeEquals(expectedState, returnedState) -> {
                    deferred.complete(OAuthCallbackResult.InvalidState)
                    400 to renderCompletionHtml(
                        title = "Sign-In Rejected",
                        body = "Security state validation failed. Please close this tab and try again from Createmon Adventures Launcher.",
                        success = false,
                    )
                }

                !error.isNullOrBlank() -> {
                    deferred.complete(OAuthCallbackResult.Denied(error, errorDesc))
                    val safeErrorCode = sanitizeErrorCode(error)
                    200 to renderCompletionHtml(
                        title = "Sign-In Cancelled",
                        body = "Authentication did not complete ($safeErrorCode). You may close this browser tab.",
                        success = false,
                    )
                }

                !code.isNullOrBlank() -> {
                    deferred.complete(OAuthCallbackResult.AuthorizationCode(code))
                    200 to renderCompletionHtml(
                        title = "Signed In to Createmon Adventures",
                        body = "Authentication received. You can close this browser tab and return to the launcher.",
                        success = true,
                    )
                }

                else -> {
                    deferred.complete(OAuthCallbackResult.Denied("missing_code", "No authorization code returned"))
                    400 to renderCompletionHtml(
                        title = "Incomplete Sign-In",
                        body = "No authorization code was received. Please try signing in again.",
                        success = false,
                    )
                }
            }

            sendHtmlResponse(exchange, status, html)
        } finally {
            runCatching { exchange.close() }
        }
    }

    suspend fun awaitCallback(timeoutMillis: Long = 180_000L): OAuthCallbackResult = withContext(Dispatchers.IO) {
        withTimeout(timeoutMillis) {
            deferred.await()
        }
    }

    override fun close() {
        runCatching { ipv4Server.stop(0) }
        ipv6Server?.let { runCatching { it.stop(0) } }
        if (!deferred.isCompleted) {
            deferred.cancel()
        }
    }

    private fun applySecurityHeaders(exchange: HttpExchange, contentType: String) {
        exchange.responseHeaders.set("Content-Type", contentType)
        exchange.responseHeaders.set("Cache-Control", "no-store, no-cache, must-revalidate")
        exchange.responseHeaders.set("Pragma", "no-cache")
        exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
        exchange.responseHeaders.set("X-Frame-Options", "DENY")
        exchange.responseHeaders.set("Referrer-Policy", "no-referrer")
        exchange.responseHeaders.set(
            "Content-Security-Policy",
            "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
        )
    }

    private fun sendHtmlResponse(exchange: HttpExchange, status: Int, html: String) {
        val bytes = html.toByteArray(StandardCharsets.UTF_8)
        applySecurityHeaders(exchange, "text/html; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun sendTextResponse(exchange: HttpExchange, status: Int, message: String) {
        val bytes = message.toByteArray(StandardCharsets.UTF_8)
        applySecurityHeaders(exchange, "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun parseQuery(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val key = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8)
            val value = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8)
            // Keep first value for any duplicate parameter to avoid parameter pollution
            result.putIfAbsent(key, value)
        }
        return result
    }

    private fun constantTimeEquals(expected: String, actual: String?): Boolean {
        if (actual == null) return false
        return MessageDigest.isEqual(
            expected.toByteArray(StandardCharsets.UTF_8),
            actual.toByteArray(StandardCharsets.UTF_8),
        )
    }

    private fun sanitizeErrorCode(raw: String): String {
        val filtered = raw.filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }.take(64)
        return filtered.ifBlank { "access_denied" }
    }

    private fun renderCompletionHtml(title: String, body: String, success: Boolean): String {
        val safeTitle = escapeHtml(title)
        val safeBody = escapeHtml(body)
        val accent = if (success) "#43E6B5" else "#FFD580"
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <title>$safeTitle — Createmon Adventures</title>
              <style>
                body { background: #0D1117; color: #F1F5F9; font-family: system-ui, sans-serif; display: flex; align-items: center; justify-content: center; height: 100vh; margin: 0; }
                .card { background: #131A23; border: 1px solid #222E3E; border-radius: 10px; padding: 32px 36px; max-width: 440px; }
                .bar { width: 44px; height: 4px; background: $accent; border-radius: 2px; margin-bottom: 16px; }
                h1 { font-size: 20px; margin: 0 0 10px 0; }
                p { color: #94A3B8; font-size: 14px; line-height: 1.5; margin: 0; }
              </style>
            </head>
            <body>
              <div class="card">
                <div class="bar"></div>
                <h1>$safeTitle</h1>
                <p>$safeBody</p>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    companion object {
        const val CALLBACK_PATH: String = "/callback"
        const val MAX_QUERY_LENGTH: Int = 8192

        internal fun escapeHtml(input: String): String = buildString(input.length) {
            for (ch in input) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(ch)
                }
            }
        }
    }
}
