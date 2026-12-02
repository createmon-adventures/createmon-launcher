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
            val out = proc.inputStream.bufferedReader(StandardCharsets.UTF_8).readText().trim()
            val finished = proc.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@runCatching null
            }
            if (proc.exitValue() == 0 && out.isNotBlank()) {
                json.decodeFromString<StoredAccountTokens>(out)
            } else {
                null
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

            DesktopOs.MACOS, DesktopOs.OTHER -> {
                logger.info("Using session-only memory credential vault on {}", OsPaths.currentOs())
                SessionOnlyCredentialVault()
            }
        }
    }
}
