/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.network

import au.galaxynexus.createmon.core.security.LogRedactor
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
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID

sealed interface DiscordPresenceStatus {
    data object DisabledByUser : DiscordPresenceStatus
    data object NotConfigured : DiscordPresenceStatus
    data object DiscordNotRunning : DiscordPresenceStatus
    data class Connected(val details: String, val state: String) : DiscordPresenceStatus
}

private interface DiscordIpcTransport : AutoCloseable {
    fun writeAll(header: ByteArray, body: ByteArray)
}

private class WindowsPipeTransport(
    private val raf: RandomAccessFile,
) : DiscordIpcTransport {
    override fun writeAll(header: ByteArray, body: ByteArray) {
        raf.write(header)
        raf.write(body)
    }

    override fun close() {
        raf.close()
    }
}

private class UnixSocketTransport(
    private val channel: SocketChannel,
) : DiscordIpcTransport {
    override fun writeAll(header: ByteArray, body: ByteArray) {
        val combined = ByteBuffer.allocate(header.size + body.size)
        combined.put(header)
        combined.put(body)
        combined.flip()
        while (combined.hasRemaining()) {
            channel.write(combined)
        }
    }

    override fun close() {
        channel.close()
    }
}

/**
 * Optional, privacy-respecting Discord Rich Presence IPC adapter.
 *
 * - Strictly opt-in via `PrivacySettings.discordRichPresenceEnabled` (disabled by default).
 * - Uses the official Createmon Adventures Discord Application ID (`1574893413541613799`) by default,
 *   overridable via `CREATEMON_DISCORD_APP_ID`.
 * - Supports Windows named pipes (`\\.\pipe\discord-ipc-0..9`) and Linux/macOS Unix domain sockets
 *   (`discord-ipc-0..9` via JDK 21 `StandardProtocolFamily.UNIX`) without extra native dependencies.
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
    private val transportLock = Any()

    private val _status = MutableStateFlow<DiscordPresenceStatus>(DiscordPresenceStatus.DisabledByUser)
    val status: StateFlow<DiscordPresenceStatus> = _status.asStateFlow()

    @Volatile
    private var transport: DiscordIpcTransport? = null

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
            if (transport == null && now < nextReconnectAllowedAtMillis) {
                _status.value = DiscordPresenceStatus.DiscordNotRunning
                return@withContext
            }

            try {
                val active = transport ?: openTransportAndHandshake(appId)
                if (active == null) {
                    nextReconnectAllowedAtMillis = now + failureCooldownMillis
                    _status.value = DiscordPresenceStatus.DiscordNotRunning
                    return@withContext
                }
                synchronized(transportLock) {
                    transport = active
                }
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
                writeFrame(active, opcode = 1, json.encodeToString(payload))
                _status.value = DiscordPresenceStatus.Connected(details = details, state = state)
            } catch (e: Exception) {
                logger.debug(
                    "Discord IPC unavailable ({}); continuing without Rich Presence",
                    LogRedactor.redact(e.message ?: e::class.simpleName.orEmpty()),
                )
                disconnectInternal()
                nextReconnectAllowedAtMillis = now + failureCooldownMillis
                _status.value = DiscordPresenceStatus.DiscordNotRunning
            }
        }
    }

    private fun openTransportAndHandshake(appId: String): DiscordIpcTransport? {
        val os = System.getProperty("os.name").lowercase()
        return if (os.contains("win")) {
            openWindowsPipeAndHandshake(appId)
        } else {
            openUnixSocketAndHandshake(appId)
        }
    }

    private fun openWindowsPipeAndHandshake(appId: String): DiscordIpcTransport? {
        for (index in 0..9) {
            val candidate = "\\\\.\\pipe\\discord-ipc-$index"
            var opened: WindowsPipeTransport? = null
            try {
                opened = WindowsPipeTransport(RandomAccessFile(candidate, "rw"))
                val handshake = buildJsonObject {
                    put("v", 1)
                    put("client_id", appId)
                }
                writeFrame(opened, opcode = 0, json.encodeToString(handshake))
                return opened
            } catch (_: Exception) {
                runCatching { opened?.close() }
            }
        }
        return null
    }

    private fun openUnixSocketAndHandshake(appId: String): DiscordIpcTransport? {
        val candidateDirs = listOfNotNull(
            System.getenv("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() },
            System.getenv("TMPDIR")?.takeIf { it.isNotBlank() },
            System.getenv("TMP")?.takeIf { it.isNotBlank() },
            System.getenv("TEMP")?.takeIf { it.isNotBlank() },
            "/tmp",
        ).distinct().flatMap { base ->
            listOf(
                Paths.get(base),
                Paths.get(base, "app", "com.discordapp.Discord"),
                Paths.get(base, "snap.discord"),
            )
        }

        for (dir in candidateDirs) {
            if (!Files.isDirectory(dir)) continue
            for (index in 0..9) {
                val socketPath: Path = dir.resolve("discord-ipc-$index")
                if (!Files.exists(socketPath)) continue
                var opened: UnixSocketTransport? = null
                try {
                    val channel = SocketChannel.open(StandardProtocolFamily.UNIX)
                    channel.connect(UnixDomainSocketAddress.of(socketPath))
                    opened = UnixSocketTransport(channel)
                    val handshake = buildJsonObject {
                        put("v", 1)
                        put("client_id", appId)
                    }
                    writeFrame(opened, opcode = 0, json.encodeToString(handshake))
                    return opened
                } catch (_: Exception) {
                    runCatching { opened?.close() }
                }
            }
        }
        return null
    }

    private fun writeFrame(target: DiscordIpcTransport, opcode: Int, payloadJson: String) {
        val bytes = payloadJson.toByteArray(StandardCharsets.UTF_8)
        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(opcode)
            .putInt(bytes.size)
            .array()
        target.writeAll(header, bytes)
    }

    private fun clearAndDisconnectInternal() {
        val active = synchronized(transportLock) {
            val current = transport
            transport = null
            current
        }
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
            runCatching { active.close() }
        }
    }

    private fun disconnectInternal() {
        val active = synchronized(transportLock) {
            val current = transport
            transport = null
            current
        }
        runCatching { active?.close() }
    }

    override fun close() {
        disconnectInternal()
    }
}
