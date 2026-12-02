/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import au.galaxynexus.createmon.core.model.LauncherBuildInfo
import au.galaxynexus.createmon.core.model.LauncherSettings
import au.galaxynexus.createmon.core.model.ReleaseChannel
import au.galaxynexus.createmon.designsystem.CreatemonIcons
import au.galaxynexus.createmon.designsystem.CreatemonTheme
import au.galaxynexus.createmon.designsystem.LauncherButton
import au.galaxynexus.createmon.designsystem.LauncherButtonVariant
import au.galaxynexus.createmon.designsystem.LauncherDialog
import au.galaxynexus.createmon.designsystem.LauncherDivider
import au.galaxynexus.createmon.designsystem.LauncherIconButton
import au.galaxynexus.createmon.designsystem.LauncherMenu
import au.galaxynexus.createmon.designsystem.LauncherMenuItem
import au.galaxynexus.createmon.designsystem.LauncherNavigationItem
import au.galaxynexus.createmon.desktop.resources.Res
import au.galaxynexus.createmon.desktop.resources.createmon_emblem
import au.galaxynexus.createmon.state.LauncherAppController
import au.galaxynexus.createmon.state.LauncherUiState
import au.galaxynexus.createmon.state.NavDestination
import au.galaxynexus.createmon.state.SettingsSection
import au.galaxynexus.createmon.ui.screens.HomeScreen
import au.galaxynexus.createmon.ui.screens.NewsScreen
import au.galaxynexus.createmon.ui.screens.SettingsScreen
import org.jetbrains.compose.resources.painterResource

data class LauncherShellCallbacks(
    val onNavigate: (NavDestination) -> Unit = {},
    val onNavigateToSettings: (SettingsSection) -> Unit = {},
    val onSelectSettingsSection: (SettingsSection) -> Unit = {},
    val onPrimaryLaunchAction: () -> Unit = {},
    val onRequestChannel: (ReleaseChannel) -> Unit = {},
    val onConfirmChannelOptIn: () -> Unit = {},
    val onDismissChannelOptIn: () -> Unit = {},
    val onSignIn: () -> Unit = {},
    val onCancelSignIn: () -> Unit = {},
    val onSelectAccount: (String) -> Unit = {},
    val onLogoutAccount: (String) -> Unit = {},
    val onRequestClearAllAccounts: () -> Unit = {},
    val onConfirmClearAllAccounts: () -> Unit = {},
    val onDismissClearAllAccounts: () -> Unit = {},
    val onDismissSignInUnavailable: () -> Unit = {},
    val onDismissAppApprovalPending: () -> Unit = {},
    val onDismissInstallGuidance: () -> Unit = {},
    val onOpenImportFlow: () -> Unit = {},
    val onOpenActiveInstanceFolder: () -> Unit = {},
    val onToggleProgressDetails: () -> Unit = {},
    val onCancelActiveOperation: () -> Unit = {},
    val onUpdateSettings: ((LauncherSettings) -> LauncherSettings) -> Unit = {},
    val onApplyRecommendedMemory: () -> Unit = {},
    val onRefreshHardware: () -> Unit = {},
    val onProfilePathChanged: (String) -> Unit = {},
    val onStartProfileScan: () -> Unit = {},
    val onClearCache: () -> Unit = {},
    val onOpenDirectory: (String) -> Unit = {},
    val onDiagnosticHostChanged: (String) -> Unit = {},
    val onRunNetworkDiagnostics: () -> Unit = {},
    val onExportSupportBundle: () -> Unit = {},
    val onCheckLauncherUpdates: () -> Unit = {},
    val onDismissTransientMessage: () -> Unit = {},
)

