package com.example.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.agent.PulseState
import com.example.ui.theme.AuroraAmber
import com.example.ui.theme.AuroraCoral
import com.example.ui.theme.AuroraIndigo
import com.example.ui.theme.AuroraLime
import com.example.ui.theme.AuroraMauve
import com.example.ui.theme.AuroraOrange
import com.example.ui.theme.AuroraPlum
import com.example.ui.theme.AuroraTerracotta
import com.example.ui.theme.AuroraViolet
import com.example.ui.theme.AuroraVoice
import com.example.ui.theme.Ink
import com.example.ui.theme.SignalCaution
import com.example.ui.theme.SignalDanger
import com.example.ui.theme.SignalLilac
import com.example.ui.theme.SignalMagenta
import com.example.ui.theme.SignalSafe
import com.example.ui.theme.SignalSky
import com.example.ui.theme.halftoneShaderBrush
import com.example.ui.theme.rememberReduceMotion
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The aurora orb — the hero of Pulse Aurora, and the product's state machine made
 * visible. Gradient, scale and motion encode [PulseState] so a glance across the room
 * is enough to read what the agent is doing.
 *
 * Two independent axes drive it:
 *  - [PulseState] picks the gradient family.
 *  - [voice] splits warm (you speaking) from cool (Pulse speaking), mirroring the
 *    `isRecording` / `isModelSpeaking` flows on the live client.
 *
 * Risk states never bounce. Playfulness belongs to success; the firewall must feel
 * like paperwork.
 */
@Composable
fun AuroraOrb(
    state: PulseState,
    audioLevel: Float = 0f,
    voice: AuroraVoice = AuroraVoice.USER,
    diameter: Dp = 220.dp,
    stepProgress: Float = 0f,
    modifier: Modifier = Modifier,
    stepCount: Int = 0
) {
    val reduceMotion = rememberReduceMotion()
    val infinite = rememberInfiniteTransition(label = "AuroraOrb")

    val executing = state == PulseState.EXECUTING
    val gated = state == PulseState.CONFIRMATION_REQUIRED
    val breathing = !reduceMotion &&
        (state == PulseState.IDLE || state == PulseState.LISTENING)

    // Slow orbital drift of the gradient blobs. Gated the same way the breath and the ring spin are:
    // only the states where the orb is meant to look alive drift, and a transition that is composed
    // but ignored would still redraw the orb on every frame. The gate stays still on purpose —
    // authorising an irreversible action should look like paperwork, not like a screensaver.
    val drifting = !reduceMotion &&
        (state == PulseState.IDLE || state == PulseState.LISTENING || executing)
    val phase = if (drifting) infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(18000, easing = LinearEasing)),
        label = "phase"
    ).value else 0f

    // Idle breath, 6s sine. Only the two states that mean "alive at rest" need it; on the others
    // it added a permanent redraw and up to 1.5% size wobble around a fixed state scale.
    val breath = if (breathing) infinite.animateFloat(
        initialValue = 0.985f,
        targetValue = 1.015f,
        animationSpec = infiniteRepeatable(
            animation = tween(6000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath"
    ).value else 1f

    // Segmented ring rotation — only drawn while executing, so only animated while executing.
    val spin = if (executing && !reduceMotion) infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(24000, easing = LinearEasing)),
        label = "spin"
    ).value else 0f

    // Warning pulse for the firewall gate.
    //
    // When the system asks for no motion this MUST be 1f, not the animation's start value: the
    // transition used to run unconditionally, so with animator_duration_scale=0 the gate orb was
    // frozen at its smallest scale and stayed that way for the rest of the session.
    val gate = if (gated && !reduceMotion) infinite.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "gate"
    ).value else 1f

    // Live meter: spring-smoothed, except when motion is off, where the sample is shown as-is.
    val level = if (reduceMotion) audioLevel.coerceIn(0f, 1f) else animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "level"
    ).value

    val stops = auroraStopsFor(state, voice)
    val stateScale = when (state) {
        PulseState.IDLE -> 1f
        PulseState.LISTENING -> 1f + level * 0.10f
        PulseState.THINKING -> 0.90f
        PulseState.EXECUTING -> 1f
        PulseState.CONFIRMATION_REQUIRED -> gate
        PulseState.SUCCESS -> 1.06f
        PulseState.ERROR -> 0.82f
    }
    val dotAlpha = when (state) {
        PulseState.IDLE -> 0.18f
        PulseState.THINKING -> 0.34f
        else -> 0.30f
    }

    Box(modifier = modifier.size(diameter).testTag("aurora_orb")) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            val centre = Offset(size.width / 2f, size.height / 2f)
            val discR = radius * breath * stateScale

            drawAuroraGlow(centre, radius, stops, state)
            drawAuroraDisc(centre, discR, stops, phase, state, level)
            drawHalftoneOverlay(centre, discR, dotAlpha)
            if (executing) {
                drawExecutionRing(centre, radius, spin, stepProgress, stepCount)
            }
        }
    }
}

/** Gradient family for a state, split by which voice is talking. */
fun auroraStopsFor(state: PulseState, voice: AuroraVoice): List<Color> = when (state) {
    PulseState.IDLE -> listOf(Color(0xFF6D6F92), Color(0xFF4A4A63), Color(0xFF26263A))

    PulseState.LISTENING -> if (voice == AuroraVoice.USER) {
        listOf(AuroraAmber, AuroraOrange, AuroraCoral, AuroraTerracotta, AuroraPlum)
    } else {
        listOf(SignalLilac, AuroraViolet, AuroraIndigo, AuroraPlum)
    }

    PulseState.THINKING ->
        listOf(SignalLilac, AuroraViolet, AuroraIndigo, Color(0xFF201A30))

    PulseState.EXECUTING ->
        listOf(AuroraLime, AuroraAmber, AuroraMauve, AuroraViolet)

    PulseState.CONFIRMATION_REQUIRED ->
        listOf(SignalMagenta, SignalCaution, AuroraOrange, AuroraPlum)

    PulseState.SUCCESS ->
        listOf(SignalSafe, SignalSky, Color(0xFF2F6F5E), Color(0xFF14312A))

    PulseState.ERROR ->
        listOf(SignalDanger, Color(0xFF9F5153), Color(0xFF5A2426), Color(0xFF25100F))
}

