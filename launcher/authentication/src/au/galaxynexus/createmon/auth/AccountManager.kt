/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.auth

import au.galaxynexus.createmon.core.security.LogRedactor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
private data class AccountRegistryFile(
    val schemaVersion: Int = 1,
    val activeAccountUuid: String? = null,
    val accounts: List<MinecraftAccount> = emptyList(),
)

/**
 * Manages multiple legitimate Minecraft Java Edition accounts, storing non-sensitive
 * profile metadata in `config/accounts.json` and storing all OAuth/Minecraft tokens
 * strictly inside [CredentialVault].
 */
class AccountManager(
    private val configDir: Path,
    private val vault: CredentialVault,
    private val authService: MicrosoftAuthService,
    private val authConfig: AuthConfig = AuthConfig(),
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(AccountManager::class.java)
    private val mutex = Mutex()
    private val signInInProgress = AtomicBoolean(false)
    private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true }
    private val registryFile: Path get() = configDir.resolve("accounts.json")

    private val _state = MutableStateFlow(
        AccountManagerState(
            vaultBackendName = vault.backendName,
            isPersistentVaultAvailable = vault.isPersistent,
            isClientIdConfigured = authConfig.isConfigured,
        )
    )
    val state: StateFlow<AccountManagerState> = _state.asStateFlow()

    suspend fun load() = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!Files.isRegularFile(registryFile)) return@withContext
            runCatching {
                val reg = json.decodeFromString<AccountRegistryFile>(
                    Files.readString(registryFile, StandardCharsets.UTF_8)
                )
                // Only keep persisted accounts (drop session-only entries)
                val valid = reg.accounts.filter { !it.isSessionOnly }
                _state.update {
                    it.copy(
                        accounts = valid,
                        activeAccountUuid = reg.activeAccountUuid?.takeIf { id -> valid.any { a -> a.uuid == id } }
                            ?: valid.firstOrNull()?.uuid,
                    )
                }
            }.onFailure { e ->
                logger.warn("Unable to load accounts registry: {}", LogRedactor.redact(e.message ?: e::class.simpleName.orEmpty()))
            }
        }
    }

    suspend fun signInInteractive(
        browserLauncher: (String) -> Unit = MicrosoftAuthService::openSystemBrowser,
    ): AuthResult {
        if (!signInInProgress.compareAndSet(false, true)) {
            return AuthResult.Failure(AuthError.AlreadyInProgress)
        }
        return try {
            mutex.withLock {
                _state.update { it.copy(lastError = null) }
                val result = authService.signInInteractive(
                    isSessionOnly = !vault.isPersistent,
                    onStageChanged = { stage -> _state.update { it.copy(stage = stage) } },
                    browserLauncher = browserLauncher,
                )
                handleAuthResultLocked(result)
            }
        } finally {
            signInInProgress.set(false)
        }
    }

    internal suspend fun recordAuthenticatedSession(result: AuthResult.Success) = mutex.withLock {
        require(result.tokens.entitlementVerified) {
            "Cannot record an authenticated session without verified Minecraft entitlement"
        }
        handleAuthResultLocked(result)
    }

    suspend fun selectActiveAccount(uuid: String) = mutex.withLock {
        val current = _state.value
        if (current.accounts.none { it.uuid == uuid }) return@withLock
        _state.update { it.copy(activeAccountUuid = uuid, lastError = null) }
        persistRegistry()
    }

    suspend fun logout(uuid: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            vault.deleteTokens(uuid)
        }
        val remaining = _state.value.accounts.filterNot { it.uuid == uuid }
        val nextActive = if (_state.value.activeAccountUuid == uuid) remaining.firstOrNull()?.uuid else _state.value.activeAccountUuid
        _state.update {
            it.copy(
                accounts = remaining,
                activeAccountUuid = nextActive,
                stage = AuthStage.IDLE,
                lastError = null,
            )
        }
        persistRegistry()
        logger.info("Signed out Minecraft account and wiped vault credentials")
    }

    suspend fun clearAllAccounts() = mutex.withLock {
        val allAccounts = _state.value.accounts
        withContext(Dispatchers.IO) {
            for (account in allAccounts) {
                vault.deleteTokens(account.uuid)
            }
            runCatching { Files.deleteIfExists(registryFile) }
        }
        _state.update {
            it.copy(
                accounts = emptyList(),
                activeAccountUuid = null,
                stage = AuthStage.IDLE,
                lastError = null,
            )
        }
        logger.info("Cleared all local Minecraft accounts and wiped all stored credentials")
    }

    suspend fun acquireValidLaunchToken(uuid: String? = _state.value.activeAccount?.uuid): Pair<MinecraftAccount, String>? =
        mutex.withLock {
            val targetUuid = uuid ?: return@withLock null
            val account = _state.value.accounts.firstOrNull { it.uuid == targetUuid } ?: return@withLock null
            val stored = withContext(Dispatchers.IO) { vault.loadTokens(targetUuid) } ?: return@withLock null

            val now = Instant.now().epochSecond
            if (stored.isValidForLaunch(now)) {
                return@withLock account to stored.minecraftAccessToken
            }

            val refresh = stored.msRefreshToken?.takeIf { it.isNotBlank() }
            if (refresh == null) {
                withContext(Dispatchers.IO) { vault.deleteTokens(targetUuid) }
                _state.update {
                    it.copy(
                        stage = AuthStage.FAILED,
                        lastError = "Session expired and cannot be refreshed. Please sign in again.",
                    )
                }
                return@withLock null
            }

            val refreshed = authService.refreshSession(
                refreshToken = refresh,
                isSessionOnly = !vault.isPersistent,
                onStageChanged = { stage -> _state.update { it.copy(stage = stage) } },
            )
            return@withLock when (refreshed) {
                is AuthResult.Success -> {
                    if (!refreshed.account.uuid.equals(targetUuid, ignoreCase = true)) {
                        withContext(Dispatchers.IO) { vault.deleteTokens(targetUuid) }
                        logger.warn("Rejected refreshed session due to account UUID mismatch")
                        _state.update {
                            it.copy(
                                stage = AuthStage.FAILED,
                                lastError = "Refreshed session did not match the selected Minecraft account. Please sign in again.",
                            )
                        }
                        null
                    } else if (!refreshed.tokens.entitlementVerified) {
                        withContext(Dispatchers.IO) { vault.deleteTokens(targetUuid) }
                        _state.update {
                            it.copy(
                                stage = AuthStage.FAILED,
                                lastError = AuthError.NoMinecraftOwnership.userMessage,
                            )
                        }
                        null
                    } else {
                        val persisted = handleAuthResultLocked(refreshed)
                        if (persisted is AuthResult.Success) {
                            refreshed.account to refreshed.tokens.minecraftAccessToken
                        } else {
                            null
                        }
                    }
                }

                is AuthResult.Failure -> {
                    val shouldPurgeVault = when (val err = refreshed.error) {
                        is AuthError.TokenRefreshFailed -> err.isRevoked
                        is AuthError.InvalidCredentials,
                        is AuthError.NoMinecraftOwnership -> true
                        else -> false
                    }
                    if (shouldPurgeVault) {
                        withContext(Dispatchers.IO) { vault.deleteTokens(targetUuid) }
                        logger.info("Cleared revoked or invalid cached credentials from vault")
                    }
                    _state.update {
                        it.copy(
                            stage = AuthStage.FAILED,
                            lastError = refreshed.error.userMessage,
                        )
                    }
                    null
                }
            }
        }

    private suspend fun handleAuthResultLocked(result: AuthResult): AuthResult {
        return when (result) {
            is AuthResult.Success -> {
                val saveOutcome = runCatching {
                    withContext(Dispatchers.IO) {
                        vault.saveTokens(result.account.uuid, result.tokens)
                    }
                }
                if (saveOutcome.isFailure) {
                    val reason = LogRedactor.redact(
                        saveOutcome.exceptionOrNull()?.message
                            ?: saveOutcome.exceptionOrNull()?.let { it::class.simpleName }.orEmpty()
                    )
                    logger.warn("Failed to persist tokens in credential vault ({}): {}", vault.backendName, reason)
                    val failure = AuthResult.Failure(
                        AuthError.Unexpected("Unable to store credentials in ${vault.backendName}. Please verify OS credential storage access and try again.")
                    )
                    _state.update {
                        it.copy(
                            stage = AuthStage.FAILED,
                            lastError = failure.error.userMessage,
                        )
                    }
                    return failure
                }

                val updatedList = _state.value.accounts.filterNot { it.uuid == result.account.uuid } + result.account
                _state.update {
                    it.copy(
                        accounts = updatedList,
                        activeAccountUuid = result.account.uuid,
                        stage = AuthStage.COMPLETED,
                        lastError = null,
                    )
                }
                if (vault.isPersistent) {
                    persistRegistry()
                }
                logger.info("Authenticated legitimate Minecraft account '{}'", result.account.username)
                result
            }

            is AuthResult.Failure -> {
                _state.update {
                    it.copy(
                        stage = AuthStage.FAILED,
                        lastError = result.error.userMessage,
                    )
                }
                result
            }
        }
    }

    private suspend fun persistRegistry() = withContext(Dispatchers.IO) {
        Files.createDirectories(configDir)
        val persisted = _state.value.accounts.filterNot { it.isSessionOnly }
        val payload = AccountRegistryFile(
            activeAccountUuid = _state.value.activeAccountUuid?.takeIf { id -> persisted.any { it.uuid == id } },
            accounts = persisted,
        )
        val tmp = configDir.resolve("accounts.json.tmp")
        Files.writeString(tmp, json.encodeToString(payload), StandardCharsets.UTF_8)
        try {
            Files.move(tmp, registryFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, registryFile, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override fun close() {
        authService.close()
    }
}
