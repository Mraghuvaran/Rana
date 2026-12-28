package com.example.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import com.example.agent.PulseState
import com.example.ui.theme.AuroraVoice
import com.example.ui.theme.LocalAurora
import com.example.ui.theme.halftoneShaderBrush
import com.example.ui.theme.rememberReduceMotion

/**
 * The ambient field behind the console.
 *
 * The background used to be a flat fill, which threw away the two things the theme already knows:
 * which state the agent is in and whose voice is on the line. Here the aurora stops tint two soft
 * blooms, so the page itself reports state in peripheral vision while the pill reports it in words.
 *
 * Blooms drift slowly and stop entirely under reduced motion — a still frame is a valid reading of
 * this component, unlike the orb, whose animation carries state.
 */
@Composable
fun AuroraField(
    state: PulseState,
    voice: AuroraVoice,
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current
    val stops = auroraStopsFor(state, voice)

    // The drift is created inside the branch that draws it. Freezing the *value* to 0 would still
    // leave Compose running an infinite transition forever, waking the frame clock on a screen that
    // asked for no motion at all.
    if (rememberReduceMotion()) {
        AuroraFieldCanvas(stops = stops, travel = 0f, modifier = modifier)
    } else {
        val transition = rememberInfiniteTransition(label = "backdrop")
        val drift by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Reverse),
            label = "backdrop-drift"
        )
        AuroraFieldCanvas(stops = stops, travel = drift, modifier = modifier)
    }
}

@Composable
private fun AuroraFieldCanvas(
    stops: List<Color>,
    travel: Float,
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current
    Canvas(modifier = modifier) {
        val warm = stops.first()
        val cool = stops.last()
        // Warm bloom anchored off the top edge, cool bloom off the bottom: the page has a light source.
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(warm.copy(alpha = 0.26f), au.canvas.copy(alpha = 0f)),
                center = Offset(size.width * (0.72f + 0.10f * travel), -size.height * 0.06f),
                radius = size.height * 0.62f,
                tileMode = TileMode.Clamp
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(cool.copy(alpha = 0.22f), au.canvas.copy(alpha = 0f)),
                center = Offset(size.width * (0.16f - 0.10f * travel), size.height * 1.04f),
                radius = size.height * 0.58f,
                tileMode = TileMode.Clamp
            )
        )
        // The theme's halftone, laid over the whole field at print density so it never competes.
        drawRect(brush = halftoneShaderBrush(8f, au.textMuted, 0.05f))
    }
}
