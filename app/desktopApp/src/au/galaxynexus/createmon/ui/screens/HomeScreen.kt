/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import au.galaxynexus.createmon.core.model.GameLifecycleState
import au.galaxynexus.createmon.core.model.LauncherBuildInfo
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.designsystem.CreatemonIcons
import au.galaxynexus.createmon.designsystem.CreatemonTheme
import au.galaxynexus.createmon.designsystem.LauncherButton
import au.galaxynexus.createmon.designsystem.LauncherButtonVariant
import au.galaxynexus.createmon.designsystem.LauncherDivider
import au.galaxynexus.createmon.designsystem.LauncherDropdown
import au.galaxynexus.createmon.designsystem.LauncherIconButton
import au.galaxynexus.createmon.designsystem.LauncherMenu
import au.galaxynexus.createmon.designsystem.LauncherMenuItem
import au.galaxynexus.createmon.designsystem.LauncherProgressBar
import au.galaxynexus.createmon.designsystem.LauncherStatusText
import au.galaxynexus.createmon.designsystem.LauncherStatusTone
import au.galaxynexus.createmon.desktop.resources.Res
import au.galaxynexus.createmon.desktop.resources.createmon_hero_banner
import au.galaxynexus.createmon.state.ActiveOperationStatus
import au.galaxynexus.createmon.state.LauncherUiState
import au.galaxynexus.createmon.state.ProfileScanState
import org.jetbrains.compose.resources.painterResource

@Composable
fun HomeScreen(
    state: LauncherUiState,
    onPrimaryAction: () -> Unit,
    onRequestChannel: (ReleaseChannel) -> Unit,
    onOpenGameFolder: () -> Unit,
    onOpenImportFlow: () -> Unit,
    onOpenMinecraftSettings: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenCrashDetails: () -> Unit,
    onToggleProgressDetails: () -> Unit,
    onCancelActiveOperation: () -> Unit,
) {
    val colors = CreatemonTheme.colors

    Column(modifier = Modifier.fillMaxSize().background(colors.background)) {
        // Upper artwork stage: fills available vertical space seamlessly
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(colors.background),
        ) {
            Image(
                painter = painterResource(Res.drawable.createmon_hero_banner),
                contentDescription = "Createmon Adventures world artwork",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )

            // Bottom-up scrim blending artwork naturally into #18191C
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0x1818191C),
                            0.48f to Color(0x3318191C),
                            0.78f to Color(0xCC18191C),
                            1.0f to colors.background,
                        )
                    ),
            )

            // Gentle left-side vignette for crisp text readability
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to Color(0xB818191C),
                            0.45f to Color(0x4D18191C),
                            0.80f to Color.Transparent,
                        )
                    ),
            )

            // Game title, concise description, and only relevant contextual alerts
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 24.dp, vertical = 24.dp)
                    .widthIn(max = 640.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = LauncherBuildInfo.APP_NAME,
                    style = MaterialTheme.typography.displaySmall,
                    color = colors.textPrimary,
                )

                Text(
                    text = "Cobblemon, Create automation, and community worlds · Minecraft ${LauncherBuildInfo.TARGET_MINECRAFT_VERSION} (NeoForge)",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color(0xFFD4D4D8),
                )

                ContextualHomeStatus(
                    state = state,
                    onOpenCrashDetails = onOpenCrashDetails,
                )
            }
        }

        // Compact active download / import progress bar (only visible during active operations)
        state.activeOperation?.let { op ->
            ActiveOperationStrip(
                operation = op,
                expanded = state.isProgressDetailsExpanded,
                recentLogLines = state.recentLogs.takeLast(4).map { "${it.timestamp} ${it.message}" },
                onToggleDetails = onToggleProgressDetails,
                onCancel = onCancelActiveOperation,
            )
        }

        // Dedicated bottom Launch Bar
        BottomLaunchBar(
            state = state,
            onPrimaryAction = onPrimaryAction,
            onRequestChannel = onRequestChannel,
            onOpenGameFolder = onOpenGameFolder,
            onOpenImportFlow = onOpenImportFlow,
            onOpenMinecraftSettings = onOpenMinecraftSettings,
            onOpenLogs = onOpenLogs,
        )
    }
}

