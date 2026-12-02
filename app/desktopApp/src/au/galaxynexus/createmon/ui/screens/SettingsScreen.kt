/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import au.galaxynexus.createmon.core.manifest.DistributionRightsStatus
import au.galaxynexus.createmon.core.model.EndpointSelectionMode
import au.galaxynexus.createmon.core.model.LauncherBuildInfo
import au.galaxynexus.createmon.core.model.LauncherSettings
import au.galaxynexus.createmon.core.model.MemoryAdviceLevel
import au.galaxynexus.createmon.core.model.MemoryRecommendationEngine
import au.galaxynexus.createmon.core.model.OnGameLaunchBehavior
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.core.model.ValidationSeverity
import au.galaxynexus.createmon.designsystem.CreatemonIcons
import au.galaxynexus.createmon.designsystem.CreatemonTheme
import au.galaxynexus.createmon.designsystem.LauncherButton
import au.galaxynexus.createmon.designsystem.LauncherButtonVariant
import au.galaxynexus.createmon.designsystem.LauncherCheckbox
import au.galaxynexus.createmon.designsystem.LauncherDivider
import au.galaxynexus.createmon.designsystem.LauncherDropdown
import au.galaxynexus.createmon.designsystem.LauncherNavigationItem
import au.galaxynexus.createmon.designsystem.LauncherProgressBar
import au.galaxynexus.createmon.designsystem.LauncherScrollbar
import au.galaxynexus.createmon.designsystem.LauncherSettingsRow
import au.galaxynexus.createmon.designsystem.LauncherSlider
import au.galaxynexus.createmon.designsystem.LauncherStatusText
import au.galaxynexus.createmon.designsystem.LauncherStatusTone
import au.galaxynexus.createmon.designsystem.LauncherTextField
import au.galaxynexus.createmon.desktop.resources.Res
import au.galaxynexus.createmon.desktop.resources.createmon_emblem
import au.galaxynexus.createmon.network.DiscordPresenceStatus
import au.galaxynexus.createmon.state.LauncherUiState
import au.galaxynexus.createmon.state.ProfileScanState
import au.galaxynexus.createmon.state.SettingsSection
import au.galaxynexus.createmon.state.formatBytes
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: LauncherUiState,
    onSelectSection: (SettingsSection) -> Unit,
    onUpdateSettings: ((LauncherSettings) -> LauncherSettings) -> Unit,
    onSignIn: () -> Unit = {},
    onCancelSignIn: () -> Unit = {},
    onSelectAccount: (String) -> Unit = {},
    onLogoutAccount: (String) -> Unit = {},
    onRequestClearAllAccounts: () -> Unit = {},
    onApplyRecommendedMemory: () -> Unit,
    onRefreshHardware: () -> Unit,
    onRequestChannel: (ReleaseChannel) -> Unit,
    onProfilePathChanged: (String) -> Unit,
    onStartProfileScan: () -> Unit,
    onCancelActiveOperation: () -> Unit,
    onClearCache: () -> Unit,
    onOpenDirectory: (String) -> Unit,
    onOpenActiveInstanceFolder: () -> Unit,
    onDiagnosticHostChanged: (String) -> Unit,
    onRunNetworkDiagnostics: () -> Unit,
    onExportSupportBundle: () -> Unit,
    onCheckLauncherUpdates: () -> Unit,
) {
    val colors = CreatemonTheme.colors
    val scrollState = rememberScrollState()

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        // Left settings section sidebar
        Column(
            modifier = Modifier
                .width(204.dp)
                .fillMaxHeight()
                .background(colors.sidebarSubtle)
                .padding(horizontal = 12.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            SettingsSection.entries.forEach { section ->
                LauncherNavigationItem(
                    text = section.title,
                    selected = state.selectedSettingsSection == section,
                    onClick = { onSelectSection(section) },
                    horizontal = false,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // Hairline vertical divider
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(colors.border),
        )

        // Right scrollable content pane
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 32.dp, vertical = 24.dp),
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 700.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Section heading & subtle save feedback
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.selectedSettingsSection.title,
                            style = MaterialTheme.typography.headlineMedium,
                            color = colors.textPrimary,
                        )
                        state.settingsNotice?.let { notice ->
                            val hasError = state.settingsIssues.any { it.severity == ValidationSeverity.ERROR }
                            LauncherStatusText(
                                text = notice,
                                tone = if (hasError) LauncherStatusTone.ERROR else LauncherStatusTone.POSITIVE,
                                showDot = false,
                            )
                        }
                    }

                    // Inline validation messages if any
                    if (state.settingsIssues.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            state.settingsIssues.forEach { issue ->
                                LauncherStatusText(
                                    text = issue.message,
                                    tone = if (issue.severity == ValidationSeverity.ERROR) {
                                        LauncherStatusTone.ERROR
                                    } else {
                                        LauncherStatusTone.WARNING
                                    },
                                )
                            }
                        }
                    }

                    when (state.selectedSettingsSection) {
                        SettingsSection.GENERAL -> GeneralSection(state, onUpdateSettings)

                        SettingsSection.ACCOUNTS -> AccountsSection(
                            state = state,
                            onSignIn = onSignIn,
                            onCancelSignIn = onCancelSignIn,
                            onSelectAccount = onSelectAccount,
                            onLogoutAccount = onLogoutAccount,
                            onRequestClearAllAccounts = onRequestClearAllAccounts,
                        )

                        SettingsSection.MINECRAFT -> MinecraftSection(
                            state = state,
                            onUpdateSettings = onUpdateSettings,
                            onApplyRecommendedMemory = onApplyRecommendedMemory,
                            onRefreshHardware = onRefreshHardware,
                        )

                        SettingsSection.INSTALLATIONS -> InstallationsSection(
                            state = state,
                            onRequestChannel = onRequestChannel,
                            onProfilePathChanged = onProfilePathChanged,
                            onStartProfileScan = onStartProfileScan,
                            onCancelActiveOperation = onCancelActiveOperation,
                            onOpenActiveInstanceFolder = onOpenActiveInstanceFolder,
                        )

                        SettingsSection.DOWNLOADS -> DownloadsSection(
                            state = state,
                            onUpdateSettings = onUpdateSettings,
                            onClearCache = onClearCache,
                            onOpenDirectory = onOpenDirectory,
                        )

                        SettingsSection.NETWORK -> NetworkSection(
                            state = state,
                            onUpdateSettings = onUpdateSettings,
                            onDiagnosticHostChanged = onDiagnosticHostChanged,
                            onRunNetworkDiagnostics = onRunNetworkDiagnostics,
                        )

                        SettingsSection.PRIVACY -> PrivacySection(
                            state = state,
                            onUpdateSettings = onUpdateSettings,
                            onOpenDirectory = onOpenDirectory,
                            onOpenAccounts = { onSelectSection(SettingsSection.ACCOUNTS) },
                            onRequestClearAllAccounts = onRequestClearAllAccounts,
                        )

                        SettingsSection.ADVANCED -> AdvancedSection(
                            state = state,
                            onUpdateSettings = onUpdateSettings,
                            onExportSupportBundle = onExportSupportBundle,
                            onOpenDirectory = onOpenDirectory,
                        )

                        SettingsSection.ABOUT -> AboutSection(
                            state = state,
                            onCheckLauncherUpdates = onCheckLauncherUpdates,
                            onOpenDirectory = onOpenDirectory,
                        )
                    }

                    Spacer(Modifier.height(16.dp))
                }
            }

            LauncherScrollbar(
                scrollState = scrollState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun GeneralSection(
    state: LauncherUiState,
    onUpdateSettings: ((LauncherSettings) -> LauncherSettings) -> Unit,
) {
    val g = state.settings.general
    Column(modifier = Modifier.fillMaxWidth()) {
        LauncherSettingsRow(
            title = "When Minecraft starts",
            description = g.onGameLaunchBehavior.description,
            showDivider = false,
        ) {
            LauncherDropdown(
                selectedLabel = g.onGameLaunchBehavior.displayName,
                selectedValue = g.onGameLaunchBehavior,
                options = OnGameLaunchBehavior.entries.map { it to it.displayName },
                onSelect = { behavior ->
                    onUpdateSettings { it.copy(general = it.general.copy(onGameLaunchBehavior = behavior)) }
                },
                modifier = Modifier.width(216.dp),
            )
        }
    }
}

@Composable
private fun AccountsSection(
    state: LauncherUiState,
    onSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
    onSelectAccount: (String) -> Unit,
    onLogoutAccount: (String) -> Unit,
    onRequestClearAllAccounts: () -> Unit,
) {
    val colors = CreatemonTheme.colors
    val accountState = state.accountState
    val accounts = accountState.accounts
    val activeUuid = accountState.activeAccountUuid

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LauncherSettingsRow(
            title = "Microsoft account sign-in",
            description = if (state.isSigningIn) {
                accountState.stage.displayName
            } else {
                "Sign in via your system browser using Microsoft OAuth 2.0 + PKCE. Requires a legitimate Minecraft: Java Edition licence."
            },
        ) {
            if (state.isSigningIn) {
                LauncherButton(
                    text = "Cancel sign-in",
                    icon = CreatemonIcons.Close,
                    variant = LauncherButtonVariant.SECONDARY,
                    onClick = onCancelSignIn,
                )
            } else {
                LauncherButton(
                    text = if (accounts.isEmpty()) "Sign in with Microsoft" else "Add account",
                    icon = CreatemonIcons.User,
                    variant = LauncherButtonVariant.PRIMARY,
                    onClick = onSignIn,
                )
            }
        }

        accountState.lastError?.let { err ->
            LauncherStatusText(
                text = err,
                tone = LauncherStatusTone.ERROR,
            )
        }

        if (accounts.isEmpty()) {
            Text(
                text = "No local Minecraft accounts are signed in.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.sidebarSubtle, RoundedCornerShape(4.dp))
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                accounts.forEachIndexed { idx, acct ->
                    val isActive = acct.uuid == activeUuid
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = acct.username,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = buildString {
                                    append(if (isActive) "Active account" else "Signed in")
                                    if (acct.isSessionOnly) append(" · Session-only")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isActive) colors.accent else colors.textSecondary,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!isActive) {
                                LauncherButton(
                                    text = "Use",
                                    variant = LauncherButtonVariant.SECONDARY,
                                    onClick = { onSelectAccount(acct.uuid) },
                                )
                            }
                            LauncherButton(
                                text = "Sign out",
                                variant = LauncherButtonVariant.SUBTLE,
                                onClick = { onLogoutAccount(acct.uuid) },
                            )
                        }
                    }
                    if (idx < accounts.lastIndex) {
                        LauncherDivider()
                    }
                }
            }

            LauncherSettingsRow(
                title = "Remove all local accounts",
                description = "Delete all locally listed accounts and wipe stored OAuth and Minecraft tokens from your OS credential vault.",
                showDivider = false,
            ) {
                LauncherButton(
                    text = "Remove all",
                    variant = LauncherButtonVariant.DANGER,
                    onClick = onRequestClearAllAccounts,
                )
            }
        }

        LauncherDivider()

        Text(
            text = "Credential storage",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
        )
        FlatKeyValueRow("Vault backend", accountState.vaultBackendName.ifBlank { "System default" })
        FlatKeyValueRow(
            "Persistence",
            if (accountState.isPersistentVaultAvailable) "OS-encrypted persistent vault" else "Session-only memory (no plaintext disk storage)",
        )
        FlatKeyValueRow(
            "Mojang AppID status",
            "Submitted — approval pending",
            showDivider = false,
        )
    }
}

