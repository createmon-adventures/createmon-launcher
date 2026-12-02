/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.distribution.download

import au.galaxynexus.createmon.core.manifest.DownloadSource
import au.galaxynexus.createmon.distribution.cache.ContentAddressableCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.pow

/**
 * Enforces HTTPS and approved host allowlist for all artifact downloads and HTTP redirects.
 */
data class DownloadOriginPolicy(
    val allowedHostSuffixes: Set<String> = DEFAULT_ALLOWED_HOST_SUFFIXES,
    val allowLocalLoopback: Boolean = false,
    val maxRedirects: Int = 5,
) {
    fun validateUrl(rawUrl: String): URI {
        val uri = try {
            URI(rawUrl)
        } catch (e: Exception) {
            throw SecurityException("Invalid download URL: '$rawUrl'", e)
        }
        val scheme = uri.scheme?.lowercase()
            ?: throw SecurityException("Download URL missing scheme: '$rawUrl'")
        val host = uri.host?.lowercase()
            ?: throw SecurityException("Download URL missing host: '$rawUrl'")

        val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
        if (isLoopback) {
            if (!allowLocalLoopback || (scheme != "http" && scheme != "https")) {
                throw SecurityException("Rejected loopback download URL: '$rawUrl'")
            }
            return uri
        }

        if (scheme != "https") {
            throw SecurityException("Rejected non-HTTPS download URL: '$rawUrl'")
        }
        val hostAllowed = allowedHostSuffixes.any { suffix ->
            host == suffix || host.endsWith(".$suffix")
        }
        if (!hostAllowed) {
            throw SecurityException("Rejected download from unapproved host '$host'")
        }
        return uri
    }

    companion object {
        val DEFAULT_ALLOWED_HOST_SUFFIXES: Set<String> = setOf(
            "modrinth.com",
            "github.com",
            "githubusercontent.com",
            "r2.cloudflarestorage.com",
            "createmonadventures.com",
            "galaxynexus.au",
            "adoptium.net",
            "mojang.com",
            "minecraft.net",
            "neoforged.net",
        )

        fun localTesting(): DownloadOriginPolicy = DownloadOriginPolicy(allowLocalLoopback = true)
    }
}

data class DownloadItem(
    val logicalPath: String,
    val expectedSize: Long,
    val expectedSha256: String,
    val sources: List<DownloadSource>,
)

data class DownloadOptions(
    val maxConcurrency: Int = 6,
    val bandwidthLimitKbps: Int = 0, // 0 = unlimited
    val maxRetriesPerSource: Int = 3,
    val initialBackoffMs: Long = 300L,
    val maxBackoffMs: Long = 8_000L,
)

