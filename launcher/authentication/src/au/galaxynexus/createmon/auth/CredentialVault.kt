/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.auth

import au.galaxynexus.createmon.platform.DesktopOs
import au.galaxynexus.createmon.platform.OsPaths
import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Operating-system-backed secure credential storage abstraction.
 * Never persists unencrypted OAuth or Minecraft tokens to disk.
 */
interface CredentialVault {
    val backendName: String
    val isPersistent: Boolean

    fun saveTokens(accountUuid: String, tokens: StoredAccountTokens)
    fun loadTokens(accountUuid: String): StoredAccountTokens?
    fun deleteTokens(accountUuid: String)
}

/**
 * Windows DPAPI user-scoped encrypted credential vault using JNA Crypt32Util.
 * Data encrypted with DPAPI can only be decrypted by the same Windows user account on the same machine.
 */
class WindowsDpapiCredentialVault(
    private val vaultDir: Path,
) : CredentialVault {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val safeIdRegex = Regex("^[a-fA-F0-9\\-]{8,64}$")

    override val backendName: String = "Windows DPAPI (Encrypted)"
    override val isPersistent: Boolean = true

    override fun saveTokens(accountUuid: String, tokens: StoredAccountTokens) {
        val file = tokenFile(accountUuid)
        Files.createDirectories(vaultDir)
        val plaintext = json.encodeToString(tokens).toByteArray(StandardCharsets.UTF_8)
        val encrypted = try {
            Crypt32Util.cryptProtectData(plaintext)
        } finally {
            Arrays.fill(plaintext, 0)
        }
        val tmp = vaultDir.resolve("${file.fileName}.tmp")
        Files.write(tmp, encrypted)
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override fun loadTokens(accountUuid: String): StoredAccountTokens? {
        val file = tokenFile(accountUuid)
        if (!Files.isRegularFile(file)) return null
        return runCatching {
            val encrypted = Files.readAllBytes(file)
            val decrypted = Crypt32Util.cryptUnprotectData(encrypted)
            try {
                json.decodeFromString<StoredAccountTokens>(String(decrypted, StandardCharsets.UTF_8))
            } finally {
                Arrays.fill(decrypted, 0)
            }
        }.getOrNull()
    }

    override fun deleteTokens(accountUuid: String) {
        runCatching { Files.deleteIfExists(tokenFile(accountUuid)) }
    }

    private fun tokenFile(accountUuid: String): Path {
        require(safeIdRegex.matches(accountUuid)) { "Invalid account UUID format" }
        return vaultDir.resolve("$accountUuid.dpapi")
    }
}

/**
 * Linux Secret Service (`libsecret` via `secret-tool`) vault passing secret payload via stdin.
 */
class LinuxSecretServiceVault : CredentialVault {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val safeIdRegex = Regex("^[a-fA-F0-9\\-]{8,64}$")

    override val backendName: String = "Linux Secret Service (libsecret)"
    override val isPersistent: Boolean = true

    override fun saveTokens(accountUuid: String, tokens: StoredAccountTokens) {
        validateAccountId(accountUuid)
        val proc = ProcessBuilder(
            "secret-tool", "store",
            "--label=Createmon Adventures Minecraft Account",
            "application", "createmon-adventures-launcher",
            "account_uuid", accountUuid,
        ).start()
        val payload = json.encodeToString(tokens).toByteArray(StandardCharsets.UTF_8)
        try {
            proc.outputStream.use { out -> out.write(payload) }
        } finally {
            Arrays.fill(payload, 0)
        }
        if (!proc.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            throw IllegalStateException("secret-tool store timed out")
        }
        val code = proc.exitValue()
        if (code != 0) throw IllegalStateException("secret-tool store exited with code $code")
    }

    override fun loadTokens(accountUuid: String): StoredAccountTokens? {
        validateAccountId(accountUuid)
        return runCatching {
            val proc = ProcessBuilder(
                "secret-tool", "lookup",
                "application", "createmon-adventures-launcher",
                "account_uuid", accountUuid,
            ).start()
            val rawBytes = proc.inputStream.use { it.readAllBytes() }
            try {
                val finished = proc.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                    return@runCatching null
                }
                val text = String(rawBytes, StandardCharsets.UTF_8).trim()
                if (proc.exitValue() == 0 && text.isNotBlank()) {
                    json.decodeFromString<StoredAccountTokens>(text)
                } else {
                    null
                }
            } finally {
                Arrays.fill(rawBytes, 0)
            }
        }.getOrNull()
    }

    override fun deleteTokens(accountUuid: String) {
        validateAccountId(accountUuid)
        runCatching {
            val proc = ProcessBuilder(
                "secret-tool", "clear",
                "application", "createmon-adventures-launcher",
                "account_uuid", accountUuid,
            ).start()
            if (!proc.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
            }
        }
    }

    private fun validateAccountId(accountUuid: String) {
        require(safeIdRegex.matches(accountUuid)) { "Invalid account UUID format" }
    }

    companion object {
        private const val PROCESS_TIMEOUT_SECONDS: Long = 10L

        fun isAvailable(): Boolean = runCatching {
            val proc = ProcessBuilder("which", "secret-tool").start()
            proc.waitFor(5L, TimeUnit.SECONDS) && proc.exitValue() == 0
        }.getOrDefault(false)
    }
}

