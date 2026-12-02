/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.minecraft

import au.galaxynexus.createmon.core.model.GameLifecycleState
import au.galaxynexus.createmon.core.security.LogRedactor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.TimeUnit

data class GameLogLine(
    val timestamp: String,
    val stream: String, // STDOUT / STDERR
    val message: String,
)

data class GameInstanceRuntimeState(
    val instanceId: String,
    val lifecycle: GameLifecycleState = GameLifecycleState.READY,
    val pid: Long? = null,
    val lastExitCode: Int? = null,
    val lastCrashDiagnosis: CrashDiagnosis? = null,
)

class DuplicateLaunchException(instanceId: String) :
    IllegalStateException("Instance '$instanceId' is already launching or running.")

/**
 * Supervises Minecraft game processes with per-instance mutual exclusion, structured lifecycle
 * tracking, real-time secret-redacted stdout/stderr capture, and automatic crash analysis.
 */
class GameProcessManager(
    private val maxLogLines: Int = 1200,
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(GameProcessManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val launchMutex = Mutex()
    private val activeProcesses = ConcurrentHashMap<String, Process>()
    private val logDeque = ConcurrentLinkedDeque<GameLogLine>()
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

    private val _instanceStates = MutableStateFlow<Map<String, GameInstanceRuntimeState>>(emptyMap())
    val instanceStates: StateFlow<Map<String, GameInstanceRuntimeState>> = _instanceStates.asStateFlow()

    private val _gameLogs = MutableStateFlow<List<GameLogLine>>(emptyList())
    val gameLogs: StateFlow<List<GameLogLine>> = _gameLogs.asStateFlow()

    suspend fun launch(
        instanceId: String,
        builtCommand: BuiltLaunchCommand,
        onProcessExit: (exitCode: Int, diagnosis: CrashDiagnosis?) -> Unit = { _, _ -> },
    ): Process = launchMutex.withLock {
        val existing = activeProcesses[instanceId]
        if (existing != null && existing.isAlive) {
            throw DuplicateLaunchException(instanceId)
        }

        updateInstance(instanceId) {
            it.copy(lifecycle = GameLifecycleState.LAUNCHING, lastCrashDiagnosis = null, lastExitCode = null)
        }

        val process = try {
            withContext(Dispatchers.IO) {
                Files.createDirectories(builtCommand.workingDirectory)
                logger.info("Launching instance '{}' with command: {}", instanceId, builtCommand.toRedactedString())
                ProcessBuilder(builtCommand.command)
                    .directory(builtCommand.workingDirectory.toFile())
                    .start()
            }
        } catch (e: Exception) {
            logger.error("Failed to start Minecraft process for instance '{}'", instanceId, e)
            updateInstance(instanceId) {
                it.copy(lifecycle = GameLifecycleState.FAILED, pid = null)
            }
            throw e
        }

        activeProcesses[instanceId] = process
        updateInstance(instanceId) {
            it.copy(lifecycle = GameLifecycleState.RUNNING, pid = process.pid())
        }

        // Stream stdout & stderr off UI thread with mandatory secret redaction
        scope.launch {
            drainStream("STDOUT", process.inputStream)
        }
        scope.launch {
            drainStream("STDERR", process.errorStream)
        }

        // Monitor process termination
        scope.launch {
            val exitCode = process.waitFor()
            activeProcesses.remove(instanceId, process)
            val diagnosis = if (exitCode != 0) {
                CrashDiagnosticsAnalyzer.analyze(
                    exitCode = exitCode,
                    recentLogLines = logDeque.toList().takeLast(200).map { it.message },
                    gameDir = builtCommand.workingDirectory,
                )
            } else {
                null
            }

            updateInstance(instanceId) {
                it.copy(
                    lifecycle = if (exitCode == 0) GameLifecycleState.READY else GameLifecycleState.FAILED,
                    pid = null,
                    lastExitCode = exitCode,
                    lastCrashDiagnosis = diagnosis,
                )
            }
            logger.info("Instance '{}' process exited with code {}", instanceId, exitCode)
            onProcessExit(exitCode, diagnosis)
        }

        process
    }

    suspend fun stop(instanceId: String, gracefulTimeoutMs: Long = 5_000L): Boolean = withContext(Dispatchers.IO) {
        val process = activeProcesses[instanceId] ?: return@withContext false
        if (!process.isAlive) {
            activeProcesses.remove(instanceId, process)
            return@withContext false
        }

        updateInstance(instanceId) { it.copy(lifecycle = GameLifecycleState.STOPPING) }
        process.destroy()
        val exited = process.waitFor(gracefulTimeoutMs, TimeUnit.MILLISECONDS)
        if (!exited && process.isAlive) {
            logger.warn("Instance '{}' did not stop gracefully; terminating forcefully", instanceId)
            process.destroyForcibly()
        }
        true
    }

    fun isRunning(instanceId: String): Boolean = activeProcesses[instanceId]?.isAlive == true

    fun clearLogs() {
        logDeque.clear()
        _gameLogs.value = emptyList()
    }

    private fun drainStream(streamName: String, input: java.io.InputStream) {
        runCatching {
            BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).use { reader ->
                while (true) {
                    val raw = reader.readLine() ?: break
                    val redacted = LogRedactor.redact(raw, redactUserPaths = false)
                    logDeque.addLast(
                        GameLogLine(
                            timestamp = timeFormatter.format(Instant.now()),
                            stream = streamName,
                            message = redacted,
                        )
                    )
                    while (logDeque.size > maxLogLines) {
                        logDeque.pollFirst()
                    }
                    _gameLogs.value = logDeque.toList()
                }
            }
        }
    }

    private fun updateInstance(
        instanceId: String,
        transform: (GameInstanceRuntimeState) -> GameInstanceRuntimeState,
    ) {
        _instanceStates.update { map ->
            val current = map[instanceId] ?: GameInstanceRuntimeState(instanceId)
            map + (instanceId to transform(current))
        }
    }

    override fun close() {
        scope.cancel()
    }
}
