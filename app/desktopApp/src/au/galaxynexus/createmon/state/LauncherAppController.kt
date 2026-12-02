/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.state

import au.galaxynexus.createmon.api.ApiResult
import au.galaxynexus.createmon.api.EdgeProxyState
import au.galaxynexus.createmon.api.HttpCreatemonPlatformApi
import au.galaxynexus.createmon.api.NetworkEndpointDto
import au.galaxynexus.createmon.api.OfflinePlatformCache
import au.galaxynexus.createmon.auth.AccountManager
import au.galaxynexus.createmon.auth.AuthConfig
import au.galaxynexus.createmon.auth.AuthError
import au.galaxynexus.createmon.auth.AuthResult
import au.galaxynexus.createmon.auth.CredentialVaultFactory
import au.galaxynexus.createmon.auth.MicrosoftAuthService
import au.galaxynexus.createmon.core.model.GameLifecycleState
import au.galaxynexus.createmon.core.model.LauncherBuildInfo
import au.galaxynexus.createmon.core.model.LauncherSettings
import au.galaxynexus.createmon.core.model.MemoryRecommendationEngine
import au.galaxynexus.createmon.core.model.PlatformApiStatus
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.distribution.cache.ContentAddressableCache
import au.galaxynexus.createmon.distribution.download.DownloadEngine
import au.galaxynexus.createmon.distribution.install.TransactionalInstaller
import au.galaxynexus.createmon.distribution.modpack.ModrinthProfileInspector
import au.galaxynexus.createmon.distribution.modpack.ProfileInspectionOptions
import au.galaxynexus.createmon.minecraft.GameProcessManager
import au.galaxynexus.createmon.minecraft.ManagedRuntimeManager
import au.galaxynexus.createmon.network.DiscordPresenceAdapter
import au.galaxynexus.createmon.network.NetworkRoutingEngine
import au.galaxynexus.createmon.platform.HardwareDetector
import au.galaxynexus.createmon.platform.LauncherLogging
import au.galaxynexus.createmon.platform.OsPaths
import au.galaxynexus.createmon.platform.SettingsRepository
import au.galaxynexus.createmon.platform.SettingsSaveResult
import au.galaxynexus.createmon.platform.SupportBundleExporter
import au.galaxynexus.createmon.updater.LauncherUpdateCheckResult
import au.galaxynexus.createmon.updater.LauncherUpdateTrustPolicy
import au.galaxynexus.createmon.updater.SelfUpdateService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.awt.Desktop
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class LauncherAppController : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val directories = OsPaths.ensureCreated(OsPaths.resolveDefaultDirectories())
    private val settingsRepository = SettingsRepository(Paths.get(directories.configDir))
    private val hardwareDetector = HardwareDetector()
    private val supportBundleExporter = SupportBundleExporter()
    private val cache = ContentAddressableCache(Paths.get(directories.downloadCacheDir))
    private val downloadEngine = DownloadEngine(cache)
    private val installer = TransactionalInstaller(
        cache = cache,
        downloadEngine = downloadEngine,
        backupsRootDir = Paths.get(directories.backupsDir),
    )
    private val profileInspector = ModrinthProfileInspector()

    // Authentication & Minecraft engine
    private val authConfig = AuthConfig()
    private val credentialVault = CredentialVaultFactory.createBestAvailable(
        Paths.get(directories.configDir, "vault"),
    )
    private val accountManager = AccountManager(
        configDir = Paths.get(directories.configDir),
        vault = credentialVault,
        authService = MicrosoftAuthService(authConfig),
        authConfig = authConfig,
    )
    private val runtimeManager = ManagedRuntimeManager(
        runtimesDir = Paths.get(directories.runtimeCacheDir),
        hardwareDetector = hardwareDetector,
        downloadEngine = downloadEngine,
    )
    private val gameProcessManager = GameProcessManager()

    // Platform API, network routing & Discord IPC
    private val platformCache = OfflinePlatformCache(
        Paths.get(directories.dataRoot, "cache", "platform-snapshot.json"),
    )
    private val platformApi = HttpCreatemonPlatformApi(cache = platformCache)
    private val networkRoutingEngine = NetworkRoutingEngine()
    private val discordPresence = DiscordPresenceAdapter()

    // Self-updater
    private val selfUpdateService = SelfUpdateService()

    private val logger by lazy { LoggerFactory.getLogger(LauncherAppController::class.java) }

    private val _uiState = MutableStateFlow(
        LauncherUiState(
            directories = directories,
            profileScanPath = detectDefaultModrinthProfilePath(),
            accountState = accountManager.state.value,
            launcherUpdateStatus = if (selfUpdateService.isConfigured) {
                "Ready to check for updates"
            } else {
                "Automatic update checks are not configured in this build"
            },
        )
    )
    val uiState: StateFlow<LauncherUiState> = _uiState.asStateFlow()

    private var activeScanJob: Job? = null
    private var activeSignInJob: Job? = null

    init {
        LauncherLogging.configure(Paths.get(directories.logsDir), debugEnabled = false)
        logger.info(
            "Starting {} Launcher v{} on JVM {} (vault={})",
            LauncherBuildInfo.APP_NAME,
            LauncherBuildInfo.LAUNCHER_VERSION,
            System.getProperty("java.version"),
            credentialVault.backendName,
        )

        scope.launch {
            LauncherLogging.entries.collect { entries ->
                _uiState.update { it.copy(recentLogs = entries) }
            }
        }
        scope.launch {
            accountManager.state.collect { acct ->
                _uiState.update { it.copy(accountState = acct) }
            }
        }
        scope.launch {
            gameProcessManager.instanceStates.collect { map ->
                val activeChannel = _uiState.value.settings.advanced.releaseChannel.id
                val runtimeState = map[activeChannel]
                _uiState.update { current ->
                    val effectiveLifecycle = runtimeState?.lifecycle
                        ?: if (current.installedState != null) GameLifecycleState.READY else GameLifecycleState.UNINSTALLED
                    current.copy(
                        gameRuntimeState = runtimeState,
                        lifecycleState = effectiveLifecycle,
                    )
                }
            }
        }
        scope.launch {
            gameProcessManager.gameLogs.collect { lines ->
                _uiState.update { it.copy(gameLogs = lines) }
            }
        }
        scope.launch {
            discordPresence.status.collect { status ->
                _uiState.update { it.copy(discordPresenceStatus = status) }
            }
        }

        scope.launch {
            initializeAsync()
        }
    }

    private suspend fun initializeAsync() {
        val loadedSettings = settingsRepository.load()
        LauncherLogging.setDebugLogging(loadedSettings.advanced.debugLogging)
        accountManager.load()

        val scanPath = loadedSettings.advanced.localProfileInspectPath
            ?.takeIf { it.isNotBlank() }
            ?: detectDefaultModrinthProfilePath()

        _uiState.update {
            it.copy(
                settings = loadedSettings,
                profileScanPath = scanPath,
                initialized = true,
            )
        }

        syncDiscordPresence(loadedSettings.privacy.discordRichPresenceEnabled)
        refreshHardwareAndInstanceState()
        refreshPlatformEcosystem()
    }

    fun refreshHardwareAndInstanceState() {
        scope.launch {
            val instanceRoot = effectiveInstanceRoot(_uiState.value.settings)
            val hardware = hardwareDetector.detect(instanceRoot)
            val recommendation = MemoryRecommendationEngine.recommend(hardware.totalRamMb)
            val cacheStats = withContext(Dispatchers.IO) { cache.computeStats() }
            val channelDir = instanceRoot.resolve(_uiState.value.settings.advanced.releaseChannel.id)
            val installed = withContext(Dispatchers.IO) { installer.readState(channelDir) }
            val compatJava = withContext(Dispatchers.IO) {
                runtimeManager.findCompatibleJava21(_uiState.value.settings.game.selectedJavaPath)
            }

            val lifecycle = _uiState.value.gameRuntimeState?.lifecycle
                ?: if (installed != null) GameLifecycleState.READY else GameLifecycleState.UNINSTALLED

            val preview = supportBundleExporter.buildPreview(
                hardware = hardware,
                settings = _uiState.value.settings,
                manifestSummary = buildManifestReportSummary(),
            )

            _uiState.update {
                it.copy(
                    hardware = hardware,
                    memoryRecommendation = recommendation,
                    cacheStats = cacheStats,
                    installedState = installed,
                    lifecycleState = lifecycle,
                    java21Summary = compatJava?.let { rt -> "Java ${rt.version} (${rt.vendor})" }
                        ?: "No local Java 21 found (will download automatically when launching)",
                    supportBundlePreview = preview,
                )
            }
            logger.info(
                "Hardware detected: {} ({} cores), {} MB RAM (recommended {} MB), {} Java runtime(s)",
                hardware.cpuModel,
                hardware.logicalCores,
                hardware.totalRamMb,
                recommendation.recommendedMb,
                hardware.detectedJavaRuntimes.size,
            )
        }
    }

    fun refreshPlatformEcosystem() {
        scope.launch {
            if (!platformApi.isConfigured) {
                _uiState.update { it.copy(platformApiStatus = PlatformApiStatus.NOT_CONFIGURED) }
                return@launch
            }

            val statusRes = platformApi.fetchServerStatus()
            val newsRes = platformApi.fetchNews()
            val eventsRes = platformApi.fetchEvents()
            val endpointsRes = platformApi.fetchNetworkEndpoints()

            val apiStatus = when (statusRes) {
                is ApiResult.Live -> PlatformApiStatus.AVAILABLE
                is ApiResult.CachedFallback -> PlatformApiStatus.OFFLINE
                is ApiResult.Offline -> PlatformApiStatus.OFFLINE
                ApiResult.NotConfigured -> PlatformApiStatus.NOT_CONFIGURED
            }

            _uiState.update { current ->
                current.copy(
                    platformApiStatus = apiStatus,
                    serverStatus = when (statusRes) {
                        is ApiResult.Live -> statusRes.data
                        is ApiResult.CachedFallback -> statusRes.data
                        else -> current.serverStatus
                    },
                    newsArticles = when (newsRes) {
                        is ApiResult.Live -> newsRes.data
                        is ApiResult.CachedFallback -> newsRes.data
                        else -> current.newsArticles
                    },
                    communityEvents = when (eventsRes) {
                        is ApiResult.Live -> eventsRes.data
                        is ApiResult.CachedFallback -> eventsRes.data
                        else -> current.communityEvents
                    },
                    networkEndpoints = when (endpointsRes) {
                        is ApiResult.Live -> endpointsRes.data
                        is ApiResult.CachedFallback -> endpointsRes.data
                        else -> current.networkEndpoints
                    },
                )
            }
        }
    }

    /**
     * Single primary action handler for the Home launch bar.
     * Reflects real installation and account state without faking success.
     */
    fun onPrimaryLaunchAction() {
        val state = _uiState.value
        when (state.lifecycleState) {
            GameLifecycleState.RUNNING -> stopActiveGame()

            GameLifecycleState.UNINSTALLED -> {
                if (!platformApi.isConfigured) {
                    _uiState.update { it.copy(showInstallGuidanceDialog = true) }
                } else {
                    refreshPlatformEcosystem()
                    _uiState.update { it.copy(transientMessage = "Checking for the latest modpack release…") }
                }
            }

            GameLifecycleState.READY -> {
                if (state.accountState.activeAccount == null) {
                    signInWithMicrosoft()
                } else {
                    _uiState.update {
                        it.copy(
                            transientMessage = "Ready to launch once Minecraft and NeoForge runtime assets are synced.",
                        )
                    }
                }
            }

            GameLifecycleState.FAILED -> {
                navigateToSettings(SettingsSection.ADVANCED)
            }

            else -> Unit
        }
    }

    fun dismissInstallGuidanceDialog() {
        _uiState.update { it.copy(showInstallGuidanceDialog = false) }
    }

    fun openImportInstallationFlow() {
        _uiState.update {
            it.copy(
                showInstallGuidanceDialog = false,
                selectedDestination = NavDestination.SETTINGS,
                selectedSettingsSection = SettingsSection.INSTALLATIONS,
            )
        }
    }

    fun signInWithMicrosoft() {
        if (!accountManager.state.value.isClientIdConfigured) {
            _uiState.update { it.copy(showSignInUnavailableDialog = true) }
            return
        }
        if (activeSignInJob?.isActive == true) {
            _uiState.update {
                it.copy(transientMessage = "Microsoft sign-in is already in progress. Complete it in your browser or cancel.")
            }
            return
        }
        activeSignInJob = scope.launch {
            try {
                when (val res = accountManager.signInInteractive()) {
                    is AuthResult.Success -> {
                        _uiState.update { it.copy(transientMessage = "Signed in as ${res.account.username}") }
                    }
                    is AuthResult.Failure -> {
                        when (res.error) {
                            is AuthError.NotConfigured ->
                                _uiState.update { it.copy(showSignInUnavailableDialog = true) }
                            is AuthError.AppRegistrationPending ->
                                _uiState.update { it.copy(showAppApprovalPendingDialog = true) }
                            else ->
                                _uiState.update { it.copy(transientMessage = res.error.userMessage) }
                        }
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(transientMessage = "Microsoft sign-in cancelled.") }
            } finally {
                activeSignInJob = null
            }
        }
    }

    fun cancelSignIn() {
        activeSignInJob?.cancel()
        activeSignInJob = null
        _uiState.update { it.copy(transientMessage = "Microsoft sign-in cancelled.") }
    }

    fun dismissSignInUnavailableDialog() {
        _uiState.update { it.copy(showSignInUnavailableDialog = false) }
    }

    fun dismissAppApprovalPendingDialog() {
        _uiState.update { it.copy(showAppApprovalPendingDialog = false) }
    }

    fun selectActiveAccount(uuid: String) {
        scope.launch {
            accountManager.selectActiveAccount(uuid)
        }
    }

    fun logoutAccount(uuid: String) {
        scope.launch {
            accountManager.logout(uuid)
            _uiState.update { it.copy(transientMessage = "Signed out.") }
        }
    }

    fun requestClearAllAccounts() {
        _uiState.update { it.copy(showClearAllAccountsDialog = true) }
    }

    fun dismissClearAllAccounts() {
        _uiState.update { it.copy(showClearAllAccountsDialog = false) }
    }

    fun confirmClearAllAccounts() {
        _uiState.update { it.copy(showClearAllAccountsDialog = false) }
        scope.launch {
            accountManager.clearAllAccounts()
            _uiState.update { it.copy(transientMessage = "Removed all local accounts and cleared stored credentials.") }
        }
    }

    fun currentDownloadOptions(): au.galaxynexus.createmon.distribution.download.DownloadOptions {
        val dl = _uiState.value.settings.downloads
        return au.galaxynexus.createmon.distribution.download.DownloadOptions(
            maxConcurrency = dl.maxConcurrentDownloads.coerceIn(1, 16),
            bandwidthLimitKbps = dl.bandwidthLimitKbps.coerceAtLeast(0),
        )
    }

    fun stopActiveGame() {
        scope.launch {
            val channelId = _uiState.value.settings.advanced.releaseChannel.id
            val stopped = gameProcessManager.stop(channelId)
            if (stopped) {
                _uiState.update { it.copy(transientMessage = "Stopping Minecraft…") }
            }
        }
    }

    fun toggleProgressDetails() {
        _uiState.update { it.copy(isProgressDetailsExpanded = !it.isProgressDetailsExpanded) }
    }

    fun updateDiagnosticProbeHost(value: String) {
        _uiState.update { it.copy(diagnosticProbeHost = value) }
    }

    fun runNetworkDiagnostics() {
        scope.launch {
            _uiState.update { it.copy(isProbingNetwork = true) }
            try {
                val configured = _uiState.value.networkEndpoints
                val targets = if (configured.isNotEmpty()) {
                    configured
                } else {
                    val custom = _uiState.value.diagnosticProbeHost.trim()
                    if (custom.isBlank()) {
                        _uiState.update {
                            it.copy(
                                isProbingNetwork = false,
                                transientMessage = "Enter a server address (host:port) to run a connection test.",
                            )
                        }
                        return@launch
                    }
                    val parts = custom.split(':')
                    val host = parts[0].trim()
                    val port = parts.getOrNull(1)?.toIntOrNull() ?: 25565
                    listOf(
                        NetworkEndpointDto(
                            id = "custom-probe",
                            label = "$host:$port",
                            region = "manual",
                            host = host,
                            port = port,
                            isDirect = true,
                            isAwsEdgeProxy = false,
                            proxyState = EdgeProxyState.READY,
                        ),
                    )
                }

                val rec = networkRoutingEngine.recommendRoute(
                    endpoints = targets,
                    mode = _uiState.value.settings.network.endpointSelectionMode,
                    manualEndpointId = _uiState.value.settings.network.manualEndpointId,
                    knownGameServerOnline = _uiState.value.serverStatus?.online,
                    forceRefresh = true,
                )
                _uiState.update {
                    it.copy(
                        isProbingNetwork = false,
                        routeRecommendation = rec,
                    )
                }
            } catch (e: Exception) {
                logger.warn("Network diagnostic probe failed", e)
                _uiState.update {
                    it.copy(
                        isProbingNetwork = false,
                        transientMessage = "Connection test failed: ${e.message}",
                    )
                }
            }
        }
    }

    fun checkForLauncherUpdates() {
        scope.launch {
            _uiState.update { it.copy(isCheckingLauncherUpdate = true) }
            val result = selfUpdateService.checkForRemoteUpdate(
                currentLauncherVersion = LauncherBuildInfo.LAUNCHER_VERSION,
                channel = _uiState.value.settings.advanced.releaseChannel,
                policy = LauncherUpdateTrustPolicy(trustedKeys = emptyList()),
                platform = _uiState.value.currentPlatform,
            )
            val statusText = when (result) {
                LauncherUpdateCheckResult.NotConfigured ->
                    "Update feed is not configured in this build"
                is LauncherUpdateCheckResult.UpToDate ->
                    "You are running the latest version (${result.currentVersion})"
                is LauncherUpdateCheckResult.UpdateAvailable ->
                    "Version ${result.manifest.launcherVersion} is available"
                is LauncherUpdateCheckResult.UnsupportedPlatform ->
                    "No package available for ${result.platform.displayName}"
                is LauncherUpdateCheckResult.RejectedOrFailed ->
                    "Unable to check for updates: ${result.reason}"
            }
            _uiState.update {
                it.copy(
                    isCheckingLauncherUpdate = false,
                    launcherUpdateStatus = statusText,
                )
            }
        }
    }

    fun navigate(destination: NavDestination) {
        _uiState.update { it.copy(selectedDestination = destination, transientMessage = null) }
        if (destination == NavDestination.SETTINGS && _uiState.value.selectedSettingsSection == SettingsSection.ADVANCED) {
            refreshSupportBundlePreview()
        }
    }

    fun navigateToSettings(section: SettingsSection) {
        _uiState.update {
            it.copy(
                selectedDestination = NavDestination.SETTINGS,
                selectedSettingsSection = section,
                showSignInUnavailableDialog = false,
                showAppApprovalPendingDialog = false,
                showInstallGuidanceDialog = false,
                transientMessage = null,
            )
        }
        if (section == SettingsSection.ADVANCED) {
            refreshSupportBundlePreview()
        }
    }

    fun selectSettingsSection(section: SettingsSection) {
        _uiState.update { it.copy(selectedSettingsSection = section) }
        if (section == SettingsSection.ADVANCED) {
            refreshSupportBundlePreview()
        }
    }

    fun updateSettings(transform: (LauncherSettings) -> LauncherSettings) {
        val current = _uiState.value.settings
        val candidate = transform(current)
        val totalRam = _uiState.value.hardware?.totalRamMb

        scope.launch {
            when (val result = settingsRepository.save(candidate, totalSystemRamMb = totalRam)) {
                is SettingsSaveResult.Saved -> {
                    LauncherLogging.setDebugLogging(result.settings.advanced.debugLogging)
                    _uiState.update {
                        it.copy(
                            settings = result.settings,
                            settingsIssues = result.warnings,
                            settingsNotice = "Saved",
                        )
                    }
                    syncDiscordPresence(result.settings.privacy.discordRichPresenceEnabled)
                    refreshSupportBundlePreview()
                }

                is SettingsSaveResult.ValidationFailed -> {
                    _uiState.update {
                        it.copy(
                            settingsIssues = result.issues,
                            settingsNotice = "Check highlighted settings",
                        )
                    }
                }
            }
        }
    }

    private fun syncDiscordPresence(enabled: Boolean) {
        scope.launch {
            val channel = _uiState.value.settings.advanced.releaseChannel.displayName
            discordPresence.updatePresence(
                enabled = enabled,
                details = "Createmon Adventures",
                state = "$channel Release",
            )
        }
    }

    fun applyRecommendedMemory() {
        val rec = _uiState.value.memoryRecommendation ?: return
        updateSettings { s -> s.copy(game = s.game.copy(allocatedMemoryMb = rec.recommendedMb)) }
    }

    fun requestChannelSwitch(channel: ReleaseChannel) {
        val settings = _uiState.value.settings
        if (channel == settings.advanced.releaseChannel) return
        if (channel.requiresExplicitOptIn && !settings.advanced.optedIntoNonStableChannels) {
            _uiState.update { it.copy(pendingChannelOptIn = channel) }
            return
        }
        updateSettings { s ->
            s.copy(advanced = s.advanced.copy(releaseChannel = channel))
        }
        refreshHardwareAndInstanceState()
    }

    fun confirmChannelOptIn() {
        val pending = _uiState.value.pendingChannelOptIn ?: return
        _uiState.update { it.copy(pendingChannelOptIn = null) }
        updateSettings { s ->
            s.copy(
                advanced = s.advanced.copy(
                    releaseChannel = pending,
                    optedIntoNonStableChannels = true,
                )
            )
        }
        refreshHardwareAndInstanceState()
    }

    fun dismissChannelOptIn() {
        _uiState.update { it.copy(pendingChannelOptIn = null) }
    }

    fun updateProfileScanPath(newPath: String) {
        _uiState.update { it.copy(profileScanPath = newPath) }
    }

    fun startLocalProfileScan() {
        val pathStr = _uiState.value.profileScanPath.trim()
        if (pathStr.isBlank()) {
            _uiState.update { it.copy(profileScanState = ProfileScanState.Failed("Choose a local profile folder to import.")) }
            return
        }
        val dir = Paths.get(pathStr)
        if (!Files.isDirectory(dir)) {
            _uiState.update {
                it.copy(profileScanState = ProfileScanState.Failed("Folder not found: $pathStr"))
            }
            return
        }

        activeScanJob?.cancel()
        activeScanJob = scope.launch {
            _uiState.update {
                it.copy(
                    lifecycleState = GameLifecycleState.VERIFYING,
                    profileScanState = ProfileScanState.Scanning(0, 0, "Scanning files…"),
                )
            }
            try {
                val report = profileInspector.inspect(
                    profileDir = dir,
                    options = ProfileInspectionOptions(
                        channel = _uiState.value.settings.advanced.releaseChannel,
                        version = "1.0.0",
                        includeResourcePacks = true,
                        includeDefaultConfigs = true,
                    ),
                    onFileScanned = { scanned, total, currentPath ->
                        _uiState.update {
                            it.copy(profileScanState = ProfileScanState.Scanning(scanned, total, currentPath))
                        }
                    },
                )
                logger.info(
                    "Inspected local profile: {} mod JARs, {} Createmon custom mods, MC {} / NeoForge {}",
                    report.totalModJars,
                    report.createmonOwnedMods.size,
                    report.manifest.minecraftVersion,
                    report.manifest.loader.version,
                )
                _uiState.update {
                    it.copy(
                        profileScanState = ProfileScanState.Completed(report),
                        lifecycleState = if (it.installedState != null) GameLifecycleState.READY else GameLifecycleState.UNINSTALLED,
                    )
                }
                refreshSupportBundlePreview()
            } catch (_: CancellationException) {
                logger.info("Local profile inspection cancelled by user")
                _uiState.update {
                    it.copy(
                        profileScanState = ProfileScanState.Idle,
                        lifecycleState = if (it.installedState != null) GameLifecycleState.READY else GameLifecycleState.UNINSTALLED,
                    )
                }
            } catch (e: Exception) {
                logger.error("Failed inspecting local profile", e)
                _uiState.update {
                    it.copy(
                        profileScanState = ProfileScanState.Failed(e.message ?: "Import failed"),
                        lifecycleState = GameLifecycleState.FAILED,
                    )
                }
            }
        }
    }

    fun cancelActiveOperation() {
        activeScanJob?.cancel()
        activeScanJob = null
    }

    fun clearUnusedCache() {
        scope.launch {
            val pruned = withContext(Dispatchers.IO) {
                cache.pruneUnused(emptySet())
            }
            val updatedStats = withContext(Dispatchers.IO) { cache.computeStats() }
            logger.info("Cleared {} unused cache blob(s), reclaimed {} bytes", pruned.removedCount, pruned.reclaimedBytes)
            _uiState.update {
                it.copy(
                    cacheStats = updatedStats,
                    transientMessage = "Cleared ${pruned.removedCount} cached file(s) (${formatBytes(pruned.reclaimedBytes)} freed).",
                )
            }
        }
    }

    fun refreshSupportBundlePreview() {
        val state = _uiState.value
        val preview = supportBundleExporter.buildPreview(
            hardware = state.hardware,
            settings = state.settings,
            manifestSummary = buildManifestReportSummary(),
        )
        _uiState.update { it.copy(supportBundlePreview = preview) }
    }

    fun exportSupportBundle() {
        scope.launch {
            try {
                val state = _uiState.value
                val targetDir = Paths.get(directories.backupsDir)
                val zip = supportBundleExporter.exportZip(
                    destinationDir = targetDir,
                    hardware = state.hardware,
                    settings = state.settings,
                    manifestSummary = buildManifestReportSummary(),
                )
                logger.info("Exported redacted support bundle to {}", zip.fileName)
                _uiState.update {
                    it.copy(
                        lastExportedBundlePath = zip.toString(),
                        transientMessage = "Support bundle saved: ${zip.fileName}",
                    )
                }
            } catch (e: Exception) {
                logger.error("Failed exporting support bundle", e)
                _uiState.update {
                    it.copy(transientMessage = "Could not export support bundle: ${e.message}")
                }
            }
        }
    }

    fun openActiveInstanceFolder() {
        val root = effectiveInstanceRoot(_uiState.value.settings)
        val channelDir = root.resolve(_uiState.value.settings.advanced.releaseChannel.id)
        openDirectoryInOs(channelDir.toString())
    }

    fun openDirectoryInOs(pathStr: String) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val path = Paths.get(pathStr)
                Files.createDirectories(path)
                if (Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().open(path.toFile())
                }
            }.onFailure { e ->
                logger.warn("Unable to open directory {}", pathStr, e)
                _uiState.update { it.copy(transientMessage = "Could not open folder: ${e.message}") }
            }
        }
    }

    fun dismissTransientMessage() {
        _uiState.update { it.copy(transientMessage = null) }
    }

    private fun effectiveInstanceRoot(settings: LauncherSettings): Path {
        return settings.game.customInstanceDir?.takeIf { it.isNotBlank() }
            ?.let { Paths.get(it) }
            ?: Paths.get(directories.instancesDir)
    }

    private fun buildManifestReportSummary(): String? {
        val scan = _uiState.value.profileScanState as? ProfileScanState.Completed ?: return null
        val r = scan.report
        return buildString {
            appendLine("Profile Scan Summary")
            appendLine("Minecraft: ${r.manifest.minecraftVersion} | NeoForge: ${r.manifest.loader.version}")
            appendLine("Mod JARs: ${r.totalModJars} | Total Manifest Files: ${r.manifest.files.size}")
            appendLine("Createmon Custom Mods: ${r.createmonOwnedMods.joinToString(", ").ifBlank { "None" }}")
            appendLine("Files Requiring Upstream Rights Mapping: ${r.unknownRightsFiles.size}")
            appendLine("Excluded Personal/Sensitive Top-Level Entries: ${r.excludedEntriesCount}")
        }
    }

    private fun detectDefaultModrinthProfilePath(): String {
        val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() } ?: return ""
        val candidate = Paths.get(appData, "ModrinthApp", "profiles", "Createmon")
        return if (Files.isDirectory(candidate)) candidate.toString() else ""
    }

    override fun close() {
        logger.info("Shutting down Createmon Adventures Launcher cleanly")
        scope.cancel()
        accountManager.close()
        runtimeManager.close()
        gameProcessManager.close()
        platformApi.close()
        discordPresence.close()
        selfUpdateService.close()
        downloadEngine.close()
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return "%.1f MB".format(mb)
    val gb = mb / 1024.0
    return "%.2f GB".format(gb)
}
