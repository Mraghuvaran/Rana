package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsSuggest
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalPulseFontFamily
import com.example.ui.theme.LocalPulseTheme

data class SmartDeviceAction(
    val title: String,
    val countLabel: String,
    val prompt: String,
    val icon: ImageVector,
    val initialActive: Boolean = true
)

data class DemoTask(
    val title: String,
    val prompt: String,
    val icon: ImageVector,
    val isHighRisk: Boolean = false,
    val isSensitive: Boolean = false,
    val tag: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DemoTaskPresets(
    onSelectPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val theme = LocalPulseTheme.current
    val fontFamily = LocalPulseFontFamily.current

    val smartActions = listOf(
        SmartDeviceAction(
            title = "Messaging Flow",
            countLabel = "4 Actions",
            prompt = "Send Sarah a WhatsApp saying I'm running 10 minutes late",
            icon = Icons.AutoMirrored.Filled.Message,
            initialActive = true
        ),
        SmartDeviceAction(
            title = "Ambient Audio",
            countLabel = "2 Devices",
            prompt = "Play my chill electronic playlist on Spotify",
            icon = Icons.Default.MusicNote,
            initialActive = true
        ),
        SmartDeviceAction(
            title = "Safety & Firewall",
            countLabel = "8 Rules",
            prompt = "Show my active firewall rules and security barriers",
            icon = Icons.Default.Security,
            initialActive = true
        ),
        SmartDeviceAction(
            title = "Smart Climate",
            countLabel = "3 Devices",
            prompt = "Set living room air conditioner to 24°C cool mode",
            icon = Icons.Default.Air,
            initialActive = false
        )
    )

    val presets = listOf(
        DemoTask(
            title = "WhatsApp Rahul",
            prompt = "Send Rahul a WhatsApp saying I'm running 20 minutes late",
            icon = Icons.AutoMirrored.Filled.Message,
            isSensitive = true,
            tag = "Sensitive"
        ),
        DemoTask(
            title = "Flights to Delhi",
            prompt = "Find the cheapest flight from Bangalore to Delhi this Friday after 6 PM, show me the three best options, and don't book anything",
            icon = Icons.Default.Flight,
            tag = "Autonomous"
        ),
        DemoTask(
            title = "Buy Shoes (Firewall)",
            prompt = "Buy these running shoes for ₹2,499",
            icon = Icons.Default.ShoppingBag,
            isHighRisk = true,
            tag = "High Risk"
        ),
        DemoTask(
            title = "Navigate Home",
            prompt = "Open Maps and navigate home",
            icon = Icons.Default.Map,
            tag = "Autonomous"
        ),
        DemoTask(
            title = "Toggle Flashlight",
            prompt = "Turn on flashlight",
            icon = Icons.Default.FlashlightOn,
            tag = "Hardware"
        ),
        DemoTask(
            title = "10 Min Timer",
            prompt = "Set a timer for 10 minutes",
            icon = Icons.Default.Timer,
            tag = "Device"
        ),
        DemoTask(
            title = "Calendar Review",
            prompt = "Create a meeting tomorrow at 3 PM called Product Review",
            icon = Icons.Default.Today,
            isSensitive = true,
            tag = "Sensitive"
        )
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("demo_task_presets")
    ) {
        // 1. Telemetry / Energy Bar (Inspired by the '932 kWh' card in reference image)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(theme.cornerRadius))
                .background(theme.surfaceCard)
                .border(1.dp, theme.border, RoundedCornerShape(theme.cornerRadius))
                .clickable { onSelectPrompt("Check system status and performance telemetry") }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(theme.primary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = "Power Metrics",
                        tint = theme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "948",
                            fontFamily = fontFamily,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = theme.textPrimary
                        )
                        Text(
                            text = " ops",
                            fontFamily = fontFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = theme.textMuted
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(theme.primary.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "ZERO LATENCY",
                                fontFamily = fontFamily,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = theme.primary
                            )
                        }
                    }
                    Text(
                        text = "Real-time LiveKit Voice & Mobilerun Execution",
                        fontFamily = fontFamily,
                        style = MaterialTheme.typography.bodySmall,
                        color = theme.textSecondary,
                        fontSize = 11.sp
                    )
                }
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = "Details",
                tint = theme.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 2. Smart Device & Action 4-Grid Cards (Inspired by the 4 devices in reference image)
        Text(
            text = "AGENT AUTOMATION & INTEGRATIONS",
            fontFamily = fontFamily,
            style = MaterialTheme.typography.labelSmall,
            color = theme.textSecondary,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp
        )

        Spacer(modifier = Modifier.height(10.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Row 1
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SmartGridCard(
                    action = smartActions[0],
                    onExecute = { onSelectPrompt(smartActions[0].prompt) },
                    modifier = Modifier.weight(1f)
                )
                SmartGridCard(
                    action = smartActions[1],
                    onExecute = { onSelectPrompt(smartActions[1].prompt) },
                    modifier = Modifier.weight(1f)
                )
            }
            // Row 2
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SmartGridCard(
                    action = smartActions[2],
                    onExecute = { onSelectPrompt(smartActions[2].prompt) },
                    modifier = Modifier.weight(1f)
                )
                SmartGridCard(
                    action = smartActions[3],
                    onExecute = { onSelectPrompt(smartActions[3].prompt) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 3. Workflow Quick-Trigger Chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "VOICE INTENT PRESETS",
                fontFamily = fontFamily,
                style = MaterialTheme.typography.labelSmall,
                color = theme.textSecondary,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )
            Text(
                text = "Tap to speak/run",
                fontFamily = fontFamily,
                style = MaterialTheme.typography.labelSmall,
                color = theme.primary
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            presets.forEachIndexed { index, task ->
                PresetChip(
                    task = task,
                    onClick = { onSelectPrompt(task.prompt) },
                    modifier = Modifier.testTag("preset_chip_$index")
                )
            }
        }
    }
}

@Composable
private fun SmartGridCard(
    action: SmartDeviceAction,
    onExecute: () -> Unit,
    modifier: Modifier = Modifier
) {
    val theme = LocalPulseTheme.current
    val fontFamily = LocalPulseFontFamily.current
    var isEnabled by remember { mutableStateOf(action.initialActive) }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(theme.cornerRadius))
            .background(theme.surfaceCard)
            .border(1.dp, theme.border, RoundedCornerShape(theme.cornerRadius))
            .clickable { onExecute() }
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = action.countLabel,
                fontFamily = fontFamily,
                style = MaterialTheme.typography.labelSmall,
                color = theme.textMuted,
                fontSize = 11.sp
            )

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(theme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = theme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = action.title,
            fontFamily = fontFamily,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = theme.textPrimary
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isEnabled) "Active" else "Standby",
                fontFamily = fontFamily,
                style = MaterialTheme.typography.labelSmall,
                color = if (isEnabled) theme.primary else theme.textMuted,
                fontWeight = FontWeight.Medium
            )

            Switch(
                checked = isEnabled,
                onCheckedChange = {
                    isEnabled = it
                    if (it) onExecute()
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = theme.secondary,
                    checkedTrackColor = theme.primary,
                    uncheckedThumbColor = theme.textMuted,
                    uncheckedTrackColor = theme.surfaceVariant
                ),
                modifier = Modifier.size(width = 38.dp, height = 24.dp)
            )
        }
    }
}

@Composable
private fun PresetChip(
    task: DemoTask,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val theme = LocalPulseTheme.current
    val fontFamily = LocalPulseFontFamily.current

    val accentColor = when {
        task.isHighRisk -> theme.danger
        task.isSensitive -> theme.warning
        else -> theme.primary
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(theme.surfaceCard)
            .border(1.dp, theme.border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(accentColor.copy(alpha = 0.15f))
        ) {
            Icon(
                imageVector = task.icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(13.dp)
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Column {
            Text(
                text = task.title,
                fontFamily = fontFamily,
                style = MaterialTheme.typography.bodySmall,
                color = theme.textPrimary,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = task.tag,
                fontFamily = fontFamily,
                style = MaterialTheme.typography.labelSmall,
                color = accentColor,
                fontSize = 10.sp
            )
        }
    }
}