@Composable
fun CreatemonLauncherApp(controller: LauncherAppController) {
    val state by controller.uiState.collectAsState()
    val callbacks = remember(controller) {
        LauncherShellCallbacks(
            onNavigate = controller::navigate,
            onNavigateToSettings = controller::navigateToSettings,
            onSelectSettingsSection = controller::selectSettingsSection,
            onPrimaryLaunchAction = controller::onPrimaryLaunchAction,
            onRequestChannel = controller::requestChannelSwitch,
            onConfirmChannelOptIn = controller::confirmChannelOptIn,
            onDismissChannelOptIn = controller::dismissChannelOptIn,
            onSignIn = controller::signInWithMicrosoft,
            onCancelSignIn = controller::cancelSignIn,
            onSelectAccount = controller::selectActiveAccount,
            onLogoutAccount = controller::logoutAccount,
            onRequestClearAllAccounts = controller::requestClearAllAccounts,
            onConfirmClearAllAccounts = controller::confirmClearAllAccounts,
            onDismissClearAllAccounts = controller::dismissClearAllAccounts,
            onDismissSignInUnavailable = controller::dismissSignInUnavailableDialog,
            onDismissAppApprovalPending = controller::dismissAppApprovalPendingDialog,
            onDismissInstallGuidance = controller::dismissInstallGuidanceDialog,
            onOpenImportFlow = controller::openImportInstallationFlow,
            onOpenActiveInstanceFolder = controller::openActiveInstanceFolder,
            onToggleProgressDetails = controller::toggleProgressDetails,
            onCancelActiveOperation = controller::cancelActiveOperation,
            onUpdateSettings = controller::updateSettings,
            onApplyRecommendedMemory = controller::applyRecommendedMemory,
            onRefreshHardware = controller::refreshHardwareAndInstanceState,
            onProfilePathChanged = controller::updateProfileScanPath,
            onStartProfileScan = controller::startLocalProfileScan,
            onClearCache = controller::clearUnusedCache,
            onOpenDirectory = controller::openDirectoryInOs,
            onDiagnosticHostChanged = controller::updateDiagnosticProbeHost,
            onRunNetworkDiagnostics = controller::runNetworkDiagnostics,
            onExportSupportBundle = controller::exportSupportBundle,
            onCheckLauncherUpdates = controller::checkForLauncherUpdates,
            onDismissTransientMessage = controller::dismissTransientMessage,
        )
    }

    CreatemonLauncherShell(
        state = state,
        callbacks = callbacks,
    )
}