data class DownloadProgress(
    val totalFiles: Int,
    val completedFiles: Int,
    val failedFiles: Int,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val bytesPerSecond: Long,
    val etaSeconds: Long?,
    val activeFiles: List<String>,
) {
    val fraction: Float
        get() = when {
            totalBytes > 0L -> (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            totalFiles > 0 -> (completedFiles.toFloat() / totalFiles.toFloat()).coerceIn(0f, 1f)
            else -> 1f
        }
}

data class DownloadBatchResult(
    val cachedPathsByLogicalPath: Map<String, Path>,
    val cacheHitCount: Int,
    val downloadedCount: Int,
)

/**
 * Cooperative token-bucket bandwidth limiter shared across parallel downloads.
 */
private class BandwidthLimiter(
    private val bytesPerSecond: Long,
) {
    private val mutex = Mutex()
    private var nextAllowedNanos = System.nanoTime()

    suspend fun acquire(bytes: Int) {
        if (bytesPerSecond <= 0L || bytes <= 0) return
        val delayMs = mutex.withLock {
            val now = System.nanoTime()
            val durationNanos = (bytes.toDouble() / bytesPerSecond.toDouble() * 1_000_000_000.0).toLong()
            val scheduledStart = maxOf(now, nextAllowedNanos)
            nextAllowedNanos = scheduledStart + durationNanos
            ((scheduledStart - now) / 1_000_000L).coerceAtLeast(0L)
        }
        if (delayMs > 0L) {
            delay(delayMs)
        }
    }
}

/**
 * Streaming, parallel, resumable, SHA-256 verified download engine backed by [ContentAddressableCache].
 * Never buffers complete mod JARs into memory; streams directly to `.part` files in cache staging,
 * validates every initial URL and redirect target against [DownloadOriginPolicy], enforces an upper
 * byte bound while streaming, and promotes verified blobs atomically.
 */
class DownloadEngine(
    private val cache: ContentAddressableCache,
    private val httpClient: HttpClient = createDefaultHttpClient(),
    private val ownsClient: Boolean = true,
    private val originPolicy: DownloadOriginPolicy = DownloadOriginPolicy(),
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(DownloadEngine::class.java)

    suspend fun downloadAll(
        items: List<DownloadItem>,
        options: DownloadOptions = DownloadOptions(),
        onProgress: (DownloadProgress) -> Unit = {},
    ): DownloadBatchResult = withContext(Dispatchers.IO) {
        if (items.isEmpty()) {
            return@withContext DownloadBatchResult(emptyMap(), cacheHitCount = 0, downloadedCount = 0)
        }

        val stagingDir = cache.rootDir.resolve(".staging")
        Files.createDirectories(stagingDir)

        val totalFiles = items.size
        val totalBytes = items.sumOf { it.expectedSize.coerceAtLeast(0L) }
        val uncachedBytes = items
            .filter { cache.getVerifiedBlob(it.expectedSha256, it.expectedSize, verifyHash = false) == null }
            .sumOf { it.expectedSize.coerceAtLeast(0L) }
        if (uncachedBytes > 0L) {
            val usableSpace = runCatching { Files.getFileStore(stagingDir).usableSpace }.getOrNull()
            val requiredWithHeadroom = uncachedBytes + MIN_DISK_HEADROOM_BYTES
            if (usableSpace != null && usableSpace < requiredWithHeadroom) {
                throw IOException(
                    "Insufficient disk space in $stagingDir: need at least ${requiredWithHeadroom / (1024 * 1024)} MiB, " +
                        "only ${usableSpace / (1024 * 1024)} MiB available."
                )
            }
        }
        val completedFiles = AtomicInteger(0)
        val failedFiles = AtomicInteger(0)
        val downloadedBytes = AtomicLong(0L)
        val cacheHits = AtomicInteger(0)
        val freshlyDownloaded = AtomicInteger(0)
        val activeFiles = ConcurrentHashMap.newKeySet<String>()
        val results = ConcurrentHashMap<String, Path>()

        val startNanos = System.nanoTime()
        val lastProgressEmit = AtomicLong(0L)

        fun emitProgress(force: Boolean = false) {
            val now = System.nanoTime()
            if (!force && (now - lastProgressEmit.get()) < 100_000_000L) return
            lastProgressEmit.set(now)

            val doneBytes = downloadedBytes.get().coerceAtMost(totalBytes)
            val elapsedSec = ((now - startNanos) / 1_000_000_000.0).coerceAtLeast(0.05)
            val bps = (doneBytes / elapsedSec).toLong()
            val remaining = (totalBytes - doneBytes).coerceAtLeast(0L)
            val eta = if (bps > 0L) remaining / bps else null

            onProgress(
                DownloadProgress(
                    totalFiles = totalFiles,
                    completedFiles = completedFiles.get(),
                    failedFiles = failedFiles.get(),
                    totalBytes = totalBytes,
                    downloadedBytes = doneBytes,
                    bytesPerSecond = bps,
                    etaSeconds = eta,
                    activeFiles = activeFiles.toList().sorted(),
                )
            )
        }

        val limiter = BandwidthLimiter(
            bytesPerSecond = if (options.bandwidthLimitKbps > 0) options.bandwidthLimitKbps * 1024L else 0L
        )
        val semaphore = Semaphore(options.maxConcurrency.coerceIn(1, 16))

        emitProgress(force = true)

        coroutineScope {
            val jobs = items.map { item ->
                async {
                    semaphore.withPermit {
                        coroutineContext.ensureActive()
                        // Check content-addressable cache first
                        val cached = cache.getVerifiedBlob(
                            expectedSha256 = item.expectedSha256,
                            expectedSize = item.expectedSize,
                            verifyHash = true,
                        )
                        if (cached != null) {
                            results[item.logicalPath] = cached
                            cacheHits.incrementAndGet()
                            downloadedBytes.addAndGet(item.expectedSize)
                            completedFiles.incrementAndGet()
                            emitProgress()
                            return@withPermit
                        }

                        activeFiles.add(item.logicalPath)
                        emitProgress()
                        try {
                            val blob = downloadSingleWithRetries(
                                item = item,
                                stagingDir = stagingDir,
                                options = options,
                                limiter = limiter,
                                onBytesDelta = { delta ->
                                    downloadedBytes.addAndGet(delta)
                                    emitProgress()
                                },
                            )
                            results[item.logicalPath] = blob
                            freshlyDownloaded.incrementAndGet()
                            completedFiles.incrementAndGet()
                            emitProgress()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            failedFiles.incrementAndGet()
                            emitProgress(force = true)
                            throw e
                        } finally {
                            activeFiles.remove(item.logicalPath)
                        }
                    }
                }
            }
            jobs.awaitAll()
        }

        emitProgress(force = true)
        DownloadBatchResult(
            cachedPathsByLogicalPath = results.toMap(),
            cacheHitCount = cacheHits.get(),
            downloadedCount = freshlyDownloaded.get(),
        )
    }

    private suspend fun downloadSingleWithRetries(
        item: DownloadItem,
        stagingDir: Path,
        options: DownloadOptions,
        limiter: BandwidthLimiter,
        onBytesDelta: (Long) -> Unit,
    ): Path {
        if (item.sources.isEmpty()) {
            throw IOException("No download sources available for '${item.logicalPath}'")
        }

        val partFile = stagingDir.resolve("${item.expectedSha256.lowercase()}.part")
        var lastError: Throwable? = null

        for (source in item.sources) {
            // Validate origin policy before retrying; policy violations are fail-closed and non-retriable on this source
            try {
                originPolicy.validateUrl(source.url)
            } catch (se: SecurityException) {
                lastError = se
                logger.warn("Blocked unapproved download source for '{}': {}", item.logicalPath, se.message)
                continue
            }

            var attempt = 0
            while (attempt < options.maxRetriesPerSource) {
                coroutineContext.ensureActive()
                attempt++
                val existingSizeBeforeAttempt = if (Files.isRegularFile(partFile)) Files.size(partFile) else 0L
                try {
                    streamDownloadToPart(
                        initialUrl = source.url,
                        partFile = partFile,
                        expectedSize = item.expectedSize,
                        limiter = limiter,
                        onBytesDelta = onBytesDelta,
                    )
                    // Verify size + SHA-256 and promote atomically to CAS
                    return cache.promoteVerifiedTempFile(
                        tempFile = partFile,
                        expectedSha256 = item.expectedSha256,
                        expectedSize = item.expectedSize,
                        logicalPath = item.logicalPath,
                    )
                } catch (ce: CancellationException) {
                    // Preserve `.part` file for clean resumption after restart!
                    throw ce
                } catch (se: SecurityException) {
                    lastError = se
                    logger.warn("Download security policy rejected '{}': {}", item.logicalPath, se.message)
                    break
                } catch (e: Exception) {
                    lastError = e
                    logger.warn(
                        "Download attempt {}/{} failed for '{}' from {}: {}",
                        attempt,
                        options.maxRetriesPerSource,
                        item.logicalPath,
                        source.type,
                        e.message,
                    )
                    // If verification failed (corrupt complete file), partFile was already deleted by promoteVerifiedTempFile.
                    // Roll back progress bytes if we had counted a discarded file.
                    if (!Files.exists(partFile) && existingSizeBeforeAttempt > 0L) {
                        onBytesDelta(-existingSizeBeforeAttempt)
                    }
                    if (attempt < options.maxRetriesPerSource) {
                        val backoff = min(
                            options.maxBackoffMs,
                            (options.initialBackoffMs * 2.0.pow((attempt - 1).toDouble())).toLong(),
                        )
                        delay(backoff)
                    }
                }
            }
        }

        if (lastError is SecurityException) {
            throw lastError
        }
        throw IOException(
            "Failed to download '${item.logicalPath}' after trying ${item.sources.size} source(s): ${lastError?.message}",
            lastError,
        )
    }

    private suspend fun streamDownloadToPart(
        initialUrl: String,
        partFile: Path,
        expectedSize: Long,
        limiter: BandwidthLimiter,
        onBytesDelta: (Long) -> Unit,
    ): Long {
        var existingBytes = if (Files.isRegularFile(partFile)) Files.size(partFile) else 0L
        if (existingBytes > expectedSize && expectedSize > 0L) {
            Files.deleteIfExists(partFile)
            existingBytes = 0L
        }
        if (existingBytes == expectedSize && expectedSize > 0L) {
            // Complete .part already on disk (e.g., interrupted right before promotion); skip network and verify!
            onBytesDelta(existingBytes)
            return existingBytes
        }

        if (existingBytes > 0L) {
            onBytesDelta(existingBytes)
        }

        var currentUri = originPolicy.validateUrl(initialUrl)
        var redirects = 0
        var newlyWritten = 0L

        while (true) {
            coroutineContext.ensureActive()
            var redirectLocation: String? = null
            var completedStream = false

            httpClient.prepareGet(currentUri.toString()) {
                if (existingBytes > 0L) {
                    header(HttpHeaders.Range, "bytes=$existingBytes-")
                }
            }.execute { response ->
                val status = response.status
                if (status.value in REDIRECT_STATUS_CODES) {
                    val location = response.headers[HttpHeaders.Location]
                        ?: throw IOException("Redirect response (${status.value}) missing Location header")
                    redirectLocation = location
                    return@execute
                }

                val appendMode = when {
                    existingBytes > 0L && status == HttpStatusCode.PartialContent -> true
                    status == HttpStatusCode.OK -> {
                        if (existingBytes > 0L) {
                            // Server ignored Range header; restart cleanly from 0
                            onBytesDelta(-existingBytes)
                            existingBytes = 0L
                        }
                        false
                    }
                    status == HttpStatusCode.RequestedRangeNotSatisfiable -> {
                        Files.deleteIfExists(partFile)
                        if (existingBytes > 0L) {
                            onBytesDelta(-existingBytes)
                        }
                        throw IOException("Server returned 416 Range Not Satisfiable; reset partial file for retry")
                    }
                    else -> throw IOException("Unexpected HTTP status ${status.value} for $currentUri")
                }

                val openOptions = if (appendMode) {
                    arrayOf(StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)
                } else {
                    arrayOf(StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)
                }

                val maxAllowedBytes = if (expectedSize > 0L) expectedSize else MAX_UNKNOWN_SIZE_BYTES
                var totalFileBytes = if (appendMode) existingBytes else 0L

                val channel = response.bodyAsChannel()
                val buffer = ByteArray(32 * 1024)
                Files.newOutputStream(partFile, *openOptions).use { out ->
                    while (!channel.isClosedForRead) {
                        coroutineContext.ensureActive()
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read <= 0) continue
                        totalFileBytes += read
                        if (totalFileBytes > maxAllowedBytes) {
                            out.close()
                            Files.deleteIfExists(partFile)
                            throw IOException(
                                "Download stream exceeded expected size ($maxAllowedBytes bytes) for $currentUri"
                            )
                        }
                        limiter.acquire(read)
                        out.write(buffer, 0, read)
                        newlyWritten += read
                        onBytesDelta(read.toLong())
                    }
                    out.flush()
                }
                completedStream = true
            }

            if (completedStream) {
                return newlyWritten
            }

            val nextLoc = redirectLocation ?: throw IOException("Download ended unexpectedly for $currentUri")
            redirects++
            if (redirects > originPolicy.maxRedirects) {
                throw SecurityException("Download exceeded maximum allowed redirects (${originPolicy.maxRedirects})")
            }
            val resolvedNext = currentUri.resolve(nextLoc).toString()
            currentUri = originPolicy.validateUrl(resolvedNext)
        }
    }

    override fun close() {
        if (ownsClient) {
            httpClient.close()
        }
    }

    companion object {
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
        private const val MAX_UNKNOWN_SIZE_BYTES: Long = 2L * 1024 * 1024 * 1024 // 2 GiB safety cap
        private const val MIN_DISK_HEADROOM_BYTES: Long = 64L * 1024 * 1024 // 64 MiB headroom

        fun createDefaultHttpClient(): HttpClient = HttpClient(CIO) {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 30_000
                requestTimeoutMillis = io.ktor.client.plugins.HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            }
            // Redirects are handled manually so every hop is checked against DownloadOriginPolicy.
            followRedirects = false
        }
    }
}
