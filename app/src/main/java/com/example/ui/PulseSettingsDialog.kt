package com.example.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.example.ui.theme.LocalAurora
import com.example.ui.theme.PulseThemeType
import com.example.ui.theme.auroraDisplay
import com.example.ui.theme.auroraLabel

/**
 * Settings.
 *
 * Everything here describes *capability*: what Pulse can hear, say, and touch. No
 * engine, vendor or model identity is surfaced — the user should never have to know
 * or care which model answered a turn.
 */
@Composable
fun PulseSettingsDialog(
    selectedTheme: PulseThemeType = PulseThemeType.AURORA,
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
    val au = LocalAurora.current
    val context = LocalContext.current
    val isAccessibilityActive = PulseAccessibilityService.isAccessibilityEnabled(context)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = au.surface,
            border = BorderStroke(1.dp, au.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("pulse_settings_dialog")
        ) {
            Column(
                modifier = Modifier
                    .heightIn(max = 640.dp)
                    .padding(horizontal = 20.dp, vertical = 18.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(text = "Settings", style = auroraDisplay(24), color = au.textPrimary)
                        Text(text = "PULSE", style = auroraLabel(9), color = au.textMuted)
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("settings_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = au.textSecondary
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                // ── Voice ────────────────────────────────────────────────────────
                SectionLabel("VOICE")
                SettingsCard {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        GeminiVoice.entries.forEachIndexed { i, voice ->
                            val isSelected = selectedVoice == voice
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) au.raised else Color.Transparent)
                                    .clickable { onVoiceSelected(voice) }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = (i + 1).toString().padStart(2, '0'),
                                    style = auroraLabel(9),
                                    color = if (isSelected) au.caution else au.textMuted
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = voice.description,
                                        fontSize = 14.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isSelected) au.textPrimary else au.textSecondary
                                    )
                                    Text(
                                        text = voice.gender,
                                        style = auroraLabel(9),
                                        color = au.textMuted
                                    )
                                }
                                if (isSelected) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(au.caution)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                // ── Conversation ─────────────────────────────────────────────────
                SectionLabel("CONVERSATION")
                SettingsCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Hands-free loop",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = au.textPrimary
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Keep listening after Pulse finishes speaking, so you can just carry on talking.",
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = au.textMuted
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = continuousDialogue,
                            onCheckedChange = onContinuousDialogueChanged,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = au.caution,
                                uncheckedTrackColor = au.border
                            )
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                // ── Device access ────────────────────────────────────────────────
                SectionLabel("DEVICE ACCESS")
                SettingsCard {
                    StatusRow(
                        title = if (isDefaultAssistant) "Default assistant" else "Not the default assistant",
                        detail = if (isDefaultAssistant)
                            "Hold your power button to summon Pulse."
                        else
                            "Make Pulse the assistant your power button opens.",
                        ok = isDefaultAssistant,
                        actionLabel = "Set default",
                        onAction = onSetDefaultAssistant,
                        actionTag = "dialog_set_default_assistant_btn"
                    )
                    Hairline()
                    StatusRow(
                        title = if (isAccessibilityActive) "Screen control granted" else "Screen control off",
                        detail = if (isAccessibilityActive)
                            "Pulse can read the screen and tap and type in your apps."
                        else
                            "Required for Pulse to tap and type in your apps.",
                        ok = isAccessibilityActive,
                        actionLabel = "Enable",
                        onAction = { PulseAccessibilityService.openAccessibilitySettings(context) },
                        actionTag = "settings_enable_accessibility_btn"
                    )
                }

                Spacer(Modifier.height(18.dp))

                // ── Engine ───────────────────────────────────────────────────────
                SectionLabel("ENGINE")
                val hasApiKey = !BuildConfig.GEMINI_API_KEY.isNullOrBlank() &&
                        BuildConfig.GEMINI_API_KEY != "MY_GEMINI_API_KEY"
                SettingsCard {
                    StatusRow(
                        title = if (hasApiKey) "Neural engine ready" else "Offline engine",
                        detail = if (hasApiKey)
                            "Live voice, on-device planning and spoken replies are available."
                        else
                            "Add your API key in Secrets to unlock live voice and planning.",
                        ok = hasApiKey,
                        actionLabel = null,
                        onAction = {},
                        actionTag = null
                    )
                }

                Spacer(Modifier.height(18.dp))

                // ── Firewall ─────────────────────────────────────────────────────
                SectionLabel("ACTION FIREWALL")
                SettingsCard {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        PolicyRadioRow(
                            title = "Smart firewall",
                            description = "Runs safe actions on its own. Stops and asks before messaging, calendar changes and purchases.",
                            selected = !isStrictMode,
                            onSelect = { onStrictModeChanged(false) }
                        )
                        PolicyRadioRow(
                            title = "Strict",
                            description = "Ask before every single step, whatever it does.",
                            selected = isStrictMode,
                            onSelect = { onStrictModeChanged(true) }
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                // ── Appearance ───────────────────────────────────────────────────
                SectionLabel("APPEARANCE")
                SettingsCard {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        PulseThemeType.entries.forEach { themeType ->
                            val isSelected = selectedTheme == themeType
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) au.raised else Color.Transparent)
                                    .clickable { onThemeChanged(themeType) }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = themeType.displayName,
                                        fontSize = 14.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isSelected) au.textPrimary else au.textSecondary
                                    )
                                    Text(
                                        text = themeType.tagline,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        color = au.textMuted
                                    )
                                }
                                if (isSelected) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(au.caution)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(22.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(au.raised)
                        .border(1.dp, au.border, RoundedCornerShape(14.dp))
                        .clickable { onDismiss() }
                        .testTag("settings_done_btn"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Done",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = au.textPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    val au = LocalAurora.current
    Text(text = text, style = auroraLabel(9), color = au.textMuted)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    val au = LocalAurora.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(au.canvas)
            .border(1.dp, au.hairline, RoundedCornerShape(14.dp))
            .padding(6.dp)
    ) {
        content()
    }
}

@Composable
private fun Hairline() {
    val au = LocalAurora.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(1.dp)
            .background(au.hairline)
    )
}

/** A row that reports a capability and offers the one action that changes it. */
@Composable
private fun StatusRow(
    title: String,
    detail: String,
    ok: Boolean,
    actionLabel: String?,
    onAction: () -> Unit,
    actionTag: String?
) {
    val au = LocalAurora.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (ok) au.safe else au.caution)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = au.textPrimary
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = au.textMuted
            )
        }
        if (actionLabel != null && !ok) {
            Spacer(Modifier.width(12.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(au.raised)
                    .border(1.dp, au.border, RoundedCornerShape(10.dp))
                    .clickable { onAction() }
                    .then(if (actionTag != null) Modifier.testTag(actionTag) else Modifier)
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
private fun PolicyRadioRow(
    title: String,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit
) {
    val au = LocalAurora.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) au.raised else Color.Transparent)
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(CircleShape)
                .border(1.5.dp, if (selected) au.caution else au.border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(au.caution)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) au.textPrimary else au.textSecondary
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = au.textMuted
            )
        }
    }
}
