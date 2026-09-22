package com.example.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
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
import com.example.ui.theme.LocalAurora
import com.example.ui.theme.auroraLabel

/**
 * The plan, rendered as a festival lineup.
 *
 * Reference 3 already solved this exact problem: a vertical schedule where each row is
 * one act, a live row is highlighted as "now playing", and finished rows recede. The
 * mapping is close to one-to-one — a step is an act, its state word is its set time,
 * and the running step is the one on stage.
 */
@Composable
fun ExecutionTimeline(
    steps: List<ExecutionStep>,
    onStopTask: () -> Unit,
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current

    val pulse = rememberInfiniteTransition(label = "LineupPulse")
    val liveAlpha by pulse.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "liveAlpha"
    )

    val done = steps.count { it.state == StepState.COMPLETED }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(au.surface)
            .border(1.dp, au.border, RoundedCornerShape(18.dp))
            .testTag("execution_timeline")
    ) {
        // Header — schedule title and progress counter.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(text = "PLAN", style = auroraLabel(9), color = au.textMuted)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "$done of ${steps.size} steps",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = au.textPrimary
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(au.raised)
                    .clickable { onStopTask() }
                    .padding(horizontal = 11.dp, vertical = 7.dp)
                    .testTag("timeline_stop_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Stop,
                    contentDescription = "Stop",
                    tint = au.danger,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(text = "STOP", style = auroraLabel(9), color = au.danger)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(au.hairline)
        )

        Column {
            steps.forEachIndexed { i, step ->
                LineupRow(step = step, liveAlpha = liveAlpha)
                if (i != steps.lastIndex) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp)
                            .height(1.dp)
                            .background(au.hairline)
                    )
                }
            }
        }
    }
}

@Composable
private fun LineupRow(step: ExecutionStep, liveAlpha: Float) {
    val au = LocalAurora.current
    val isLive = step.state == StepState.RUNNING

    val titleColor = when (step.state) {
        StepState.COMPLETED -> au.textSecondary
        StepState.RUNNING -> au.textPrimary
        StepState.FAILED -> au.danger
        StepState.PENDING, StepState.SKIPPED -> au.textMuted
    }
    val stateWord = when (step.state) {
        StepState.COMPLETED -> "DONE"
        StepState.RUNNING -> "NOW"
        StepState.FAILED -> "FAILED"
        StepState.PENDING -> "NEXT"
        StepState.SKIPPED -> "SKIPPED"
    }
    val stateColor = when (step.state) {
        StepState.COMPLETED -> au.safe
        StepState.RUNNING -> au.caution
        StepState.FAILED -> au.danger
        StepState.PENDING, StepState.SKIPPED -> au.textMuted
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isLive) au.raised else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 13.dp)
            .testTag("step_row_${step.index}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // The act's marker: filled when on stage, checked when finished, hollow when waiting.
        Box(
            modifier = Modifier.size(16.dp),
            contentAlignment = Alignment.Center
        ) {
            when (step.state) {
                StepState.COMPLETED -> Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = au.safe,
                    modifier = Modifier.size(14.dp)
                )

                StepState.FAILED -> Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = null,
                    tint = au.danger,
                    modifier = Modifier.size(14.dp)
                )

                StepState.RUNNING -> Box(
                    modifier = Modifier
                        .size(9.dp)
                        .alpha(liveAlpha)
                        .clip(CircleShape)
                        .background(au.caution)
                )

                StepState.PENDING, StepState.SKIPPED -> Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .border(1.dp, au.border, CircleShape)
                )
            }
        }

        Spacer(Modifier.width(13.dp))

        // Set-order number, mono.
        Text(
            text = (step.index + 1).toString().padStart(2, '0'),
            style = auroraLabel(9),
            color = au.textMuted
        )

        Spacer(Modifier.width(13.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = step.title,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                fontWeight = if (isLive) FontWeight.SemiBold else FontWeight.Normal,
                color = titleColor
            )
            if (!step.detail.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = step.detail,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = au.textMuted
                )
            }
        }

        Spacer(Modifier.width(10.dp))

        Text(
            text = stateWord,
            style = auroraLabel(9),
            color = stateColor,
            modifier = Modifier.alpha(if (isLive) liveAlpha else 1f)
        )
    }
}
