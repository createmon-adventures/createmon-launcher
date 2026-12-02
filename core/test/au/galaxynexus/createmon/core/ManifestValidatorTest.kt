/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.core

import au.galaxynexus.createmon.core.manifest.DownloadSource
import au.galaxynexus.createmon.core.manifest.DownloadSourceType
import au.galaxynexus.createmon.core.manifest.FileOwnership
import au.galaxynexus.createmon.core.manifest.LoaderSpec
import au.galaxynexus.createmon.core.manifest.ManifestDiffer
import au.galaxynexus.createmon.core.manifest.ManifestFile
import au.galaxynexus.createmon.core.manifest.ManifestValidator
import au.galaxynexus.createmon.core.manifest.ModpackManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ManifestValidatorTest {
    private val validHashA = "a".repeat(64)
    private val validHashB = "b".repeat(64)

    private fun sampleManifest(
        files: List<ManifestFile> = listOf(
            ManifestFile(
                path = "mods/cobblemon.jar",
                size = 1024,
                sha256 = validHashA,
                sources = listOf(
                    DownloadSource(
                        type = DownloadSourceType.MODRINTH,
                        url = "https://cdn.modrinth.com/data/MdwFAVRL/versions/1/cobblemon.jar",
                    )
                ),
            )
        ),
        expiresAt: Long? = 2_000_000_000L,
        minLauncher: String = "0.1.0",
    ) = ModpackManifest(
        id = "createmon-adventures",
        version = "1.0.0",
        releaseSequence = 1L,
        publishedAtEpochSeconds = 1_700_000_000L,
        expiresAtEpochSeconds = expiresAt,
        minecraftVersion = "1.21.1",
        javaVersion = 21,
        loader = LoaderSpec(version = "21.1.266"),
        minimumLauncherVersion = minLauncher,
        files = files,
    )

    @Test
    fun `valid manifest passes validation`() {
        val result = ManifestValidator.validate(
            manifest = sampleManifest(),
            currentEpochSeconds = 1_800_000_000L,
            currentLauncherVersion = "0.1.0-alpha.1",
            requireDownloadSources = true,
        )
        assertTrue(result.isValid, "Expected valid manifest, got: ${result.errors}")
    }

    @Test
    fun `rejects path traversal and unsafe filenames`() {
        val maliciousPaths = listOf(
            "../evil.jar",
            "mods/../../escape.jar",
            "/etc/passwd",
            "C:/Windows/System32/bad.dll",
            "mods\\backslash.jar",
            "mods/CON.jar",
            "mods/bad\u0000name.jar",
            "mods/trailingdot.",
        )

        for (badPath in maliciousPaths) {
            val manifest = sampleManifest(
                files = listOf(
                    ManifestFile(
                        path = badPath,
                        size = 10,
                        sha256 = validHashA,
                    )
                )
            )
            val result = ManifestValidator.validate(manifest)
            assertFalse(result.isValid, "Expected path '$badPath' to be rejected")
            assertTrue(result.errors.any { it.code == "UNSAFE_PATH" })
        }
    }

    @Test
    fun `rejects manifest attempting to manage player-owned files`() {
        val playerPaths = listOf(
            "saves/MyWorld/level.dat",
            "screenshots/2026-01-01.png",
            "options.txt",
            "servers.dat",
        )
        for (path in playerPaths) {
            val manifest = sampleManifest(
                files = listOf(
                    ManifestFile(
                        path = path,
                        size = 50,
                        sha256 = validHashA,
                        ownership = FileOwnership.MANAGED,
                    )
                )
            )
            val result = ManifestValidator.validate(manifest)
            assertTrue(
                result.errors.any { it.code == "PLAYER_DATA_PROTECTION_VIOLATION" },
                "Expected player data violation for $path",
            )
        }
    }

    @Test
    fun `rejects insecure HTTP download URLs in production mode`() {
        val manifest = sampleManifest(
            files = listOf(
                ManifestFile(
                    path = "mods/test.jar",
                    size = 100,
                    sha256 = validHashA,
                    sources = listOf(
                        DownloadSource(
                            type = DownloadSourceType.APPROVED_EXTERNAL,
                            url = "http://example.com/test.jar",
                        )
                    ),
                )
            )
        )
        val result = ManifestValidator.validate(manifest, allowInsecureLocalUrls = false)
        assertTrue(result.errors.any { it.code == "INSECURE_SOURCE_URL" })
    }

    @Test
    fun `rejects expired manifest and outdated launcher version`() {
        val manifest = sampleManifest(expiresAt = 1_750_000_000L, minLauncher = "0.5.0")
        val result = ManifestValidator.validate(
            manifest = manifest,
            currentEpochSeconds = 1_800_000_000L,
            currentLauncherVersion = "0.1.0",
        )
        assertTrue(result.errors.any { it.code == "MANIFEST_EXPIRED" })
        assertTrue(result.errors.any { it.code == "LAUNCHER_TOO_OLD" })
    }

    @Test
    fun `computes deterministic manifest diff`() {
        val prev = sampleManifest(
            files = listOf(
                ManifestFile(path = "mods/a.jar", size = 10, sha256 = validHashA),
                ManifestFile(path = "mods/b.jar", size = 20, sha256 = validHashA),
                ManifestFile(path = "mods/removed.jar", size = 30, sha256 = validHashA),
            )
        )
        val curr = sampleManifest(
            files = listOf(
                ManifestFile(path = "mods/a.jar", size = 10, sha256 = validHashA),
                ManifestFile(path = "mods/b.jar", size = 25, sha256 = validHashB),
                ManifestFile(path = "mods/added.jar", size = 40, sha256 = validHashB),
            )
        ).copy(version = "1.1.0")

        val diff = ManifestDiffer.diff(prev, curr)
        assertEquals(1, diff.unchangedCount)
        assertEquals(listOf("mods/added.jar"), diff.added.map { it.path })
        assertEquals(listOf("mods/b.jar"), diff.updated.map { it.path })
        assertEquals(listOf("mods/removed.jar"), diff.removed.map { it.path })
    }
}