@Composable
private fun MinecraftSection(
    state: LauncherUiState,
    onUpdateSettings: ((LauncherSettings) -> LauncherSettings) -> Unit,
    onApplyRecommendedMemory: () -> Unit,
    onRefreshHardware: () -> Unit,
) {
    val colors = CreatemonTheme.colors
    val game = state.settings.game
    val hw = state.hardware
    val rec = state.memoryRecommendation
    val totalRamMb = hw?.totalRamMb ?: 16384L
    val sliderMax = ((totalRamMb - 2048L).coerceAtLeast(4096L).coerceAtMost(16384L)).toFloat()
    val feedback = MemoryRecommendationEngine.evaluateAllocation(game.allocatedMemoryMb, totalRamMb)

    Column(modifier = Modifier.fillMaxWidth()) {
        // Memory allocation block
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Memory allocation",
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "${game.allocatedMemoryMb} MB (%.1f GB)".format(game.allocatedMemoryMb / 1024.0) +
                            (rec?.let { " · Recommended ${it.recommendedMb / 1024} GB" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                if (rec != null && game.allocatedMemoryMb != rec.recommendedMb) {
                    LauncherButton(
                        text = "Use recommended",
                        variant = LauncherButtonVariant.SECONDARY,
                        onClick = onApplyRecommendedMemory,
                    )
                }
            }

            LauncherSlider(
                value = game.allocatedMemoryMb.toFloat().coerceIn(2048f, sliderMax),
                onValueChange = { raw ->
                    val snapped = ((raw / 512f).roundToInt() * 512).coerceIn(2048, sliderMax.toInt())
                    if (snapped != game.allocatedMemoryMb) {
                        onUpdateSettings { it.copy(game = it.game.copy(allocatedMemoryMb = snapped)) }
                    }
                },
                valueRange = 2048f..sliderMax,
            )

            LauncherStatusText(
                text = feedback.message,
                tone = when (feedback.level) {
                    MemoryAdviceLevel.OPTIMAL -> LauncherStatusTone.NEUTRAL
                    MemoryAdviceLevel.WARNING -> LauncherStatusTone.WARNING
                    MemoryAdviceLevel.CRITICAL -> LauncherStatusTone.ERROR
                },
                showDot = feedback.level != MemoryAdviceLevel.OPTIMAL,
            )
        }
        LauncherDivider()

        // Java runtime selection
        val runtimes = hw?.detectedJavaRuntimes.orEmpty()
        val javaOptions: List<Pair<String?, String>> = buildList {
            add(null to "Automatic (managed Java 21)")
            runtimes.forEach { rt ->
                val compatTag = if (rt.isCompatibleWithMinecraft121) "Java ${rt.version}" else "Java ${rt.version} (incompatible)"
                add(rt.path to "$compatTag · ${rt.vendor}")
            }
        }
        val selectedJavaLabel = javaOptions.firstOrNull { it.first == game.selectedJavaPath }?.second
            ?: "Automatic (managed Java 21)"

        LauncherSettingsRow(
            title = "Java 21 runtime",
            description = state.java21Summary ?: "Checking local Java runtimes…",
        ) {
            LauncherDropdown(
                selectedLabel = selectedJavaLabel,
                options = javaOptions,
                onSelect = { path ->
                    onUpdateSettings { it.copy(game = it.game.copy(selectedJavaPath = path)) }
                },
                modifier = Modifier.width(240.dp),
            )
        }

        // Window resolution
        val resolutions = listOf(
            (1280 to 720) to "1280 × 720",
            (1600 to 900) to "1600 × 900",
            (1920 to 1080) to "1920 × 1080",
            (2560 to 1440) to "2560 × 1440",
        )
        LauncherSettingsRow(
            title = "Window resolution",
            description = "Default Minecraft window dimensions when not in fullscreen.",
        ) {
            LauncherDropdown(
                selectedLabel = "${game.gameWidth} × ${game.gameHeight}",
                options = resolutions,
                onSelect = { (w, h) ->
                    onUpdateSettings { it.copy(game = it.game.copy(gameWidth = w, gameHeight = h)) }
                },
                modifier = Modifier.width(160.dp),
            )
        }

        LauncherSettingsRow(
            title = "Start in fullscreen",
            description = "Launch Minecraft directly into fullscreen mode.",
        ) {
            LauncherCheckbox(
                checked = game.fullscreen,
                onCheckedChange = { v -> onUpdateSettings { it.copy(game = it.game.copy(fullscreen = v)) } },
                contentDescription = "Start in fullscreen",
            )
        }

        // Additional JVM arguments
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Additional JVM arguments",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
            )
            Text(
                text = "Optional flags appended to launch arguments. Memory flags are managed automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            LauncherTextField(
                value = game.additionalJvmArgs,
                onValueChange = { v -> onUpdateSettings { it.copy(game = it.game.copy(additionalJvmArgs = v)) } },
                placeholder = "e.g. -XX:+UseStringDeduplication",
                monospace = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        LauncherDivider()

        // System hardware summary (relocated cleanly from Home)
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "System hardware",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            LauncherButton(
                text = "Refresh",
                icon = CreatemonIcons.Refresh,
                variant = LauncherButtonVariant.SUBTLE,
                onClick = onRefreshHardware,
            )
        }
        Spacer(Modifier.height(6.dp))

        if (hw != null) {
            FlatKeyValueRow("Processor", "${hw.cpuModel} (${hw.logicalCores} threads)")
            FlatKeyValueRow("Memory", "%.1f GB total · %.1f GB available".format(hw.totalRamGb, hw.availableRamMb / 1024.0))
            FlatKeyValueRow("Graphics", hw.gpus.joinToString(", ").ifBlank { "Unknown" })
            FlatKeyValueRow("Install drive", "%.1f GB free of %.0f GB".format(hw.installVolumeFreeGb, hw.installVolumeTotalMb / 1024.0), showDivider = false)
        } else {
            Text(
                text = "Detecting system hardware…",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
        }
    }
}

