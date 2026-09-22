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
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.accessibility.PulseAccessibilityService
import com.example.agent.AgentOrchestrator
import com.example.agent.PulseState
import com.example.assistant.AssistantRoleManager
import com.example.mobilerun.StepState
import com.example.speech.GeminiLiveSpeechEngine
import com.example.speech.GeminiVoice
import com.example.ui.theme.AuroraAmber
import com.example.ui.theme.AuroraCoral
import com.example.ui.theme.AuroraVoice
import com.example.ui.theme.LocalAurora
import com.example.ui.theme.auroraDisplay
import com.example.ui.theme.auroraLabel
import java.util.Calendar

/**
 * The Pulse Aurora single-screen console.
 *
 * Implements the single-screen viewport layout from design/pulse-aurora-design.html.
 * Four states (Idle, Listening, Firewall, Execution), drawn with cream typography,
 * near-black ink surface, and an aurora orb that is the state machine.
 */
@Composable
fun PulseScreen(
    orchestrator: AgentOrchestrator,
    roleManager: AssistantRoleManager,
    autoStartListening: Boolean = false,
    currentTheme: com.example.ui.theme.PulseThemeType = com.example.ui.theme.PulseThemeType.AURORA,
    onThemeChanged: (com.example.ui.theme.PulseThemeType) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val state by orchestrator.state.collectAsState()
    val statusMessage by orchestrator.statusMessage.collectAsState()
    val confirmationPrompt by orchestrator.confirmationPrompt.collectAsState()
    val audioLevel by orchestrator.speechEngine.audioLevel.collectAsState()
    val transcript by orchestrator.speechEngine.transcript.collectAsState()
    val partialTranscript by orchestrator.speechEngine.partialTranscript.collectAsState()
    val executionSteps by orchestrator.executionEngine.currentSteps.collectAsState()
    val continuousDialogue by orchestrator.continuousDialogue.collectAsState()

    val liveSpeechEngine = orchestrator.speechEngine as? GeminiLiveSpeechEngine
    val selectedVoice = liveSpeechEngine?.selectedVoice?.collectAsState()?.value ?: GeminiVoice.PUCK
    val isModelSpeaking = liveSpeechEngine?.liveClient?.isModelSpeaking?.collectAsState()?.value
        ?: liveSpeechEngine?.isSpeaking?.collectAsState()?.value
        ?: false

    var showSettingsDialog by remember { mutableStateOf(false) }
    var textInput by remember { mutableStateOf("") }
    var isDefaultAssistant by remember { mutableStateOf(roleManager.isDefaultAssistant()) }
    var isAccessibilityGranted by remember {
        mutableStateOf(PulseAccessibilityService.isAccessibilityEnabled(context))
    }
    var isMicGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    var isStrictMode by remember { mutableStateOf(orchestrator.firewall.strictMode) }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                isDefaultAssistant = roleManager.isDefaultAssistant()
                isAccessibilityGranted = PulseAccessibilityService.isAccessibilityEnabled(context)
                isMicGranted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val voice = if (isModelSpeaking) AuroraVoice.MODEL else AuroraVoice.USER

    val completedSteps = executionSteps.count { it.state == StepState.COMPLETED }
    val stepProgress = if (executionSteps.isEmpty()) 0f
    else completedSteps.toFloat() / executionSteps.size

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        isMicGranted = granted
        if (granted) orchestrator.startListening()
    }

    LaunchedEffect(Unit) {
        if (autoStartListening) {
            if (isMicGranted) orchestrator.startListening()
            else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val onMicClicked = {
        if (state == PulseState.LISTENING) {
            orchestrator.speechEngine.stopListening()
        } else if (state == PulseState.EXECUTING) {
            orchestrator.stopCurrentTask()
        } else {
            if (isMicGranted) orchestrator.startListening()
            else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(au.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        containerColor = au.canvas
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. TOP CONSOLE HEADER
            ConsoleHeader(
                state = state,
                statusMessage = statusMessage,
                voiceName = selectedVoice.name.lowercase().replaceFirstChar { it.uppercase() },
                completedSteps = completedSteps,
                totalSteps = executionSteps.size,
                onOpenSettings = { showSettingsDialog = true }
            )

            Spacer(Modifier.height(10.dp))

            // 2. ACCESS RAIL (compact 3-button status strip)
            if (state == PulseState.IDLE) {
                AccessRail(
                    isMicGranted = isMicGranted,
                    onRequestMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    isAssistGranted = isDefaultAssistant,
                    onRequestAssist = {
                        context.startActivity(roleManager.createSetDefaultAssistantIntent())
                        isDefaultAssistant = roleManager.isDefaultAssistant()
                    },
                    isA11yGranted = isAccessibilityGranted,
                    onRequestA11y = { PulseAccessibilityService.openAccessibilitySettings(context) }
                )
                Spacer(Modifier.height(10.dp))
            }

            // 3. DYNAMIC CENTER STAGE (adapts cleanly to state)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                when (state) {
                    PulseState.IDLE -> {
                        IdleCenterStage(
                            voice = voice,
                            isStrictMode = isStrictMode,
                            continuousDialogue = continuousDialogue,
                            onSelectPrompt = { prompt ->
                                textInput = prompt
                                orchestrator.submitPrompt(prompt)
                            }
                        )
                    }

                    PulseState.LISTENING -> {
                        ListeningCenterStage(
                            audioLevel = audioLevel,
                            voice = voice,
                            transcript = transcript,
                            partialTranscript = partialTranscript,
                            continuousDialogue = continuousDialogue,
                            onToggleContinuous = { orchestrator.toggleContinuousDialogue() },
                            voiceName = selectedVoice.name.lowercase().replaceFirstChar { it.uppercase() },
                            onVoiceClick = { showSettingsDialog = true },
                            isStrictMode = isStrictMode,
                            onToggleStrictMode = {
                                val next = !isStrictMode
                                isStrictMode = next
                                orchestrator.firewall.strictMode = next
                                com.example.agent.ActionFirewall.saveStrictMode(context, next)
                            }
                        )
                    }

                    PulseState.CONFIRMATION_REQUIRED -> {
                        ConfirmationCenterStage(
                            prompt = confirmationPrompt,
                            voice = voice,
                            onConfirm = { orchestrator.confirmAction() },
                            onCancel = { orchestrator.cancelAction() }
                        )
                    }

                    PulseState.EXECUTING, PulseState.SUCCESS, PulseState.ERROR -> {
                        ExecutionCenterStage(
                            state = state,
                            statusMessage = statusMessage,
                            voice = voice,
                            executionSteps = executionSteps,
                            stepProgress = stepProgress,
                            onStopTask = { orchestrator.stopCurrentTask() }
                        )
                    }

                    else -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            AuroraOrb(
                                state = state,
                                voice = voice,
                                diameter = 110.dp,
                                stepProgress = stepProgress
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = statusMessage,
                                style = auroraDisplay(22),
                                color = au.textPrimary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 4. BOTTOM CONSOLE BAR
            when (state) {
                PulseState.LISTENING -> {
                    TapToStopBar(onStop = { orchestrator.speechEngine.stopListening() })
                }
                PulseState.EXECUTING -> {
                    StopTaskBar(onStop = { orchestrator.stopCurrentTask() })
                }
                else -> {
                    CommandBar(
                        value = textInput,
                        onValueChange = { textInput = it },
                        state = state,
                        onMicClicked = onMicClicked,
                        onSubmit = {
                            if (textInput.isNotBlank()) {
                                keyboardController?.hide()
                                orchestrator.submitPrompt(textInput)
                            }
                        }
                    )
                }
            }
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
                try {
                    com.example.agent.ActionFirewall.saveStrictMode(context, it)
                } catch (_: Exception) { }
            },
            isDefaultAssistant = isDefaultAssistant,
            onSetDefaultAssistant = {
                context.startActivity(roleManager.createSetDefaultAssistantIntent())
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

/** Header row: Editorial serif title + Pill status + Settings */
@Composable
private fun ConsoleHeader(
    state: PulseState,
    statusMessage: String,
    voiceName: String,
    completedSteps: Int,
    totalSteps: Int,
    onOpenSettings: () -> Unit
) {
    val au = LocalAurora.current

    val (headerTitle, headerSub) = when (state) {
        PulseState.IDLE -> "Pulse" to "Autonomous phone operator"
        PulseState.LISTENING -> "Listening" to "Voice · $voiceName"
        PulseState.CONFIRMATION_REQUIRED -> "Authorisation" to "Action requires review"
        PulseState.EXECUTING -> (statusMessage.ifBlank { "Running plan" }) to "Step ${completedSteps + 1} of ${totalSteps.coerceAtLeast(1)}"
        PulseState.SUCCESS -> "Completed" to statusMessage
        PulseState.ERROR -> "Attention" to statusMessage
        PulseState.THINKING -> "Planning" to "Computing execution plan…"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = headerTitle,
                style = auroraDisplay(22),
                color = au.textPrimary,
                lineHeight = 26.sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = headerSub,
                fontSize = 11.5.sp,
                color = au.textMuted
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            StatePill(state)
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(au.surface)
                    .border(1.dp, au.border, CircleShape)
                    .clickable { onOpenSettings() }
                    .testTag("open_settings_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings",
                    tint = au.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/** Status pill with glowing LED indicator */
@Composable
private fun StatePill(state: PulseState) {
    val au = LocalAurora.current
    val (dotColor, text) = when (state) {
        PulseState.IDLE -> au.sky to "READY"
        PulseState.LISTENING -> au.caution to "LIVE"
        PulseState.THINKING -> au.caution to "THINK"
        PulseState.EXECUTING -> au.caution to "RUNNING"
        PulseState.CONFIRMATION_REQUIRED -> au.danger to "GATE"
        PulseState.SUCCESS -> au.safe to "DONE"
        PulseState.ERROR -> au.danger to "ATTENTION"
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(100.dp))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(100.dp))
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(6.dp))
        Text(text = text, style = auroraLabel(8), color = au.textSecondary)
    }
}

/** Access Rail: Minimal status indicator when granted, warning pills when missing */
@Composable
private fun AccessRail(
    isMicGranted: Boolean,
    onRequestMic: () -> Unit,
    isAssistGranted: Boolean,
    onRequestAssist: () -> Unit,
    isA11yGranted: Boolean,
    onRequestA11y: () -> Unit
) {
    val au = LocalAurora.current
    val allGranted = isMicGranted && isAssistGranted && isA11yGranted

    if (allGranted) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(100.dp))
                .background(au.surface.copy(alpha = 0.5f))
                .border(1.dp, au.border.copy(alpha = 0.5f), RoundedCornerShape(100.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(au.safe)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = "ALL CONTROLS ACTIVE · MIC, ASSIST & A11Y READY",
                style = auroraLabel(8),
                color = au.textMuted
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!isMicGranted) {
                AccessCell(
                    label = "GRANT MIC",
                    dotColor = au.caution,
                    onClick = onRequestMic,
                    modifier = Modifier.weight(1f)
                )
            }
            if (!isAssistGranted) {
                AccessCell(
                    label = "SET ASSISTANT",
                    dotColor = au.caution,
                    onClick = onRequestAssist,
                    modifier = Modifier.weight(1f)
                )
            }
            if (!isA11yGranted) {
                AccessCell(
                    label = "ENABLE A11Y",
                    dotColor = au.caution,
                    onClick = onRequestA11y,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun AccessCell(
    label: String,
    dotColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(100.dp))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(100.dp))
            .clickable { onClick() }
            .padding(vertical = 7.dp, horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(6.dp))
        Text(text = label, style = auroraLabel(8), color = au.textSecondary)
    }
}

/** Center Stage when IDLE: Hero Orb with breathing room + Sleek Suggestions */
@Composable
private fun IdleCenterStage(
    voice: AuroraVoice,
    isStrictMode: Boolean,
    continuousDialogue: Boolean,
    onSelectPrompt: (String) -> Unit
) {
    val au = LocalAurora.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(16.dp))
        AuroraOrb(
            state = PulseState.IDLE,
            voice = voice,
            diameter = 136.dp
        )
        Spacer(Modifier.height(18.dp))
        Text(
            text = "Tap to speak, or hold side key",
            fontSize = 14.sp,
            color = au.textPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "${if (isStrictMode) "Strict mode" else "Smart firewall"} · ${if (continuousDialogue) "Continuous talk" else "Single turn"}",
            style = auroraLabel(8),
            color = au.textMuted,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        DemoTaskPresets(onSelectPrompt = onSelectPrompt)
    }
}

/** Center Stage when LISTENING: 152dp Orb with RMS lobes + clean live caption + quick chips */
@Composable
private fun ListeningCenterStage(
    audioLevel: Float,
    voice: AuroraVoice,
    transcript: String,
    partialTranscript: String,
    continuousDialogue: Boolean,
    onToggleContinuous: () -> Unit,
    voiceName: String,
    onVoiceClick: () -> Unit,
    isStrictMode: Boolean,
    onToggleStrictMode: () -> Unit
) {
    val au = LocalAurora.current
    val activeText = when {
        partialTranscript.isNotBlank() -> partialTranscript
        transcript.isNotBlank() -> transcript
        else -> "Listening for command…"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(8.dp))
        AuroraOrb(
            state = PulseState.LISTENING,
            audioLevel = audioLevel,
            voice = voice,
            diameter = 152.dp
        )
        Spacer(Modifier.height(18.dp))
        Text(
            text = "“$activeText”",
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = au.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .testTag("pulse_transcript_text")
        )
        Spacer(Modifier.height(18.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                text = if (continuousDialogue) "TALK BACK ON" else "TALK BACK OFF",
                isActive = continuousDialogue,
                onClick = onToggleContinuous
            )
            FilterChip(
                text = voiceName.uppercase(),
                isActive = true,
                onClick = onVoiceClick
            )
            FilterChip(
                text = if (isStrictMode) "STRICT" else "SMART",
                isActive = isStrictMode,
                onClick = onToggleStrictMode
            )
        }
    }
}

/** Center Stage when CONFIRMATION_REQUIRED: Manifest + Compact Orb + Cancel/Confirm chips */
@Composable
private fun ConfirmationCenterStage(
    prompt: com.example.agent.ConfirmationPrompt?,
    voice: AuroraVoice,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val au = LocalAurora.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (prompt != null) {
            ConfirmationSheet(
                prompt = prompt,
                onConfirm = onConfirm,
                onCancel = onCancel
            )
        }
        Spacer(Modifier.height(10.dp))
        AuroraOrb(
            state = PulseState.CONFIRMATION_REQUIRED,
            voice = voice,
            diameter = 74.dp
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "“This action requires review. Say confirm or hold to authorise.”",
            fontSize = 11.5.sp,
            color = au.textMuted,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(text = "SAY “CANCEL”", isActive = false, onClick = onCancel)
            FilterChip(text = "SAY “CONFIRM”", isActive = true, onClick = onConfirm)
        }
    }
}

/** Center Stage when EXECUTING / SUCCESS / ERROR: Festival Lineup Schedule */
@Composable
private fun ExecutionCenterStage(
    state: PulseState,
    statusMessage: String,
    voice: AuroraVoice,
    executionSteps: List<com.example.mobilerun.ExecutionStep>,
    stepProgress: Float,
    onStopTask: () -> Unit
) {
    val au = LocalAurora.current
    if (executionSteps.isNotEmpty()) {
        ExecutionTimeline(
            steps = executionSteps,
            onStopTask = onStopTask
        )
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AuroraOrb(
                state = state,
                voice = voice,
                diameter = 110.dp,
                stepProgress = stepProgress
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = statusMessage,
                style = auroraDisplay(20),
                color = au.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("pulse_status_text")
            )
        }
    }
}

/** Filter / Action Chip styled per design spec */
@Composable
private fun FilterChip(
    text: String,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val au = LocalAurora.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isActive) au.raised else au.surface)
            .border(1.dp, if (isActive) au.sky else au.border, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            style = auroraLabel(8),
            color = if (isActive) au.sky else au.textSecondary
        )
    }
}

