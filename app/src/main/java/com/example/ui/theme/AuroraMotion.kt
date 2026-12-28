package com.example.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/**
 * Does the user ask the system to suppress animation?
 *
 * Compose 1.7 does not expose an "animations disabled" flag to the composition, and it keeps
 * running infinite transitions regardless of the setting. Components that render a *value*
 * through an animation — the firewall orb's pulse, the live-step alpha — would otherwise
 * freeze at the animation's **start** value and stay visibly wrong: a 72% firewall orb and a
 * 45%-opaque plan row. Anything that resolves state through motion reads this first and
 * falls back to a static value.
 *
 * The configuration is part of the key so a switch flipped in Settings while Pulse is open is
 * picked up on the next recomposition instead of being polled every frame.
 */
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) <= 0f
        }.getOrDefault(false)
    }
}

/**
 * A [tween] that collapses to a [snap] when the user has asked for no motion. Use for state
 * transitions only — never as the *timer* behind a confirmation (see ConfirmationSheet, which
 * must keep taking real wall-clock seconds no matter what the animation setting says).
 */
fun <T> auroraMotion(reduceMotion: Boolean, durationMillis: Int): FiniteAnimationSpec<T> =
    if (reduceMotion) snap() else tween(durationMillis)
