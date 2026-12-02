/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.minecraft

import au.galaxynexus.createmon.core.model.LauncherBuildInfo
import au.galaxynexus.createmon.distribution.download.DownloadOriginPolicy
import au.galaxynexus.createmon.distribution.security.SafePaths
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore as CoroutineSemaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext

data class MinecraftInstallationPaths(
    val rootDir: Path,
    val versionsDir: Path = rootDir.resolve("versions"),
    val librariesDir: Path = rootDir.resolve("libraries"),
    val assetsDir: Path = rootDir.resolve("assets"),
    val nativesDir: Path = rootDir.resolve("natives"),
)

data class RuntimeInstallProgress(
    val stage: String,
    val completed: Int,
    val total: Int,
)

/**
 * Installs official Mojang Minecraft 1.21.1 client, libraries, assets, and NeoForge 21.1.266
 * client profile using cryptographic checksum verification, HTTPS origin enforcement,
 * path containment, and bounded Java 21 process execution.
 */
class MojangAndNeoForgeInstaller(
    private val versionManifestUrl: String = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json",
    private val resourcesBaseUrl: String = "https://resources.download.minecraft.net",
    private val neoForgeMavenBase: String = "https://maven.neoforged.net/releases",
    private val originPolicy: DownloadOriginPolicy = DownloadOriginPolicy(
        allowedHostSuffixes = setOf("mojang.com", "minecraft.net", "neoforged.net"),
    ),
    private val httpClient: HttpClient = HttpClient(CIO) {
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 30_000
            requestTimeoutMillis = 120_000
        }
        followRedirects = false
    },
    private val ownsClient: Boolean = true,
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(MojangAndNeoForgeInstaller::class.java)
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchVanillaMetadata(
        minecraftVersion: String = LauncherBuildInfo.TARGET_MINECRAFT_VERSION,
        paths: MinecraftInstallationPaths,
    ): MinecraftVersionMetadata = withContext(Dispatchers.IO) {
        require(SAFE_VERSION_REGEX.matches(minecraftVersion)) {
            "Unsafe Minecraft version identifier: '$minecraftVersion'"
        }
        val localJson = SafePaths.resolveWithinRoot(paths.versionsDir, "$minecraftVersion/$minecraftVersion.json")
        if (Files.isRegularFile(localJson)) {
            return@withContext json.decodeFromString<MinecraftVersionMetadata>(
                Files.readString(localJson, StandardCharsets.UTF_8)
            )
        }

        originPolicy.validateUrl(versionManifestUrl)
        val manifestResp = httpClient.get(versionManifestUrl)
        if (!manifestResp.status.isSuccess()) {
            throw IOException("Mojang version manifest returned HTTP ${manifestResp.status.value}")
        }
        val manifest = json.decodeFromString<MojangVersionManifest>(manifestResp.bodyAsText())
        val entry = manifest.versions.firstOrNull { it.id == minecraftVersion }
            ?: throw IOException("Minecraft version '$minecraftVersion' not found in Mojang manifest")

        originPolicy.validateUrl(entry.url)
        val metaResp = httpClient.get(entry.url)
        if (!metaResp.status.isSuccess()) {
            throw IOException("Mojang version metadata returned HTTP ${metaResp.status.value}")
        }
        val raw = metaResp.bodyAsText()
        if (!entry.sha1.isNullOrBlank()) {
            val actualSha1 = sha1Bytes(raw.toByteArray(StandardCharsets.UTF_8))
            if (!actualSha1.equals(entry.sha1, ignoreCase = true)) {
                throw SecurityException("Mojang version metadata SHA-1 mismatch for $minecraftVersion")
            }
        }
        Files.createDirectories(localJson.parent)
        Files.writeString(localJson, raw, StandardCharsets.UTF_8)
        json.decodeFromString(raw)
    }

    suspend fun ensureVanillaClientLibrariesAndAssets(
        metadata: MinecraftVersionMetadata,
        paths: MinecraftInstallationPaths,
        maxConcurrency: Int = 8,
        onProgress: (RuntimeInstallProgress) -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        require(SAFE_VERSION_REGEX.matches(metadata.id)) {
            "Unsafe Minecraft version id in metadata: '${metadata.id}'"
        }
        Files.createDirectories(paths.versionsDir)
        Files.createDirectories(paths.librariesDir)
        Files.createDirectories(paths.assetsDir.resolve("indexes"))
        Files.createDirectories(paths.assetsDir.resolve("objects"))
        Files.createDirectories(paths.nativesDir)

        // 1. Client JAR
        val clientDl = metadata.downloads?.client
            ?: throw IOException("Version metadata missing client download entry")
        val clientJar = SafePaths.resolveWithinRoot(paths.versionsDir, "${metadata.id}/${metadata.id}.jar")
        downloadIfMissingOrInvalidHash(clientDl.url, clientJar, expectedSha1 = clientDl.sha1)

        // 2. OS-filtered libraries
        val activeLibs = metadata.libraries.filter { MojangRuleEvaluator.isAllowed(it.rules) }
        val semaphore = CoroutineSemaphore(maxConcurrency.coerceIn(1, 16))
        val doneLibs = java.util.concurrent.atomic.AtomicInteger(0)
        coroutineScope {
            activeLibs.map { lib ->
                async {
                    semaphore.withPermit {
                        coroutineContext.ensureActive()
                        val artifact = lib.downloads?.artifact
                        val relPath = artifact?.path ?: MojangRuleEvaluator.mavenCoordinateToRelativePath(lib.name)
                        val url = artifact?.url
                            ?: "${lib.url?.trimEnd('/') ?: "https://libraries.minecraft.net"}/$relPath"
                        val target = SafePaths.resolveWithinRoot(paths.librariesDir, relPath)
                        downloadIfMissingOrInvalidHash(url, target, expectedSha1 = artifact?.sha1)
                        val completed = doneLibs.incrementAndGet()
                        onProgress(RuntimeInstallProgress("Installing libraries", completed, activeLibs.size))
                    }
                }
            }.awaitAll()
        }

        // 3. Asset index & objects
        val assetRef = metadata.assetIndex ?: return@withContext
        require(SAFE_VERSION_REGEX.matches(assetRef.id)) {
            "Unsafe asset index identifier: '${assetRef.id}'"
        }
        val indexFile = SafePaths.resolveWithinRoot(paths.assetsDir.resolve("indexes"), "${assetRef.id}.json")
        downloadIfMissingOrInvalidHash(assetRef.url, indexFile, expectedSha1 = assetRef.sha1)
        val assetIndex = json.decodeFromString<AssetIndexFile>(Files.readString(indexFile, StandardCharsets.UTF_8))

        val objects = assetIndex.objects.values.distinctBy { it.hash }
        val doneAssets = java.util.concurrent.atomic.AtomicInteger(0)
        coroutineScope {
            objects.map { obj ->
                async {
                    semaphore.withPermit {
                        coroutineContext.ensureActive()
                        require(SHA1_HEX_REGEX.matches(obj.hash)) {
                            "Invalid asset object SHA-1 hash: '${obj.hash}'"
                        }
                        val prefix = obj.hash.substring(0, 2)
                        val target = SafePaths.resolveWithinRoot(paths.assetsDir.resolve("objects"), "$prefix/${obj.hash}")
                        val url = "$resourcesBaseUrl/$prefix/${obj.hash}"
                        downloadIfMissingOrInvalidHash(url, target, expectedSha1 = obj.hash)
                        val completed = doneAssets.incrementAndGet()
                        if (completed % 25 == 0 || completed == objects.size) {
                            onProgress(RuntimeInstallProgress("Installing Minecraft assets", completed, objects.size))
                        }
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * Resolves, cryptographically verifies (`.sha256` or `.sha1` sidecar from NeoForge Maven),
     * and runs the official NeoForge client installer using the managed Java 21 runtime
     * if the NeoForge version JSON is not already installed under `versions/neoforge-<ver>/`.
     */
    suspend fun ensureNeoForgeInstalled(
        neoForgeVersion: String = LauncherBuildInfo.TARGET_NEOFORGE_VERSION,
        java21Executable: Path,
        paths: MinecraftInstallationPaths,
        installerTimeoutSeconds: Long = 300L,
    ): MinecraftVersionMetadata = withContext(Dispatchers.IO) {
        require(SAFE_VERSION_REGEX.matches(neoForgeVersion)) {
            "Unsafe NeoForge version identifier: '$neoForgeVersion'"
        }
        val nfId = "neoforge-$neoForgeVersion"
        val nfJsonPath = SafePaths.resolveWithinRoot(paths.versionsDir, "$nfId/$nfId.json")
        if (Files.isRegularFile(nfJsonPath)) {
            return@withContext json.decodeFromString(Files.readString(nfJsonPath, StandardCharsets.UTF_8))
        }

        val installerUrl = "$neoForgeMavenBase/net/neoforged/neoforge/$neoForgeVersion/neoforge-$neoForgeVersion-installer.jar"
        originPolicy.validateUrl(installerUrl)

        val (expectedSha256, expectedSha1) = fetchMavenChecksum(installerUrl)
        if (expectedSha256 == null && expectedSha1 == null) {
            throw SecurityException(
                "Refusing to execute NeoForge $neoForgeVersion installer without a valid Maven checksum (.sha256 or .sha1)"
            )
        }

        val installerJar = SafePaths.resolveWithinRoot(
            paths.rootDir,
            "installers/neoforge-$neoForgeVersion-installer.jar",
        )
        downloadIfMissingOrInvalidHash(
            url = installerUrl,
            target = installerJar,
            expectedSha1 = expectedSha1,
            expectedSha256 = expectedSha256,
        )

        // NeoForge installer expects launcher_profiles.json to exist in target dir
        val profilesJson = paths.rootDir.resolve("launcher_profiles.json")
        if (!Files.exists(profilesJson)) {
            Files.writeString(profilesJson, """{"profiles":{}}""", StandardCharsets.UTF_8)
        }

        logger.info("Running verified NeoForge {} client installer using managed Java 21", neoForgeVersion)
        val proc = ProcessBuilder(
            java21Executable.toAbsolutePath().toString(),
            "-jar",
            installerJar.toAbsolutePath().toString(),
            "--installClient",
            paths.rootDir.toAbsolutePath().toString(),
        ).directory(paths.rootDir.toFile())
            .redirectErrorStream(true)
            .start()

        val outputBuilder = StringBuilder()
        val readerThread = Thread {
            runCatching {
                proc.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = reader.read(buf)
                        if (n == -1) break
                        synchronized(outputBuilder) {
                            outputBuilder.append(buf, 0, n)
                            if (outputBuilder.length > 32_768) {
                                outputBuilder.delete(0, outputBuilder.length - 16_384)
                            }
                        }
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val finished = proc.waitFor(installerTimeoutSeconds.coerceAtLeast(30L), TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            readerThread.join(2_000L)
            throw IOException("NeoForge $neoForgeVersion installer timed out after ${installerTimeoutSeconds}s")
        }
        readerThread.join(5_000L)
        val exitCode = proc.exitValue()
        val output = synchronized(outputBuilder) { outputBuilder.toString() }
        if (exitCode != 0) {
            throw IOException("NeoForge $neoForgeVersion installer failed (exit $exitCode): ${output.takeLast(800)}")
        }

        if (Files.isRegularFile(nfJsonPath)) {
            return@withContext json.decodeFromString(Files.readString(nfJsonPath, StandardCharsets.UTF_8))
        }

        // Fallback: extract version.json directly from the verified installer JAR
        ZipFile(installerJar.toFile()).use { zf ->
            val entry = zf.getEntry("version.json")
                ?: throw IOException("NeoForge installer completed but version.json was not found")
            val raw = zf.getInputStream(entry).bufferedReader(StandardCharsets.UTF_8).readText()
            Files.createDirectories(nfJsonPath.parent)
            Files.writeString(nfJsonPath, raw, StandardCharsets.UTF_8)
            json.decodeFromString(raw)
        }
    }

    private suspend fun fetchMavenChecksum(artifactUrl: String): Pair<String?, String?> {
        val sha256Url = "$artifactUrl.sha256"
        originPolicy.validateUrl(sha256Url)
        val sha256Resp = runCatching { httpClient.get(sha256Url) }.getOrNull()
        if (sha256Resp != null && sha256Resp.status.isSuccess()) {
            val token = sha256Resp.bodyAsText().trim().split(Regex("\\s+")).firstOrNull().orEmpty()
            if (SHA256_HEX_REGEX.matches(token)) {
                return token.lowercase() to null
            }
        }

        val sha1Url = "$artifactUrl.sha1"
        originPolicy.validateUrl(sha1Url)
        val sha1Resp = runCatching { httpClient.get(sha1Url) }.getOrNull()
        if (sha1Resp != null && sha1Resp.status.isSuccess()) {
            val token = sha1Resp.bodyAsText().trim().split(Regex("\\s+")).firstOrNull().orEmpty()
            if (SHA1_HEX_REGEX.matches(token)) {
                return null to token.lowercase()
            }
        }
        return null to null
    }

    private suspend fun downloadIfMissingOrInvalidHash(
        url: String,
        target: Path,
        expectedSha1: String? = null,
        expectedSha256: String? = null,
        maxBytes: Long = 512L * 1024 * 1024,
    ) {
        originPolicy.validateUrl(url)
        if (Files.isRegularFile(target)) {
            val sha256Ok = expectedSha256 == null || hashFile(target, "SHA-256").equals(expectedSha256, ignoreCase = true)
            val sha1Ok = expectedSha1 == null || hashFile(target, "SHA-1").equals(expectedSha1, ignoreCase = true)
            if (sha256Ok && sha1Ok) {
                return
            }
        }
        Files.createDirectories(target.parent)
        val tmp = Files.createTempFile(target.parent, ".dl-", ".tmp")
        try {
            val resp = httpClient.get(url)
            if (!resp.status.isSuccess()) {
                throw IOException("Failed downloading $url (HTTP ${resp.status.value})")
            }
            val sha1Md = if (expectedSha1 != null) MessageDigest.getInstance("SHA-1") else null
            val sha256Md = if (expectedSha256 != null) MessageDigest.getInstance("SHA-256") else null
            val channel = resp.bodyAsChannel()
            val buf = ByteArray(32 * 1024)
            var total = 0L
            Files.newOutputStream(tmp).use { out ->
                while (!channel.isClosedForRead) {
                    coroutineContext.ensureActive()
                    val read = channel.readAvailable(buf, 0, buf.size)
                    if (read <= 0) continue
                    total += read
                    if (total > maxBytes) {
                        throw IOException("Download exceeded maximum allowed size ($maxBytes bytes) for $url")
                    }
                    sha1Md?.update(buf, 0, read)
                    sha256Md?.update(buf, 0, read)
                    out.write(buf, 0, read)
                }
            }
            if (expectedSha256 != null && sha256Md != null) {
                val actual = sha256Md.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(expectedSha256, ignoreCase = true)) {
                    throw SecurityException("SHA-256 mismatch for $url: expected $expectedSha256, got $actual")
                }
            }
            if (expectedSha1 != null && sha1Md != null) {
                val actual = sha1Md.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(expectedSha1, ignoreCase = true)) {
                    throw SecurityException("SHA-1 mismatch for $url: expected $expectedSha1, got $actual")
                }
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(tmp) }
            throw e
        }
    }

    private fun hashFile(path: Path, algorithm: String): String {
        val md = MessageDigest.getInstance(algorithm)
        val buf = ByteArray(32 * 1024)
        Files.newInputStream(path).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun hashBytes(bytes: ByteArray, algorithm: String): String =
        MessageDigest.getInstance(algorithm).digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha1Bytes(bytes: ByteArray): String = hashBytes(bytes, "SHA-1")

    override fun close() {
        if (ownsClient) httpClient.close()
    }

    companion object {
        private val SAFE_VERSION_REGEX = Regex("^[A-Za-z0-9._+-]{1,64}$")
        private val SHA1_HEX_REGEX = Regex("^[a-fA-F0-9]{40}$")
        private val SHA256_HEX_REGEX = Regex("^[a-fA-F0-9]{64}$")
    }
}