@Composable
private fun InstallationsSection(
    state: LauncherUiState,
    onRequestChannel: (ReleaseChannel) -> Unit,
    onProfilePathChanged: (String) -> Unit,
    onStartProfileScan: () -> Unit,
    onCancelActiveOperation: () -> Unit,
    onOpenActiveInstanceFolder: () -> Unit,
) {
    val colors = CreatemonTheme.colors
    val channel = state.settings.advanced.releaseChannel
    val installed = state.installedState
    var modFilter by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxWidth()) {
        LauncherSettingsRow(
            title = "Release channel",
            description = channel.summary,
        ) {
            LauncherDropdown(
                selectedLabel = channel.displayName,
                options = ReleaseChannel.entries.map { it to it.displayName },
                onSelect = onRequestChannel,
                enabled = !state.lifecycleState.isBusy,
                modifier = Modifier.width(160.dp),
            )
        }

        LauncherSettingsRow(
            title = "Active installation",
            description = if (installed != null) {
                "Version ${installed.installedVersion} · Minecraft ${installed.minecraftVersion} · NeoForge ${installed.loaderVersion}"
            } else {
                "Not installed yet for the ${channel.displayName} channel."
            },
        ) {
            LauncherButton(
                text = "Open folder",
                icon = CreatemonIcons.Folder,
                variant = LauncherButtonVariant.SECONDARY,
                onClick = onOpenActiveInstanceFolder,
            )
        }

        // Crash details if present
        state.gameRuntimeState?.lastCrashDiagnosis?.let { crash ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
                    .background(colors.dangerSubtle, RoundedCornerShape(4.dp))
                    .border(1.dp, colors.danger.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Last crash: ${crash.title} (exit code ${crash.exitCode})",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.danger,
                )
                Text(
                    text = crash.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                )
                crash.recommendations.firstOrNull()?.let { rec ->
                    Text(
                        text = rec,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }
            LauncherDivider()
        }

        // Import / inspect local Modrinth installation
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Import local installation",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Inspect an existing local Createmon profile folder (read-only). Personal saves, screenshots, and logs are automatically excluded.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LauncherTextField(
                value = state.profileScanPath,
                onValueChange = onProfilePathChanged,
                placeholder = "Path to local Modrinth profile folder",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            if (state.profileScanState is ProfileScanState.Scanning) {
                LauncherButton(
                    text = "Cancel",
                    variant = LauncherButtonVariant.SECONDARY,
                    onClick = onCancelActiveOperation,
                )
            } else {
                LauncherButton(
                    text = "Scan folder",
                    variant = LauncherButtonVariant.SECONDARY,
                    enabled = state.profileScanPath.isNotBlank(),
                    onClick = onStartProfileScan,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        when (val scan = state.profileScanState) {
            ProfileScanState.Idle -> Unit

            is ProfileScanState.Scanning -> {
                val frac = if (scan.total > 0) scan.scanned.toFloat() / scan.total.toFloat() else 0f
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = scan.currentPath,
                            style = CreatemonTheme.monoStyle,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "${scan.scanned} / ${scan.total}",
                            style = CreatemonTheme.monoStyle,
                            color = colors.textMuted,
                        )
                    }
                    LauncherProgressBar(fraction = frac)
                }
            }

            is ProfileScanState.Failed -> {
                LauncherStatusText(text = scan.message, tone = LauncherStatusTone.ERROR)
            }

            is ProfileScanState.Completed -> {
                val r = scan.report
                FlatKeyValueRow("Minecraft & loader", "Minecraft ${r.manifest.minecraftVersion} · NeoForge ${r.manifest.loader.version}")
                FlatKeyValueRow("Mods discovered", "${r.totalModJars} mod JARs (${r.createmonOwnedMods.size} Createmon custom)")
                FlatKeyValueRow(
                    "Manifest files",
                    "${r.manifest.files.size} tracked · ${r.unknownRightsFiles.size} pending upstream mapping · ${r.excludedEntriesCount} personal items excluded",
                    showDivider = false,
                )

                Spacer(Modifier.height(10.dp))
                LauncherTextField(
                    value = modFilter,
                    onValueChange = { modFilter = it },
                    placeholder = "Filter discovered files by name, mod ID, or hash…",
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))

                val query = modFilter.trim().lowercase()
                val filtered = r.manifest.files.filter { file ->
                    query.isEmpty() ||
                        file.path.lowercase().contains(query) ||
                        file.sha256.lowercase().contains(query) ||
                        (file.attribution?.modId?.lowercase()?.contains(query) == true) ||
                        (file.attribution?.displayName?.lowercase()?.contains(query) == true)
                }

                Text(
                    text = "Showing ${filtered.take(30).size} of ${filtered.size} files",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
                Spacer(Modifier.height(6.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.sidebarSubtle, RoundedCornerShape(4.dp))
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    filtered.take(30).forEachIndexed { idx, file ->
                        val statusText = when (file.attribution?.rightsStatus) {
                            DistributionRightsStatus.CREATEMON_OWNED -> "Createmon"
                            DistributionRightsStatus.UPSTREAM_PLATFORM_VERIFIED -> "Verified"
                            DistributionRightsStatus.UNKNOWN_REQUIRES_REVIEW -> "Review"
                            null -> file.ownership.name.lowercase()
                        }
                        val statusColor = when (file.attribution?.rightsStatus) {
                            DistributionRightsStatus.CREATEMON_OWNED -> colors.accent
                            DistributionRightsStatus.UNKNOWN_REQUIRES_REVIEW -> colors.warning
                            else -> colors.textMuted
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = file.path,
                                    style = CreatemonTheme.monoStyle,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        file.attribution?.displayName?.let { append("$it · ") }
                                        append(formatBytes(file.size))
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                            )
                        }
                        if (idx < filtered.take(30).lastIndex) {
                            LauncherDivider()
                        }
                    }
                }
            }
        }

        // Live game console output when available
        if (state.gameLogs.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Recent game output",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.sidebarSubtle, RoundedCornerShape(4.dp))
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                state.gameLogs.takeLast(15).forEach { line ->
                    Text(
                        text = "[${line.timestamp}] ${line.message}",
                        style = CreatemonTheme.monoStyle,
                        color = if (line.stream == "STDERR") colors.warning else colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadsSection(
    state: LauncherUiState,
    onUpdateSettings: ((LauncherSettings) -> LauncherSettings) -> Unit,
    onClearCache: () -> Unit,
    onOpenDirectory: (String) -> Unit,
) {
    val colors = CreatemonTheme.colors
    val dl = state.settings.downloads

    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Concurrent downloads",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary,
                )
                Text(
                    text = "${dl.maxConcurrentDownloads} parallel files",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            LauncherSlider(
                value = dl.maxConcurrentDownloads.toFloat(),
                onValueChange = { raw ->
                    val next = raw.roundToInt().coerceIn(1, 16)
                    if (next != dl.maxConcurrentDownloads) {
                        onUpdateSettings {
                            it.copy(downloads = it.downloads.copy(maxConcurrentDownloads = next))
                        }
                    }
                },
                valueRange = 1f..16f,
            )
        }
        LauncherDivider()

        val limits = listOf(
            0 to "Unlimited",
            2048 to "2 MB/s",
            5120 to "5 MB/s",
            10240 to "10 MB/s",
        )
        val selectedLimit = limits.firstOrNull { it.first == dl.bandwidthLimitKbps }?.second
            ?: "${dl.bandwidthLimitKbps} KB/s"

        LauncherSettingsRow(
            title = "Bandwidth limit",
            description = "Cap download speed while updating or installing the modpack.",
        ) {
            LauncherDropdown(
                selectedLabel = selectedLimit,
                selectedValue = dl.bandwidthLimitKbps,
                options = limits,
                onSelect = { kbps ->
                    onUpdateSettings { it.copy(downloads = it.downloads.copy(bandwidthLimitKbps = kbps)) }
                },
                modifier = Modifier.width(160.dp),
            )
        }

        LauncherSettingsRow(
            title = "Download cache",
            description = "${formatBytes(state.cacheStats.totalBytes)} across ${state.cacheStats.blobCount} verified file(s).",
            showDivider = false,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.directories?.let { dirs ->
                    LauncherButton(
                        text = "Open folder",
                        variant = LauncherButtonVariant.SECONDARY,
                        onClick = { onOpenDirectory(dirs.downloadCacheDir) },
                    )
                }
                LauncherButton(
                    text = "Clear cache",
                    variant = LauncherButtonVariant.SECONDARY,
                    enabled = state.cacheStats.blobCount > 0,
                    onClick = onClearCache,
                )
            }
        }
    }
}