/**
 * Minimal process execution abstraction used by [MacOsKeychainCredentialVault] for deterministic testing.
 */
internal data class VaultCommandOutput(
    val exitCode: Int,
    val stdout: ByteArray,
)

internal fun interface VaultCommandRunner {
    fun run(args: List<String>, stdinBytes: ByteArray?, timeoutSeconds: Long): VaultCommandOutput
}

internal object ProcessVaultCommandRunner : VaultCommandRunner {
    override fun run(args: List<String>, stdinBytes: ByteArray?, timeoutSeconds: Long): VaultCommandOutput {
        val proc = ProcessBuilder(args).start()
        if (stdinBytes != null) {
            proc.outputStream.use { out -> out.write(stdinBytes) }
        } else {
            proc.outputStream.close()
        }
        val stdout = proc.inputStream.use { it.readAllBytes() }
        if (!proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            Arrays.fill(stdout, 0)
            throw IllegalStateException("Keychain command timed out after ${timeoutSeconds}s")
        }
        return VaultCommandOutput(exitCode = proc.exitValue(), stdout = stdout)
    }
}

/**
 * macOS Keychain credential vault using `/usr/bin/security`.
 *
 * Security properties:
 * - Writes secrets exclusively over stdin using `/usr/bin/security -i` (interactive mode) so tokens
 *   never appear in process command-line arguments (`argv` / `ps`).
 * - Encodes JSON payload as standard Base64 (`[A-Za-z0-9+/=]`) before passing to `security -i`,
 *   preventing whitespace/quote/command injection in interactive mode.
 * - Zeroes plaintext and Base64 byte buffers in `finally` blocks after use.
 */
