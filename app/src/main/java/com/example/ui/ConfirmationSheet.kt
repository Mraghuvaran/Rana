package com.example.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.agent.ConfirmationPrompt
import com.example.agent.RiskLevel
import com.example.ui.theme.LocalAurora
import com.example.ui.theme.auroraLabel
import kotlinx.coroutines.delay

/**
 * The action firewall, rendered as a manifest rather than a dialogue.
 *
 * Deliberately the least playful surface in the product. There is no bounce, no glow
 * and no celebration — authorising an irreversible action should feel like signing
 * paperwork, so the confirm control is a sustained 2-second hold rather than a tap.
 * A tap is too easy to hit by accident with your thumb on a phone you were just
 * talking to.
 */
@Composable
fun ConfirmationSheet(
    prompt: ConfirmationPrompt,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val au = LocalAurora.current
    val haptic = LocalHapticFeedback.current

    val isHighRisk = prompt.riskLevel == RiskLevel.HIGH_RISK
    val accent = when (prompt.riskLevel) {
        RiskLevel.HIGH_RISK -> au.danger
        RiskLevel.SENSITIVE -> au.caution
        else -> au.safe
    }
    val riskWord = when (prompt.riskLevel) {
        RiskLevel.HIGH_RISK -> "HIGH RISK"
        RiskLevel.SENSITIVE -> "SENSITIVE"
        else -> "SAFE"
    }

    var holding by remember { mutableStateOf(false) }
    val holdProgress by animateFloatAsState(
        targetValue = if (holding) 1f else 0f,
        animationSpec = if (holding) tween(2000, easing = LinearEasing) else tween(180),
        finishedListener = { value -> if (holding && value >= 1f) onConfirm() },
        label = "holdToAuthorise"
    )

    // Fine ticks while the hold fills, so the user can feel progress without looking.
    LaunchedEffect(holding) {
        if (!holding) return@LaunchedEffect
        repeat(66) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            delay(30)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(au.surface)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .padding(18.dp)
            .testTag("confirmation_sheet")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "REVIEW REQUIRED", style = auroraLabel(9), color = au.textMuted)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Spacer(Modifier.width(7.dp))
                Text(text = riskWord, style = auroraLabel(9), color = accent)
            }
        }

        Spacer(Modifier.height(14.dp))

        Text(
            text = prompt.title,
            fontSize = 16.5.sp,
            lineHeight = 23.sp,
            fontWeight = FontWeight.SemiBold,
            color = au.textPrimary
        )

        if (prompt.description.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = prompt.description,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = au.textSecondary
            )
        }

        if (!prompt.payload.isNullOrBlank()) {
            Spacer(Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(au.canvas)
                    .border(1.dp, au.hairline, RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Text(text = "PAYLOAD", style = auroraLabel(8), color = au.textMuted)
                Spacer(Modifier.height(7.dp))
                Text(
                    text = prompt.payload,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    color = au.textPrimary
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Cancel is a plain, quiet button. Declining should always be the easy path.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, au.border, RoundedCornerShape(14.dp))
                    .clickable { onCancel() }
                    .testTag("confirmation_cancel_button"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Cancel",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = au.textSecondary
                )
            }

            Box(
                modifier = Modifier
                    .weight(1.4f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.16f))
                    .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                    .pointerInput(prompt) {
                        detectTapGestures(
                            onPress = {
                                holding = true
                                tryAwaitRelease()
                                holding = false
                            }
                        )
                    }
                    .testTag("confirmation_confirm_button"),
                contentAlignment = Alignment.Center
            ) {
                // The fill is the affordance: it must be held all the way across.
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth(holdProgress)
                        .height(50.dp)
                        .background(accent.copy(alpha = 0.38f))
                )
                Text(
                    text = if (holding) "Keep holding…" else "Hold to authorise",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (holdProgress > 0.5f) Color.Black else au.textPrimary
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Text(
            text = "Or say “confirm” / “cancel”.",
            style = auroraLabel(9),
            color = au.textMuted,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}