@Composable
private fun NetworkSection(
    state: LauncherUiState,
    onUpdateSettings: ((LauncherSettings) -> LauncherSettings) -> Unit,
    onDiagnosticHostChanged: (String) -> Unit,
    onRunNetworkDiagnostics: () -> Unit,
) {
    val colors = CreatemonTheme.colors
    val net = state.settings.network

    Column(modifier = Modifier.fillMaxWidth()) {
        LauncherSettingsRow(
            title = "Server routing",
            description = "Automatically connects directly to Brisbane or switches to a regional relay when needed.",
        ) {
            LauncherDropdown(
                selectedLabel = net.endpointSelectionMode.displayName,
                options = EndpointSelectionMode.entries.map { it to it.displayName },
                onSelect = { mode ->
                    onUpdateSettings { it.copy(network = it.network.copy(endpointSelectionMode = mode)) }
                },
                modifier = Modifier.width(248.dp),
            )
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = "Connection test",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (state.networkEndpoints.isNotEmpty()) {
                "Test reachability and latency to ${state.networkEndpoints.size} Createmon endpoint(s)."
            } else {
                "Enter a Minecraft server address (host:port) to measure TCP reachability and latency."
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.networkEndpoints.isEmpty()) {
                LauncherTextField(
                    value = state.diagnosticProbeHost,
                    onValueChange = onDiagnosticHostChanged,
                    placeholder = "play.createmon.example:25565",
                    monospace = true,
                    modifier = Modifier.weight(1f),
                )
            }
            LauncherButton(
                text = if (state.isProbingNetwork) "Testing…" else "Run test",
                variant = LauncherButtonVariant.SECONDARY,
                enabled = !state.isProbingNetwork,
                onClick = onRunNetworkDiagnostics,
            )
        }

        state.routeRecommendation?.let { rec ->
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.sidebarSubtle, RoundedCornerShape(4.dp))
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LauncherStatusText(
                    text = rec.reason.displayTitle,
                    tone = if (rec.selectedEndpoint != null) LauncherStatusTone.POSITIVE else LauncherStatusTone.WARNING,
                )
                Text(
                    text = rec.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                rec.allProbes.forEach { probe ->
                    val rttStr = probe.medianRttMs?.let { "$it ms · ${probe.packetLossPercent}% loss" }
                        ?: (probe.errorReason ?: "Unreachable")
                    Text(
                        text = "${probe.endpoint.label} — $rttStr",
                        style = CreatemonTheme.monoStyle,
                        color = if (probe.reachable) colors.textPrimary else colors.textMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun PrivacySection(
    state: LauncherUiState,
    onUpdateSettings: ((LauncherSettings) -> LauncherSettings) -> Unit,
    onOpenDirectory: (String) -> Unit,
    onOpenAccounts: () -> Unit,
    onRequestClearAllAccounts: () -> Unit,
) {
    val colors = CreatemonTheme.colors
    val priv = state.settings.privacy

    Column(modifier = Modifier.fillMaxWidth()) {
        LauncherSettingsRow(
            title = "Telemetry",
            description = "None — Createmon Adventures Launcher collects no analytics, advertising identifiers, or background telemetry.",
        ) {
            Text(
                text = "Disabled",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
        }

        LauncherSettingsRow(
            title = "Review crash reports before export",
            description = "Always show every included file before creating a redacted support bundle.",
        ) {
            LauncherCheckbox(
                checked = priv.crashReportPromptEnabled,
                onCheckedChange = { v -> onUpdateSettings { it.copy(privacy = it.privacy.copy(crashReportPromptEnabled = v)) } },
                contentDescription = "Review crash reports before export",
            )
        }

        LauncherSettingsRow(
            title = "Discord Rich Presence",
            description = when (val st = state.discordPresenceStatus) {
                DiscordPresenceStatus.DisabledByUser ->
                    "Off by default. When enabled, sends only \"Createmon Adventures\" and your active release channel to the local Discord desktop client via IPC — never tokens, Microsoft identity, or world saves."
                DiscordPresenceStatus.NotConfigured ->
                    "Enabled, waiting for Discord application ID configuration in this build."
                DiscordPresenceStatus.DiscordNotRunning ->
                    "Enabled. Waiting for the local Discord desktop app. Only sends game name and release channel."
                is DiscordPresenceStatus.Connected ->
                    "Connected to local Discord desktop app (${st.details}). Never sends credentials or account identity."
            },
        ) {
            LauncherCheckbox(
                checked = priv.discordRichPresenceEnabled,
                onCheckedChange = { v -> onUpdateSettings { it.copy(privacy = it.privacy.copy(discordRichPresenceEnabled = v)) } },
                contentDescription = "Discord Rich Presence",
            )
        }

        LauncherSettingsRow(
            title = "Accounts & credentials",
            description = if (state.accountState.accounts.isEmpty()) {
                "No local Microsoft/Minecraft accounts stored (${state.accountState.vaultBackendName.ifBlank { "System default" }})."
            } else {
                "${state.accountState.accounts.size} local account(s) stored using ${state.accountState.vaultBackendName.ifBlank { "System default" }}."
            },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LauncherButton(
                    text = "Manage accounts",
                    variant = LauncherButtonVariant.SECONDARY,
                    onClick = onOpenAccounts,
                )
                if (state.accountState.accounts.isNotEmpty()) {
                    LauncherButton(
                        text = "Remove all",
                        variant = LauncherButtonVariant.DANGER,
                        onClick = onRequestClearAllAccounts,
                    )
                }
            }
        }

        state.directories?.let { dirs ->
            LauncherSettingsRow(
                title = "Local launcher data",
                description = dirs.dataRoot,
                showDivider = false,
            ) {
                LauncherButton(
                    text = "Open folder",
                    icon = CreatemonIcons.Folder,
                    variant = LauncherButtonVariant.SECONDARY,
                    onClick = { onOpenDirectory(dirs.dataRoot) },
                )
            }
        }
    }
}

@Composable
private fun AdvancedSection(
    state: LauncherUiState,
    onUpdateSettings: ((LauncherSettings) -> LauncherSettings) -> Unit,
    onExportSupportBundle: () -> Unit,
    onOpenDirectory: (String) -> Unit,
) {
    val colors = CreatemonTheme.colors
    val adv = state.settings.advanced
    var logFilter by remember { mutableStateOf(0) } // 0=All, 1=Warnings+, 2=Errors

    Column(modifier = Modifier.fillMaxWidth()) {
        LauncherSettingsRow(
            title = "Verbose logging",
            description = "Record extra troubleshooting details in launcher logs. Credentials remain redacted.",
        ) {
            LauncherCheckbox(
                checked = adv.debugLogging,
                onCheckedChange = { v -> onUpdateSettings { it.copy(advanced = it.advanced.copy(debugLogging = v)) } },
                contentDescription = "Verbose logging",
            )
        }

        LauncherSettingsRow(
            title = "Developer features",
            description = "Enable local unsigned manifest and diagnostic tools. Never bypasses Microsoft authentication or Minecraft license checks.",
        ) {
            LauncherCheckbox(
                checked = adv.developerFeaturesEnabled,
                onCheckedChange = { v -> onUpdateSettings { it.copy(advanced = it.advanced.copy(developerFeaturesEnabled = v)) } },
                contentDescription = "Developer features",
            )
        }

        // Technical authentication & environment details (relocated cleanly out of player-facing screens)
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Account & environment",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        FlatKeyValueRow("Credential vault", state.accountState.vaultBackendName.ifBlank { "System default" })
        FlatKeyValueRow(
            "Microsoft OAuth",
            if (state.accountState.isClientIdConfigured) "Configured" else "Not configured (CREATEMON_MS_CLIENT_ID)",
        )
        FlatKeyValueRow(
            "Platform API",
            state.platformApiStatus.displayName,
        )
        FlatKeyValueRow(
            "Launcher JVM",
            "${System.getProperty("java.version")} (${System.getProperty("java.vendor")})",
            showDivider = false,
        )

        // Support bundle
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Support bundle",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Text(
                    text = "Exports redacted diagnostics and logs to share when troubleshooting.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.directories?.let { dirs ->
                    LauncherButton(
                        text = "Backups",
                        variant = LauncherButtonVariant.SECONDARY,
                        onClick = { onOpenDirectory(dirs.backupsDir) },
                    )
                }
                LauncherButton(
                    text = "Export bundle",
                    icon = CreatemonIcons.Download,
                    variant = LauncherButtonVariant.SECONDARY,
                    onClick = onExportSupportBundle,
                )
            }
        }

        state.supportBundlePreview?.let { preview ->
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.sidebarSubtle, RoundedCornerShape(4.dp))
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                preview.items.forEachIndexed { idx, item ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = item.fileName,
                            style = CreatemonTheme.monoStyle,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = formatBytes(item.estimatedBytes.toLong()),
                            style = CreatemonTheme.monoStyle,
                            color = colors.textMuted,
                        )
                    }
                    if (idx < preview.items.lastIndex) {
                        LauncherDivider()
                    }
                }
            }
        }

        // Session logs
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Session logs (${state.recentLogs.size})",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                LauncherDropdown(
                    selectedLabel = when (logFilter) {
                        1 -> "Warnings & errors"
                        2 -> "Errors only"
                        else -> "All levels"
                    },
                    options = listOf(0 to "All levels", 1 to "Warnings & errors", 2 to "Errors only"),
                    onSelect = { logFilter = it },
                )
                state.directories?.let { dirs ->
                    LauncherButton(
                        text = "Open logs",
                        icon = CreatemonIcons.Folder,
                        variant = LauncherButtonVariant.SECONDARY,
                        onClick = { onOpenDirectory(dirs.logsDir) },
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        val visibleLogs = state.recentLogs.filter { entry ->
            when (logFilter) {
                1 -> entry.level == "WARN" || entry.level == "ERROR"
                2 -> entry.level == "ERROR"
                else -> true
            }
        }.takeLast(40).reversed()

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.sidebarSubtle, RoundedCornerShape(4.dp))
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (visibleLogs.isEmpty()) {
                Text(
                    text = "No matching log entries in this session.",
                    style = CreatemonTheme.monoStyle,
                    color = colors.textMuted,
                )
            } else {
                visibleLogs.forEach { entry ->
                    val levelColor = when (entry.level) {
                        "ERROR" -> colors.danger
                        "WARN" -> colors.warning
                        "DEBUG" -> colors.textMuted
                        else -> colors.textSecondary
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(entry.timestamp, style = CreatemonTheme.monoStyle, color = colors.textMuted)
                        Text(entry.level.padEnd(5), style = CreatemonTheme.monoStyle, color = levelColor)
                        Text(
                            text = entry.message,
                            style = CreatemonTheme.monoStyle,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutSection(
    state: LauncherUiState,
    onCheckLauncherUpdates: () -> Unit,
    onOpenDirectory: (String) -> Unit,
) {
    val colors = CreatemonTheme.colors

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Image(
                painter = painterResource(Res.drawable.createmon_emblem),
                contentDescription = "Createmon Adventures emblem",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp)),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${LauncherBuildInfo.APP_NAME} Launcher",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                )
                Text(
                    text = "Version ${LauncherBuildInfo.LAUNCHER_VERSION} · ${state.currentPlatform.displayName} · Minecraft ${LauncherBuildInfo.TARGET_MINECRAFT_VERSION}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        // The Createmon Promise — respectfully placed in About rather than as a Home dashboard widget
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(36.dp)
                    .background(colors.accent),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = LauncherBuildInfo.CREATEMON_PROMISE,
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = colors.textPrimary,
                )
                Text(
                    text = "The Createmon Promise",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }

        LauncherDivider()

        LauncherSettingsRow(
            title = "Launcher updates",
            description = state.launcherUpdateStatus,
        ) {
            LauncherButton(
                text = if (state.isCheckingLauncherUpdate) "Checking…" else "Check for updates",
                icon = CreatemonIcons.Refresh,
                variant = LauncherButtonVariant.SECONDARY,
                enabled = !state.isCheckingLauncherUpdate,
                onClick = onCheckLauncherUpdates,
            )
        }

        state.directories?.let { dirs ->
            LauncherSettingsRow(
                title = "Application data",
                description = dirs.dataRoot,
            ) {
                LauncherButton(
                    text = "Open folder",
                    icon = CreatemonIcons.Folder,
                    variant = LauncherButtonVariant.SECONDARY,
                    onClick = { onOpenDirectory(dirs.dataRoot) },
                )
            }
        }

        LauncherDivider()

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Open-source licence",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            FlatKeyValueRow("Licence", "${LauncherBuildInfo.LICENSE_NAME} (${LauncherBuildInfo.LICENSE_SPDX})")
            FlatKeyValueRow("Source repository", LauncherBuildInfo.SOURCE_REPOSITORY_URL)
            FlatKeyValueRow(
                "Third-party notices",
                "See LICENSE, THIRD_PARTY_NOTICES.md, and TRADEMARKS.md",
                showDivider = false,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "This program is free software licensed under the ${LauncherBuildInfo.LICENSE_NAME} (${LauncherBuildInfo.LICENSE_SPDX}). It comes with ABSOLUTELY NO WARRANTY; see the bundled LICENSE file for details.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }

        LauncherDivider()

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = LauncherBuildInfo.MINECRAFT_DISCLAIMER,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
            Text(
                text = "Requires a legitimately licensed Minecraft: Java Edition account. Interactive Microsoft/Mojang Minecraft Services sign-in is submitted and pending Application ID approval.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
        }
    }
}

@Composable
private fun FlatKeyValueRow(
    label: String,
    value: String,
    showDivider: Boolean = true,
) {
    val colors = CreatemonTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(end = 16.dp),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showDivider) {
            LauncherDivider()
        }
    }
}
