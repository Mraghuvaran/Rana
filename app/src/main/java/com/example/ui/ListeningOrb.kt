package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.agent.PulseState
import com.example.ui.theme.PulseAmber
import com.example.ui.theme.PulseCoral
import com.example.ui.theme.PulseCyan
import com.example.ui.theme.PulseEmerald
import com.example.ui.theme.PulseVioletGlow
import kotlin.math.cos
import kotlin.math.sin

/**
 * Fundamental states of the Pulse visual listening orb.
 */
enum class OrbVisualState {
    IDLE,
    LISTENING,
    THINKING,
    EXECUTING
}

/**
 * ListeningOrb component displaying audio-reactive and state-driven animations
 * for IDLE, LISTENING, THINKING, and EXECUTING states.
 */
@Composable
fun ListeningOrb(
    state: PulseState,
    audioLevel: Float = 0f,
    modifier: Modifier = Modifier,
    size: Dp = 140.dp,
    onClick: () -> Unit = {}
) {
    val visualState = when (state) {
        PulseState.IDLE -> OrbVisualState.IDLE
        PulseState.LISTENING -> OrbVisualState.LISTENING
        PulseState.THINKING -> OrbVisualState.THINKING
        PulseState.EXECUTING -> OrbVisualState.EXECUTING
        PulseState.CONFIRMATION_REQUIRED -> OrbVisualState.THINKING
        PulseState.SUCCESS -> OrbVisualState.IDLE
        PulseState.ERROR -> OrbVisualState.IDLE
    }

    ListeningOrbVisual(
        state = visualState,
        pulseStateOverride = state,
        audioLevel = audioLevel,
        modifier = modifier,
        size = size,
        onClick = onClick
    )
}

/**
 * Composable overload accepting the direct OrbVisualState (IDLE, LISTENING, THINKING, EXECUTING).
 */
@Composable
fun ListeningOrb(
    visualState: OrbVisualState,
    audioLevel: Float = 0f,
    modifier: Modifier = Modifier,
    size: Dp = 140.dp,
    onClick: () -> Unit = {}
) {
    ListeningOrbVisual(
        state = visualState,
        pulseStateOverride = null,
        audioLevel = audioLevel,
        modifier = modifier,
        size = size,
        onClick = onClick
    )
}

