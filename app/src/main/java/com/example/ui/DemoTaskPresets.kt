package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalAurora
import com.example.ui.theme.auroraLabel

data class IntentPreset(
    val title: String,
    val prompt: String,
    val mode: String,
    val dotColor: @Composable () -> Color
)

/**
 * Intent cards rail — horizontal scrollable rail of real runnable prompts.
 * Exactly matches the spec in pulse-aurora-design.html.
 */
@Composable
fun DemoTaskPresets(
    onSelectPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current
    val intents = listOf(
        IntentPreset(
            title = "Message Rahul",
            prompt = "Send Rahul a WhatsApp saying I'm running 20 minutes late",
            mode = "Sensitive",
            dotColor = { au.caution }
        ),
        IntentPreset(
            title = "Flights to Delhi",
            prompt = "Find the cheapest flight from Bangalore to Delhi this Friday after 6 PM, show me the three best options, and don't book anything",
            mode = "Autonomous",
            dotColor = { au.safe }
        ),
        IntentPreset(
            title = "Buy shoes",
            prompt = "Buy these running shoes for ₹2,499",
            mode = "High risk",
            dotColor = { au.danger }
        ),
        IntentPreset(
            title = "Recent calls",
            prompt = "Check who called me today",
            mode = "Read-back",
            dotColor = { au.sky }
        ),
        IntentPreset(
            title = "Check battery",
            prompt = "Check my battery",
            mode = "Read-back",
            dotColor = { au.safe }
        ),
        IntentPreset(
            title = "Play music",
            prompt = "Play my chill electronic playlist on Spotify",
            mode = "Autonomous",
            dotColor = { au.safe }
        ),
        IntentPreset(
            title = "Flashlight on",
            prompt = "Turn on flashlight",
            mode = "Hardware",
            dotColor = { au.caution }
        ),
        IntentPreset(
            title = "10 min timer",
            prompt = "Set a timer for 10 minutes",
            mode = "Device",
            dotColor = { au.safe }
        )
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("demo_task_presets"),
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        intents.forEachIndexed { index, item ->
            IntentCard(
                preset = item,
                onClick = { onSelectPrompt(item.prompt) },
                modifier = Modifier.testTag("preset_chip_$index")
            )
        }
    }
}

@Composable
private fun IntentCard(
    preset: IntentPreset,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = AuroraDimens.TouchTarget)
            .clip(RoundedCornerShape(AuroraDimens.PillCorner))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(AuroraDimens.PillCorner))
            .clickable(role = Role.Button) { onClick() }
            .padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(preset.dotColor())
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = preset.title,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Normal,
            color = au.textPrimary,
            maxLines = 1
        )
    }
}
