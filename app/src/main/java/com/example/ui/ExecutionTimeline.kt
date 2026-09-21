package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobilerun.ExecutionStep
import com.example.mobilerun.StepState
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.PulseCoral
import com.example.ui.theme.PulseCyan
import com.example.ui.theme.PulseEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun ExecutionTimeline(
    steps: List<ExecutionStep>,
    onStopTask: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "TimelinePulse")
    val dotAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "DotBlink"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(ObsidianCard.copy(alpha = 0.85f))
            .padding(18.dp)
            .testTag("execution_timeline")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "EXECUTION TIMELINE",
                style = MaterialTheme.typography.labelSmall,
                color = PulseCyan,
                letterSpacing = 1.2.sp,
                fontWeight = FontWeight.Bold
            )

            // Instant task cancellation button
            Button(
                onClick = onStopTask,
                colors = ButtonDefaults.buttonColors(
                    containerColor = PulseCoral.copy(alpha = 0.15f),
                    contentColor = PulseCoral
                ),
                shape = RoundedCornerShape(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .height(28.dp)
                    .testTag("timeline_stop_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Stop,
                    contentDescription = "Stop Automation",
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Stop",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            steps.forEach { step ->
                TimelineStepRow(step = step, dotAlpha = dotAlpha)
            }
        }
    }
}

@Composable
private fun TimelineStepRow(
    step: ExecutionStep,
    dotAlpha: Float
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("step_row_${step.index}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Icon or Indicator
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(22.dp)
        ) {
            when (step.state) {
                StepState.COMPLETED -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(PulseEmerald.copy(alpha = 0.2f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Step Completed",
                            tint = PulseEmerald,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
                StepState.RUNNING -> {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(PulseCyan.copy(alpha = dotAlpha))
                    )
                }
                StepState.FAILED -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(PulseCoral.copy(alpha = 0.2f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Step Failed",
                            tint = PulseCoral,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
                StepState.PENDING, StepState.SKIPPED -> {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(TextMuted.copy(alpha = 0.4f))
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = step.title,
            style = MaterialTheme.typography.bodyMedium,
            color = when (step.state) {
                StepState.COMPLETED -> TextPrimary
                StepState.RUNNING -> PulseCyan
                StepState.FAILED -> PulseCoral
                StepState.PENDING, StepState.SKIPPED -> TextSecondary.copy(alpha = 0.6f)
            },
            fontWeight = if (step.state == StepState.RUNNING) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}
