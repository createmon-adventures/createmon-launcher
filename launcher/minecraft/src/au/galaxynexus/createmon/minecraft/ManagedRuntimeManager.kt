/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.minecraft

import au.galaxynexus.createmon.core.manifest.DownloadSource
import au.galaxynexus.createmon.core.manifest.DownloadSourceType
import au.galaxynexus.createmon.core.model.JavaRuntimeInfo
import au.galaxynexus.createmon.distribution.download.DownloadEngine
import au.galaxynexus.createmon.distribution.download.DownloadItem
import au.galaxynexus.createmon.distribution.download.DownloadOriginPolicy
import au.galaxynexus.createmon.distribution.download.DownloadProgress
import au.galaxynexus.createmon.distribution.security.SafePaths
import au.galaxynexus.createmon.platform.DesktopOs
import au.galaxynexus.createmon.platform.HardwareDetector
import au.galaxynexus.createmon.platform.OsPaths
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Manages Minecraft's independent Java 21 LTS runtime separately from the launcher JVM.
 */
class ManagedRuntimeManager(
    private val runtimesDir: Path,
    private val hardwareDetector: HardwareDetector,
    private val downloadEngine: DownloadEngine,
    private val adoptiumApiBase: String = "https://api.adoptium.net/v3",
    private val originPolicy: DownloadOriginPolicy = DownloadOriginPolicy(),
    private val httpClient: HttpClient = HttpClient(CIO) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 30_000
            requestTimeoutMillis = 30_000
        }
    },
    private val ownsClient: Boolean = true,
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(ManagedRuntimeManager::class.java)
    private val json = Json { ignoreUnknownKeys = true }

    fun findCompatibleJava21(preferredPath: String? = null): JavaRuntimeInfo? {
        val all = hardwareDetector.discoverJavaRuntimes(extraSearchRoots = listOf(runtimesDir))
            .map { rt ->
                val isManaged = Paths.get(rt.path).toAbsolutePath().normalize()
                    .startsWith(runtimesDir.toAbsolutePath().normalize())
                rt.copy(isManaged = isManaged)
            }

        if (!preferredPath.isNullOrBlank()) {
            all.firstOrNull { it.path.equals(preferredPath, ignoreCase = true) && it.isCompatibleWithMinecraft121 }
                ?.let { return it }
        }
        return all.firstOrNull { it.isManaged && it.isCompatibleWithMinecraft121 }
            ?: all.firstOrNull { it.isCompatibleWithMinecraft121 }
    }

    /**
     * Provisions a verified Eclipse Temurin Java 21 LTS JRE into `cache/runtimes/`
     * when no local Java 21 runtime is available (currently supports Windows/Linux/macOS zip packages).
     */
    suspend fun ensureManagedJava21(
        onProgress: (DownloadProgress) -> Unit = {},
    ): JavaRuntimeInfo = withContext(Dispatchers.IO) {
        findCompatibleJava21()?.let { return@withContext it }

        val osParam = when (OsPaths.currentOs()) {
            DesktopOs.WINDOWS -> "windows"
            DesktopOs.MACOS -> "mac"
            DesktopOs.LINUX, DesktopOs.OTHER -> "linux"
        }
        val archRaw = System.getProperty("os.arch").lowercase()
        val archParam = when {
            archRaw.contains("aarch64") || archRaw.contains("arm64") -> "aarch64"
            else -> "x64"
        }

        val apiUrl = "${adoptiumApiBase.trimEnd('/')}/assets/latest/21/hotspot?architecture=$archParam&image_type=jre&os=$osParam&vendor=eclipse"
        originPolicy.validateUrl(apiUrl)
        logger.info("Querying Adoptium Temurin 21 LTS metadata from {}", apiUrl)

        val response = httpClient.get(apiUrl)
        if (!response.status.isSuccess()) {
            throw IOException("Adoptium runtime API returned HTTP ${response.status.value}")
        }

        val array = json.parseToJsonElement(response.bodyAsText()).jsonArray
        val first = array.firstOrNull()?.jsonObject
            ?: throw IOException("No Adoptium Java 21 JRE asset available for $osParam/$archParam")
        val pkg = first["binary"]?.jsonObject?.get("package")?.jsonObject
            ?: throw IOException("Adoptium response missing binary.package metadata")

        val downloadUrl = pkg["link"]?.jsonPrimitive?.contentOrNull
            ?: throw IOException("Adoptium response missing download link")
        val checksum = pkg["checksum"]?.jsonPrimitive?.contentOrNull
            ?: throw IOException("Adoptium response missing SHA-256 checksum")
        val size = pkg["size"]?.jsonPrimitive?.longOrNull
            ?: throw IOException("Adoptium response missing package size")
        val name = (pkg["name"]?.jsonPrimitive?.contentOrNull ?: "temurin-21.zip")
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
            .ifBlank { "temurin-21.zip" }
        val rawReleaseName = first["release_name"]?.jsonPrimitive?.contentOrNull ?: "jdk-21"
        val safeReleaseName = rawReleaseName
            .filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' || it == '+' }
            .take(64)
            .ifBlank { "jdk-21" }

        val batch = downloadEngine.downloadAll(
            items = listOf(
                DownloadItem(
                    logicalPath = "runtimes/$name",
                    expectedSize = size,
                    expectedSha256 = checksum,
                    sources = listOf(DownloadSource(DownloadSourceType.APPROVED_EXTERNAL, downloadUrl)),
                )
            ),
            onProgress = onProgress,
        )

        val archiveBlob = batch.cachedPathsByLogicalPath["runtimes/$name"]
            ?: throw IOException("Downloaded Java 21 archive missing from cache")

        val installTarget = SafePaths.resolveWithinRoot(runtimesDir, "temurin-$safeReleaseName")
        Files.createDirectories(installTarget)
        if (name.endsWith(".zip", ignoreCase = true)) {
            SafePaths.safeExtractZip(archiveBlob, installTarget)
        } else {
            throw IOException("Automated extraction currently supports .zip archives (received $name); install Java 21 via OS package manager or select manually.")
        }

        findCompatibleJava21()
            ?: throw IOException("Java 21 runtime extracted to $installTarget but java executable was not discovered")
    }

    override fun close() {
        if (ownsClient) httpClient.close()
    }
}
