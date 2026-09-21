package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

@Composable
fun MyApplicationTheme(
    themeType: PulseThemeType = PulseThemeType.WARM_MINIMAL,
    content: @Composable () -> Unit,
) {
    val themeColors = when (themeType) {
        PulseThemeType.WARM_MINIMAL -> WarmMinimalTheme
        PulseThemeType.LIVEKIT_GLASS -> LiveKitGlassTheme
        PulseThemeType.OBSIDIAN_STUDIO -> ObsidianTheme
        PulseThemeType.CYBER_TERMINAL -> CyberTerminalTheme
        PulseThemeType.NORDIC_PAPER -> NordicMinimalTheme
        PulseThemeType.COSMIC_AURORA -> AuroraHorizonTheme
    }

    val fontFamily = when (themeType) {
        PulseThemeType.CYBER_TERMINAL -> JetBrainsMonoFamily
        else -> PlusJakartaSansFamily
    }

    val typography = createPulseTypography(fontFamily)

    val colorScheme = if (themeColors.isDark) {
        darkColorScheme(
            primary = themeColors.primary,
            onPrimary = themeColors.background,
            secondary = themeColors.secondary,
            onSecondary = themeColors.textPrimary,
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
        LocalPulseFontFamily provides fontFamily
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}
