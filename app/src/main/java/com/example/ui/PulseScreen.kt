package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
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
import com.example.ui.theme.AuroraVoice
import com.example.ui.theme.LocalAurora
import com.example.ui.theme.auroraDisplay
import com.example.ui.theme.auroraLabel

/**
 * The Pulse Aurora console.
 *
 * One dark canvas, cream type, and a single saturated object — the orb — which *is*
 * the state machine. Everything else is telemetry: mono, uppercase, quiet.
 *
 * No model identity appears anywhere on this surface. The product describes what it
 * can do, never which model is doing it.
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
    val isLiveVoiceActive = liveSpeechEngine?.isLiveGeminiVoiceActive?.collectAsState()?.value ?: false
    val isModelSpeaking = liveSpeechEngine?.liveClient?.isModelSpeaking?.collectAsState()?.value
        ?: liveSpeechEngine?.isSpeaking?.collectAsState()?.value
        ?: false

    var showSettingsDialog by remember { mutableStateOf(false) }
    var textInput by remember { mutableStateOf("") }
    var isDefaultAssistant by remember { mutableStateOf(roleManager.isDefaultAssistant()) }
    var isAccessibilityGranted by remember {
        mutableStateOf(PulseAccessibilityService.isAccessibilityEnabled(context))
    }
    var isStrictMode by remember { mutableStateOf(orchestrator.firewall.strictMode) }

    // Both grants are handed out by system Settings on another screen. Reading them once
    // at composition meant coming back from that screen still showed "Finish setup" forever.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                isDefaultAssistant = roleManager.isDefaultAssistant()
                isAccessibilityGranted = PulseAccessibilityService.isAccessibilityEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Warm when you speak, cool when Pulse speaks — the two-voice axis of the orb.
    val voice = if (isModelSpeaking) AuroraVoice.MODEL else AuroraVoice.USER

    val completedSteps = executionSteps.count { it.state == StepState.COMPLETED }
    val stepProgress = if (executionSteps.isEmpty()) 0f
    else completedSteps.toFloat() / executionSteps.size

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) orchestrator.startListening()
    }

    LaunchedEffect(Unit) {
        if (autoStartListening) {
            val hasMic = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMic) orchestrator.startListening()
            else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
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
            if (hasMic) orchestrator.startListening()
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
                .padding(horizontal = 22.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(10.dp))
            ConsoleHeader(
                state = state,
                onOpenSettings = { showSettingsDialog = true }
            )

            Spacer(Modifier.height(22.dp))

            AuroraOrb(
                state = state,
                audioLevel = audioLevel,
                voice = voice,
                diameter = 236.dp,
                stepProgress = stepProgress
            )

            Spacer(Modifier.height(20.dp))

            // The agent speaking to you — serif, so it reads as a voice rather than a readout.
            Text(
                text = statusMessage,
                style = auroraDisplay(27),
                color = au.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("pulse_status_text")
            )

            val activeTranscript = when {
                partialTranscript.isNotBlank() -> partialTranscript
                transcript.isNotBlank() -> transcript
                else -> null
            }
            if (activeTranscript != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "“$activeTranscript”",
                    style = androidx.compose.ui.text.TextStyle(
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = au.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("pulse_transcript_text")
                )
            } else if (state == PulseState.IDLE) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Hold your power button, or tap the orb and speak.",
                    style = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
                    color = au.textMuted,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(22.dp))

            CapabilityStrip(
                isLiveVoiceActive = isLiveVoiceActive,
                voiceDescription = selectedVoice.description,
                continuousDialogue = continuousDialogue,
                onToggleContinuous = { orchestrator.toggleContinuousDialogue() },
                onOpenSettings = { showSettingsDialog = true }
            )

            Spacer(Modifier.height(12.dp))

            SetupAssistantCard(
                isDefaultAssistant = isDefaultAssistant,
                onSetDefaultAssistant = {
                    context.startActivity(roleManager.createSetDefaultAssistantIntent())
                    isDefaultAssistant = roleManager.isDefaultAssistant()
                },
                onOpenSettings = {
                    context.startActivity(roleManager.createDeviceSettingsIntent())
                },
                isAccessibilityActive = isAccessibilityGranted,
                onOpenAccessibilitySettings = {
                    PulseAccessibilityService.openAccessibilitySettings(context)
                }
            )

            AnimatedVisibility(
                visible = state == PulseState.CONFIRMATION_REQUIRED && confirmationPrompt != null,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(120))
            ) {
                Column {
                    Spacer(Modifier.height(14.dp))
                    confirmationPrompt?.let { prompt ->
                        ConfirmationSheet(
                            prompt = prompt,
                            onConfirm = { orchestrator.confirmAction() },
                            onCancel = { orchestrator.cancelAction() }
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = (state == PulseState.EXECUTING || state == PulseState.SUCCESS ||
                        state == PulseState.ERROR || state == PulseState.CONFIRMATION_REQUIRED) &&
                        executionSteps.isNotEmpty(),
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(120))
            ) {
                Column {
                    Spacer(Modifier.height(14.dp))
                    ExecutionTimeline(
                        steps = executionSteps,
                        onStopTask = { orchestrator.stopCurrentTask() }
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            DemoTaskPresets(
                onSelectPrompt = { prompt ->
                    textInput = prompt
                    orchestrator.submitPrompt(prompt)
                }
            )

            Spacer(Modifier.height(18.dp))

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

            Spacer(Modifier.height(30.dp))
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

/** Identity, state, and settings. Deliberately sparse. */
@Composable
private fun ConsoleHeader(
    state: PulseState,
    onOpenSettings: () -> Unit
) {
    val au = LocalAurora.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = "Pulse",
                style = auroraDisplay(30),
                color = au.textPrimary
            )
            Text(
                text = "ANDROID AGENT",
                style = auroraLabel(9),
                color = au.textMuted
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            StatePill(state)
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(38.dp)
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
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

/** Mono, uppercase, with a signal dot. The state word is machine reporting. */
@Composable
private fun StatePill(state: PulseState) {
    val au = LocalAurora.current
    val signal = when (state) {
        PulseState.IDLE -> au.textMuted
        PulseState.LISTENING -> au.caution
        PulseState.THINKING -> au.textSecondary
        PulseState.EXECUTING -> au.safe
        PulseState.CONFIRMATION_REQUIRED -> au.caution
        PulseState.SUCCESS -> au.safe
        PulseState.ERROR -> au.danger
    }
    val word = when (state) {
        PulseState.IDLE -> "READY"
        PulseState.LISTENING -> "LISTENING"
        PulseState.THINKING -> "THINKING"
        PulseState.EXECUTING -> "RUNNING"
        PulseState.CONFIRMATION_REQUIRED -> "REVIEW"
        PulseState.SUCCESS -> "DONE"
        PulseState.ERROR -> "ATTENTION"
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(50))
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(signal)
        )
        Spacer(Modifier.width(7.dp))
        Text(text = word, style = auroraLabel(9), color = au.textPrimary)
    }
}

