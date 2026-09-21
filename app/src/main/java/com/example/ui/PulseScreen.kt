package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.accessibility.PulseAccessibilityService
import com.example.agent.AgentOrchestrator
import com.example.agent.PulseState
import com.example.assistant.AssistantRoleManager
import com.example.speech.GeminiLiveSpeechEngine
import com.example.speech.GeminiVoice
import com.example.ui.theme.LocalPulseFontFamily
import com.example.ui.theme.LocalPulseTheme
import com.example.ui.theme.PulseThemeType

enum class VisualizerMode {
    ARC_DIAL,
    LIVEKIT_ORB
}

@Composable
fun PulseScreen(
    orchestrator: AgentOrchestrator,
    roleManager: AssistantRoleManager,
    autoStartListening: Boolean = false,
    currentTheme: PulseThemeType = PulseThemeType.WARM_MINIMAL,
    onThemeChanged: (PulseThemeType) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val theme = LocalPulseTheme.current
    val fontFamily = LocalPulseFontFamily.current
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val state by orchestrator.state.collectAsState()
    val statusMessage by orchestrator.statusMessage.collectAsState()
    val confirmationPrompt by orchestrator.confirmationPrompt.collectAsState()
    val currentTask by orchestrator.currentTask.collectAsState()
    val audioLevel by orchestrator.speechEngine.audioLevel.collectAsState()
    val transcript by orchestrator.speechEngine.transcript.collectAsState()
    val partialTranscript by orchestrator.speechEngine.partialTranscript.collectAsState()
    val executionSteps by orchestrator.executionEngine.currentSteps.collectAsState()
    val continuousDialogue by orchestrator.continuousDialogue.collectAsState()

    val liveSpeechEngine = orchestrator.speechEngine as? GeminiLiveSpeechEngine
    val selectedVoice = liveSpeechEngine?.selectedVoice?.collectAsState()?.value ?: GeminiVoice.PUCK
    val isLiveVoiceActive = liveSpeechEngine?.isLiveGeminiVoiceActive?.collectAsState()?.value ?: false

    var showSettingsDialog by remember { mutableStateOf(false) }
    var textInput by remember { mutableStateOf("") }
    var isDefaultAssistant by remember { mutableStateOf(roleManager.isDefaultAssistant()) }
    var isStrictMode by remember { mutableStateOf(orchestrator.firewall.strictMode) }
    var visualizerMode by remember { mutableStateOf(VisualizerMode.ARC_DIAL) }

    // Permission launcher for Microphone
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            orchestrator.startListening()
        }
    }

    LaunchedEffect(Unit) {
        if (autoStartListening) {
            val hasMic = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                orchestrator.startListening()
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val onMicClicked = {
        if (state == PulseState.LISTENING) {
            orchestrator.speechEngine.stopListening()
        } else if (state == PulseState.EXECUTING) {
            orchestrator.stopCurrentTask()
        } else {
            val hasMic = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                orchestrator.startListening()
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(theme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        containerColor = theme.background
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            // 1. Top Luxury Header (Inspired by reference image: Hi, Nicole / Pro Badge / Quick Refresh)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(44.dp)) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(theme.surfaceVariant)
                                .border(1.dp, theme.border, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = "User Profile",
                                tint = theme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        // "Pro" Badge Pill
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .clip(RoundedCornerShape(6.dp))
                                .background(theme.primary)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "PRO",
                                fontFamily = fontFamily,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Black,
                                color = if (theme.isDark) Color.Black else Color.White
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Text(
                            text = "Hi, Nicole",
                            fontFamily = fontFamily,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = theme.textPrimary
                        )
                        Text(
                            text = "Autonomous Voice & OS Agent",
                            fontFamily = fontFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = theme.textMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    // LiveKit Status Pill
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(theme.surfaceCard)
                            .border(1.dp, theme.border, RoundedCornerShape(20.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (state) {
                                            PulseState.IDLE -> theme.primary
                                            PulseState.LISTENING -> theme.primary
                                            PulseState.THINKING -> theme.secondary
                                            PulseState.EXECUTING -> theme.accent
                                            PulseState.CONFIRMATION_REQUIRED -> theme.warning
                                            PulseState.SUCCESS -> theme.success
                                            PulseState.ERROR -> theme.danger
                                        }
                                    )
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when (state) {
                                    PulseState.IDLE -> "ONLINE"
                                    PulseState.LISTENING -> "LISTENING"
                                    PulseState.THINKING -> "REASONING"
                                    PulseState.EXECUTING -> "RUNNING"
                                    PulseState.CONFIRMATION_REQUIRED -> "FIREWALL"
                                    PulseState.SUCCESS -> "VERIFIED"
                                    PulseState.ERROR -> "ATTENTION"
                                },
                                fontFamily = fontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = theme.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                letterSpacing = 0.5.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    IconButton(
                        onClick = { showSettingsDialog = true },
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(theme.surfaceCard)
                            .border(1.dp, theme.border, CircleShape)
                            .testTag("open_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = theme.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 2. Live Theme Switcher Bar (All 6 Themes)
            ThemeSelectorBar(
                currentTheme = currentTheme,
                onThemeSelected = onThemeChanged
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Gemini Live Voice & Hands-free Talk Back Info Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(theme.surfaceCard.copy(alpha = 0.6f))
                    .border(1.dp, theme.border.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { showSettingsDialog = true }
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isLiveVoiceActive) theme.primary else theme.success)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "GEMINI LIVE • ${selectedVoice.voiceName.uppercase()}",
                        fontFamily = fontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = theme.primary
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { orchestrator.toggleContinuousDialogue() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (continuousDialogue) "TALK BACK: ON" else "TALK BACK: OFF",
                        fontFamily = fontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (continuousDialogue) theme.primary else theme.textMuted
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 3. Default Assistant & Accessibility Setup Banner
            val isAccessibilityActive = PulseAccessibilityService.isAccessibilityEnabled(context)

            SetupAssistantCard(
                isDefaultAssistant = isDefaultAssistant,
                onSetDefaultAssistant = {
                    val intent = roleManager.createSetDefaultAssistantIntent()
                    context.startActivity(intent)
                    isDefaultAssistant = roleManager.isDefaultAssistant()
                },
                onOpenSettings = {
                    val intent = roleManager.createDeviceSettingsIntent()
                    context.startActivity(intent)
                },
                isAccessibilityActive = isAccessibilityActive,
                onOpenAccessibilitySettings = {
                    PulseAccessibilityService.openAccessibilitySettings(context)
                }
            )

            Spacer(modifier = Modifier.height(14.dp))

            // 4. Visualizer Mode Switcher Pill (Arc Dial Gauge vs LiveKit Floating Orb)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(theme.surfaceCard)
                    .border(1.dp, theme.border, RoundedCornerShape(20.dp))
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (visualizerMode == VisualizerMode.ARC_DIAL) theme.primary.copy(alpha = 0.2f) else Color.Transparent)
                        .clickable { visualizerMode = VisualizerMode.ARC_DIAL }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = if (visualizerMode == VisualizerMode.ARC_DIAL) theme.primary else theme.textMuted,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Arc Dial",
                            fontFamily = fontFamily,
                            fontSize = 11.sp,
                            fontWeight = if (visualizerMode == VisualizerMode.ARC_DIAL) FontWeight.Bold else FontWeight.Normal,
                            color = if (visualizerMode == VisualizerMode.ARC_DIAL) theme.primary else theme.textMuted
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (visualizerMode == VisualizerMode.LIVEKIT_ORB) theme.primary.copy(alpha = 0.2f) else Color.Transparent)
                        .clickable { visualizerMode = VisualizerMode.LIVEKIT_ORB }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.RadioButtonChecked,
                            contentDescription = null,
                            tint = if (visualizerMode == VisualizerMode.LIVEKIT_ORB) theme.primary else theme.textMuted,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "LiveKit Orb",
                            fontFamily = fontFamily,
                            fontSize = 11.sp,
                            fontWeight = if (visualizerMode == VisualizerMode.LIVEKIT_ORB) FontWeight.Bold else FontWeight.Normal,
                            color = if (visualizerMode == VisualizerMode.LIVEKIT_ORB) theme.primary else theme.textMuted
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 5. Central Hero Visualizer
            if (visualizerMode == VisualizerMode.ARC_DIAL) {
                ArcVisualizerDial(
                    state = state,
                    audioLevel = audioLevel,
                    onMicClick = onMicClicked
                )
            } else {
                ListeningOrb(
                    state = state,
                    audioLevel = audioLevel,
                    size = 148.dp,
                    onClick = onMicClicked
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 6. Prominent State & Narration Bubble
            Text(
                text = statusMessage,
                fontFamily = fontFamily,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = theme.textPrimary,
                modifier = Modifier.testTag("pulse_status_text")
            )

            // Transcript Display
            val activeTranscript = when {
                partialTranscript.isNotBlank() -> partialTranscript
                transcript.isNotBlank() -> transcript
                else -> null
            }
            if (activeTranscript != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(theme.surfaceCard)
                        .border(1.dp, theme.border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "“$activeTranscript”",
                        fontFamily = fontFamily,
                        style = MaterialTheme.typography.bodyMedium,
                        color = theme.primary,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag("pulse_transcript_text")
                    )
                }
            } else if (state == PulseState.IDLE) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Tap dial/orb or hold power button to speak",
                    fontFamily = fontFamily,
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.textMuted
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 7. Context-driven Panels: Confirmation Sheet OR Execution Timeline
            AnimatedVisibility(
                visible = state == PulseState.CONFIRMATION_REQUIRED && confirmationPrompt != null,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                confirmationPrompt?.let { prompt ->
                    ConfirmationSheet(
                        prompt = prompt,
                        onConfirm = { orchestrator.confirmAction() },
                        onCancel = { orchestrator.cancelAction() }
                    )
                }
            }

            AnimatedVisibility(
                visible = (state == PulseState.EXECUTING || state == PulseState.SUCCESS) && executionSteps.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                ExecutionTimeline(
                    steps = executionSteps,
                    onStopTask = { orchestrator.stopCurrentTask() }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 8. Demo Presets & Smart 4-Grid Cards Section
            DemoTaskPresets(
                onSelectPrompt = { prompt ->
                    textInput = prompt
                    orchestrator.submitPrompt(prompt)
                }
            )

            Spacer(modifier = Modifier.height(16.dp))

            // 9. Floating Bottom Control Pill Bar (LiveKit Swift Style)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(theme.cornerRadius))
                    .background(theme.surfaceCard)
                    .border(1.dp, theme.border, RoundedCornerShape(theme.cornerRadius))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    placeholder = {
                        Text(
                            text = "Tell your phone what to do…",
                            fontFamily = fontFamily,
                            style = MaterialTheme.typography.bodyMedium,
                            color = theme.textMuted
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("custom_prompt_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = theme.textPrimary,
                        unfocusedTextColor = theme.textPrimary,
                        cursorColor = theme.primary
                    ),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (textInput.isNotBlank()) {
                                keyboardController?.hide()
                                orchestrator.submitPrompt(textInput)
                            }
                        }
                    )
                )

                if (textInput.isNotBlank()) {
                    IconButton(
                        onClick = {
                            keyboardController?.hide()
                            orchestrator.submitPrompt(textInput)
                        },
                        modifier = Modifier.testTag("send_prompt_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Execute Command",
                            tint = theme.primary
                        )
                    }
                }

                // Voice Mic FAB / Stop button
                FloatingActionButton(
                    onClick = onMicClicked,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("pulse_mic_fab"),
                    containerColor = if (state == PulseState.LISTENING) theme.primary else theme.surface,
                    contentColor = if (state == PulseState.LISTENING) (if (theme.isDark) Color.Black else Color.White) else theme.primary,
                    shape = CircleShape
                ) {
                    Icon(
                        imageVector = when (state) {
                            PulseState.LISTENING -> Icons.Default.Mic
                            PulseState.EXECUTING -> Icons.Default.Stop
                            else -> Icons.Default.Mic
                        },
                        contentDescription = "Voice Activation",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(28.dp))
        }
    }

    if (showSettingsDialog) {
        PulseSettingsDialog(
            selectedTheme = currentTheme,
            onThemeChanged = onThemeChanged,
            isStrictMode = isStrictMode,
            onStrictModeChanged = {
                isStrictMode = it
                orchestrator.firewall.strictMode = it
            },
            isDefaultAssistant = isDefaultAssistant,
            onSetDefaultAssistant = {
                val intent = roleManager.createSetDefaultAssistantIntent()
                context.startActivity(intent)
                isDefaultAssistant = roleManager.isDefaultAssistant()
            },
            selectedVoice = selectedVoice,
            onVoiceSelected = { liveSpeechEngine?.setVoice(it) },
            continuousDialogue = continuousDialogue,
            onContinuousDialogueChanged = { orchestrator.setContinuousDialogue(it) },
            onDismiss = { showSettingsDialog = false }
        )
    }
}

