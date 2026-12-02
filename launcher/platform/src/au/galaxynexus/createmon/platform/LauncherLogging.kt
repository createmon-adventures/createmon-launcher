/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.platform

import au.galaxynexus.createmon.core.security.LogRedactor
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.PatternLayout
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import ch.qos.logback.core.ConsoleAppender
import ch.qos.logback.core.encoder.LayoutWrappingEncoder
import ch.qos.logback.core.rolling.RollingFileAppender
import ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy
import ch.qos.logback.core.util.FileSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.slf4j.LoggerFactory
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentLinkedDeque

data class RedactedLogEntry(
    val timestamp: String,
    val level: String,
    val logger: String,
    val message: String,
)

class RedactingPatternLayout : PatternLayout() {
    override fun doLayout(event: ILoggingEvent): String {
        return LogRedactor.redact(super.doLayout(event), redactUserPaths = false)
    }
}

private class RingBufferLogAppender(
    private val maxEntries: Int = 800,
    private val onEntriesChanged: (List<RedactedLogEntry>) -> Unit,
) : AppenderBase<ILoggingEvent>() {
    private val deque = ConcurrentLinkedDeque<RedactedLogEntry>()
    private val formatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

    override fun append(eventObject: ILoggingEvent) {
        val rawMessage = buildString {
            append(eventObject.formattedMessage)
            eventObject.throwableProxy?.let { tp ->
                append(" | ")
                append(tp.className)
                if (!tp.message.isNullOrBlank()) {
                    append(": ")
                    append(tp.message)
                }
            }
        }
        val entry = RedactedLogEntry(
            timestamp = formatter.format(Instant.ofEpochMilli(eventObject.timeStamp)),
            level = eventObject.level.toString(),
            logger = eventObject.loggerName.substringAfterLast('.'),
            message = LogRedactor.redact(rawMessage, redactUserPaths = false),
        )
        deque.addLast(entry)
        while (deque.size > maxEntries) {
            deque.pollFirst()
        }
        onEntriesChanged(deque.toList())
    }
}

object LauncherLogging {
    private val _entries = MutableStateFlow<List<RedactedLogEntry>>(emptyList())
    val entries: StateFlow<List<RedactedLogEntry>> = _entries.asStateFlow()

    @Volatile
    private var configured = false

    fun configure(logsDir: Path, debugEnabled: Boolean = false) {
        if (configured) {
            setDebugLogging(debugEnabled)
            return
        }
        Files.createDirectories(logsDir)

        val context = LoggerFactory.getILoggerFactory() as? LoggerContext ?: return
        context.reset()

        val pattern = "%d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] %-5level %logger{36} - %msg%n"

        val consoleEncoder = LayoutWrappingEncoder<ILoggingEvent>().apply {
            this.context = context
            charset = StandardCharsets.UTF_8
            layout = RedactingPatternLayout().apply {
                this.context = context
                this.pattern = pattern
                start()
            }
            start()
        }

        val consoleAppender = ConsoleAppender<ILoggingEvent>().apply {
            this.context = context
            name = "CREATEMON_CONSOLE"
            encoder = consoleEncoder
            start()
        }

        val fileEncoder = LayoutWrappingEncoder<ILoggingEvent>().apply {
            this.context = context
            charset = StandardCharsets.UTF_8
            layout = RedactingPatternLayout().apply {
                this.context = context
                this.pattern = pattern
                start()
            }
            start()
        }

        val logFile = logsDir.resolve("launcher.log").toAbsolutePath().toString()
        val rollingAppender = RollingFileAppender<ILoggingEvent>().apply {
            this.context = context
            name = "CREATEMON_FILE"
            file = logFile
            encoder = fileEncoder
        }

        val rollingPolicy = SizeAndTimeBasedRollingPolicy<ILoggingEvent>().apply {
            this.context = context
            setParent(rollingAppender)
            fileNamePattern = logsDir.resolve("launcher-%d{yyyy-MM-dd}.%i.log").toAbsolutePath().toString()
            setMaxFileSize(FileSize.valueOf("10MB"))
            maxHistory = 14
            setTotalSizeCap(FileSize.valueOf("100MB"))
            start()
        }
        rollingAppender.rollingPolicy = rollingPolicy
        rollingAppender.start()

        val memoryAppender = RingBufferLogAppender(maxEntries = 800) { snapshot ->
            _entries.value = snapshot
        }.apply {
            this.context = context
            name = "CREATEMON_RING_BUFFER"
            start()
        }

        val rootLogger = context.getLogger(Logger.ROOT_LOGGER_NAME)
        rootLogger.level = if (debugEnabled) Level.DEBUG else Level.INFO
        rootLogger.addAppender(consoleAppender)
        rootLogger.addAppender(rollingAppender)
        rootLogger.addAppender(memoryAppender)

        // Keep noisy third-party libraries calm unless debug is explicitly enabled
        context.getLogger("oshi").level = Level.WARN
        context.getLogger("io.ktor").level = Level.INFO

        configured = true
    }

    fun setDebugLogging(enabled: Boolean) {
        val context = LoggerFactory.getILoggerFactory() as? LoggerContext ?: return
        context.getLogger("au.galaxynexus.createmon").level = if (enabled) Level.DEBUG else Level.INFO
    }

    fun exportRedactedText(redactUserPaths: Boolean = true): String {
        return _entries.value.joinToString("\n") { entry ->
            val line = "${entry.timestamp} [${entry.level}] ${entry.logger}: ${entry.message}"
            LogRedactor.redact(line, redactUserPaths = redactUserPaths)
        }
    }
}