@Composable
private fun ListeningOrbVisual(
    state: OrbVisualState,
    pulseStateOverride: PulseState? = null,
    audioLevel: Float = 0f,
    modifier: Modifier = Modifier,
    size: Dp = 140.dp,
    onClick: () -> Unit = {}
) {
    val infiniteTransition = rememberInfiniteTransition(label = "OrbTransitions")

    // Continuous smooth rotation for Thinking & Executing states
    val rotationAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (state) {
                    OrbVisualState.THINKING -> 1800
                    OrbVisualState.EXECUTING -> 1200
                    OrbVisualState.LISTENING -> 4000
                    OrbVisualState.IDLE -> 8000
                },
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "OrbRotation"
    )

    // Breathing pulse for Idle and ambient presence
    val breathingPulse by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "OrbPulse"
    )

    // Orbit pulsation phase for Thinking state
    val thinkingOrbitPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ThinkingOrbit"
    )

    // Dynamic core color based on state
    val coreColor by animateColorAsState(
        targetValue = when (pulseStateOverride) {
            PulseState.CONFIRMATION_REQUIRED -> PulseAmber
            PulseState.SUCCESS -> PulseEmerald
            PulseState.ERROR -> PulseCoral
            else -> when (state) {
                OrbVisualState.IDLE -> PulseCyan.copy(alpha = 0.85f)
                OrbVisualState.LISTENING -> PulseCyan
                OrbVisualState.THINKING -> PulseVioletGlow
                OrbVisualState.EXECUTING -> PulseEmerald
            }
        },
        animationSpec = tween(350),
        label = "OrbColor"
    )

    val haloColor by animateColorAsState(
        targetValue = when (pulseStateOverride) {
            PulseState.CONFIRMATION_REQUIRED -> PulseAmber.copy(alpha = 0.40f)
            PulseState.SUCCESS -> PulseEmerald.copy(alpha = 0.45f)
            PulseState.ERROR -> PulseCoral.copy(alpha = 0.45f)
            else -> when (state) {
                OrbVisualState.IDLE -> PulseCyan.copy(alpha = 0.15f)
                OrbVisualState.LISTENING -> PulseCyan.copy(alpha = (0.35f + audioLevel * 0.45f).coerceAtMost(0.85f))
                OrbVisualState.THINKING -> PulseVioletGlow.copy(alpha = 0.40f)
                OrbVisualState.EXECUTING -> PulseEmerald.copy(alpha = 0.35f)
            }
        },
        animationSpec = tween(300),
        label = "HaloColor"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .testTag("pulse_listening_orb")
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val baseRadius = this.size.minDimension / 4.4f

            // Dynamic expansion factor depending on the state
            val dynamicScale = when (state) {
                OrbVisualState.IDLE -> breathingPulse
                OrbVisualState.LISTENING -> 1.0f + (audioLevel * 0.45f)
                OrbVisualState.THINKING -> 1.0f + (0.04f * sin(thinkingOrbitPhase))
                OrbVisualState.EXECUTING -> breathingPulse * 1.08f
            }

            val radius = baseRadius * dynamicScale

            // 1. Outermost Ambient Glow Ring
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(haloColor, Color.Transparent),
                    center = center,
                    radius = radius * 2.2f
                ),
                radius = radius * 2.2f,
                center = center
            )

            // 2. State-Specific Animated Kinetic Features
            when (state) {
                OrbVisualState.IDLE -> {
                    // Subtle ambient orbital ring
                    rotate(degrees = rotationAngle, pivot = center) {
                        drawCircle(
                            color = coreColor.copy(alpha = 0.25f),
                            radius = radius * 1.35f,
                            center = center,
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                    }
                }
                OrbVisualState.LISTENING -> {
                    // Audio-reactive expanding shockwave ripples
                    val rippleScale = 1.0f + (audioLevel * 0.55f)
                    drawCircle(
                        color = PulseCyan.copy(alpha = (0.4f * (1f - audioLevel * 0.3f)).coerceIn(0.1f, 0.5f)),
                        radius = radius * 1.4f * rippleScale,
                        center = center,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    rotate(degrees = -rotationAngle, pivot = center) {
                        drawCircle(
                            color = PulseCyan.copy(alpha = 0.45f),
                            radius = radius * 1.25f,
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }
                OrbVisualState.THINKING -> {
                    // High-speed dual rotating counter rings with orbital thinking particles
                    rotate(degrees = rotationAngle, pivot = center) {
                        drawCircle(
                            color = PulseVioletGlow.copy(alpha = 0.55f),
                            radius = radius * 1.4f,
                            center = center,
                            style = Stroke(width = 2.5.dp.toPx())
                        )
                        // Orbiting quantum thinking nodes
                        for (i in 0 until 3) {
                            val angleRad = (i * 2 * Math.PI / 3) + thinkingOrbitPhase
                            val nx = center.x + (radius * 1.4f * cos(angleRad)).toFloat()
                            val ny = center.y + (radius * 1.4f * sin(angleRad)).toFloat()
                            drawCircle(
                                color = Color.White,
                                radius = 3.5.dp.toPx(),
                                center = Offset(nx, ny)
                            )
                        }
                    }
                    rotate(degrees = -rotationAngle * 1.5f, pivot = center) {
                        drawCircle(
                            color = PulseCyan.copy(alpha = 0.35f),
                            radius = radius * 1.6f,
                            center = center,
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                    }
                }
                OrbVisualState.EXECUTING -> {
                    // Fast neon emerald cyber ring indicating active execution
                    rotate(degrees = rotationAngle, pivot = center) {
                        drawCircle(
                            color = coreColor.copy(alpha = 0.7f),
                            radius = radius * 1.45f,
                            center = center,
                            style = Stroke(width = 3.dp.toPx())
                        )
                        // Front runner node
                        val orbitX = center.x + (radius * 1.45f)
                        val orbitY = center.y
                        drawCircle(
                            color = Color.White,
                            radius = 4.5.dp.toPx(),
                            center = Offset(orbitX, orbitY)
                        )
                    }
                    rotate(degrees = -rotationAngle * 0.75f, pivot = center) {
                        drawCircle(
                            color = PulseEmerald.copy(alpha = 0.35f),
                            radius = radius * 1.2f,
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }
            }

            // 3. Inner Radial Energy Body
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White,
                        coreColor,
                        coreColor.copy(alpha = 0.35f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = radius * 1.15f
                ),
                radius = radius * 1.15f,
                center = center
            )

            // 4. Luminous Center Core
            drawCircle(
                color = Color.White,
                radius = radius * 0.38f,
                center = center
            )
        }
    }
}

