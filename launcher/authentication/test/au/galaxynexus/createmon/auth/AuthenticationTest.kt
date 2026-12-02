/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.auth

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthenticationTest {
    private data class MockAuthConfig(
        val hasEntitlement: Boolean = true,
        val xstsXErr: Long? = null,
        val tokenStatus: Int = 200,
        val tokenBody: String = """{"access_token":"ms-tok-1","refresh_token":"ms-ref-1","expires_in":3600}""",
        val xblStatus: Int = 200,
        val xblBody: String = """{"Token":"xbl-tok-1","DisplayClaims":{"xui":[{"uhs":"uhs-123"}]}}""",
        val xstsStatus: Int = 200,
        val mcLoginStatus: Int = 200,
        val mcLoginBody: String = """{"access_token":"mc-access-tok-999-valid-session","expires_in":86400}""",
        val entitlementsStatus: Int = 200,
        val entitlementsBody: String? = null,
        val profileStatus: Int = 200,
        val profileBody: String = """{"id":"0123456789abcdef0123456789abcdef","name":"AshTrainer","skins":[{"url":"https://textures.minecraft.net/skin/test","state":"ACTIVE"}]}""",
    )

    private fun startMockAuthServer(cfg: MockAuthConfig = MockAuthConfig()): Pair<HttpServer, AuthEndpoints> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"

        server.createContext("/token") { ex ->
            val resp = cfg.tokenBody.toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(cfg.tokenStatus, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/xbl") { ex ->
            val resp = cfg.xblBody.toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(cfg.xblStatus, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/xsts") { ex ->
            if (cfg.xstsXErr != null) {
                val err = """{"XErr":${cfg.xstsXErr}}""".toByteArray(StandardCharsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(401, err.size.toLong())
                ex.responseBody.use { it.write(err) }
            } else if (cfg.xstsStatus != 200) {
                val err = """{"error":"xsts_failure"}""".toByteArray(StandardCharsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(cfg.xstsStatus, err.size.toLong())
                ex.responseBody.use { it.write(err) }
            } else {
                val resp = """{"Token":"xsts-tok-1"}""".toByteArray(StandardCharsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
        }
        server.createContext("/mclogin") { ex ->
            val resp = cfg.mcLoginBody.toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(cfg.mcLoginStatus, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/entitlements") { ex ->
            val bodyStr = cfg.entitlementsBody ?: run {
                val items = if (cfg.hasEntitlement) """[{"name":"product_minecraft"},{"name":"game_minecraft"}]""" else "[]"
                """{"items":$items}"""
            }
            val resp = bodyStr.toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(cfg.entitlementsStatus, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/profile") { ex ->
            val resp = cfg.profileBody.toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(cfg.profileStatus, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }

        server.start()
        return server to AuthEndpoints(
            msAuthorizeUrl = "$base/authorize",
            msTokenUrl = "$base/token",
            xboxLiveAuthUrl = "$base/xbl",
            xstsAuthUrl = "$base/xsts",
            minecraftLoginUrl = "$base/mclogin",
            minecraftEntitlementsUrl = "$base/entitlements",
            minecraftProfileUrl = "$base/profile",
        )
    }

    private fun httpRequest(url: String, method: String = "GET"): Pair<Int, Pair<String, Map<String, List<String>>>> {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5_000
            readTimeout = 5_000
            instanceFollowRedirects = false
        }
        val status = conn.responseCode
        val stream = if (status in 200..399) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
        val headers = conn.headerFields
        conn.disconnect()
        return status to (body to headers)
    }

    @Test
    fun `completes full 6-stage Microsoft to Minecraft flow, persists encrypted tokens, and wipes on logout`() = runTest {
        val (server, endpoints) = startMockAuthServer(MockAuthConfig(hasEntitlement = true))
        val tempDir = Files.createTempDirectory("createmon-auth-test")
        val config = AuthConfig(microsoftClientId = "test-public-client-id", endpoints = endpoints)
        val service = MicrosoftAuthService(config)
        val vault = CredentialVaultFactory.createBestAvailable(tempDir.resolve("vault"))
        val manager = AccountManager(tempDir.resolve("config"), vault, service, config)

        try {
            val stages = mutableListOf<AuthStage>()
            val pkce = PkceGenerator.generate()
            assertTrue(pkce.codeVerifier.length >= 43)
            assertTrue(PkceGenerator.isValidVerifier(pkce.codeVerifier))
            assertTrue(pkce.codeChallenge.isNotBlank())

            val result = service.completeFromAuthorizationCode(
                clientId = "test-public-client-id",
                authCode = "sample-auth-code",
                redirectUri = "http://localhost:12345/callback",
                codeVerifier = pkce.codeVerifier,
                isSessionOnly = !vault.isPersistent,
                onStageChanged = { stages += it },
            )

            assertIs<AuthResult.Success>(result)
            assertTrue(result.tokens.entitlementVerified)
            assertEquals("AshTrainer", result.account.username)
            assertEquals("0123456789abcdef0123456789abcdef", result.account.uuid)
            assertTrue(AuthStage.VERIFYING_ENTITLEMENT in stages)
            assertTrue(AuthStage.COMPLETED in stages)

            manager.recordAuthenticatedSession(result)
            val launchCreds = manager.acquireValidLaunchToken()
            assertNotNull(launchCreds)
            assertEquals("mc-access-tok-999-valid-session", launchCreds.second)

            // Verify accounts.json on disk contains ZERO secrets
            val accountsJson = tempDir.resolve("config/accounts.json")
            if (Files.exists(accountsJson)) {
                val text = Files.readString(accountsJson)
                assertFalse(text.contains("mc-access-tok-999-valid-session"))
                assertFalse(text.contains("ms-ref-1"))
            }

            // Logout wipes vault
            manager.logout(result.account.uuid)
            assertNull(vault.loadTokens(result.account.uuid))
            assertTrue(manager.state.value.accounts.isEmpty())
            assertNull(manager.state.value.activeAccount)
        } finally {
            manager.close()
            server.stop(0)
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `loopback OAuth server enforces path, method, query limit, single-use replay, state CSRF, expiry, and XSS escaping`() = runTest {
        val state = "expected-anti-csrf-state-123456"

        // 1. Valid path/method/query-limit/replay + security headers
        LoopbackOAuthCallbackServer(expectedState = state).use { cb ->
            val base = "http://127.0.0.1:${cb.port}"

            // Wrong path -> 404 (does not consume callback)
            val (wrongPathStatus, _) = httpRequest("$base/other?state=$state&code=abc")
            assertEquals(404, wrongPathStatus)
            val (prefixPathStatus, _) = httpRequest("$base/callback/extra?state=$state&code=abc")
            assertEquals(404, prefixPathStatus)

            // Non-GET method -> 405 (does not consume callback)
            val (postStatus, _) = httpRequest("$base/callback?state=$state&code=abc", method = "POST")
            assertEquals(405, postStatus)

            // Oversized query -> 414 (does not consume callback)
            val huge = "x".repeat(LoopbackOAuthCallbackServer.MAX_QUERY_LENGTH + 64)
            val (tooLongStatus, _) = httpRequest("$base/callback?state=$state&code=$huge")
            assertEquals(414, tooLongStatus)

            // Valid GET callback succeeds and sets strict security headers
            val (okStatus, okResp) = httpRequest("$base/callback?state=$state&code=valid-auth-code")
            assertEquals(200, okStatus)
            val (okBody, okHeaders) = okResp
            fun header(name: String): String? =
                okHeaders.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
            assertTrue(okBody.contains("Signed In"))
            assertTrue(header("Cache-Control")?.contains("no-store") == true)
            assertEquals("nosniff", header("X-Content-Type-Options"))
            assertTrue(header("Content-Security-Policy")?.contains("default-src 'none'") == true)

            val callbackResult = cb.awaitCallback(timeoutMillis = 2_000L)
            assertEquals(OAuthCallbackResult.AuthorizationCode("valid-auth-code"), callbackResult)

            // Replayed callback -> 409 Conflict
            val (replayStatus, _) = httpRequest("$base/callback?state=$state&code=replayed-code")
            assertEquals(409, replayStatus)
        }

        // 2. Wrong / missing state -> 400 InvalidState
        LoopbackOAuthCallbackServer(expectedState = state).use { cb ->
            val (status, _) = httpRequest("http://127.0.0.1:${cb.port}/callback?state=wrong-state&code=abc")
            assertEquals(400, status)
            assertIs<OAuthCallbackResult.InvalidState>(cb.awaitCallback(timeoutMillis = 2_000L))
        }
        LoopbackOAuthCallbackServer(expectedState = state).use { cb ->
            val (status, _) = httpRequest("http://127.0.0.1:${cb.port}/callback?code=abc")
            assertEquals(400, status)
            assertIs<OAuthCallbackResult.InvalidState>(cb.awaitCallback(timeoutMillis = 2_000L))
        }

        // 3. XSS payload in error parameter must never render unescaped HTML tags
        LoopbackOAuthCallbackServer(expectedState = state).use { cb ->
            val xss = URLEncoder.encode("<script>alert(1)</script>", StandardCharsets.UTF_8)
            val (status, resp) = httpRequest("http://127.0.0.1:${cb.port}/callback?state=$state&error=$xss")
            assertEquals(200, status)
            assertFalse(resp.first.contains("<script>"), "Callback HTML must never echo unescaped script tags")
            assertIs<OAuthCallbackResult.Denied>(cb.awaitCallback(timeoutMillis = 2_000L))
        }

        // 4. Expired flow -> 410 Gone + Expired result
        LoopbackOAuthCallbackServer(
            expectedState = state,
            expiresAtEpochMillis = 1_000L,
            clockMillis = { 2_000L },
        ).use { cb ->
            val (status, _) = httpRequest("http://127.0.0.1:${cb.port}/callback?state=$state&code=abc")
            assertEquals(410, status)
            assertIs<OAuthCallbackResult.Expired>(cb.awaitCallback(timeoutMillis = 2_000L))
        }
    }

    @Test
    fun `distinguishes AppID pending rejection, generic 403, rate limit, outage, malformed JSON, Xbox errors, and invalid PKCE`() = runTest {
        val validVerifier = PkceGenerator.generate().codeVerifier

        // Invalid PKCE verifier rejected immediately before HTTP call
        MicrosoftAuthService(AuthConfig("test-client")).use { svc ->
            val badPkce = svc.completeFromAuthorizationCode("test-client", "code", "http://localhost/callback", "short", true)
            assertIs<AuthResult.Failure>(badPkce)
            assertIs<AuthError.InvalidCredentials>(badPkce.error)
        }

        // AppID registration pending (login_with_xbox HTTP 403 with Invalid app registration)
        run {
            val (srv, ep) = startMockAuthServer(
                MockAuthConfig(
                    mcLoginStatus = 403,
                    mcLoginBody = """{"path":"/authentication/login_with_xbox","errorMessage":"Invalid app registration, see https://aka.ms/mce-reviewappid"}""",
                )
            )
            MicrosoftAuthService(AuthConfig("test-client", ep)).use { svc ->
                val res = svc.completeFromAuthorizationCode("test-client", "c", "http://localhost/callback", validVerifier, true)
                assertIs<AuthResult.Failure>(res)
                assertIs<AuthError.AppRegistrationPending>(res.error)
            }
            srv.stop(0)
        }

        // Generic HTTP 403 on login_with_xbox (NOT invalid app registration) maps to InvalidCredentials
        run {
            val (srv, ep) = startMockAuthServer(
                MockAuthConfig(mcLoginStatus = 403, mcLoginBody = """{"error":"Forbidden"}""")
            )
            MicrosoftAuthService(AuthConfig("test-client", ep)).use { svc ->
                val res = svc.completeFromAuthorizationCode("test-client", "c", "http://localhost/callback", validVerifier, true)
                assertIs<AuthResult.Failure>(res)
                assertIs<AuthError.InvalidCredentials>(res.error)
            }
            srv.stop(0)
        }

        // HTTP 429 rate limiting
        run {
            val (srv, ep) = startMockAuthServer(MockAuthConfig(mcLoginStatus = 429, mcLoginBody = "{}"))
            MicrosoftAuthService(AuthConfig("test-client", ep)).use { svc ->
                val res = svc.completeFromAuthorizationCode("test-client", "c", "http://localhost/callback", validVerifier, true)
                assertIs<AuthResult.Failure>(res)
                assertIs<AuthError.RateLimited>(res.error)
            }
            srv.stop(0)
        }

        // HTTP 503 service outage
        run {
            val (srv, ep) = startMockAuthServer(MockAuthConfig(profileStatus = 503, profileBody = "Service Unavailable"))
            MicrosoftAuthService(AuthConfig("test-client", ep)).use { svc ->
                val res = svc.completeFromAuthorizationCode("test-client", "c", "http://localhost/callback", validVerifier, true)
                assertIs<AuthResult.Failure>(res)
                assertIs<AuthError.ServiceUnavailable>(res.error)
            }
            srv.stop(0)
        }

        // HTTP 404 on profile -> NoMinecraftOwnership; malformed profile JSON -> InvalidServiceResponse
        run {
            val (srv404, ep404) = startMockAuthServer(MockAuthConfig(profileStatus = 404, profileBody = """{"error":"NOT_FOUND"}"""))
            MicrosoftAuthService(AuthConfig("test-client", ep404)).use { svc ->
                val res = svc.completeFromAuthorizationCode("test-client", "c", "http://localhost/callback", validVerifier, true)
                assertIs<AuthResult.Failure>(res)
                assertIs<AuthError.NoMinecraftOwnership>(res.error)
            }
            srv404.stop(0)

            val (srvBadJson, epBadJson) = startMockAuthServer(MockAuthConfig(profileBody = "{not-valid-json"))
            MicrosoftAuthService(AuthConfig("test-client", epBadJson)).use { svc ->
                val res = svc.completeFromAuthorizationCode("test-client", "c", "http://localhost/callback", validVerifier, true)
                assertIs<AuthResult.Failure>(res)
                assertIs<AuthError.InvalidServiceResponse>(res.error)
            }
            srvBadJson.stop(0)
        }

        // Missing entitlement + Xbox XErr codes (child, no profile, region, suspended)
        val xerrCases = listOf(
            2148916238L to AuthError.XboxChildAccount::class,
            2148916233L to AuthError.XboxNoProfile::class,
            2148916235L to AuthError.XboxRegionUnavailable::class,
            2148916227L to AuthError.XboxAccountSuspended::class,
        )
        for ((xerr, expectedType) in xerrCases) {
            val (srv, ep) = startMockAuthServer(MockAuthConfig(xstsXErr = xerr))
            MicrosoftAuthService(AuthConfig("test-client", ep)).use { svc ->
                val res = svc.completeFromAuthorizationCode("test-client", "c", "http://localhost/callback", validVerifier, true)
                assertIs<AuthResult.Failure>(res)
                assertTrue(expectedType.isInstance(res.error), "Expected ${expectedType.simpleName} for XErr=$xerr, got ${res.error}")
            }
            srv.stop(0)
        }

        val (noGameServer, noGameEndpoints) = startMockAuthServer(MockAuthConfig(hasEntitlement = false))
        MicrosoftAuthService(AuthConfig("test-client", noGameEndpoints)).use { svcNoGame ->
            val res = svcNoGame.completeFromAuthorizationCode("test-client", "c", "http://localhost/callback", validVerifier, true)
            assertIs<AuthResult.Failure>(res)
            assertIs<AuthError.NoMinecraftOwnership>(res.error)
        }
        noGameServer.stop(0)
    }

    @Test
    fun `handles callback timeout, revoked refresh vault wipe, concurrent sign-in rejection, and multi-account isolation`() = runTest {
        val tempDir = Files.createTempDirectory("createmon-auth-lifecycle-test")
        val (revokedSrv, revokedEp) = startMockAuthServer(
            MockAuthConfig(
                tokenStatus = 400,
                tokenBody = """{"error":"invalid_grant","error_description":"Refresh token revoked"}""",
            )
        )
        try {
            // 1. Callback timeout cleanly returns CallbackTimeout
            MicrosoftAuthService(
                config = AuthConfig("test-client", revokedEp),
                callbackTimeoutMillis = 150L,
            ).use { shortTimeoutSvc ->
                val timeoutRes = shortTimeoutSvc.signInInteractive(
                    isSessionOnly = true,
                    browserLauncher = { /* User closes browser without completing */ },
                )
                assertIs<AuthResult.Failure>(timeoutRes)
                assertIs<AuthError.CallbackTimeout>(timeoutRes.error)
            }

            // 2. Revoked refresh token automatically wipes cached tokens from vault
            val vault = SessionOnlyCredentialVault()
            val config = AuthConfig("test-client", revokedEp)
            val svc = MicrosoftAuthService(config, callbackTimeoutMillis = 5_000L)
            val manager = AccountManager(tempDir.resolve("config"), vault, svc, config)
            try {
                val now = Instant.now().epochSecond
                val acctA = MinecraftAccount(
                    uuid = "11111111111111111111111111111111",
                    username = "TrainerOne",
                    addedAtEpochSeconds = now,
                    isSessionOnly = true,
                )
                val acctB = MinecraftAccount(
                    uuid = "22222222222222222222222222222222",
                    username = "TrainerTwo",
                    addedAtEpochSeconds = now,
                    isSessionOnly = true,
                )

                // Record Account A with expired MC token and refresh token, Account B with valid MC token
                manager.recordAuthenticatedSession(
                    AuthResult.Success(
                        acctA,
                        StoredAccountTokens(
                            msAccessToken = "ms-a",
                            msRefreshToken = "revoked-refresh-token",
                            msExpiresAtEpochSeconds = now - 600,
                            minecraftAccessToken = "expired-mc-token-value",
                            minecraftExpiresAtEpochSeconds = now - 600,
                            entitlementVerified = true,
                        ),
                    )
                )
                manager.recordAuthenticatedSession(
                    AuthResult.Success(
                        acctB,
                        StoredAccountTokens(
                            msAccessToken = "ms-b",
                            msRefreshToken = "refresh-b",
                            msExpiresAtEpochSeconds = now + 3600,
                            minecraftAccessToken = "valid-mc-token-trainer-two",
                            minecraftExpiresAtEpochSeconds = now + 3600,
                            entitlementVerified = true,
                        ),
                    )
                )

                // Switching active account isolates tokens cleanly
                manager.selectActiveAccount(acctB.uuid)
                val credsB = manager.acquireValidLaunchToken()
                assertNotNull(credsB)
                assertEquals(acctB.uuid, credsB.first.uuid)
                assertEquals("valid-mc-token-trainer-two", credsB.second)

                // Switching to Account A triggers refresh -> invalid_grant -> wipes Account A vault tokens only
                manager.selectActiveAccount(acctA.uuid)
                val credsA = manager.acquireValidLaunchToken()
                assertNull(credsA)
                assertNull(vault.loadTokens(acctA.uuid), "Revoked account tokens must be wiped from vault")
                assertNotNull(vault.loadTokens(acctB.uuid), "Other account tokens must remain intact")

                // 3. Concurrent sign-in rejected with AlreadyInProgress
                val browserOpened = CompletableDeferred<String>()
                val firstJob = async {
                    manager.signInInteractive(browserLauncher = { url -> browserOpened.complete(url) })
                }
                val authorizeUrl = browserOpened.await()
                val secondAttempt = manager.signInInteractive(browserLauncher = {})
                assertIs<AuthResult.Failure>(secondAttempt)
                assertIs<AuthError.AlreadyInProgress>(secondAttempt.error)

                // Unblock first sign-in cleanly via cancel callback
                val redirectParam = URI(authorizeUrl).rawQuery.split('&')
                    .first { it.startsWith("redirect_uri=") }.substringAfter('=')
                val stateParam = URI(authorizeUrl).rawQuery.split('&')
                    .first { it.startsWith("state=") }.substringAfter('=')
                val decodedRedirect = java.net.URLDecoder.decode(redirectParam, StandardCharsets.UTF_8)
                    .replace("localhost", "127.0.0.1")
                httpRequest("$decodedRedirect?state=$stateParam&error=access_denied")
                assertIs<AuthResult.Failure>(firstJob.await())
            } finally {
                manager.close()
            }
        } finally {
            revokedSrv.stop(0)
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `unconfigured OAuth client ID cleanly reports NotConfigured without inventing credentials`() = runTest {
        assertEquals("14d2899e-135a-421a-baa2-c8e9e8d995b7", AuthConfig.DEFAULT_MICROSOFT_CLIENT_ID)
        val svc = MicrosoftAuthService(AuthConfig(microsoftClientId = null))
        try {
            val res = svc.signInInteractive(isSessionOnly = true)
            assertIs<AuthResult.Failure>(res)
            assertIs<AuthError.NotConfigured>(res.error)
        } finally {
            svc.close()
        }
    }

    @Test
    fun `macOS Keychain vault passes Base64 secret over stdin only, never argv, and round-trips cleanly`() {
        val stored = mutableMapOf<String, String>()
        val capturedArgs = mutableListOf<List<String>>()
        val capturedStdins = mutableListOf<String?>()

        val fakeRunner = object : VaultCommandRunner {
            override fun run(args: List<String>, stdinBytes: ByteArray?, timeoutSeconds: Long): VaultCommandOutput {
                capturedArgs += args
                val stdinText = stdinBytes?.let { String(it.copyOf(), StandardCharsets.UTF_8) }
                capturedStdins += stdinText
                return when {
                    args == listOf(MacOsKeychainCredentialVault.SECURITY_BIN, "default-keychain") ->
                        VaultCommandOutput(0, "\"/Users/test/Library/Keychains/login.keychain-db\"\n".toByteArray(StandardCharsets.UTF_8))

                    args == listOf(MacOsKeychainCredentialVault.SECURITY_BIN, "-i") -> {
                        val line = stdinText.orEmpty().trim()
                        val account = Regex("-a\\s+(\\S+)").find(line)?.groupValues?.get(1) ?: error("Missing -a")
                        val secret = line.substringAfter(" -w ")
                        stored[account] = secret
                        VaultCommandOutput(0, ByteArray(0))
                    }

                    args.getOrNull(1) == "find-generic-password" -> {
                        val account = args[args.indexOf("-a") + 1]
                        val secret = stored[account]
                        if (secret == null) {
                            VaultCommandOutput(44, ByteArray(0))
                        } else {
                            VaultCommandOutput(0, "$secret\n".toByteArray(StandardCharsets.UTF_8))
                        }
                    }

                    args.getOrNull(1) == "delete-generic-password" -> {
                        val account = args[args.indexOf("-a") + 1]
                        stored.remove(account)
                        VaultCommandOutput(0, ByteArray(0))
                    }

                    else -> VaultCommandOutput(1, ByteArray(0))
                }
            }
        }

        assertTrue(MacOsKeychainCredentialVault.isAvailable(fakeRunner))
        val unavailableRunner = object : VaultCommandRunner {
            override fun run(args: List<String>, stdinBytes: ByteArray?, timeoutSeconds: Long) =
                VaultCommandOutput(1, ByteArray(0))
        }
        assertFalse(MacOsKeychainCredentialVault.isAvailable(unavailableRunner))

        val vault = MacOsKeychainCredentialVault(runner = fakeRunner)
        val uuid = "0123456789abcdef0123456789abcdef"
        val tokens = StoredAccountTokens(
            msAccessToken = "secret-ms-access-xyz",
            msRefreshToken = "secret-ms-refresh-abc",
            msExpiresAtEpochSeconds = 2_000_000_000L,
            minecraftAccessToken = "secret-mc-jwt-999",
            minecraftExpiresAtEpochSeconds = 2_000_000_000L,
            entitlementVerified = true,
        )

        vault.saveTokens(uuid, tokens)

        // Secrets must NEVER appear in command-line arguments
        capturedArgs.forEach { argv ->
            val joined = argv.joinToString(" ")
            assertFalse(joined.contains("secret-ms-access-xyz"))
            assertFalse(joined.contains("secret-ms-refresh-abc"))
            assertFalse(joined.contains("secret-mc-jwt-999"))
        }
        // Interactive mode stdin was used for saveTokens
        assertTrue(capturedArgs.any { it == listOf(MacOsKeychainCredentialVault.SECURITY_BIN, "-i") })
        assertTrue(capturedStdins.any { it != null && it.startsWith("add-generic-password -U -a $uuid") })

        val loaded = vault.loadTokens(uuid)
        assertEquals(tokens, loaded)

        vault.deleteTokens(uuid)
        assertNull(vault.loadTokens(uuid))
    }

    @Test
    fun `loopback callback server blocks forged DNS-rebinding Host header and authorize URL rejects non-loopback HTTP`() = runTest {
        val state = "anti-csrf-host-check-state"
        LoopbackOAuthCallbackServer(expectedState = state).use { cb ->
            // Send raw HTTP request with forged Host header to simulate DNS rebinding
            java.net.Socket("127.0.0.1", cb.port).use { sock ->
                sock.soTimeout = 3_000
                val rawReq = "GET /callback?state=$state&code=stolen-code HTTP/1.1\r\nHost: evil.example:${cb.port}\r\nConnection: close\r\n\r\n"
                sock.getOutputStream().write(rawReq.toByteArray(StandardCharsets.US_ASCII))
                sock.getOutputStream().flush()
                val statusLine = sock.getInputStream().bufferedReader(StandardCharsets.US_ASCII).readLine().orEmpty()
                assertTrue(statusLine.contains("403"), "Expected 403 Forbidden for forged Host header, got: $statusLine")
            }

            // Callback slot must still be unconsumed so a legitimate loopback request succeeds
            val (okStatus, _) = httpRequest("http://127.0.0.1:${cb.port}/callback?state=$state&code=legit-code")
            assertEquals(200, okStatus)
            assertEquals(OAuthCallbackResult.AuthorizationCode("legit-code"), cb.awaitCallback(2_000L))
        }

        // PkceGenerator.buildAuthorizeUrl must reject non-loopback plaintext HTTP endpoints
        val pkce = PkceGenerator.generate()
        val failed = runCatching {
            PkceGenerator.buildAuthorizeUrl(
                authorizeEndpoint = "http://evil.example/authorize",
                clientId = "test-client",
                redirectUri = "http://localhost:12345/callback",
                pkce = pkce,
            )
        }.isFailure
        assertTrue(failed, "Expected non-loopback HTTP authorize endpoint to be rejected")
    }

    @Test
    fun `AccountManager purges vault on refresh UUID mismatch and clearAllAccounts wipes vault and accounts file`() = runTest {
        val tempDir = Files.createTempDirectory("createmon-acct-security-test")
        // Mock server returns profile UUID "0123456789abcdef0123456789abcdef" on refresh
        val (server, endpoints) = startMockAuthServer(MockAuthConfig(hasEntitlement = true))
        val vault = SessionOnlyCredentialVault()
        val config = AuthConfig("test-client", endpoints)
        val svc = MicrosoftAuthService(config)
        val manager = AccountManager(tempDir.resolve("config"), vault, svc, config)
        try {
            val now = Instant.now().epochSecond
            val originalUuid = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
            val otherUuid = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
            manager.recordAuthenticatedSession(
                AuthResult.Success(
                    MinecraftAccount(originalUuid, "OriginalTrainer", addedAtEpochSeconds = now, isSessionOnly = true),
                    StoredAccountTokens(
                        msAccessToken = "ms-old",
                        msRefreshToken = "ms-refresh-returns-different-user",
                        msExpiresAtEpochSeconds = now - 600,
                        minecraftAccessToken = "expired-mc",
                        minecraftExpiresAtEpochSeconds = now - 600,
                        entitlementVerified = true,
                    ),
                )
            )
            manager.recordAuthenticatedSession(
                AuthResult.Success(
                    MinecraftAccount(otherUuid, "SecondTrainer", addedAtEpochSeconds = now, isSessionOnly = true),
                    StoredAccountTokens(
                        msAccessToken = "ms-2",
                        msRefreshToken = "ms-ref-2",
                        msExpiresAtEpochSeconds = now + 3600,
                        minecraftAccessToken = "valid-mc-2",
                        minecraftExpiresAtEpochSeconds = now + 3600,
                        entitlementVerified = true,
                    ),
                )
            )

            // Switching to originalUuid triggers refresh which returns a DIFFERENT UUID -> must fail closed and purge vault
            manager.selectActiveAccount(originalUuid)
            val mismatchCreds = manager.acquireValidLaunchToken()
            assertNull(mismatchCreds, "Refresh returning mismatched Minecraft UUID must fail closed")
            assertNull(vault.loadTokens(originalUuid), "Vault tokens for mismatched account must be purged")

            // clearAllAccounts wipes remaining vault tokens, state, and accounts.json on disk
            manager.clearAllAccounts()
            assertTrue(manager.state.value.accounts.isEmpty())
            assertNull(manager.state.value.activeAccount)
            assertNull(vault.loadTokens(otherUuid))
            assertFalse(Files.exists(tempDir.resolve("config/accounts.json")))
        } finally {
            manager.close()
            server.stop(0)
            tempDir.toFile().deleteRecursively()
        }
    }
}
