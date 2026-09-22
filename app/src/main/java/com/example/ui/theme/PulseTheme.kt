package com.example.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pulse Aurora ships a single design system with two climates: the dark console
 * (default) and a daylight variant. The previous six-theme switcher is gone — all of
 * the colour budget now belongs to the aurora orb.
 */
enum class PulseThemeType(val displayName: String, val tagline: String) {
    AURORA("Aurora", "Dark console, one living gradient"),
    AURORA_DAYLIGHT("Aurora Daylight", "Sky-blue daylight climate")
}

/**
 * Retained shape for components that still read theme fields. The values are derived
 * from the Aurora palette so there is exactly one source of truth.
 */
data class PulseThemeColors(
    val type: PulseThemeType,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val surfaceCard: Color,
    val border: Color,
    val primary: Color,
    val primaryVariant: Color,
    val secondary: Color,
    val accent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val isDark: Boolean,
    val cornerRadius: Dp,
    val cardElevation: Dp
)

/** Dark console. */
val AuroraTheme = PulseThemeColors(
    type = PulseThemeType.AURORA,
    background = Ink,
    surface = InkSurface,
    surfaceVariant = InkRaised,
    surfaceCard = InkSurface,
    border = InkBorder,
    primary = AuroraAmber,
    primaryVariant = AuroraOrange,
    secondary = SignalLilac,
    accent = AuroraIndigo,
    textPrimary = Cream,
    textSecondary = Cream2,
    textMuted = CreamMuted,
    success = SignalSafe,
    warning = SignalCaution,
    danger = SignalDanger,
    isDark = true,
    cornerRadius = 16.dp,
    cardElevation = 0.dp
)

/** Daylight climate. */
val AuroraDaylightTheme = PulseThemeColors(
    type = PulseThemeType.AURORA_DAYLIGHT,
    background = Color(0xFFF2F4F7),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE9EDF2),
    surfaceCard = Color(0xFFFFFFFF),
    border = Color(0xFFDCE2EA),
    primary = AuroraCoral,
    primaryVariant = Color(0xFFE85324),
    secondary = AuroraIndigo,
    accent = SignalSky,
    textPrimary = Color(0xFF14171E),
    textSecondary = Color(0xFF3A4256),
    textMuted = Color(0xFF6E7684),
    success = Color(0xFF2E9E6B),
    warning = Color(0xFFB87309),
    danger = Color(0xFFD63B40),
    isDark = false,
    cornerRadius = 16.dp,
    cardElevation = 0.dp
)

fun themeColorsFor(type: PulseThemeType): PulseThemeColors = when (type) {
    PulseThemeType.AURORA -> AuroraTheme
    PulseThemeType.AURORA_DAYLIGHT -> AuroraDaylightTheme
}

fun auroraColorsFor(type: PulseThemeType): AuroraColors = when (type) {
    PulseThemeType.AURORA -> AuroraColors()
    PulseThemeType.AURORA_DAYLIGHT -> AuroraDaylightColors
}

val LocalPulseTheme = staticCompositionLocalOf { AuroraTheme }
val LocalPulseFontFamily = staticCompositionLocalOf<FontFamily> { FontFamily.Default }
