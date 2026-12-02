/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import au.galaxynexus.createmon.core.model.LauncherBuildInfo
import au.galaxynexus.createmon.desktop.resources.Res
import au.galaxynexus.createmon.desktop.resources.createmon_emblem
import au.galaxynexus.createmon.state.LauncherAppController
import au.galaxynexus.createmon.state.NavDestination
import au.galaxynexus.createmon.ui.CreatemonLauncherApp
import org.jetbrains.compose.resources.painterResource
import java.awt.Dimension

fun main() = application {
    val controller = remember { LauncherAppController() }
    val windowState = rememberWindowState(
        size = DpSize(1120.dp, 680.dp),
        position = WindowPosition(Alignment.Center),
    )

    DisposableEffect(Unit) {
        onDispose {
            controller.close()
        }
    }

    Window(
        onCloseRequest = {
            controller.close()
            exitApplication()
        },
        state = windowState,
        title = LauncherBuildInfo.APP_NAME,
        icon = painterResource(Res.drawable.createmon_emblem),
        onPreviewKeyEvent = { event ->
            if (event.type == KeyEventType.KeyDown && event.isCtrlPressed) {
                when (event.key) {
                    Key.One -> {
                        controller.navigate(NavDestination.HOME)
                        true
                    }
                    Key.Two -> {
                        controller.navigate(NavDestination.SETTINGS)
                        true
                    }
                    Key.Three -> {
                        if (controller.uiState.value.hasNewsContent) {
                            controller.navigate(NavDestination.NEWS)
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            } else {
                false
            }
        },
    ) {
        window.minimumSize = Dimension(960, 600)
        CreatemonLauncherApp(controller = controller)
    }
}
