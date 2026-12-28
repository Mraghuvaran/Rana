package com.example.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * Is an accessibility service driving the screen with Explore by Touch?
 *
 * Compose's own `LocalAccessibilityManager` only exposes recommended timeouts — it cannot answer
 * this — so the framework manager is fetched from the context and observed. Screens use it to
 * offer click-based equivalents of gestures that a screen-reader user cannot perform, such as the
 * confirmation hold, which is unreachable when TalkBack turns every press into a click.
 *
 * The listener matters: the setting can flip while Pulse is on screen, and a confirmation sheet
 * that latched the value at composition time would keep demanding an impossible gesture.
 */
@Composable
fun rememberTouchExplorationEnabled(): Boolean {
    val context = LocalContext.current
    val manager: AccessibilityManager? = remember(context) {
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }
    var enabled by remember(manager) {
        mutableStateOf(manager?.isTouchExplorationEnabled == true)
    }
    DisposableEffect(manager) {
        val service = manager ?: return@DisposableEffect onDispose { }
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled = it }
        service.addTouchExplorationStateChangeListener(listener)
        enabled = service.isTouchExplorationEnabled
        onDispose { service.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabled
}