/** Soft outer bloom. Suppressed for idle and error so they read as inert. */
private fun DrawScope.drawAuroraGlow(
    centre: Offset,
    radius: Float,
    stops: List<Color>,
    state: PulseState
) {
    val strength = when (state) {
        PulseState.IDLE -> 0.10f
        PulseState.ERROR -> 0.16f
        PulseState.THINKING -> 0.22f
        PulseState.CONFIRMATION_REQUIRED -> 0.30f
        else -> 0.26f
    }
    val glowR = radius * 1.5f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(stops.first().copy(alpha = strength), Color.Transparent),
            center = centre,
            radius = glowR
        ),
        radius = glowR,
        center = centre
    )
}

/** Base disc plus three drifting radial blobs, all clipped to the circle. */
private fun DrawScope.drawAuroraDisc(
    centre: Offset,
    discR: Float,
    stops: List<Color>,
    phase: Float,
    state: PulseState,
    level: Float
) {
    val circle = Path().apply {
        addOval(
            androidx.compose.ui.geometry.Rect(
                offset = Offset(centre.x - discR, centre.y - discR),
                size = androidx.compose.ui.geometry.Size(discR * 2f, discR * 2f)
            )
        )
    }

    clipPath(circle) {
        // Base sweep.
        drawRect(
            brush = Brush.linearGradient(
                colors = stops,
                start = Offset(centre.x - discR, centre.y - discR),
                end = Offset(centre.x + discR, centre.y + discR)
            ),
            topLeft = Offset(centre.x - discR, centre.y - discR),
            size = androidx.compose.ui.geometry.Size(discR * 2f, discR * 2f)
        )

        // Drifting blobs give the mesh its organic, living quality.
        val blobCount = if (state == PulseState.LISTENING) 4 else 3
        val drift = 0.42f + level * 0.14f
        for (i in 0 until blobCount) {
            val angle = phase + i * (2f * Math.PI.toFloat() / blobCount)
            val bx = centre.x + cos(angle) * discR * drift
            val by = centre.y + sin(angle * 1.3f) * discR * drift
            val color = stops[(i + 1) % stops.size]
            val blobR = discR * (0.62f + 0.10f * sin(angle * 2f))
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color.copy(alpha = 0.75f), Color.Transparent),
                    center = Offset(bx, by),
                    radius = blobR
                ),
                radius = blobR,
                center = Offset(bx, by)
            )
        }

        // Inner rim light — sells the sphere.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
                center = Offset(centre.x - discR * 0.30f, centre.y - discR * 0.34f),
                radius = discR * 0.72f
            ),
            radius = discR,
            center = centre
        )
    }
}

/** Halftone dot screen, clipped to the disc, blended over the gradient. */
private fun DrawScope.drawHalftoneOverlay(centre: Offset, discR: Float, alpha: Float) {
    val circle = Path().apply {
        addOval(
            androidx.compose.ui.geometry.Rect(
                offset = Offset(centre.x - discR, centre.y - discR),
                size = androidx.compose.ui.geometry.Size(discR * 2f, discR * 2f)
            )
        )
    }
    val brush = halftoneShaderBrush(3.5.dp.toPx(), Color.Black, alpha)
    clipPath(circle) {
        drawRect(
            brush = brush,
            topLeft = Offset(centre.x - discR, centre.y - discR),
            size = androidx.compose.ui.geometry.Size(discR * 2f, discR * 2f),
            blendMode = BlendMode.Overlay
        )
    }
}

/**
 * Segmented progress ring — one segment per planned step, filled as steps complete.
 *
 * [stepCount] comes from the real plan. It used to be hardcoded to 12, so a three-step task showed
 * a twelfth-lit ring and a fourteen-step task overflowed: the ring lied about progress. Zero falls
 * back to an unscaled sweep.
 */
private fun DrawScope.drawExecutionRing(
    centre: Offset,
    radius: Float,
    spin: Float,
    stepProgress: Float,
    stepCount: Int = 0
) {
    val ringR = radius * 0.94f
    val segments = if (stepCount > 0) stepCount.coerceAtMost(24) else 12
    val sweep = 360f / segments
    val gap = if (segments > 12) 3f else 7f
    val done = (stepProgress.coerceIn(0f, 1f) * segments).roundToInt()

    for (i in 0 until segments) {
        val start = spin + i * sweep
        val lit = i < done
        drawArc(
            color = if (lit) AuroraAmber else Color.White.copy(alpha = 0.10f),
            startAngle = start + gap / 2f,
            sweepAngle = sweep - gap,
            useCenter = false,
            topLeft = Offset(centre.x - ringR, centre.y - ringR),
            size = androidx.compose.ui.geometry.Size(ringR * 2f, ringR * 2f),
            style = Stroke(width = if (lit) 3.5.dp.toPx() else 2.dp.toPx())
        )
    }
}

/** Exposed for callers that want the same gradient outside the orb. */
fun auroraBrushFor(stops: List<Color>, centre: Offset, radius: Float): Brush =
    Brush.radialGradient(colors = stops, center = centre, radius = radius)

/** Ink is exported here too so screens can paint a matching backdrop. */
val AuroraBackdrop: Color = Ink