@Composable
private fun ContextualHomeStatus(
    state: LauncherUiState,
    onOpenCrashDetails: () -> Unit,
) {
    val colors = CreatemonTheme.colors
    val server = state.serverStatus
    val crash = state.gameRuntimeState?.lastCrashDiagnosis
    val diskWarning = state.lowDiskSpaceWarning
    val completedScan = state.profileScanState as? ProfileScanState.Completed

    val hasAnyNotice = server != null || crash != null || diskWarning != null ||
        (state.installedState == null && completedScan != null)
    if (!hasAnyNotice) return

    Column(
        modifier = Modifier.padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (server != null) {
            val statusText = if (server.online) {
                "Server online · ${server.onlineTrainers} / ${server.maxTrainers} players"
            } else {
                "Server offline"
            }
            LauncherStatusText(
                text = statusText,
                tone = if (server.online) LauncherStatusTone.POSITIVE else LauncherStatusTone.NEUTRAL,
            )
            server.maintenance?.let { maint ->
                LauncherStatusText(
                    text = "Scheduled maintenance: ${maint.title}",
                    tone = LauncherStatusTone.WARNING,
                )
            }
        }

        if (crash != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LauncherStatusText(
                    text = "Last session exited unexpectedly (${crash.title})",
                    tone = LauncherStatusTone.ERROR,
                )
                Text(
                    text = "View details",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.accent,
                    modifier = Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onOpenCrashDetails),
                )
            }
        }

        if (diskWarning != null) {
            LauncherStatusText(
                text = diskWarning,
                tone = LauncherStatusTone.WARNING,
            )
        }

        if (state.installedState == null && completedScan != null) {
            LauncherStatusText(
                text = "Local profile scanned · ${completedScan.report.totalModJars} mods found",
                tone = LauncherStatusTone.NEUTRAL,
                showDot = false,
            )
        }
    }
}

@Composable
private fun ActiveOperationStrip(
    operation: ActiveOperationStatus,
    expanded: Boolean,
    recentLogLines: List<String>,
    onToggleDetails: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = CreatemonTheme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.sidebarSubtle),
    ) {
        LauncherDivider()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = operation.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${operation.percentage}%",
                        style = CreatemonTheme.monoStyle,
                        color = colors.textSecondary,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val metricsText = buildList {
                        add(operation.transferredText)
                        operation.speedText?.let { add(it) }
                        operation.etaText?.let { add(it) }
                    }.joinToString(" · ")

                    Text(
                        text = metricsText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    LauncherButton(
                        text = if (expanded) "Hide details" else "Details",
                        variant = LauncherButtonVariant.SUBTLE,
                        onClick = onToggleDetails,
                    )

                    if (operation.cancellable) {
                        LauncherButton(
                            text = "Cancel",
                            variant = LauncherButtonVariant.SECONDARY,
                            onClick = onCancel,
                        )
                    }
                }
            }

            LauncherProgressBar(fraction = operation.fraction)

            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .background(colors.background, RoundedCornerShape(4.dp))
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    if (operation.currentItem.isNotBlank()) {
                        Text(
                            text = "Current file: ${operation.currentItem}",
                            style = CreatemonTheme.monoStyle,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    recentLogLines.forEach { line ->
                        Text(
                            text = line,
                            style = CreatemonTheme.monoStyle,
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomLaunchBar(
    state: LauncherUiState,
    onPrimaryAction: () -> Unit,
    onRequestChannel: (ReleaseChannel) -> Unit,
    onOpenGameFolder: () -> Unit,
    onOpenImportFlow: () -> Unit,
    onOpenMinecraftSettings: () -> Unit,
    onOpenLogs: () -> Unit,
) {
    val colors = CreatemonTheme.colors
    val channel = state.settings.advanced.releaseChannel
    val installed = state.installedState
    var optionsMenuOpen by remember { mutableStateOf(false) }

    val channelSecondary = if (installed != null) {
        "${channel.displayName} · v${installed.installedVersion}"
    } else {
        "${channel.displayName} · Not installed"
    }

    val primarySpec = resolvePrimaryActionSpec(state)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.navigation),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.border),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: Installation & release selector
            LauncherDropdown(
                selectedLabel = LauncherBuildInfo.APP_NAME,
                secondaryLabel = channelSecondary,
                options = ReleaseChannel.entries.map { ch ->
                    ch to "${ch.displayName} release"
                },
                onSelect = onRequestChannel,
                enabled = !state.lifecycleState.isBusy,
                modifier = Modifier.width(256.dp),
            )

            // Right: Compact game options menu + single dominant Primary Action
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box {
                    LauncherIconButton(
                        icon = CreatemonIcons.MoreHorizontal,
                        contentDescription = "Installation options",
                        onClick = { optionsMenuOpen = !optionsMenuOpen },
                        size = 44.dp,
                        bordered = true,
                    )

                    LauncherMenu(
                        expanded = optionsMenuOpen,
                        onDismissRequest = { optionsMenuOpen = false },
                    ) {
                        LauncherMenuItem(
                            text = "Open game folder",
                            onClick = {
                                optionsMenuOpen = false
                                onOpenGameFolder()
                            },
                        )
                        LauncherMenuItem(
                            text = "Import local installation…",
                            onClick = {
                                optionsMenuOpen = false
                                onOpenImportFlow()
                            },
                        )
                        LauncherDivider(Modifier.padding(vertical = 4.dp))
                        LauncherMenuItem(
                            text = "Minecraft settings…",
                            onClick = {
                                optionsMenuOpen = false
                                onOpenMinecraftSettings()
                            },
                        )
                        LauncherMenuItem(
                            text = "View logs…",
                            onClick = {
                                optionsMenuOpen = false
                                onOpenLogs()
                            },
                        )
                    }
                }

                LauncherButton(
                    text = primarySpec.label,
                    icon = primarySpec.icon,
                    variant = primarySpec.variant,
                    enabled = primarySpec.enabled,
                    large = true,
                    onClick = onPrimaryAction,
                    modifier = Modifier.widthIn(min = 184.dp),
                )
            }
        }
    }
}

