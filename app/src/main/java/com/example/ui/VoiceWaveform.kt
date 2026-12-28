package com.example.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.example.ui.theme.rememberReduceMotion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * The voice ribbon: a live amplitude strip showing whether Pulse is hearing the user or the model,
 * in the same warm/cool colour language as the orb.
 *
 * `audioLevel` already drove the orb's breathing, which meant the one thing the microphone reports
 * was only visible on a decorative circle. The ribbon puts it on the axis where the ear actually
 * is. Amplitude is *not* smoothed — a level that lagged its own sample would be a fiction — only
 * the travelling phase that gives idle silence a little life, and even that stops when reduced
 * motion is on or the ribbon is inactive.
 */
@Composable
fun VoiceWaveform(
    level: Float,
    stops: List<Color>,
    active: Boolean,
    modifier: Modifier = Modifier,
    bars: Int = 25
) {
    val reduceMotion = rememberReduceMotion()
    val phase = rememberWavePhase(animated = active && !reduceMotion)

    // Static per-bar weight, so the strip reads as a voice print rather than a uniform pulse.
    val weights = remember(bars) { FloatArray(bars) { i -> 0.45f + 0.55f * abs(sin(i * 2.4f)) } }

    val loud = level.coerceIn(0f, 1f)
    val brush = Brush.verticalGradient(stops)
    Canvas(modifier = modifier.fillMaxSize()) {
        val gap = 3.dp.toPx()
        val barWidth = ((size.width - gap * (bars - 1)) / bars).coerceAtLeast(1f)
        val midY = size.height / 2f
        val maxHalf = size.height / 2f
        val flat = 1.5.dp.toPx()
        for (i in 0 until bars) {
            val centreX = i * (barWidth + gap) + barWidth / 2f
            val travelling = if (!active || reduceMotion) 0.5f else 0.5f + 0.5f * sin(phase + i * 0.55f)
            // Inactive: a flat hairline row. Active: amplitude alone decides the height.
            val halfHeight = if (!active) flat
            else lerp(flat, maxHalf, (loud * weights[i] * 1.6f + 0.06f * travelling).coerceIn(0f, 1f))
            drawRoundRect(
                brush = brush,
                topLeft = androidx.compose.ui.geometry.Offset(centreX - barWidth / 2f, midY - halfHeight),
                size = androidx.compose.ui.geometry.Size(barWidth, halfHeight * 2f),
                cornerRadius = CornerRadius(barWidth / 2f),
                alpha = if (active) 1f else 0.5f
            )
        }
    }
}

/**
 * The travelling phase, or a still 0.5 when the ribbon should not move.
 *
 * The transition is built inside the branch that animates rather than being created and then pinned
 * to a constant: an infinite transition that is composed but ignored still ticks every frame, so a
 * silent microphone and a reduced-motion setting would both keep the screen redrawing forever.
 */
@Composable
private fun rememberWavePhase(animated: Boolean): Float {
    if (!animated) return 0.5f
    val transition = rememberInfiniteTransition(label = "waveform")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "wave-phase"
    )
    return phase
}
