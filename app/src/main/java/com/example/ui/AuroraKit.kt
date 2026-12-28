package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.agent.PulseState
import com.example.ui.theme.AuroraColors
import com.example.ui.theme.AuroraTone
import com.example.ui.theme.LocalAurora
import com.example.ui.theme.TelemetryFloorSp
import com.example.ui.theme.auroraLabel
import com.example.ui.theme.tone

/**
 * Shared sizing for the console.
 *
 * Card radii used to be invented at each call site — 18, 14, 12, 10 and 100 dp across five files —
 * so "a card" was not one thing. Sizes that repeat are here; anything left local is deliberate.
 */
object AuroraDimens {
    /** Android's minimum interactive size. Every `clickable` in the console meets it. */
    val TouchTarget: Dp = 48.dp

    /** Cards, rails, sheets. */
    val CardCorner: Dp = 18.dp

    /** Full pill. */
    val PillCorner: Dp = 100.dp

    /** Buttons and inset fields. */
    val ControlCorner: Dp = 14.dp

    /** The command bar: a pill field, deliberately rounder than a card. */
    val FieldCorner: Dp = 28.dp

    /** Signal indicator diameter. */
    val Dot: Dp = 6.dp

    /** Telemetry label size used across the console. */
    const val TelemetrySp: Int = TelemetryFloorSp
}

/** The card chrome used by every panel: surface fill, hairline border, one radius. */
@Composable
fun Modifier.auroraCard(corner: Dp = AuroraDimens.CardCorner): Modifier {
    val shape = RoundedCornerShape(corner)
    return clip(shape).background(LocalAurora.current.surface).border(1.dp, LocalAurora.current.border, shape)
}

/** A selectable / actionable pill with a real touch target and button semantics. */
@Composable
fun AuroraChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    tone: AuroraTone? = null,
    leadingDot: Color? = null,
    enabled: Boolean = true,
    toggleValue: Boolean? = null
) {
    val au = LocalAurora.current
    val accent = tone?.let { au.tone(it) } ?: au.sky
    val shape = RoundedCornerShape(AuroraDimens.PillCorner)
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = AuroraDimens.TouchTarget)
            .clip(shape)
            .background(if (selected) au.raised else au.surface)
            .border(1.dp, if (selected) accent else au.border, shape)
            .then(
                // A chip that flips a setting is a switch, not a button: as a switch, TalkBack says
                // "on" / "off" itself instead of leaving the user to infer the state from a label
                // that the label text has to spell out otherwise.
                if (toggleValue != null) {
                    Modifier.toggleable(value = toggleValue, role = Role.Switch, enabled = enabled) {
                        onClick()
                    }
                } else {
                    Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                }
            )
            .padding(horizontal = 13.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingDot != null) {
            AuroraSignalDot(color = leadingDot)
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            style = auroraLabel(AuroraDimens.TelemetrySp),
            color = when {
                !enabled -> au.textMuted
                tone != null -> au.tone(tone)
                selected -> au.textPrimary
                else -> au.textSecondary
            },
            textAlign = TextAlign.Center
        )
    }
}


/** A quiet round icon button — a full 48dp of hit area for controls parked near the header. */
@Composable
fun AuroraIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    diameter: Dp = AuroraDimens.TouchTarget,
    iconSize: Dp = 16.dp
) {
    val au = LocalAurora.current
    Box(
        modifier = modifier
            .size(diameter)
            .clip(CircleShape)
            .background(au.surface)
            .border(1.dp, au.border, CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint ?: au.textSecondary,
            modifier = Modifier.size(iconSize)
        )
    }
}

/** The state indicator dot. Purely decorative, so it carries no semantics of its own. */
@Composable
fun AuroraSignalDot(
    color: Color,
    modifier: Modifier = Modifier,
    diameter: Dp = AuroraDimens.Dot
) {
    Box(
        modifier = modifier
            .size(diameter)
            .clip(CircleShape)
            .background(color)
    )
}

/**
 * The machine readout for a [PulseState]: dot, word, nothing else.
 *
 * The header pill and the floating overlay both render this, so one state can never be called two
 * different words in two different places.
 */
@Composable
fun AuroraStatusPill(
    state: PulseState,
    modifier: Modifier = Modifier,
    colors: AuroraColors = LocalAurora.current
) {
    val presentation = presentationFor(state)
    val shape = RoundedCornerShape(AuroraDimens.PillCorner)
    Row(
        modifier = modifier
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.border, shape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AuroraSignalDot(color = colors.tone(presentation.tone))
        Spacer(Modifier.width(7.dp))
        Text(
            text = presentation.label,
            style = auroraLabel(AuroraDimens.TelemetrySp),
            color = if (presentation.awaitsUser) colors.textPrimary else colors.textSecondary
        )
    }
}

/** Uppercase mono section label — the "PLAN" / "PAYLOAD" / "VOICE" readout. */
@Composable
fun AuroraSectionLabel(text: String, modifier: Modifier = Modifier) {
    val au = LocalAurora.current
    Text(
        text = text,
        style = auroraLabel(AuroraDimens.TelemetrySp),
        color = au.textMuted,
        modifier = modifier
    )
}

/**
 * A full-width console action bar (TAP TO STOP / STOP TASK).
 *
 * [accent] tints border and label; pass null for the neutral reading. Tracking comes from
 * [auroraLabel] and must not be re-set at the call site — it is relative (`em`), and an `sp`
 * override there silently tightens the word instead.
 */
@Composable
fun AuroraActionBar(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    backgroundAlpha: Float = 1f
) {
    val au = LocalAurora.current
    val shape = RoundedCornerShape(AuroraDimens.ControlCorner)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(AuroraDimens.TouchTarget)
            .clip(shape)
            .background(au.surface.copy(alpha = backgroundAlpha))
            .border(1.dp, if (accent != null) accent.copy(alpha = 0.5f) else au.border, shape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = auroraLabel(AuroraDimens.TelemetrySp),
            color = accent ?: au.textSecondary
        )
    }
}
