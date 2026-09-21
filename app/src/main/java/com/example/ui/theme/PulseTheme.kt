package com.example.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class PulseThemeType(val displayName: String, val tagline: String) {
    WARM_MINIMAL("Warm Luxury", "Charcoal, Cream & Terracotta"),
    LIVEKIT_GLASS("LiveKit Glass", "Spatial Audio & Frosted Glass"),
    OBSIDIAN_STUDIO("Obsidian Dark", "Pro AI Flagship Glassmorphic"),
    CYBER_TERMINAL("Cyber Terminal", "Dev-First Tactical Monospace"),
    NORDIC_PAPER("Nordic Paper", "Tactile Daylight Clean Editorial"),
    COSMIC_AURORA("Cosmic Aurora", "Sunset Gradient Expressive")
}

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

// 1. Warm Luxury Charcoal & Terracotta (Inspired by reference image)
val WarmMinimalTheme = PulseThemeColors(
    type = PulseThemeType.WARM_MINIMAL,
    background = Color(0xFF1E1C1A),
    surface = Color(0xFF272522),
    surfaceVariant = Color(0xFF33302C),
    surfaceCard = Color(0xFF282522),
    border = Color(0xFF3D3A35),
    primary = Color(0xFFFF6433),         // Radiant Terracotta / Coral Orange
    primaryVariant = Color(0xFFE85324),
    secondary = Color(0xFFF7F5F0),       // Warm Cream Ivory
    accent = Color(0xFFFFA868),          // Amber Orange glow
    textPrimary = Color(0xFFFDFCF9),     // Crisp Ivory White
    textSecondary = Color(0xFFB8B4AC),   // Warm Slate
    textMuted = Color(0xFF807C74),       // Stone Gray
    success = Color(0xFF4ADE80),
    warning = Color(0xFFFBBF24),
    danger = Color(0xFFF87171),
    isDark = true,
    cornerRadius = 24.dp,
    cardElevation = 4.dp
)

// 2. LiveKit Frosted Glass (Apple VisionOS / Swift Agent Starter Signature)
val LiveKitGlassTheme = PulseThemeColors(
    type = PulseThemeType.LIVEKIT_GLASS,
    background = Color(0xFF08090E),
    surface = Color(0xFF111422),
    surfaceVariant = Color(0xFF181C30),
    surfaceCard = Color(0xFF141829),
    border = Color(0xFF262E48),
    primary = Color(0xFF00F2FE),         // LiveKit Cyan
    primaryVariant = Color(0xFF4FACFE),  // Radiant Electric Blue
    secondary = Color(0xFF8B5CF6),       // Violet Aura
    accent = Color(0xFF06B6D4),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF94A3B8),
    textMuted = Color(0xFF64748B),
    success = Color(0xFF10B981),
    warning = Color(0xFFF59E0B),
    danger = Color(0xFFFF4B72),
    isDark = true,
    cornerRadius = 20.dp,
    cardElevation = 0.dp
)

// 3. Obsidian Studio (Linear & Pro Dark)
val ObsidianTheme = PulseThemeColors(
    type = PulseThemeType.OBSIDIAN_STUDIO,
    background = Color(0xFF0A0B10),
    surface = Color(0xFF10131E),
    surfaceVariant = Color(0xFF161A29),
    surfaceCard = Color(0xFF131726),
    border = Color(0xFF232A42),
    primary = Color(0xFF00E5FF),
    primaryVariant = Color(0xFF00B4D8),
    secondary = Color(0xFF8B5CF6),
    accent = Color(0xFF7C4DFF),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFF94A3B8),
    textMuted = Color(0xFF64748B),
    success = Color(0xFF00E676),
    warning = Color(0xFFFFB300),
    danger = Color(0xFFFF3D71),
    isDark = true,
    cornerRadius = 18.dp,
    cardElevation = 0.dp
)

// 4. Cyber Terminal (Dev-First Monospace)
val CyberTerminalTheme = PulseThemeColors(
    type = PulseThemeType.CYBER_TERMINAL,
    background = Color(0xFF040608),
    surface = Color(0xFF0A0D12),
    surfaceVariant = Color(0xFF10151E),
    surfaceCard = Color(0xFF0C1017),
    border = Color(0xFF1E293B),
    primary = Color(0xFF22D3EE),
    primaryVariant = Color(0xFF06B6D4),
    secondary = Color(0xFFF59E0B),
    accent = Color(0xFF10B981),
    textPrimary = Color(0xFFE2E8F0),
    textSecondary = Color(0xFF94A3B8),
    textMuted = Color(0xFF475569),
    success = Color(0xFF10B981),
    warning = Color(0xFFF59E0B),
    danger = Color(0xFFEF4444),
    isDark = true,
    cornerRadius = 8.dp,
    cardElevation = 0.dp
)

// 5. Nordic Paper (Daylight Editorial Minimal)
val NordicMinimalTheme = PulseThemeColors(
    type = PulseThemeType.NORDIC_PAPER,
    background = Color(0xFFF5F5F2),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFEBEBE8),
    surfaceCard = Color(0xFFFFFFFF),
    border = Color(0xFFE0E0DB),
    primary = Color(0xFFFF5722),
    primaryVariant = Color(0xFFE64A19),
    secondary = Color(0xFF0F172A),
    accent = Color(0xFF2563EB),
    textPrimary = Color(0xFF111827),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF94A3B8),
    success = Color(0xFF059669),
    warning = Color(0xFFD97706),
    danger = Color(0xFFDC2626),
    isDark = false,
    cornerRadius = 16.dp,
    cardElevation = 2.dp
)

// 6. Cosmic Aurora (Sunset Gradient Expressive)
val AuroraHorizonTheme = PulseThemeColors(
    type = PulseThemeType.COSMIC_AURORA,
    background = Color(0xFF080B1E),
    surface = Color(0xFF121738),
    surfaceVariant = Color(0xFF1C224E),
    surfaceCard = Color(0xFF161C42),
    border = Color(0xFF2C346B),
    primary = Color(0xFFF43F5E),
    primaryVariant = Color(0xFFE11D48),
    secondary = Color(0xFFFB923C),
    accent = Color(0xFF34D399),
    textPrimary = Color(0xFFFFF1F2),
    textSecondary = Color(0xFFC7D2FE),
    textMuted = Color(0xFF818CF8),
    success = Color(0xFF34D399),
    warning = Color(0xFFFBBF24),
    danger = Color(0xFFF43F5E),
    isDark = true,
    cornerRadius = 24.dp,
    cardElevation = 0.dp
)

val LocalPulseTheme = staticCompositionLocalOf { WarmMinimalTheme }
val LocalPulseFontFamily = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

