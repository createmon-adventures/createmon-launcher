package au.galaxynexus.createmon.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.UUID

sealed interface DiscordPresenceStatus {
    data object DisabledByUser : DiscordPresenceStatus
    data object NotConfigured : DiscordPresenceStatus
    data object DiscordNotRunning : DiscordPresenceStatus
    data class Connected(val details: String, val state: String) : DiscordPresenceStatus
}

/**
 * Optional, privacy-respecting Discord Rich Presence IPC adapter.
 *
 * - Strictly opt-in via [PrivacySettings.discordRichPresenceEnabled].
 * - Uses the official Createmon Adventures Discord Application ID (`1574893413541613799`) by default,
 *   overridable via `CREATEMON_DISCORD_APP_ID`.
 * - Never blocks the UI thread or Minecraft launch; applies a bounded retry cooldown and gracefully
 *   degrades to [DiscordPresenceStatus.DiscordNotRunning] when Discord is absent or closed.
 */
class DiscordPresenceAdapter(
    private val applicationId: String? = System.getenv("CREATEMON_DISCORD_APP_ID")
        ?.takeIf { it.isNotBlank() }
        ?: DEFAULT_APPLICATION_ID,
    private val failureCooldownMillis: Long = 30_000L,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    companion object {
        const val DEFAULT_APPLICATION_ID: String = "1574893413541613799"
        private val SNOWFLAKE_REGEX = Regex("^[0-9]{17,22}$")
    }

    private val logger = LoggerFactory.getLogger(DiscordPresenceAdapter::class.java)
    private val json = Json { encodeDefaults = true }
    private val ipcMutex = Mutex()

    private val _status = MutableStateFlow<DiscordPresenceStatus>(DiscordPresenceStatus.DisabledByUser)
    val status: StateFlow<DiscordPresenceStatus> = _status.asStateFlow()

    @Volatile
    private var pipe: RandomAccessFile? = null

    @Volatile
    private var nextReconnectAllowedAtMillis: Long = 0L

    suspend fun updatePresence(
        enabled: Boolean,
        details: String,
        state: String,
        startTimestampEpochSeconds: Long? = null,
    ) = ipcMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!enabled) {
                clearAndDisconnectInternal()
                _status.value = DiscordPresenceStatus.DisabledByUser
                return@withContext
            }

            val appId = applicationId?.trim()
            if (appId.isNullOrBlank() || !SNOWFLAKE_REGEX.matches(appId)) {
                clearAndDisconnectInternal()
                _status.value = DiscordPresenceStatus.NotConfigured
                return@withContext
            }

            val now = clockMillis()
            if (pipe == null && now < nextReconnectAllowedAtMillis) {
                _status.value = DiscordPresenceStatus.DiscordNotRunning
                return@withContext
            }

            try {
                val activePipe = pipe ?: openWindowsPipeAndHandshake(appId)
                if (activePipe == null) {
                    nextReconnectAllowedAtMillis = now + failureCooldownMillis
                    _status.value = DiscordPresenceStatus.DiscordNotRunning
                    return@withContext
                }
                pipe = activePipe
                nextReconnectAllowedAtMillis = 0L

                val payload = buildJsonObject {
                    put("cmd", "SET_ACTIVITY")
                    put("nonce", UUID.randomUUID().toString())
                    putJsonObject("args") {
                        put("pid", ProcessHandle.current().pid())
                        putJsonObject("activity") {
                            put("details", details.take(128))
                            put("state", state.take(128))
                            if (startTimestampEpochSeconds != null) {
                                putJsonObject("timestamps") {
                                    put("start", startTimestampEpochSeconds)
                                }
                            }
                        }
                    }
                }
                writeFrame(activePipe, opcode = 1, json.encodeToString(payload))
                _status.value = DiscordPresenceStatus.Connected(details = details, state = state)
            } catch (e: Exception) {
                logger.debug("Discord IPC unavailable ({}); continuing without Rich Presence", e.message)
                disconnectInternal()
                nextReconnectAllowedAtMillis = now + failureCooldownMillis
                _status.value = DiscordPresenceStatus.DiscordNotRunning
            }
        }
    }

    private fun openWindowsPipeAndHandshake(appId: String): RandomAccessFile? {
        val os = System.getProperty("os.name").lowercase()
        if (!os.contains("win")) {
            // Unix domain socket IPC can be added alongside macOS/Linux validation; return cleanly when absent.
            return null
        }

        for (index in 0..9) {
            val candidate = "\\\\.\\pipe\\discord-ipc-$index"
            try {
                val raf = RandomAccessFile(candidate, "rw")
                val handshake = buildJsonObject {
                    put("v", 1)
                    put("client_id", appId)
                }
                writeFrame(raf, opcode = 0, json.encodeToString(handshake))
                return raf
            } catch (_: Exception) {
                // Try next Discord IPC slot
            }
        }
        return null
    }

    private fun writeFrame(raf: RandomAccessFile, opcode: Int, payloadJson: String) {
        val bytes = payloadJson.toByteArray(StandardCharsets.UTF_8)
        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(opcode)
            .putInt(bytes.size)
            .array()
        raf.write(header)
        raf.write(bytes)
    }

    private fun clearAndDisconnectInternal() {
        val active = pipe
        if (active != null) {
            runCatching {
                val clearPayload = buildJsonObject {
                    put("cmd", "SET_ACTIVITY")
                    put("nonce", UUID.randomUUID().toString())
                    putJsonObject("args") {
                        put("pid", ProcessHandle.current().pid())
                        put("activity", JsonNull)
                    }
                }
                writeFrame(active, opcode = 1, json.encodeToString(clearPayload))
            }
        }
        disconnectInternal()
    }

    private fun disconnectInternal() {
        runCatching { pipe?.close() }
        pipe = null
    }

    override fun close() {
        clearAndDisconnectInternal()
    }
}