private data class PrimaryActionSpec(
    val label: String,
    val icon: ImageVector?,
    val variant: LauncherButtonVariant,
    val enabled: Boolean,
)

private fun resolvePrimaryActionSpec(state: LauncherUiState): PrimaryActionSpec {
    return when (state.lifecycleState) {
        GameLifecycleState.UNINSTALLED -> PrimaryActionSpec(
            label = "Install",
            icon = CreatemonIcons.Download,
            variant = LauncherButtonVariant.PRIMARY,
            enabled = true,
        )

        GameLifecycleState.READY -> {
            if (state.accountState.activeAccount == null) {
                PrimaryActionSpec(
                    label = "Sign in to Play",
                    icon = CreatemonIcons.User,
                    variant = LauncherButtonVariant.PRIMARY,
                    enabled = true,
                )
            } else {
                PrimaryActionSpec(
                    label = "Play",
                    icon = CreatemonIcons.Play,
                    variant = LauncherButtonVariant.PRIMARY,
                    enabled = true,
                )
            }
        }

        GameLifecycleState.INSTALLING -> PrimaryActionSpec(
            label = "Installing…",
            icon = null,
            variant = LauncherButtonVariant.PRIMARY,
            enabled = false,
        )

        GameLifecycleState.UPDATING -> PrimaryActionSpec(
            label = "Updating…",
            icon = null,
            variant = LauncherButtonVariant.PRIMARY,
            enabled = false,
        )

        GameLifecycleState.VERIFYING -> PrimaryActionSpec(
            label = "Verifying…",
            icon = null,
            variant = LauncherButtonVariant.PRIMARY,
            enabled = false,
        )

        GameLifecycleState.REPAIRING -> PrimaryActionSpec(
            label = "Repairing…",
            icon = null,
            variant = LauncherButtonVariant.PRIMARY,
            enabled = false,
        )

        GameLifecycleState.LAUNCHING -> PrimaryActionSpec(
            label = "Launching…",
            icon = null,
            variant = LauncherButtonVariant.PRIMARY,
            enabled = false,
        )

        GameLifecycleState.RUNNING -> PrimaryActionSpec(
            label = "Stop",
            icon = null,
            variant = LauncherButtonVariant.DANGER,
            enabled = true,
        )

        GameLifecycleState.STOPPING -> PrimaryActionSpec(
            label = "Stopping…",
            icon = null,
            variant = LauncherButtonVariant.SECONDARY,
            enabled = false,
        )

        GameLifecycleState.FAILED -> PrimaryActionSpec(
            label = "View Details",
            icon = CreatemonIcons.Warning,
            variant = LauncherButtonVariant.SECONDARY,
            enabled = true,
        )
    }
}