/**
 * Capability, never model identity.
 *
 * The voice is described by what it sounds like rather than by its internal name, and
 * the engine line reports availability rather than a vendor model string.
 */
@Composable
private fun CapabilityStrip(
    isLiveVoiceActive: Boolean,
    voiceDescription: String,
    continuousDialogue: Boolean,
    onToggleContinuous: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val au = LocalAurora.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onOpenSettings() }
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (isLiveVoiceActive) au.safe else au.textMuted)
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = "LIVE VOICE · ${voiceDescription.uppercase()}",
                style = auroraLabel(9),
                color = if (isLiveVoiceActive) au.textSecondary else au.textMuted
            )
        }

        val toggleAlpha by animateFloatAsState(
            targetValue = if (continuousDialogue) 1f else 0.55f,
            animationSpec = tween(200),
            label = "handsFree"
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(if (continuousDialogue) au.raised else Color.Transparent)
                .clickable { onToggleContinuous() }
                .padding(horizontal = 9.dp, vertical = 4.dp)
        ) {
            Text(
                text = if (continuousDialogue) "HANDS-FREE ON" else "HANDS-FREE OFF",
                style = auroraLabel(9),
                color = if (continuousDialogue) au.textPrimary else au.textMuted,
                modifier = Modifier.alpha(toggleAlpha)
            )
        }
    }
}

/** The one place you type. Reads as a slab, not a form field. */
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
            .clip(RoundedCornerShape(18.dp))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(18.dp))
            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = {
                Text(
                    text = "Tell your phone what to do…",
                    fontSize = 13.5.sp,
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
                modifier = Modifier.testTag("send_prompt_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Execute command",
                    tint = au.textPrimary
                )
            }
        }

        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (state == PulseState.LISTENING) au.caution else au.raised)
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
                tint = if (state == PulseState.LISTENING) Color.Black else au.textPrimary,
                modifier = Modifier.size(21.dp)
            )
        }
    }
}
