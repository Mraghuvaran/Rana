package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalPulseTheme
import com.example.ui.theme.PulseThemeType

@Composable
fun ThemeSelectorBar(
    currentTheme: PulseThemeType,
    onThemeSelected: (PulseThemeType) -> Unit,
    modifier: Modifier = Modifier
) {
    val theme = LocalPulseTheme.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(theme.cornerRadius))
            .background(theme.surfaceCard)
            .border(1.dp, theme.border, RoundedCornerShape(theme.cornerRadius))
            .padding(4.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PulseThemeType.entries.forEach { themeType ->
            val isSelected = themeType == currentTheme

            val chipBg by animateColorAsState(
                targetValue = if (isSelected) theme.primary.copy(alpha = if (theme.isDark) 0.22f else 0.15f) else Color.Transparent,
                label = "chipBg"
            )
            val chipBorder by animateColorAsState(
                targetValue = if (isSelected) theme.primary.copy(alpha = 0.6f) else Color.Transparent,
                label = "chipBorder"
            )
            val textColor by animateColorAsState(
                targetValue = if (isSelected) theme.primary else theme.textSecondary,
                label = "textColor"
            )

            val swatchColor = when (themeType) {
                PulseThemeType.WARM_MINIMAL -> Color(0xFFFF6433)
                PulseThemeType.LIVEKIT_GLASS -> Color(0xFF00F2FE)
                PulseThemeType.OBSIDIAN_STUDIO -> Color(0xFF8B5CF6)
                PulseThemeType.CYBER_TERMINAL -> Color(0xFF10B981)
                PulseThemeType.NORDIC_PAPER -> Color(0xFFFF5722)
                PulseThemeType.COSMIC_AURORA -> Color(0xFFF43F5E)
            }

            val shortName = when (themeType) {
                PulseThemeType.WARM_MINIMAL -> "Warm Minimal"
                PulseThemeType.LIVEKIT_GLASS -> "LiveKit Glass"
                PulseThemeType.OBSIDIAN_STUDIO -> "Obsidian"
                PulseThemeType.CYBER_TERMINAL -> "Cyber"
                PulseThemeType.NORDIC_PAPER -> "Nordic"
                PulseThemeType.COSMIC_AURORA -> "Aurora"
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(chipBg)
                    .border(1.dp, chipBorder, RoundedCornerShape(12.dp))
                    .clickable { onThemeSelected(themeType) }
                    .padding(horizontal = 12.dp, vertical = 7.dp)
                    .testTag("theme_chip_${themeType.name.lowercase()}"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = shortName,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = textColor,
                        letterSpacing = 0.2.sp
                    )
                }
            }
        }
    }
}
