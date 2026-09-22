package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.agent.AgentOrchestrator
import com.example.agent.PulseState
import com.example.mobilerun.StepState
import com.example.speech.GeminiLiveSpeechEngine
import com.example.ui.theme.AuroraVoice
import com.example.ui.theme.Cream
import com.example.ui.theme.CreamMuted
import com.example.ui.theme.InkBorder
import com.example.ui.theme.InkRaised
import com.example.ui.theme.InkSurface
import com.example.ui.theme.SignalCaution
import com.example.ui.theme.SignalDanger
import com.example.ui.theme.SignalSafe
import com.example.ui.theme.SignalSky
import com.example.ui.theme.auroraLabel
import kotlinx.coroutines.delay

/**
 * Floating assistant overlay that hovers a small glowing Aurora Orb over the user's
 * current screen when triggered via the hardware lock key / system assist gesture.
 *
 * Runs hands-free tasks entirely in the background, reports truthful facts or actions,
 * and dismisses cleanly.
 */
@Composable
fun AssistOverlay(
    orchestrator: AgentOrchestrator,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onDismiss() }

    val state by orchestrator.state.collectAsState()
    val statusMessage by orchestrator.statusMessage.collectAsState()
    val confirmationPrompt by orchestrator.confirmationPrompt.collectAsState()
    val audioLevel by orchestrator.speechEngine.audioLevel.collectAsState()
    val transcript by orchestrator.speechEngine.transcript.collectAsState()
    val partialTranscript by orchestrator.speechEngine.partialTranscript.collectAsState()
    val executionSteps by orchestrator.executionEngine.currentSteps.collectAsState()

    val liveSpeechEngine = orchestrator.speechEngine as? GeminiLiveSpeechEngine
    val isModelSpeaking = liveSpeechEngine?.liveClient?.isModelSpeaking?.collectAsState()?.value
        ?: liveSpeechEngine?.isSpeaking?.collectAsState()?.value
        ?: false

    val voice = if (isModelSpeaking) AuroraVoice.MODEL else AuroraVoice.USER
    val completedSteps = executionSteps.count { it.state == StepState.COMPLETED }
    val stepProgress = if (executionSteps.isEmpty()) 0f
    else completedSteps.toFloat() / executionSteps.size

    // Auto-dismiss once execution finishes and voice readout completes
    LaunchedEffect(state) {
        when (state) {
            PulseState.SUCCESS, PulseState.ERROR -> {
                delay(3000)
                onDismiss()
            }
            PulseState.IDLE -> {
                // If idle for more than 7 seconds, dismiss overlay
                delay(7000)
                onDismiss()
            }
            else -> Unit
        }
    }

    // Outer full-screen dismiss scrim
    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (state == PulseState.LISTENING) {
                    orchestrator.speechEngine.stopListening()
                }
                onDismiss()
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        // Floating bottom capsule hovering above navigation bar
        AnimatedVisibility(
            visible = true,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 }
        ) {
            Box(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = 28.dp, start = 16.dp, end = 16.dp)
                    .widthIn(max = 440.dp)
                    .fillMaxWidth()
                    .shadow(
                        elevation = 20.dp,
                        shape = RoundedCornerShape(32.dp),
                        ambientColor = Color.Black.copy(alpha = 0.6f),
                        spotColor = Color.Black.copy(alpha = 0.6f)
                    )
                    .clip(RoundedCornerShape(32.dp))
                    .background(Color(0xF414161F))
                    .border(1.dp, InkBorder.copy(alpha = 0.9f), RoundedCornerShape(32.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        // Absorb clicks on the capsule itself so it doesn't dismiss
                    }
                    .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 10.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Small Hero Aurora Orb
                        Box(
                            modifier = Modifier
                                .clickable {
                                    if (state == PulseState.LISTENING) {
                                        orchestrator.speechEngine.stopListening()
                                    } else if (state == PulseState.EXECUTING) {
                                        orchestrator.stopCurrentTask()
                                    } else {
                                        orchestrator.startListening()
                                    }
                                }
                        ) {
                            AuroraOrb(
                                state = state,
                                audioLevel = audioLevel,
                                voice = voice,
                                diameter = 56.dp,
                                stepProgress = stepProgress
                            )
                        }

                        Spacer(Modifier.width(12.dp))

                        // Text caption & status
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 2.dp)
                        ) {
                            // Micro Status Header
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val (dotColor, stateLabel) = when (state) {
                                    PulseState.IDLE -> SignalSky to "READY"
                                    PulseState.LISTENING -> SignalCaution to "LISTENING"
                                    PulseState.THINKING -> SignalLilacColor to "PROCESSING"
                                    PulseState.EXECUTING -> SignalCaution to "RUNNING PLAN"
                                    PulseState.CONFIRMATION_REQUIRED -> SignalDanger to "NEEDS REVIEW"
                                    PulseState.SUCCESS -> SignalSafe to "COMPLETED"
                                    PulseState.ERROR -> SignalDanger to "ATTENTION"
                                }

                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stateLabel,
                                    style = auroraLabel(8),
                                    color = CreamMuted
                                )
                            }

                            Spacer(Modifier.height(3.dp))

                            // Main Caption Line
                            val displayText = when (state) {
                                PulseState.LISTENING -> {
                                    when {
                                        partialTranscript.isNotBlank() -> partialTranscript
                                        transcript.isNotBlank() -> transcript
                                        else -> "Listening for command…"
                                    }
                                }
                                PulseState.THINKING -> "Thinking…"
                                PulseState.EXECUTING -> {
                                    statusMessage.ifBlank { "Executing task in background…" }
                                }
                                PulseState.SUCCESS -> {
                                    statusMessage.ifBlank { "Done" }
                                }
                                PulseState.ERROR -> {
                                    statusMessage.ifBlank { "Could not complete action" }
                                }
                                PulseState.CONFIRMATION_REQUIRED -> {
                                    confirmationPrompt?.description ?: "Action confirmation requested"
                                }
                                PulseState.IDLE -> "Pulse ready. Tap orb to speak."
                            }

                            Text(
                                text = displayText,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Normal,
                                color = Cream,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                lineHeight = 17.sp,
                                modifier = Modifier.testTag("pulse_assist_overlay_text")
                            )
                        }

                        Spacer(Modifier.width(8.dp))

                        // Close pill button
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(InkSurface)
                                .border(1.dp, InkBorder, CircleShape)
                                .clickable {
                                    if (state == PulseState.LISTENING) {
                                        orchestrator.speechEngine.stopListening()
                                    }
                                    onDismiss()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close",
                                tint = CreamMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    // Optional Action Confirmation Buttons when intercepted by Firewall
                    if (state == PulseState.CONFIRMATION_REQUIRED) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(InkSurface)
                                    .border(1.dp, InkBorder, RoundedCornerShape(8.dp))
                                    .clickable { orchestrator.cancelAction() }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "CANCEL",
                                    style = auroraLabel(8),
                                    color = CreamMuted
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(InkRaised)
                                    .border(1.dp, SignalCaution, RoundedCornerShape(8.dp))
                                    .clickable { orchestrator.confirmAction() }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "CONFIRM",
                                    style = auroraLabel(8),
                                    color = SignalCaution
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val SignalLilacColor = Color(0xFFBE9CD3)
