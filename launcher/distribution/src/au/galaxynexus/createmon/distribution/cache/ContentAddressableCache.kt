/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.distribution.cache

import au.galaxynexus.createmon.distribution.hash.Hashing
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

data class CacheStats(
    val blobCount: Int,
    val totalBytes: Long,
)

data class CachePruneResult(
    val removedCount: Int,
    val reclaimedBytes: Long,
)

class HashMismatchException(
    val expectedSha256: String,
    val actualSha256: String,
    val path: String,
) : IOException("SHA-256 mismatch for $path: expected $expectedSha256, got $actualSha256")

/**
 * SHA-256 content-addressable blob cache.
 * All files are verified before atomic promotion into `<cacheRoot>/<prefix>/<sha256>`.
 */
class ContentAddressableCache(
    val rootDir: Path,
) {
    private val sha256Pattern = Regex("^[a-f0-9]{64}$")

    fun blobPath(sha256: String): Path {
        val normalized = sha256.lowercase()
        require(sha256Pattern.matches(normalized)) { "Invalid SHA-256 hash: $sha256" }
        return rootDir.resolve(normalized.substring(0, 2)).resolve(normalized)
    }

    fun getVerifiedBlob(
        expectedSha256: String,
        expectedSize: Long? = null,
        verifyHash: Boolean = true,
    ): Path? {
        val normalized = expectedSha256.lowercase()
        val path = blobPath(normalized)
        if (!Files.isRegularFile(path)) return null

        val actualSize = Files.size(path)
        if (expectedSize != null && actualSize != expectedSize) {
            Files.deleteIfExists(path)
            return null
        }

        if (verifyHash) {
            val actualHash = Hashing.sha256File(path)
            if (actualHash != normalized) {
                Files.deleteIfExists(path)
                return null
            }
        }
        return path
    }

    fun promoteVerifiedTempFile(
        tempFile: Path,
        expectedSha256: String,
        expectedSize: Long,
        logicalPath: String,
    ): Path {
        val normalized = expectedSha256.lowercase()
        val actualSize = Files.size(tempFile)
        if (actualSize != expectedSize) {
            Files.deleteIfExists(tempFile)
            throw IOException("Size mismatch for $logicalPath: expected $expectedSize bytes, got $actualSize bytes")
        }

        val actualHash = Hashing.sha256File(tempFile)
        if (actualHash != normalized) {
            Files.deleteIfExists(tempFile)
            throw HashMismatchException(normalized, actualHash, logicalPath)
        }

        val target = blobPath(normalized)
        Files.createDirectories(target.parent)
        try {
            Files.move(tempFile, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING)
        }
        return target
    }

    fun computeStats(): CacheStats {
        if (!Files.isDirectory(rootDir)) return CacheStats(0, 0L)
        var count = 0
        var bytes = 0L
        Files.walk(rootDir).use { stream ->
            stream.filter { Files.isRegularFile(it) && !it.fileName.toString().endsWith(".part") }
                .forEach { file ->
                    count++
                    bytes += runCatching { Files.size(file) }.getOrDefault(0L)
                }
        }
        return CacheStats(count, bytes)
    }

    fun pruneUnused(referencedHashes: Set<String>): CachePruneResult {
        if (!Files.isDirectory(rootDir)) return CachePruneResult(0, 0L)
        val keep = referencedHashes.map { it.lowercase() }.toSet()
        var removed = 0
        var reclaimed = 0L

        Files.walk(rootDir).use { stream ->
            val files = stream.filter { Files.isRegularFile(it) }.toList()
            for (file in files) {
                val name = file.fileName.toString().lowercase()
                if (name.endsWith(".part") || name !in keep) {
                    val size = runCatching { Files.size(file) }.getOrDefault(0L)
                    if (Files.deleteIfExists(file)) {
                        removed++
                        reclaimed += size
                    }
                }
            }
        }
        return CachePruneResult(removed, reclaimed)
    }
}