/** Tap to Stop Console button */
@Composable
private fun TapToStopBar(onStop: () -> Unit) {
    val au = LocalAurora.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(12.dp))
            .clickable { onStop() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "TAP TO STOP",
            style = auroraLabel(9),
            color = au.textSecondary,
            letterSpacing = 0.16.sp
        )
    }
}

/** Stop Task Console button */
@Composable
private fun StopTaskBar(onStop: () -> Unit) {
    val au = LocalAurora.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(au.surface)
            .border(1.dp, au.danger.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .clickable { onStop() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "STOP TASK",
            style = auroraLabel(9),
            color = au.danger,
            letterSpacing = 0.16.sp
        )
    }
}

/** Command Bar: Input field + Send + Gradient mic FAB */
@Composable
private fun CommandBar(
    value: String,
    onValueChange: (String) -> Unit,
    state: PulseState,
    onMicClicked: () -> Unit,
    onSubmit: () -> Unit
) {
    val au = LocalAurora.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(28.dp))
            .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = {
                Text(
                    text = "Ask anything or type a command…",
                    fontSize = 13.sp,
                    color = au.textMuted
                )
            },
            modifier = Modifier
                .weight(1f)
                .testTag("custom_prompt_input"),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                focusedTextColor = au.textPrimary,
                unfocusedTextColor = au.textPrimary,
                cursorColor = au.caution
            ),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSubmit() })
        )

        if (value.isNotBlank()) {
            IconButton(
                onClick = onSubmit,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("send_prompt_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Execute command",
                    tint = au.textPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
        }

        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(AuroraAmber, AuroraCoral)))
                .clickable { onMicClicked() }
                .testTag("pulse_mic_fab"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = when (state) {
                    PulseState.EXECUTING -> Icons.Default.Stop
                    else -> Icons.Default.Mic
                },
                contentDescription = "Voice activation",
                tint = Color(0xFF14171E),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
