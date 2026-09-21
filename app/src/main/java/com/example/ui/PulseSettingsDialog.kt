package com.example.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Assistant
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.BuildConfig
import com.example.accessibility.PulseAccessibilityService
import com.example.speech.GeminiVoice
import com.example.ui.theme.LocalPulseFontFamily
import com.example.ui.theme.LocalPulseTheme
import com.example.ui.theme.PulseThemeType

@Composable
fun PulseSettingsDialog(
    selectedTheme: PulseThemeType = PulseThemeType.WARM_MINIMAL,
    onThemeChanged: (PulseThemeType) -> Unit = {},
    isStrictMode: Boolean,
    onStrictModeChanged: (Boolean) -> Unit,
    isDefaultAssistant: Boolean,
    onSetDefaultAssistant: () -> Unit,
    selectedVoice: GeminiVoice = GeminiVoice.PUCK,
    onVoiceSelected: (GeminiVoice) -> Unit = {},
    continuousDialogue: Boolean = true,
    onContinuousDialogueChanged: (Boolean) -> Unit = {},
    onDismiss: () -> Unit
) {
    val theme = LocalPulseTheme.current
    val fontFamily = LocalPulseFontFamily.current

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(theme.cornerRadius),
            color = theme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, theme.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("pulse_settings_dialog")
        ) {
            Column(
                modifier = Modifier
                    .padding(22.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Dialog Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Pulse Settings",
                        fontFamily = fontFamily,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = theme.textPrimary
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("settings_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = theme.textSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 1. Set as Default Assistant Section
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Assistant,
                        contentDescription = null,
                        tint = theme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "DEFAULT ASSISTANT",
                        fontFamily = fontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = theme.primary,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(theme.surfaceCard)
                        .border(1.dp, theme.border, RoundedCornerShape(12.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isDefaultAssistant) "Default Assistant Active" else "Not Set as Default",
                                fontFamily = fontFamily,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDefaultAssistant) theme.success else theme.textPrimary
                            )
                            Text(
                                text = if (isDefaultAssistant)
                                    "Hold power button or corner swipe to summon Pulse"
                                else
                                    "Make Pulse your primary Android device assistant",
                                fontFamily = fontFamily,
                                style = MaterialTheme.typography.bodySmall,
                                color = theme.textMuted
                            )
                        }

                        if (!isDefaultAssistant) {
                            Button(
                                onClick = onSetDefaultAssistant,
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = theme.primary,
                                    contentColor = if (theme.isDark) Color.Black else Color.White
                                ),
                                modifier = Modifier.testTag("dialog_set_default_assistant_btn")
                            ) {
                                Text("Set Default", fontFamily = fontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = theme.success,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "ACTIVE",
                                    fontFamily = fontFamily,
                                    color = theme.success,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // 2. Gemini Live Neural Voice
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = theme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "GEMINI LIVE NEURAL VOICE",
                        fontFamily = fontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = theme.primary,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(theme.surfaceCard)
                        .border(1.dp, theme.border, RoundedCornerShape(12.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    GeminiVoice.entries.forEach { voice ->
                        val isSelected = selectedVoice == voice
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) theme.primary.copy(alpha = 0.12f) else Color.Transparent)
                                .clickable { onVoiceSelected(voice) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { onVoiceSelected(voice) },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = theme.primary,
                                        unselectedColor = theme.textSecondary
                                    )
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text(
                                        text = "${voice.voiceName} (${voice.gender})",
                                        fontFamily = fontFamily,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) theme.primary else theme.textPrimary
                                    )
                                    Text(
                                        text = voice.description,
                                        fontFamily = fontFamily,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = theme.textMuted
                                    )
                                }
                            }
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(theme.primary.copy(alpha = 0.2f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "ACTIVE",
                                        fontFamily = fontFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = theme.primary
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // 3. Hands-Free Talk Back & Forth (Continuous Dialogue)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(theme.surfaceCard)
                        .border(1.dp, theme.border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.RecordVoiceOver,
                            contentDescription = null,
                            tint = theme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Talk Back & Forth Loop",
                                fontFamily = fontFamily,
                                style = MaterialTheme.typography.bodyMedium,
                                color = theme.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Auto-listen after Gemini finishes speaking",
                                fontFamily = fontFamily,
                                style = MaterialTheme.typography.bodySmall,
                                color = theme.textMuted
                            )
                        }
                    }

                    Switch(
                        checked = continuousDialogue,
                        onCheckedChange = onContinuousDialogueChanged,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = if (theme.isDark) Color.Black else Color.White,
                            checkedTrackColor = theme.primary,
                            uncheckedTrackColor = theme.border
                        )
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                // 4. AI Engine & LLM Status (Gemini 3.1 Flash-Lite)
                Text(
                    text = "AI ENGINE & LLM",
                    fontFamily = fontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.primary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(8.dp))

                val hasApiKey = !BuildConfig.GEMINI_API_KEY.isNullOrBlank() && BuildConfig.GEMINI_API_KEY != "MY_GEMINI_API_KEY"

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(theme.surfaceCard)
                        .border(1.dp, theme.border, RoundedCornerShape(12.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(if (hasApiKey) theme.success.copy(alpha = 0.15f) else theme.warning.copy(alpha = 0.15f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = if (hasApiKey) theme.success else theme.warning,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (hasApiKey) "Gemini 3.1 Flash-Lite Active" else "Local Cognitive Engine",
                                fontFamily = fontFamily,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (hasApiKey) theme.success else theme.warning
                            )
                            Text(
                                text = if (hasApiKey)
                                    "Fastest low-latency reasoning + streaming Neural Live Audio"
                                else
                                    "Add GEMINI_API_KEY in Secrets for live neural voice & planning",
                                fontFamily = fontFamily,
                                style = MaterialTheme.typography.bodySmall,
                                color = theme.textMuted
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // 5. Accessibility Automation (Mobilerun Engine)
                val context = LocalContext.current
                val isAccessibilityActive = PulseAccessibilityService.isAccessibilityEnabled(context)

                Text(
                    text = "ACCESSIBILITY AUTOMATION",
                    fontFamily = fontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.primary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(theme.surfaceCard)
                        .border(1.dp, theme.border, RoundedCornerShape(12.dp))
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isAccessibilityActive) "Accessibility Service Active" else "Accessibility Inactive",
                                fontFamily = fontFamily,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isAccessibilityActive) theme.success else theme.warning
                            )
                            Text(
                                text = if (isAccessibilityActive)
                                    "Inspects UI tree & dispatches native taps directly"
                                else
                                    "Grant permission to allow Pulse to tap & type in apps",
                                fontFamily = fontFamily,
                                style = MaterialTheme.typography.bodySmall,
                                color = theme.textMuted
                            )
                        }

                        if (!isAccessibilityActive) {
                            Button(
                                onClick = { PulseAccessibilityService.openAccessibilitySettings(context) },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = theme.primary,
                                    contentColor = if (theme.isDark) Color.Black else Color.White
                                ),
                                modifier = Modifier.testTag("settings_enable_accessibility_btn")
                            ) {
                                Text("Enable", fontFamily = fontFamily, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // 6. Action Firewall Policy Mode
                Text(
                    text = "ACTION FIREWALL POLICY",
                    fontFamily = fontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.primary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(theme.surfaceCard)
                        .border(1.dp, theme.border, RoundedCornerShape(12.dp))
                        .padding(8.dp)
                ) {
                    PolicyRadioRow(
                        title = "Smart Firewall (Recommended)",
                        description = "Autonomous for safe actions. Prompts for messaging, calendar, and purchases.",
                        selected = !isStrictMode,
                        onSelect = { onStrictModeChanged(false) }
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    PolicyRadioRow(
                        title = "Strict Mode",
                        description = "Always request explicit approval before running any automation step.",
                        selected = isStrictMode,
                        onSelect = { onStrictModeChanged(true) }
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .testTag("settings_done_btn"),
                    shape = RoundedCornerShape(theme.cornerRadius / 2),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.primary,
                        contentColor = if (theme.isDark) Color.Black else Color.White
                    )
                ) {
                    Text("Done", fontFamily = fontFamily, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PolicyRadioRow(
    title: String,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit
) {
    val theme = LocalPulseTheme.current
    val fontFamily = LocalPulseFontFamily.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onSelect)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onSelect,
            colors = RadioButtonDefaults.colors(
                selectedColor = theme.primary,
                unselectedColor = theme.textSecondary
            )
        )
        Spacer(modifier = Modifier.width(6.dp))
        Column {
            Text(
                text = title,
                fontFamily = fontFamily,
                style = MaterialTheme.typography.bodyMedium,
                color = theme.textPrimary,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = description,
                fontFamily = fontFamily,
                style = MaterialTheme.typography.bodySmall,
                color = theme.textMuted,
                lineHeight = 16.sp
            )
        }
    }
}

