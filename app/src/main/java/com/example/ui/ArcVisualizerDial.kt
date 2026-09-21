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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.agent.PulseState
import com.example.ui.theme.LocalPulseFontFamily
import com.example.ui.theme.LocalPulseTheme
import kotlin.math.cos
import kotlin.math.sin

/**
 * ArcVisualizerDial: High-end audio & state dial inspired by the reference design arc gauge.
 * Features radiating segmented tick bars that dynamically dance with audio levels and agent state.
 */
@Composable
fun ArcVisualizerDial(
    state: PulseState,
    audioLevel: Float = 0f,
    onMicClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val theme = LocalPulseTheme.current
    val fontFamily = LocalPulseFontFamily.current

    val infiniteTransition = rememberInfiniteTransition(label = "ArcDialAnim")

    val pulsePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ArcPulsePhase"
    )

    val breathingScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ArcBreathing"
    )

    var sensitivityFactor by remember { mutableFloatStateOf(1.0f) }

    val activeColor by animateColorAsState(
        targetValue = when (state) {
            PulseState.IDLE -> theme.primary
            PulseState.LISTENING -> theme.primary
            PulseState.THINKING -> theme.secondary
            PulseState.EXECUTING -> theme.accent
            PulseState.CONFIRMATION_REQUIRED -> theme.warning
            PulseState.SUCCESS -> theme.success
            PulseState.ERROR -> theme.danger
        },
        label = "ActiveColor"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(theme.cornerRadius))
            .background(theme.surfaceCard)
            .border(1.dp, theme.border, RoundedCornerShape(theme.cornerRadius))
            .padding(vertical = 20.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Dial Canvas with Radiating Tick Bars
        Box(
            modifier = Modifier
                .size(240.dp, 160.dp)
                .clickable { onMicClick() }
                .testTag("arc_visualizer_dial"),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(240.dp, 160.dp)) {
                val centerX = size.width / 2f
                val centerY = size.height * 0.85f
                val radiusInner = size.width * 0.30f
                val baseBarLength = size.width * 0.12f

                val totalBars = 36
                // Arc spans from 180 degrees (left) to 0 degrees (right) -> 180 deg total
                val startAngle = 180.0
                val sweepAngle = 180.0

                for (i in 0 until totalBars) {
                    val fraction = i.toFloat() / (totalBars - 1)
                    val angleDeg = startAngle - (fraction * sweepAngle)
                    val angleRad = Math.toRadians(angleDeg)

                    // Audio & State responsive height calculation
                    val isCenterPeak = 1f - kotlin.math.abs(fraction - 0.5f) * 2f
                    val sineMod = sin(pulsePhase + (i * 0.25f)).toFloat()

                    val dynamicMultiplier = when (state) {
                        PulseState.LISTENING -> (0.4f + audioLevel * 1.8f * sensitivityFactor + sineMod * 0.2f).coerceIn(0.2f, 1.5f)
                        PulseState.THINKING -> (0.5f + sineMod * 0.45f).coerceIn(0.2f, 1.2f)
                        PulseState.EXECUTING -> (0.6f + (if (i % 3 == 0) 0.5f else 0.1f) + sineMod * 0.3f).coerceIn(0.2f, 1.3f)
                        else -> (0.25f + sineMod * 0.1f * isCenterPeak).coerceIn(0.15f, 0.6f)
                    }

                    val barLength = baseBarLength * dynamicMultiplier
                    val startX = centerX + (radiusInner * cos(angleRad)).toFloat()
                    val startY = centerY - (radiusInner * sin(angleRad)).toFloat()

                    val endX = centerX + ((radiusInner + barLength) * cos(angleRad)).toFloat()
                    val endY = centerY - ((radiusInner + barLength) * sin(angleRad)).toFloat()

                    val isLit = when (state) {
                        PulseState.LISTENING -> fraction <= (0.2f + audioLevel * 1.4f).coerceAtMost(1f)
                        PulseState.THINKING, PulseState.EXECUTING -> (i + (pulsePhase * 3).toInt()) % 4 != 0
                        else -> fraction in 0.35f..0.65f
                    }

                    val barColor = if (isLit) {
                        activeColor.copy(alpha = (0.6f + dynamicMultiplier * 0.35f).coerceIn(0.3f, 1f))
                    } else {
                        theme.border.copy(alpha = 0.45f)
                    }

                    drawLine(
                        color = barColor,
                        start = Offset(startX, startY),
                        end = Offset(endX, endY),
                        strokeWidth = 3.5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            // Central Control / Value Readout inside the Arc
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(top = 22.dp)
            ) {
                Text(
                    text = when (state) {
                        PulseState.IDLE -> "STANDBY"
                        PulseState.LISTENING -> "LIVE VAD"
                        PulseState.THINKING -> "REASONING"
                        PulseState.EXECUTING -> "RUNNING"
                        PulseState.CONFIRMATION_REQUIRED -> "SECURITY"
                        PulseState.SUCCESS -> "COMPLETE"
                        PulseState.ERROR -> "ATTENTION"
                    },
                    fontFamily = fontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    letterSpacing = 1.5.sp,
                    color = theme.textMuted
                )

                Spacer(modifier = Modifier.height(2.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    // Sensitivity decrement
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(theme.surfaceVariant)
                            .clickable {
                                if (sensitivityFactor > 0.6f) sensitivityFactor -= 0.2f
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = "Decrease Gain",
                            tint = theme.textSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Text(
                        text = when (state) {
                            PulseState.LISTENING -> "${(audioLevel * 100).toInt().coerceIn(12, 98)}dB"
                            PulseState.THINKING -> "AI"
                            PulseState.EXECUTING -> "OS"
                            else -> "42ms"
                        },
                        fontFamily = fontFamily,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Black,
                        color = theme.textPrimary,
                        letterSpacing = (-0.5).sp
                    )

                    Spacer(modifier = Modifier.width(12.dp))

                    // Sensitivity increment
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(theme.primary)
                            .clickable {
                                if (sensitivityFactor < 2.0f) sensitivityFactor += 0.2f
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Increase Gain",
                            tint = if (theme.isDark) Color.Black else Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = when (state) {
                        PulseState.LISTENING -> "Tap to Stop Voice"
                        PulseState.EXECUTING -> "Tap to Abort"
                        else -> "LiveKit Stream Active"
                    },
                    fontFamily = fontFamily,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp,
                    color = activeColor
                )
            }
        }

        // Subtitle Range Labels (like the 12°C - 32°C in the reference image)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "0 dB • SILENCE",
                fontFamily = fontFamily,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp,
                color = theme.textMuted
            )
            Text(
                text = "100 dB • PEAK",
                fontFamily = fontFamily,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp,
                color = theme.textMuted
            )
        }
    }
}
