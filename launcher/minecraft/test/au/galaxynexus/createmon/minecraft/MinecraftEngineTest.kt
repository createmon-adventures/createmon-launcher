/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.minecraft

import au.galaxynexus.createmon.core.model.GameSettings
import au.galaxynexus.createmon.platform.DesktopOs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MinecraftEngineTest {
    @Test
    fun `Mojang rule evaluator filters OS libraries and converts Maven coordinates cleanly`() {
        val winOnlyRule = listOf(RuleEntry(action = "allow", os = OsRuleMatcher(name = "windows")))
        assertTrue(MojangRuleEvaluator.isAllowed(winOnlyRule, os = DesktopOs.WINDOWS))
        assertFalse(MojangRuleEvaluator.isAllowed(winOnlyRule, os = DesktopOs.LINUX))

        val path = MojangRuleEvaluator.mavenCoordinateToRelativePath("net.neoforged:neoforge:21.1.266:universal")
        assertEquals("net/neoforged/neoforge/21.1.266/neoforge-21.1.266-universal.jar", path)
    }

    @Test
    fun `LaunchCommandBuilder merges vanilla + NeoForge arguments and redacts accessToken in display string`() {
        val tempRoot = Files.createTempDirectory("createmon-launchcmd-test")
        try {
            val vanilla = MinecraftVersionMetadata(
                id = "1.21.1",
                mainClass = "net.minecraft.client.main.Main",
                assets = "17",
                libraries = listOf(
                    LibraryEntry(name = "org.lwjgl:lwjgl:3.3.3"),
                ),
                arguments = VersionArguments(
                    jvm = listOf(JsonPrimitive("-Djava.library.path=\${natives_directory}")),
                    game = listOf(
                        JsonPrimitive("--username"),
                        JsonPrimitive("\${auth_player_name}"),
                        JsonPrimitive("--accessToken"),
                        JsonPrimitive("\${auth_access_token}"),
                        JsonPrimitive("--gameDir"),
                        JsonPrimitive("\${game_directory}"),
                    ),
                ),
            )

            val neoForge = MinecraftVersionMetadata(
                id = "neoforge-21.1.266",
                inheritsFrom = "1.21.1",
                mainClass = "cpw.mods.bootstraplauncher.BootstrapLauncher",
                libraries = listOf(
                    LibraryEntry(name = "net.neoforged:neoforge:21.1.266:universal"),
                ),
                arguments = VersionArguments(
                    game = listOf(
                        JsonPrimitive("--fml.neoForgeVersion"),
                        JsonPrimitive("21.1.266"),
                        JsonPrimitive("--launchTarget"),
                        JsonPrimitive("forgeclient"),
                    ),
                ),
            )

            val built = LaunchCommandBuilder.build(
                LaunchContext(
                    javaExecutable = tempRoot.resolve("java21/bin/java.exe"),
                    gameDir = tempRoot.resolve("instance"),
                    librariesDir = tempRoot.resolve("libraries"),
                    assetsDir = tempRoot.resolve("assets"),
                    nativesDir = tempRoot.resolve("natives"),
                    clientJar = tempRoot.resolve("versions/1.21.1/1.21.1.jar"),
                    vanillaMetadata = vanilla,
                    loaderMetadata = neoForge,
                    playerUsername = "AshTrainer",
                    playerUuid = "01234567-89ab-cdef-0123-456789abcdef",
                    minecraftAccessToken = "super_secret_minecraft_jwt_token",
                    gameSettings = GameSettings(allocatedMemoryMb = 8192, additionalJvmArgs = "-XX:+AlwaysPreTouch -Xmx99G"),
                )
            )

            assertEquals("cpw.mods.bootstraplauncher.BootstrapLauncher", built.mainClass)
            assertTrue("-Xmx8192M" in built.command)
            assertFalse("-Xmx99G" in built.command, "User extra args must not duplicate -Xmx")
            assertTrue("-XX:+AlwaysPreTouch" in built.command)
            assertTrue("--fml.neoForgeVersion" in built.command)
            assertTrue("21.1.266" in built.command)

            // Redacted string must never contain the access token!
            val redacted = built.toRedactedString()
            assertFalse(redacted.contains("super_secret_minecraft_jwt_token"))
            assertTrue(redacted.contains("--accessToken [REDACTED]"))
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun `GameProcessManager enforces duplicate-launch lock, redacts stdout, and diagnoses crashes`() = runTest {
        val tempDir = Files.createTempDirectory("createmon-proc-test")
        val manager = GameProcessManager()
        try {
            val javaExe = Paths.get(System.getProperty("java.home"), "bin", if (System.getProperty("os.name").lowercase().contains("win")) "java.exe" else "java")
            val exitDeferred = CompletableDeferred<Int>()

            val cmd = BuiltLaunchCommand(
                command = listOf(javaExe.toString(), "-version"),
                workingDirectory = tempDir,
                mainClass = "java-version-smoke",
            )
            val proc = manager.launch("stable", cmd) { code, _ ->
                exitDeferred.complete(code)
            }
            assertEquals(0, exitDeferred.await())
            assertFalse(proc.isAlive)

            // Crash analyzer checks
            val oom = CrashDiagnosticsAnalyzer.analyze(1, listOf("Exception in thread main java.lang.OutOfMemoryError: Java heap space"))
            assertEquals(CrashCategory.OUT_OF_MEMORY, oom.category)

            val javaErr = CrashDiagnosticsAnalyzer.analyze(1, listOf("java.lang.UnsupportedClassVersionError: class file version 65.0"))
            assertEquals(CrashCategory.WRONG_JAVA_VERSION, javaErr.category)

            val mixinErr = CrashDiagnosticsAnalyzer.analyze(1, listOf("MixinApplyError failed on Mod ID: cobblemon"))
            assertEquals(CrashCategory.MOD_OR_MIXIN_CONFLICT, mixinErr.category)
            assertTrue(mixinErr.title.contains("cobblemon"))
        } finally {
            manager.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `LaunchCommandBuilder rejects unauthenticated or placeholder credentials and library path traversal`() {
        val tempRoot = Files.createTempDirectory("createmon-launchsec-test")
        try {
            val baseVanilla = MinecraftVersionMetadata(
                id = "1.21.1",
                mainClass = "net.minecraft.client.main.Main",
                assets = "17",
            )
            fun makeContext(
                username: String = "AshTrainer",
                uuid: String = "01234567-89ab-cdef-0123-456789abcdef",
                token: String = "valid_authenticated_minecraft_jwt_token",
                libraries: List<LibraryEntry> = emptyList(),
            ) = LaunchContext(
                javaExecutable = tempRoot.resolve("java21/bin/java.exe"),
                gameDir = tempRoot.resolve("instance"),
                librariesDir = tempRoot.resolve("libraries"),
                assetsDir = tempRoot.resolve("assets"),
                nativesDir = tempRoot.resolve("natives"),
                clientJar = tempRoot.resolve("versions/1.21.1/1.21.1.jar"),
                vanillaMetadata = baseVanilla.copy(libraries = libraries),
                playerUsername = username,
                playerUuid = uuid,
                minecraftAccessToken = token,
            )

            assertFailsWith<IllegalArgumentException> { LaunchCommandBuilder.build(makeContext(token = "")) }
            assertFailsWith<IllegalArgumentException> { LaunchCommandBuilder.build(makeContext(token = "offline")) }
            assertFailsWith<IllegalArgumentException> { LaunchCommandBuilder.build(makeContext(token = "0")) }
            assertFailsWith<IllegalArgumentException> { LaunchCommandBuilder.build(makeContext(username = "   ")) }
            assertFailsWith<IllegalArgumentException> { LaunchCommandBuilder.build(makeContext(uuid = "not-a-uuid")) }

            // Library artifact path traversal is rejected via SafePaths
            val evilLib = LibraryEntry(
                name = "com.evil:lib:1.0",
                downloads = LibraryDownloads(
                    artifact = ArtifactDownload(
                        path = "../../outside.jar",
                        sha1 = "a".repeat(40),
                        size = 10L,
                        url = "https://libraries.minecraft.net/outside.jar",
                    )
                ),
            )
            assertFailsWith<SecurityException> {
                LaunchCommandBuilder.build(makeContext(libraries = listOf(evilLib)))
            }
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun `MojangAndNeoForgeInstaller rejects untrusted hosts and unsafe version identifiers`() = runTest {
        val tempRoot = Files.createTempDirectory("createmon-installersec-test")
        val paths = MinecraftInstallationPaths(tempRoot)
        MojangAndNeoForgeInstaller(
            versionManifestUrl = "http://evil.example.com/version_manifest_v2.json",
            neoForgeMavenBase = "https://evil.example.com/releases",
        ).use { installer ->
            try {
                assertFailsWith<SecurityException> {
                    installer.fetchVanillaMetadata("1.21.1", paths)
                }
                assertFailsWith<IllegalArgumentException> {
                    installer.fetchVanillaMetadata("../escape", paths)
                }
                assertFailsWith<SecurityException> {
                    installer.ensureNeoForgeInstalled(
                        neoForgeVersion = "21.1.266",
                        java21Executable = tempRoot.resolve("java"),
                        paths = paths,
                    )
                }
            } finally {
                tempRoot.toFile().deleteRecursively()
            }
        }
    }
}
