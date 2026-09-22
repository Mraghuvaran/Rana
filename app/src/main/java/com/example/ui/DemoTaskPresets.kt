package com.example.ui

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
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalAurora
import com.example.ui.theme.auroraLabel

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

/**
 * What Pulse can do, offered as a starting point.
 *
 * These are real, runnable prompts rather than decorative tiles — tapping one submits
 * it straight to the agent, which is the fastest way for a new user to see the orb
 * actually move through its states.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DemoTaskPresets(
    onSelectPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val capabilities = listOf(
        SmartDeviceAction(
            title = "Message someone",
            countLabel = "MESSAGING",
            prompt = "Send Sarah a WhatsApp saying I'm running 10 minutes late",
            icon = Icons.AutoMirrored.Filled.Message
        ),
        SmartDeviceAction(
            title = "Play music",
            countLabel = "AUDIO",
            prompt = "Play my chill electronic playlist on Spotify",
            icon = Icons.Default.MusicNote
        ),
        SmartDeviceAction(
            title = "Check the firewall",
            countLabel = "SAFETY",
            prompt = "Show my active firewall rules and security barriers",
            icon = Icons.Default.Security
        ),
        SmartDeviceAction(
            title = "Set the climate",
            countLabel = "HOME",
            prompt = "Set living room air conditioner to 24°C cool mode",
            icon = Icons.Default.Air
        )
    )

    val presets = listOf(
        DemoTask(
            title = "WhatsApp Rahul",
            prompt = "Send Rahul a WhatsApp saying I'm running 20 minutes late",
            icon = Icons.AutoMirrored.Filled.Message,
            isSensitive = true,
            tag = "Asks first"
        ),
        DemoTask(
            title = "Flights to Delhi",
            prompt = "Find the cheapest flight from Bangalore to Delhi this Friday after 6 PM, show me the three best options, and don't book anything",
            icon = Icons.Default.Flight,
            tag = "Just looks"
        ),
        DemoTask(
            title = "Buy shoes",
            prompt = "Buy these running shoes for ₹2,499",
            icon = Icons.Default.ShoppingBag,
            isHighRisk = true,
            tag = "Spends money"
        ),
        DemoTask(
            title = "Navigate home",
            prompt = "Open Maps and navigate home",
            icon = Icons.Default.Map,
            tag = "Just looks"
        ),
        DemoTask(
            title = "Flashlight on",
            prompt = "Turn on flashlight",
            icon = Icons.Default.FlashlightOn,
            tag = "Hardware"
        ),
        DemoTask(
            title = "10 min timer",
            prompt = "Set a timer for 10 minutes",
            icon = Icons.Default.Timer,
            tag = "Device"
        ),
        DemoTask(
            title = "Calendar review",
            prompt = "Create a meeting tomorrow at 3 PM called Product Review",
            icon = Icons.Default.Today,
            isSensitive = true,
            tag = "Asks first"
        )
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("demo_task_presets")
    ) {
        Text(text = "WHAT PULSE CAN DO", style = auroraLabel(9), color = LocalAurora.current.textMuted)
        Spacer(Modifier.height(10.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CapabilityCard(
                    action = capabilities[0],
                    onExecute = { onSelectPrompt(capabilities[0].prompt) },
                    modifier = Modifier.weight(1f)
                )
                CapabilityCard(
                    action = capabilities[1],
                    onExecute = { onSelectPrompt(capabilities[1].prompt) },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CapabilityCard(
                    action = capabilities[2],
                    onExecute = { onSelectPrompt(capabilities[2].prompt) },
                    modifier = Modifier.weight(1f)
                )
                CapabilityCard(
                    action = capabilities[3],
                    onExecute = { onSelectPrompt(capabilities[3].prompt) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "QUICK START", style = auroraLabel(9), color = LocalAurora.current.textMuted)
            Text(text = "tap to run", style = auroraLabel(9), color = LocalAurora.current.textMuted)
        }

        Spacer(Modifier.height(10.dp))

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
private fun CapabilityCard(
    action: SmartDeviceAction,
    onExecute: () -> Unit,
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(16.dp))
            .clickable { onExecute() }
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = action.countLabel, style = auroraLabel(8), color = au.textMuted)

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(au.raised),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = au.textSecondary,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Text(
            text = action.title,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold,
            color = au.textPrimary
        )
    }
}

@Composable
private fun PresetChip(
    task: DemoTask,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current

    // Risk is signalled, never celebrated — the same three colours used everywhere else.
    val accent = when {
        task.isHighRisk -> au.danger
        task.isSensitive -> au.caution
        else -> au.textMuted
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 13.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accent)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = task.title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = au.textPrimary
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = task.tag,
            style = auroraLabel(8),
            color = au.textMuted
        )
    }
}