@Composable
fun CreatemonLauncherShell(
    state: LauncherUiState,
    callbacks: LauncherShellCallbacks,
    initialAccountMenuOpen: Boolean = false,
) {
    CreatemonTheme {
        val colors = CreatemonTheme.colors

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background),
        ) {
            TopNavigationBar(
                state = state,
                onNavigate = callbacks.onNavigate,
                onSignIn = callbacks.onSignIn,
                onCancelSignIn = callbacks.onCancelSignIn,
                onSelectAccount = callbacks.onSelectAccount,
                onLogoutAccount = callbacks.onLogoutAccount,
                initialAccountMenuOpen = initialAccountMenuOpen,
            )

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (state.selectedDestination) {
                    NavDestination.HOME -> HomeScreen(
                        state = state,
                        onPrimaryAction = callbacks.onPrimaryLaunchAction,
                        onRequestChannel = callbacks.onRequestChannel,
                        onOpenGameFolder = callbacks.onOpenActiveInstanceFolder,
                        onOpenImportFlow = callbacks.onOpenImportFlow,
                        onOpenMinecraftSettings = { callbacks.onNavigateToSettings(SettingsSection.MINECRAFT) },
                        onOpenLogs = { callbacks.onNavigateToSettings(SettingsSection.ADVANCED) },
                        onOpenCrashDetails = { callbacks.onNavigateToSettings(SettingsSection.INSTALLATIONS) },
                        onToggleProgressDetails = callbacks.onToggleProgressDetails,
                        onCancelActiveOperation = callbacks.onCancelActiveOperation,
                    )

                    NavDestination.NEWS -> NewsScreen(state = state)

                    NavDestination.SETTINGS -> SettingsScreen(
                        state = state,
                        onSelectSection = callbacks.onSelectSettingsSection,
                        onUpdateSettings = callbacks.onUpdateSettings,
                        onSignIn = callbacks.onSignIn,
                        onCancelSignIn = callbacks.onCancelSignIn,
                        onSelectAccount = callbacks.onSelectAccount,
                        onLogoutAccount = callbacks.onLogoutAccount,
                        onRequestClearAllAccounts = callbacks.onRequestClearAllAccounts,
                        onApplyRecommendedMemory = callbacks.onApplyRecommendedMemory,
                        onRefreshHardware = callbacks.onRefreshHardware,
                        onRequestChannel = callbacks.onRequestChannel,
                        onProfilePathChanged = callbacks.onProfilePathChanged,
                        onStartProfileScan = callbacks.onStartProfileScan,
                        onCancelActiveOperation = callbacks.onCancelActiveOperation,
                        onClearCache = callbacks.onClearCache,
                        onOpenDirectory = callbacks.onOpenDirectory,
                        onOpenActiveInstanceFolder = callbacks.onOpenActiveInstanceFolder,
                        onDiagnosticHostChanged = callbacks.onDiagnosticHostChanged,
                        onRunNetworkDiagnostics = callbacks.onRunNetworkDiagnostics,
                        onExportSupportBundle = callbacks.onExportSupportBundle,
                        onCheckLauncherUpdates = callbacks.onCheckLauncherUpdates,
                    )
                }

                // Subtle dismissible transient notification at top-right of workspace
                state.transientMessage?.let { message ->
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(16.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        LauncherIconButton(
                            icon = CreatemonIcons.Close,
                            contentDescription = "Dismiss notification",
                            onClick = callbacks.onDismissTransientMessage,
                            size = 24.dp,
                        )
                    }
                }
            }
        }

        // Modal: Beta / Experimental channel opt-in
        state.pendingChannelOptIn?.let { pending ->
            LauncherDialog(
                title = "Switch to ${pending.displayName}?",
                onDismissRequest = callbacks.onDismissChannelOptIn,
                dismissText = "Stay on Stable",
                confirmText = "Switch to ${pending.displayName}",
                onConfirm = callbacks.onConfirmChannelOptIn,
            ) {
                Text(
                    text = pending.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Non-stable channels keep separate game folders and may not be compatible with the live Createmon Adventures server.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        // Modal: Microsoft sign-in not configured in this build
        if (state.showSignInUnavailableDialog) {
            LauncherDialog(
                title = "Microsoft sign-in unavailable",
                onDismissRequest = callbacks.onDismissSignInUnavailable,
                dismissText = "Close",
                confirmText = "Open Advanced settings",
                confirmVariant = LauncherButtonVariant.SECONDARY,
                onConfirm = { callbacks.onNavigateToSettings(SettingsSection.ADVANCED) },
            ) {
                Text(
                    text = "Sign-in with a Microsoft account is not configured in this development build.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "You can view account storage details in Settings under Advanced.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        // Modal: Microsoft/Mojang Minecraft Services AppID approval pending
        if (state.showAppApprovalPendingDialog) {
            LauncherDialog(
                title = "Minecraft sign-in awaiting approval",
                onDismissRequest = callbacks.onDismissAppApprovalPending,
                dismissText = "Close",
                confirmText = "Open About",
                confirmVariant = LauncherButtonVariant.SECONDARY,
                onConfirm = { callbacks.onNavigateToSettings(SettingsSection.ABOUT) },
            ) {
                Text(
                    text = "Createmon Adventures Launcher is currently awaiting Microsoft/Mojang Minecraft Services Application ID approval.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Microsoft sign-in completed, but Mojang's Minecraft Services endpoint will not issue game session tokens for this application until the submitted review is approved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        // Modal: Modpack distribution server not connected yet
        if (state.showInstallGuidanceDialog) {
            LauncherDialog(
                title = "No remote modpack feed connected",
                onDismissRequest = callbacks.onDismissInstallGuidance,
                dismissText = "Close",
                confirmText = "Import local installation",
                onConfirm = callbacks.onOpenImportFlow,
            ) {
                Text(
                    text = "Automatic downloads require a connected Createmon modpack feed, which is not configured in this build.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "You can inspect or import an existing local Createmon profile from Installations settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
        // Modal: Remove all local accounts confirmation
        if (state.showClearAllAccountsDialog) {
            LauncherDialog(
                title = "Remove all local accounts?",
                onDismissRequest = callbacks.onDismissClearAllAccounts,
                dismissText = "Cancel",
                confirmText = "Remove all accounts",
                confirmVariant = LauncherButtonVariant.DANGER,
                onConfirm = callbacks.onConfirmClearAllAccounts,
            ) {
                Text(
                    text = "This removes all local Minecraft accounts from Createmon Adventures Launcher and permanently deletes all stored OAuth and Minecraft tokens from your OS credential vault.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Your Microsoft account and Minecraft worlds are unaffected. You can sign in again at any time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun TopNavigationBar(
    state: LauncherUiState,
    onNavigate: (NavDestination) -> Unit,
    onSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
    onSelectAccount: (String) -> Unit,
    onLogoutAccount: (String) -> Unit,
    initialAccountMenuOpen: Boolean = false,
) {
    val colors = CreatemonTheme.colors

    Column(modifier = Modifier.fillMaxWidth().background(colors.navigation)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Left: Brand + primary navigation
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onNavigate(NavDestination.HOME) }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    Image(
                        painter = painterResource(Res.drawable.createmon_emblem),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(4.dp)),
                    )
                    Text(
                        text = LauncherBuildInfo.APP_NAME,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                }

                // Subtle vertical separator between brand and nav links
                Box(
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .width(1.dp)
                        .height(18.dp)
                        .background(colors.border),
                )

                LauncherNavigationItem(
                    text = NavDestination.HOME.title,
                    selected = state.selectedDestination == NavDestination.HOME,
                    onClick = { onNavigate(NavDestination.HOME) },
                )

                if (state.hasNewsContent) {
                    LauncherNavigationItem(
                        text = NavDestination.NEWS.title,
                        selected = state.selectedDestination == NavDestination.NEWS,
                        onClick = { onNavigate(NavDestination.NEWS) },
                    )
                }

                LauncherNavigationItem(
                    text = NavDestination.SETTINGS.title,
                    selected = state.selectedDestination == NavDestination.SETTINGS,
                    onClick = { onNavigate(NavDestination.SETTINGS) },
                )
            }

            // Right: Conventional Account selector
            AccountSelector(
                state = state,
                onSignIn = onSignIn,
                onCancelSignIn = onCancelSignIn,
                onSelectAccount = onSelectAccount,
                onLogoutAccount = onLogoutAccount,
                initialMenuOpen = initialAccountMenuOpen,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.border),
        )
    }
}

@Composable
private fun AccountSelector(
    state: LauncherUiState,
    onSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
    onSelectAccount: (String) -> Unit,
    onLogoutAccount: (String) -> Unit,
    initialMenuOpen: Boolean = false,
) {
    val colors = CreatemonTheme.colors
    val activeAccount = state.accountState.activeAccount
    val allAccounts = state.accountState.accounts

    if (activeAccount == null) {
        if (state.isSigningIn) {
            LauncherButton(
                text = "Cancel sign-in",
                icon = CreatemonIcons.Close,
                variant = LauncherButtonVariant.SECONDARY,
                onClick = onCancelSignIn,
            )
        } else {
            LauncherButton(
                text = "Sign in",
                icon = CreatemonIcons.User,
                variant = LauncherButtonVariant.SUBTLE,
                onClick = onSignIn,
            )
        }
        return
    }

    var menuExpanded by remember { mutableStateOf(initialMenuOpen) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(4.dp)

    Box {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(if (hovered || menuExpanded) colors.surfaceHover else Color.Transparent)
                .then(
                    if (focused) Modifier.border(1.5.dp, colors.focusRing, shape) else Modifier
                )
                .hoverable(interactionSource)
                .focusable(interactionSource = interactionSource)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = { menuExpanded = !menuExpanded },
                )
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Simple Minecraft-style square player initial avatar
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(colors.accentSubtle)
                    .border(1.dp, colors.border, RoundedCornerShape(3.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = activeAccount.username.take(1).uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.accent,
                )
            }
            Text(
                text = activeAccount.username,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = CreatemonIcons.ChevronDown,
                contentDescription = "Account menu",
                tint = colors.textSecondary,
                modifier = Modifier.size(14.dp),
            )
        }

        LauncherMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            allAccounts.forEach { account ->
                LauncherMenuItem(
                    text = account.username,
                    secondaryText = "Minecraft Java Edition",
                    selected = account.uuid == activeAccount.uuid,
                    onClick = {
                        menuExpanded = false
                        onSelectAccount(account.uuid)
                    },
                )
            }
            LauncherDivider(Modifier.padding(vertical = 4.dp))
            LauncherMenuItem(
                text = "Add account",
                onClick = {
                    menuExpanded = false
                    onSignIn()
                },
            )
            LauncherMenuItem(
                text = "Sign out",
                destructive = true,
                onClick = {
                    menuExpanded = false
                    onLogoutAccount(activeAccount.uuid)
                },
            )
        }
    }
}
