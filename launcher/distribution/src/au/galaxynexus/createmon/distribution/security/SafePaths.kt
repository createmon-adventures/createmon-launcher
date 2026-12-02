/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.distribution.security

import au.galaxynexus.createmon.core.manifest.ManifestValidator
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipInputStream

class UnsafePathException(message: String) : SecurityException(message)

object SafePaths {
    /**
     * Resolves [relativePath] strictly inside [root], rejecting traversal,
     * absolute paths, drive letters, reserved names, symbolic links, and Windows NTFS junctions escaping [root].
     */
    fun resolveWithinRoot(root: Path, relativePath: String): Path {
        if (!ManifestValidator.isSafeRelativePath(relativePath)) {
            throw UnsafePathException("Rejected unsafe relative path: '$relativePath'")
        }

        val normalizedRoot = root.toAbsolutePath().normalize()
        val resolved = normalizedRoot.resolve(relativePath).normalize()
        if (!resolved.startsWith(normalizedRoot) || resolved == normalizedRoot) {
            throw UnsafePathException("Path '$relativePath' escapes root directory '$normalizedRoot'")
        }

        // Reject symbolic links and Windows NTFS junctions / reparse points anywhere along the relative path inside root
        var cursor = normalizedRoot
        for (segment in relativePath.split('/')) {
            cursor = cursor.resolve(segment)
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
                val attrs = Files.readAttributes(cursor, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                if (attrs.isSymbolicLink || attrs.isOther) {
                    throw UnsafePathException("Symbolic link or junction encountered along managed path: '$relativePath'")
                }
            }
        }

        // If root exists on disk, verify existing parent and target real paths remain inside real root
        if (Files.exists(normalizedRoot)) {
            val realRoot = normalizedRoot.toRealPath()
            if (Files.exists(resolved)) {
                val realTarget = resolved.toRealPath()
                if (!realTarget.startsWith(realRoot) || realTarget == realRoot) {
                    throw UnsafePathException("Resolved target for '$relativePath' escapes real root directory")
                }
            }
            var existingParent = resolved.parent
            while (existingParent != null && !Files.exists(existingParent)) {
                existingParent = existingParent.parent
            }
            if (existingParent != null) {
                val realParent = existingParent.toRealPath()
                if (!realParent.startsWith(realRoot)) {
                    throw UnsafePathException("Resolved parent for '$relativePath' escapes real root directory")
                }
            }
        }

        return resolved
    }

    /**
     * Safely extracts a ZIP archive into [destinationRoot] with zip-slip protection,
     * symlink rejection, entry-count limit, and total uncompressed byte cap (zip-bomb defense).
     */
    fun safeExtractZip(
        zipFile: Path,
        destinationRoot: Path,
        maxTotalBytes: Long = 2L * 1024 * 1024 * 1024,
        maxEntries: Int = 10_000,
    ): List<Path> {
        Files.createDirectories(destinationRoot)
        val extracted = mutableListOf<Path>()
        var totalBytesWritten = 0L
        var entryCount = 0
        val buffer = ByteArray(64 * 1024)

        ZipInputStream(Files.newInputStream(zipFile)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > maxEntries) {
                    throw UnsafePathException("Archive exceeds maximum allowed entry count ($maxEntries)")
                }

                val rawName = entry.name
                if (rawName.contains('\\')) {
                    throw UnsafePathException("Archive entry contains unsafe backslash separator: '$rawName'")
                }
                val cleanName = rawName.trimEnd('/')
                if (cleanName.isEmpty()) {
                    zis.closeEntry()
                    continue
                }

                val target = resolveWithinRoot(destinationRoot, cleanName)
                if (entry.isDirectory) {
                    Files.createDirectories(target)
                } else {
                    Files.createDirectories(target.parent)
                    val tempFile = Files.createTempFile(target.parent, ".extract-", ".tmp")
                    try {
                        Files.newOutputStream(tempFile).use { out ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read == -1) break
                                totalBytesWritten += read
                                if (totalBytesWritten > maxTotalBytes) {
                                    throw UnsafePathException("Archive exceeds uncompressed size limit ($maxTotalBytes bytes)")
                                }
                                out.write(buffer, 0, read)
                            }
                        }
                        try {
                            Files.move(tempFile, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                        } catch (_: IOException) {
                            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING)
                        }
                        extracted.add(target)
                    } catch (e: Exception) {
                        Files.deleteIfExists(tempFile)
                        throw e
                    }
                }
                zis.closeEntry()
            }
        }
        return extracted
    }
}
