package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.PulseAmber
import com.example.ui.theme.PulseCyan
import com.example.ui.theme.PulseEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun SetupAssistantCard(
    isDefaultAssistant: Boolean,
    onSetDefaultAssistant: () -> Unit,
    onOpenSettings: () -> Unit,
    isAccessibilityActive: Boolean = false,
    onOpenAccessibilitySettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var isExpanded by remember { mutableStateOf(!isDefaultAssistant || !isAccessibilityActive) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(ObsidianCard.copy(alpha = 0.9f))
            .border(1.dp, ObsidianBorder, RoundedCornerShape(18.dp))
            .padding(16.dp)
            .testTag("setup_assistant_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { isExpanded = !isExpanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (isDefaultAssistant) PulseEmerald.copy(alpha = 0.15f) else PulseCyan.copy(alpha = 0.15f))
            ) {
                Icon(
                    imageVector = if (isDefaultAssistant) Icons.Default.CheckCircle else Icons.Default.PowerSettingsNew,
                    contentDescription = null,
                    tint = if (isDefaultAssistant) PulseEmerald else PulseCyan,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isDefaultAssistant) "Pulse is your Default Assistant" else "Make Pulse your Default Assistant",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (isDefaultAssistant) "Long-press power button / assist gesture enabled" else "Enable long-press power button invocation",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isDefaultAssistant) PulseEmerald else TextSecondary
                )
            }

            Icon(
                imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = "Toggle Details",
                tint = TextSecondary,
                modifier = Modifier.size(22.dp)
            )
        }

        AnimatedVisibility(visible = isExpanded) {
            Column(modifier = Modifier.padding(top = 16.dp)) {
                // Device-specific guidelines
                Text(
                    text = "HARDWARE POWER-BUTTON ACTIVATION",
                    style = MaterialTheme.typography.labelSmall,
                    color = PulseCyan,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                GuideRow(
                    device = "Google Pixel",
                    instruction = "Settings > System > Gestures > Press & hold power button > Digital assistant"
                )
                GuideRow(
                    device = "Samsung Galaxy",
                    instruction = "Settings > Advanced features > Side button > Press and hold > Digital Assistant"
                )
                GuideRow(
                    device = "Standard Android",
                    instruction = "Settings > Apps > Default apps > Digital assistant app > Pulse"
                )

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!isDefaultAssistant) {
                        Button(
                            onClick = onSetDefaultAssistant,
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .testTag("set_default_assistant_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PulseCyan,
                                contentColor = Color.Black
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Set as Default", fontWeight = FontWeight.Bold)
                        }
                    }

                    OutlinedButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .testTag("open_system_settings_button"),
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, ObsidianBorder)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = TextSecondary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Settings", color = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Accessibility Automation Section
                Text(
                    text = "ACCESSIBILITY AUTOMATION (MOBILERUN)",
                    style = MaterialTheme.typography.labelSmall,
                    color = PulseCyan,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ObsidianCard)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(if (isAccessibilityActive) PulseEmerald.copy(alpha = 0.15f) else PulseAmber.copy(alpha = 0.15f))
                        ) {
                            Icon(
                                imageVector = if (isAccessibilityActive) Icons.Default.CheckCircle else Icons.Default.TouchApp,
                                contentDescription = null,
                                tint = if (isAccessibilityActive) PulseEmerald else PulseAmber,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Column {
                            Text(
                                text = if (isAccessibilityActive) "Accessibility Active" else "Native Touch Automation",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isAccessibilityActive) PulseEmerald else TextPrimary
                            )
                            Text(
                                text = if (isAccessibilityActive)
                                    "Inspects UI hierarchy & clicks views"
                                else
                                    "Enable to allow Pulse to tap & type in apps",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                        }
                    }

                    if (!isAccessibilityActive && onOpenAccessibilitySettings != null) {
                        Button(
                            onClick = onOpenAccessibilitySettings,
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("enable_accessibility_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PulseCyan,
                                contentColor = Color.Black
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Enable", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideRow(device: String, instruction: String) {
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
                .background(PulseCyan)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column {
            Text(
                text = device,
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = instruction,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
        }
    }
}
