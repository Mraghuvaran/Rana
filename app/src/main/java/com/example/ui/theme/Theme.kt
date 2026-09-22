package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Pulse Aurora theme entry point.
 *
 * Two climates only — the dark console and the daylight variant. Everything saturated
 * lives in the aurora orb, so the theme itself stays almost monochrome.
 */
@Composable
fun MyApplicationTheme(
    themeType: PulseThemeType = PulseThemeType.AURORA,
    content: @Composable () -> Unit,
) {
    val themeColors = themeColorsFor(themeType)
    val auroraColors = auroraColorsFor(themeType)

    // Body copy is Jakarta Sans in both climates; the display face is always the
    // platform serif and mono is reserved for telemetry.
    val typography = createPulseTypography(PlusJakartaSansFamily)

    val colorScheme = if (themeColors.isDark) {
        darkColorScheme(
            primary = themeColors.primary,
            onPrimary = Ink,
            secondary = themeColors.secondary,
            onSecondary = Ink,
            tertiary = themeColors.accent,
            background = themeColors.background,
            onBackground = themeColors.textPrimary,
            surface = themeColors.surface,
            onSurface = themeColors.textPrimary,
            surfaceVariant = themeColors.surfaceVariant,
            onSurfaceVariant = themeColors.textSecondary,
            outline = themeColors.border,
            error = themeColors.danger
        )
    } else {
        lightColorScheme(
            primary = themeColors.primary,
            onPrimary = themeColors.surface,
            secondary = themeColors.secondary,
            onSecondary = themeColors.surface,
            tertiary = themeColors.accent,
            background = themeColors.background,
            onBackground = themeColors.textPrimary,
            surface = themeColors.surface,
            onSurface = themeColors.textPrimary,
            surfaceVariant = themeColors.surfaceVariant,
            onSurfaceVariant = themeColors.textSecondary,
            outline = themeColors.border,
            error = themeColors.danger
        )
    }

    CompositionLocalProvider(
        LocalPulseTheme provides themeColors,
        LocalPulseFontFamily provides PlusJakartaSansFamily,
        LocalAurora provides auroraColors
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}
