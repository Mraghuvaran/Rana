package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.BuildConfig
import com.example.accessibility.PulseAccessibilityService
import com.example.agent.PulsePreferences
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
                        Text(text = "PULSE", style = auroraLabel(AuroraDimens.TelemetrySp), color = au.textMuted)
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

                // ── Privacy & Air-Gap ─────────────────────────────────────────────
                SectionLabel("ZERO-DATA AIR-GAP")
                var airgapMode by remember {
                    mutableStateOf(PulsePreferences.isAirgapMode(context))
                }
                SettingsCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Strict Air-Gap Mode",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = au.textPrimary
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Guarantees zero data leaves this device. All audio, screen analysis, and actions execute locally; external outbound network traffic is blocked.",
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = au.textMuted
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = airgapMode,
                            onCheckedChange = {
                                airgapMode = it
                                PulsePreferences.setAirgapMode(context, it)
                                if (it) {
                                    PulsePreferences.setPreferOnDeviceVoice(context, true)
                                    PulsePreferences.setPreferOnDevicePlanning(context, true)
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = au.sky,
                                uncheckedTrackColor = au.border
                            )
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                // ── Voice ────────────────────────────────────────────────────────
                SectionLabel("VOICE")
                var preferOnDeviceVoice by remember {
                    mutableStateOf(PulsePreferences.isPreferOnDeviceVoice(context))
                }
                SettingsCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "On-device speech synthesis",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = au.textPrimary
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Use hardware on-device neural voice models without streaming audio over the network.",
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = au.textMuted
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = preferOnDeviceVoice,
                            onCheckedChange = {
                                preferOnDeviceVoice = it
                                PulsePreferences.setPreferOnDeviceVoice(context, it)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = au.caution,
                                uncheckedTrackColor = au.border
                            )
                        )
                    }
                    if (!preferOnDeviceVoice) {
                        Hairline()
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            GeminiVoice.entries.forEachIndexed { i, voice ->
                                val isSelected = selectedVoice == voice
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = AuroraDimens.TouchTarget)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSelected) au.raised else Color.Transparent)
                                        .clickable(role = Role.RadioButton) { onVoiceSelected(voice) }
                                        .padding(horizontal = 12.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = (i + 1).toString().padStart(2, '0'),
                                        style = auroraLabel(AuroraDimens.TelemetrySp),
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
                                            style = auroraLabel(AuroraDimens.TelemetrySp),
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

                // ── Floating Orb ──────────────────────────────────────────────────
                SectionLabel("FLOATING ORB OVERLAY")
                var floatingOrbEnabled by remember { mutableStateOf(PulsePreferences.isFloatingOrbEnabled(context)) }
                SettingsCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Floating Aurora Orb",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = au.textPrimary
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Keep a glowing, draggable Aurora Orb floating over other apps so you can control Pulse hands-free anytime.",
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = au.textMuted
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = floatingOrbEnabled,
                            onCheckedChange = { enabled ->
                                floatingOrbEnabled = enabled
                                PulsePreferences.setFloatingOrbEnabled(context, enabled)
                                if (enabled && PulseAccessibilityService.isRunning()) {
                                    PulseAccessibilityService.instance.value?.let { svc ->
                                        com.example.ui.floating.FloatingOrbManager.attach(svc)
                                    }
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = au.sky,
                                uncheckedTrackColor = au.border
                            )
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                // ── On-device Neural ──────────────────────────────────────────────
                SectionLabel("ON-DEVICE NEURAL EXECUTION")
                var onDevicePlanningEnabled by remember { mutableStateOf(PulsePreferences.isPreferOnDevicePlanning(context)) }
                val stagedModel = remember { com.example.agent.ondevice.OnDeviceSystem1Planner.selectedModelFile(context) }
                SettingsCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Prioritize on-device models",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = au.textPrimary
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Run local quantized neural network on-device for actions and decisions with instant response and offline privacy.",
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = au.textMuted
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = onDevicePlanningEnabled,
                            onCheckedChange = { enabled ->
                                onDevicePlanningEnabled = enabled
                                PulsePreferences.setPreferOnDevicePlanning(context, enabled)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = au.sky,
                                uncheckedTrackColor = au.border
                            )
                        )
                    }
                    Hairline()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (stagedModel != null) "Local weights ready" else "Local weights not staged",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (stagedModel != null) au.sky else au.textSecondary
                            )
                            Text(
                                text = if (stagedModel != null)
                                    "Quantized INT8 encoder (${stagedModel.length() / 1_048_576} MB) in sandboxed storage."
                                else
                                    "Stage weights via tools/setup_laya.sh to enable offline execution.",
                                fontSize = 11.sp,
                                color = au.textMuted
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (stagedModel != null) au.sky else au.border)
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
                var customUrl by remember { mutableStateOf(PulsePreferences.getCustomBaseUrl(context) ?: "") }
                var customKey by remember { mutableStateOf(PulsePreferences.getCustomApiKey(context) ?: "") }
                var showRelayConfig by remember { mutableStateOf(false) }

                val hasCustomRelay = customUrl.isNotBlank()
                val hasApiKey = hasCustomRelay || (!BuildConfig.GEMINI_API_KEY.isNullOrBlank() &&
                        BuildConfig.GEMINI_API_KEY != "MY_GEMINI_API_KEY")
                SettingsCard {
                    StatusRow(
                        title = when {
                            hasCustomRelay -> "Custom relay endpoint"
                            hasApiKey -> "Neural engine ready"
                            else -> "Offline engine"
                        },
                        detail = when {
                            hasCustomRelay -> "Routing planning through custom endpoint: ${customUrl.take(28)}..."
                            hasApiKey -> "Live voice, on-device planning and spoken replies are available."
                            else -> "Configure a relay endpoint or add an API key in Secrets."
                        },
                        ok = hasApiKey,
                        actionLabel = if (showRelayConfig) "Close" else "Configure",
                        onAction = { showRelayConfig = !showRelayConfig },
                        actionTag = "settings_configure_relay_btn"
                    )

                    if (showRelayConfig) {
                        Hairline()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        ) {
                            Text(
                                text = "RELAY BASE URL",
                                style = auroraLabel(AuroraDimens.TelemetrySp),
                                color = au.textMuted
                            )
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(au.raised)
                                    .border(1.dp, au.border, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                BasicTextField(
                                    value = customUrl,
                                    onValueChange = {
                                        customUrl = it
                                        PulsePreferences.setCustomBaseUrl(context, it)
                                    },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = au.textPrimary,
                                        fontSize = 13.sp
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    decorationBox = { innerTextField ->
                                        if (customUrl.isEmpty()) {
                                            Text(
                                                text = "e.g. http://10.0.2.2:8088 or https://...",
                                                color = au.textMuted,
                                                fontSize = 13.sp
                                            )
                                        }
                                        innerTextField()
                                    }
                                )
                            }

                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "AUTH / RELAY KEY",
                                style = auroraLabel(AuroraDimens.TelemetrySp),
                                color = au.textMuted
                            )
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(au.raised)
                                    .border(1.dp, au.border, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                BasicTextField(
                                    value = customKey,
                                    onValueChange = {
                                        customKey = it
                                        PulsePreferences.setCustomApiKey(context, it)
                                    },
                                    singleLine = true,
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                    textStyle = TextStyle(
                                        color = au.textPrimary,
                                        fontSize = 13.sp
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    decorationBox = { innerTextField ->
                                        if (customKey.isEmpty()) {
                                            Text(
                                                text = "Optional API key or token",
                                                color = au.textMuted,
                                                fontSize = 13.sp
                                            )
                                        }
                                        innerTextField()
                                    }
                                )
                            }
                        }
                    }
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
                                    .defaultMinSize(minHeight = AuroraDimens.TouchTarget)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) au.raised else Color.Transparent)
                                    .clickable(role = Role.RadioButton) { onThemeChanged(themeType) }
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
                        .height(AuroraDimens.TouchTarget)
                        .clip(RoundedCornerShape(AuroraDimens.ControlCorner))
                        .background(au.raised)
                        .border(1.dp, au.border, RoundedCornerShape(AuroraDimens.ControlCorner))
                        .clickable(role = Role.Button) { onDismiss() }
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
    Text(text = text, style = auroraLabel(AuroraDimens.TelemetrySp), color = au.textMuted)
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
                    .defaultMinSize(minHeight = AuroraDimens.TouchTarget)
                    .clip(RoundedCornerShape(10.dp))
                    .background(au.raised)
                    .border(1.dp, au.border, RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) { onAction() }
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
            .defaultMinSize(minHeight = AuroraDimens.TouchTarget)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) au.raised else Color.Transparent)
            .clickable(role = Role.RadioButton, onClick = onSelect)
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
