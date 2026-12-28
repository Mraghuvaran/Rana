package com.example.ui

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
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.agent.ConfirmationPrompt
import com.example.agent.RiskLevel
import androidx.compose.runtime.withFrameNanos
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

    // A timed hold cannot be performed with touch exploration: TalkBack delivers clicks, not
    // sustained presses. Rather than leave the only path to authorisation unreachable, explorating
    // users get the standard equivalent — two deliberate taps, the second one explicit.
    val twoStepAuthorise = rememberTouchExplorationEnabled()

    var holding by remember { mutableStateOf(false) }
    var armed by remember(prompt) { mutableStateOf(false) }

    // The hold is measured, not animated.
    //
    // It used to be `animateFloatAsState(tween(2000))` with the authorisation in `finishedListener`.
    // Compose multiplies every animation duration by Settings.Global.ANIMATOR_DURATION_SCALE, so a
    // phone with animations turned off — a common accessibility setting, and the default on some
    // devices — completed the "2 second hold" the instant the finger went down. A tap authorised
    // irreversible actions. Wall-clock frames are not affected by that scale, so the wait is now
    // real seconds no matter what the animation setting says.
    val holdProgress = rememberHoldProgress(
        holding = holding,
        onComplete = onConfirm
    )

    // Fine ticks while the hold fills, so the user can feel progress without looking.
    // Haptics are not motion: they keep running at full rate whatever the animation setting.
    LaunchedEffect(holding) {
        if (!holding) return@LaunchedEffect
        repeat(HoldTicks) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            delay(HoldTickMillis)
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
            Text(text = "REVIEW REQUIRED", style = auroraLabel(AuroraDimens.TelemetrySp), color = au.textMuted)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Spacer(Modifier.width(7.dp))
                Text(text = riskWord, style = auroraLabel(AuroraDimens.TelemetrySp), color = accent)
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
                Text(text = "PAYLOAD", style = auroraLabel(AuroraDimens.TelemetrySp), color = au.textMuted)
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
                    .height(AuroraDimens.TouchTarget + 2.dp)
                    .clip(RoundedCornerShape(AuroraDimens.ControlCorner))
                    .border(1.dp, au.border, RoundedCornerShape(AuroraDimens.ControlCorner))
                    .clickable(role = Role.Button, onClick = onCancel)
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

            val confirmLabel = when {
                twoStepAuthorise && armed -> "Tap again to authorise"
                twoStepAuthorise -> "Authorise"
                holding -> "Keep holding…"
                else -> "Hold to authorise"
            }
            Box(
                modifier = Modifier
                    .weight(1.4f)
                    .height(AuroraDimens.TouchTarget + 2.dp)
                    .clip(RoundedCornerShape(AuroraDimens.ControlCorner))
                    .background(accent.copy(alpha = if (armed) 0.30f else 0.16f))
                    .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(AuroraDimens.ControlCorner))
                    .pointerInput(prompt, twoStepAuthorise) {
                        detectTapGestures(
                            onPress = {
                                if (twoStepAuthorise) {
                                    // First tap arms, second authorises. Nothing happens on a stray
                                    // press, which is the property the hold exists to provide.
                                    if (armed) onConfirm() else armed = true
                                } else {
                                    holding = true
                                    tryAwaitRelease()
                                    holding = false
                                }
                            }
                        )
                    }
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = if (twoStepAuthorise) {
                            if (armed) {
                                "$confirmLabel. Risk: $riskWord. This will execute $riskWord action ${prompt.title}"
                            } else {
                                "Authorise. Press twice to confirm this $riskWord action: ${prompt.title}"
                            }
                        } else {
                            "Hold for two seconds to authorise this $riskWord action: ${prompt.title}"
                        }
                        // Only under touch exploration, where the click action *is* the mechanism:
                        // a screen reader delivers clicks, not sustained presses, so without this the
                        // two-tap path is announced but unreachable. With touch exploration off, no
                        // accessibility service can reach this node, and adding the action anyway
                        // would hand a one-shot authorise to anything able to invoke accessibility
                        // actions — reintroducing exactly the tap this control exists to prevent.
                        if (twoStepAuthorise) {
                            // The action returns whether it was handled; arming counts, so the
                            // reader confirms the press instead of leaving it ambiguous.
                            onClick(label = if (armed) "Authorise now" else "Arm authorise") {
                                if (armed) onConfirm()
                                else armed = true
                                true
                            }
                        }
                    }
                    .testTag("confirmation_confirm_button"),
                contentAlignment = Alignment.Center
            ) {
                // The fill is the affordance: it must be held all the way across.
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxWidth(holdProgress)
                        .height(AuroraDimens.TouchTarget + 2.dp)
                        .background(accent.copy(alpha = 0.38f))
                )
                Text(
                    text = confirmLabel,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (holdProgress > 0.5f || armed) Color.Black else au.textPrimary
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Text(
            text = "Or say “confirm” / “cancel”.",
            style = auroraLabel(AuroraDimens.TelemetrySp),
            color = au.textMuted,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}

/** The sustained press that stands in for a tap. Two seconds, deliberately. */
const val HoldToAuthoriseMillis = 2_000L
private const val HoldTickMillis = 30L
private const val HoldTicks = (HoldToAuthoriseMillis / HoldTickMillis).toInt()

/**
 * Fills from 0 to 1 over [HoldToAuthoriseMillis] of real time while [holding], then calls
 * [onComplete] exactly once. Releasing early resets to zero and never completes.
 *
 * Progress is sampled from the frame clock rather than an animation, because animation durations
 * are scaled by the system's animation setting and this one guards an irreversible action. Frames
 * keep arriving whatever that setting says, so the duration is honest.
 */
@Composable
private fun rememberHoldProgress(
    holding: Boolean,
    holdMillis: Long = HoldToAuthoriseMillis,
    onComplete: () -> Unit
): Float {
    var progress by remember(holdMillis) { mutableFloatStateOf(0f) }
    LaunchedEffect(holding, holdMillis) {
        if (!holding) {
            progress = 0f
            return@LaunchedEffect
        }
        val startNanos = withFrameNanos { it }
        while (true) {
            val elapsedMillis = (withFrameNanos { it } - startNanos) / 1_000_000L
            val fraction = (elapsedMillis.toFloat() / holdMillis).coerceIn(0f, 1f)
            progress = fraction
            if (fraction >= 1f) {
                onComplete()
                break
            }
        }
    }
    return progress
}