class MacOsKeychainCredentialVault internal constructor(
    private val runner: VaultCommandRunner = ProcessVaultCommandRunner,
) : CredentialVault {
    constructor() : this(ProcessVaultCommandRunner)

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val safeIdRegex = Regex("^[a-fA-F0-9\\-]{8,64}$")

    override val backendName: String = "macOS Keychain"
    override val isPersistent: Boolean = true

    override fun saveTokens(accountUuid: String, tokens: StoredAccountTokens) {
        validateAccountId(accountUuid)
        val plaintext = json.encodeToString(tokens).toByteArray(StandardCharsets.UTF_8)
        val encoded = try {
            java.util.Base64.getEncoder().encode(plaintext)
        } finally {
            Arrays.fill(plaintext, 0)
        }
        val prefix = "add-generic-password -U -a $accountUuid -s $SERVICE_NAME -l \"$ITEM_LABEL\" -w "
            .toByteArray(StandardCharsets.UTF_8)
        val commandBytes = ByteArray(prefix.size + encoded.size + 1)
        System.arraycopy(prefix, 0, commandBytes, 0, prefix.size)
        System.arraycopy(encoded, 0, commandBytes, prefix.size, encoded.size)
        commandBytes[commandBytes.lastIndex] = '\n'.code.toByte()
        Arrays.fill(encoded, 0)

        val result = try {
            runner.run(
                args = listOf(SECURITY_BIN, "-i"),
                stdinBytes = commandBytes,
                timeoutSeconds = PROCESS_TIMEOUT_SECONDS,
            )
        } finally {
            Arrays.fill(commandBytes, 0)
        }
        Arrays.fill(result.stdout, 0)
        if (result.exitCode != 0) {
            throw IllegalStateException("macOS Keychain store failed with exit code ${result.exitCode}")
        }
    }

    override fun loadTokens(accountUuid: String): StoredAccountTokens? {
        validateAccountId(accountUuid)
        return runCatching {
            val result = runner.run(
                args = listOf(
                    SECURITY_BIN,
                    "find-generic-password",
                    "-a", accountUuid,
                    "-s", SERVICE_NAME,
                    "-w",
                ),
                stdinBytes = null,
                timeoutSeconds = PROCESS_TIMEOUT_SECONDS,
            )
            try {
                if (result.exitCode != 0 || result.stdout.isEmpty()) return@runCatching null
                val rawBase64 = String(result.stdout, StandardCharsets.UTF_8).trim()
                if (rawBase64.isEmpty()) return@runCatching null
                val decoded = java.util.Base64.getDecoder().decode(rawBase64)
                try {
                    json.decodeFromString<StoredAccountTokens>(String(decoded, StandardCharsets.UTF_8))
                } finally {
                    Arrays.fill(decoded, 0)
                }
            } finally {
                Arrays.fill(result.stdout, 0)
            }
        }.getOrNull()
    }

    override fun deleteTokens(accountUuid: String) {
        validateAccountId(accountUuid)
        runCatching {
            val result = runner.run(
                args = listOf(
                    SECURITY_BIN,
                    "delete-generic-password",
                    "-a", accountUuid,
                    "-s", SERVICE_NAME,
                ),
                stdinBytes = null,
                timeoutSeconds = PROCESS_TIMEOUT_SECONDS,
            )
            Arrays.fill(result.stdout, 0)
        }
    }

    private fun validateAccountId(accountUuid: String) {
        require(safeIdRegex.matches(accountUuid)) { "Invalid account UUID format" }
    }

    companion object {
        const val SERVICE_NAME: String = "au.galaxynexus.createmon.launcher"
        const val ITEM_LABEL: String = "Createmon Adventures Minecraft Account"
        const val SECURITY_BIN: String = "/usr/bin/security"
        private const val PROCESS_TIMEOUT_SECONDS: Long = 10L

        fun isAvailable(): Boolean = isAvailable(ProcessVaultCommandRunner)

        internal fun isAvailable(runner: VaultCommandRunner): Boolean = runCatching {
            val result = runner.run(
                args = listOf(SECURITY_BIN, "default-keychain"),
                stdinBytes = null,
                timeoutSeconds = 5L,
            )
            Arrays.fill(result.stdout, 0)
            result.exitCode == 0
        }.getOrDefault(false)
    }
}

/**
 * Explicit session-only in-memory credential vault used when no OS secure storage is available.
 * Never silently writes unencrypted tokens to disk.
 */
class SessionOnlyCredentialVault : CredentialVault {
    private val memory = ConcurrentHashMap<String, StoredAccountTokens>()

    override val backendName: String = "Session-Only Memory Vault (No Plaintext Disk Storage)"
    override val isPersistent: Boolean = false

    override fun saveTokens(accountUuid: String, tokens: StoredAccountTokens) {
        memory[accountUuid] = tokens
    }

    override fun loadTokens(accountUuid: String): StoredAccountTokens? = memory[accountUuid]

    override fun deleteTokens(accountUuid: String) {
        memory.remove(accountUuid)
    }
}

object CredentialVaultFactory {
    private val logger = LoggerFactory.getLogger(CredentialVaultFactory::class.java)

    fun createBestAvailable(vaultDir: Path): CredentialVault {
        return when (OsPaths.currentOs()) {
            DesktopOs.WINDOWS -> runCatching {
                // Probe DPAPI availability with a tiny round-trip
                val probe = Crypt32Util.cryptProtectData("probe".toByteArray(StandardCharsets.UTF_8))
                Crypt32Util.cryptUnprotectData(probe)
                WindowsDpapiCredentialVault(vaultDir)
            }.getOrElse { e ->
                logger.warn("Windows DPAPI unavailable; falling back to session-only memory vault", e)
                SessionOnlyCredentialVault()
            }

            DesktopOs.LINUX -> if (LinuxSecretServiceVault.isAvailable()) {
                LinuxSecretServiceVault()
            } else {
                logger.warn("Linux secret-tool unavailable; falling back to session-only memory vault")
                SessionOnlyCredentialVault()
            }

            DesktopOs.MACOS -> if (MacOsKeychainCredentialVault.isAvailable()) {
                MacOsKeychainCredentialVault()
            } else {
                logger.warn("macOS Keychain unavailable; falling back to session-only memory vault")
                SessionOnlyCredentialVault()
            }

            DesktopOs.OTHER -> {
                logger.info("Using session-only memory credential vault on {}", OsPaths.currentOs())
                SessionOnlyCredentialVault()
            }
        }
    }
}
