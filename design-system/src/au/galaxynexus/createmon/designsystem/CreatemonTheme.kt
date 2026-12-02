/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Restrained neutral-charcoal desktop palette for Createmon Adventures Launcher.
 *
 * - Mint (#43E6B5) is reserved for primary actions, selected states, and positive status indicators.
 * - Sky Blue (#7CB7FF) and Gold (#FFD580) are reserved for branding, artwork, and special highlights.
 */
@Immutable
data class CreatemonColorPalette(
    // Core neutral surfaces
    val background: Color = Color(0xFF18191C),
    val navigation: Color = Color(0xFF202125),
    val sidebarSubtle: Color = Color(0xFF1C1D21),
    val surfaceElevated: Color = Color(0xFF25262B),
    val surfaceHover: Color = Color(0xFF2D2F34),
    val surfaceSelected: Color = Color(0xFF30343A),
    val surfacePressed: Color = Color(0xFF363940),

    // Hairline & control borders
    val border: Color = Color(0xFF383A40),
    val borderSubtle: Color = Color(0xFF2A2C32),
    val focusRing: Color = Color(0xFF43E6B5),

    // Text hierarchy
    val textPrimary: Color = Color(0xFFF4F4F5),
    val textSecondary: Color = Color(0xFFA1A1AA),
    val textMuted: Color = Color(0xFF8E929B),

    // Primary accent (Mint)
    val accent: Color = Color(0xFF43E6B5),
    val accentHover: Color = Color(0xFF56ECC0),
    val accentPressed: Color = Color(0xFF32CFA0),
    val accentSubtle: Color = Color(0xFF1D332D),
    val onAccent: Color = Color(0xFF0A1914),

    // Brand colors reserved for branding/special highlights
    val brandSky: Color = Color(0xFF7CB7FF),
    val brandGold: Color = Color(0xFFFFD580),

    // Semantic feedback
    val warning: Color = Color(0xFFE5A93B),
    val warningSubtle: Color = Color(0xFF302719),
    val danger: Color = Color(0xFFE5534B),
    val dangerHover: Color = Color(0xFFEC6A63),
    val dangerSubtle: Color = Color(0xFF331D1E),
)

val LocalCreatemonColors = staticCompositionLocalOf { CreatemonColorPalette() }

object CreatemonSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

object CreatemonTheme {
    val colors: CreatemonColorPalette
        @Composable get() = LocalCreatemonColors.current

    val monoStyle: TextStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum",
    )
}

private val LauncherTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

@Composable
fun CreatemonTheme(
    palette: CreatemonColorPalette = CreatemonColorPalette(),
    content: @Composable () -> Unit,
) {
    val materialScheme = androidx.compose.runtime.remember(palette) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.accentSubtle,
            onPrimaryContainer = palette.accent,
            secondary = palette.brandSky,
            onSecondary = Color(0xFF0A1624),
            tertiary = palette.brandGold,
            onTertiary = Color(0xFF1F1606),
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.navigation,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            outlineVariant = palette.borderSubtle,
            error = palette.danger,
            onError = Color(0xFF280B0A),
        )
    }

    CompositionLocalProvider(LocalCreatemonColors provides palette) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = LauncherTypography,
            content = content,
        )
    }
}
