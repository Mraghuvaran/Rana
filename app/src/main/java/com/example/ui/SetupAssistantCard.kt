package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalAurora
import com.example.ui.theme.auroraLabel

/**
 * The access rail.
 *
 * Pulse cannot do anything useful until it is the default assistant and can see the
 * screen, so this is deliberately the second thing on the page after the orb. It
 * collapses itself out of the way once both grants are in place — a permission nag
 * that persists after it has been satisfied is just noise.
 */
@Composable
fun SetupAssistantCard(
    isDefaultAssistant: Boolean,
    onSetDefaultAssistant: () -> Unit,
    onOpenSettings: () -> Unit,
    isAccessibilityActive: Boolean = false,
    onOpenAccessibilitySettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current
    val allGranted = isDefaultAssistant && isAccessibilityActive
    var isExpanded by remember { mutableStateOf(!allGranted) }

    // Fold itself away the moment both grants land — a nag that outlives its own
    // reason for existing is noise, and the state only changes after a round trip
    // through system Settings.
    LaunchedEffect(allGranted) {
        if (allGranted) isExpanded = false
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 13.dp)
            .testTag("setup_assistant_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AuroraDimens.TouchTarget)
                .clickable(role = Role.Button) { isExpanded = !isExpanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (allGranted) au.safe else au.caution)
            )
            Spacer(Modifier.width(11.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (allGranted) "Ready to use" else "Finish setup",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = au.textPrimary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (allGranted)
                        "Pulse is your assistant and can control the screen."
                    else
                        "${
                            listOfNotNull(
                                if (!isDefaultAssistant) "assistant" else null,
                                if (!isAccessibilityActive) "screen control" else null
                            ).joinToString(" and ")
                        } still needed.",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = au.textMuted
                )
            }

            Icon(
                imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (isExpanded) "Collapse" else "Expand",
                tint = au.textMuted,
                modifier = Modifier.size(20.dp)
            )
        }

        AnimatedVisibility(visible = isExpanded) {
            Column(modifier = Modifier.padding(top = 14.dp)) {
                RailRow(
                    title = if (isDefaultAssistant) "Default assistant" else "Make Pulse your assistant",
                    detail = if (isDefaultAssistant)
                        "Hold your power button to summon Pulse."
                    else
                        "Your power button should open Pulse, not the stock assistant.",
                    ok = isDefaultAssistant,
                    actionLabel = if (isDefaultAssistant) null else "Set default",
                    onAction = onSetDefaultAssistant,
                    actionTag = "set_default_assistant_button"
                )

                Spacer(Modifier.height(8.dp))

                RailRow(
                    title = if (isAccessibilityActive) "Screen control granted" else "Allow screen control",
                    detail = if (isAccessibilityActive)
                        "Pulse can read the screen and tap and type in your apps."
                    else
                        "Without this Pulse can only talk — it cannot act.",
                    ok = isAccessibilityActive,
                    actionLabel = if (isAccessibilityActive) null else "Enable",
                    onAction = onOpenAccessibilitySettings ?: {},
                    actionTag = "enable_accessibility_button"
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = AuroraDimens.TouchTarget)
                        .clip(RoundedCornerShape(10.dp))
                        .background(au.raised)
                        .border(1.dp, au.border, RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) { onOpenSettings() }
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                        .testTag("open_system_settings_button")
                ) {
                    Text(
                        text = "Open system settings",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = au.textSecondary
                    )
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = "HOW TO SET IT PER DEVICE",
                    style = auroraLabel(AuroraDimens.TelemetrySp),
                    color = au.textMuted
                )
                Spacer(Modifier.height(8.dp))
                GuideRow("Google Pixel", "Settings › System › Gestures › Press & hold power button › Digital assistant")
                GuideRow("Samsung Galaxy", "Settings › Advanced features › Side button › Press and hold › Digital assistant")
                GuideRow("Other Android", "Settings › Apps › Default apps › Digital assistant app › Pulse")
            }
        }
    }
}

@Composable
private fun RailRow(
    title: String,
    detail: String,
    ok: Boolean,
    actionLabel: String?,
    onAction: () -> Unit,
    actionTag: String
) {
    val au = LocalAurora.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(au.canvas)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (ok) au.safe else au.caution)
        )
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = au.textPrimary
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = au.textMuted
            )
        }
        if (actionLabel != null) {
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = AuroraDimens.TouchTarget)
                    .clip(RoundedCornerShape(10.dp))
                    .background(au.raised)
                    .border(1.dp, au.border, RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) { onAction() }
                    .testTag(actionTag)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = actionLabel,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = au.textPrimary
                )
            }
        }
    }
}

@Composable
private fun GuideRow(device: String, instruction: String) {
    val au = LocalAurora.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(4.dp)
                .clip(CircleShape)
                .background(au.border)
        )
        Spacer(Modifier.width(9.dp))
        Column {
            Text(
                text = device,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = au.textSecondary
            )
            Text(
                text = instruction,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = au.textMuted
            )
        }
    }
}
