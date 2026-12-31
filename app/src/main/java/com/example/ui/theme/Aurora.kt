package com.example.ui.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * PULSE AURORA — the single design system for Pulse.
 *
 * One dark canvas, one saturated object (the aurora orb), everything else carried by
 * cream typography and mono telemetry. Derived from the reference set: the near-black
 * presentation canvas and gradient voice-blob of the three-phone assistant shot, the
 * time/stage schedule of the festival lineup app, the halftone dot screen of the retro
 * poster, and the sky-blue "ready" signal of the light UI animation.
 */

// ─────────────────────────────────────────────────────────────────────────────
// Canvas
// ─────────────────────────────────────────────────────────────────────────────

/** App canvas. Deliberately not pure black. */
val Ink = Color(0xFF0E0E11)

/** Cards, rails, input fields. */
val InkSurface = Color(0xFF1C1C1F)

/** Active tab, pressed states. */
val InkRaised = Color(0xFF242428)

/** Card and control outlines. */
val InkBorder = Color(0xFF2A2A30)

/** Faint separators inside lists and schedules. */
val InkHairline = Color(0xFF1E1E23)

// ─────────────────────────────────────────────────────────────────────────────
// Type colours
// ─────────────────────────────────────────────────────────────────────────────

/** Primary text. */
val Cream = Color(0xFFE8E6DC)

/** Secondary text — taken from the answer panels of the assistant reference. */
val Cream2 = Color(0xFFD6D7C4)

/** Labels, telemetry, disabled. */
val CreamMuted = Color(0xFF8A8A80)

// ─────────────────────────────────────────────────────────────────────────────
// Aurora stops — the only saturated colour in the product
// ─────────────────────────────────────────────────────────────────────────────

val AuroraLime = Color(0xFFC1D947)
val AuroraAmber = Color(0xFFF3C230)
val AuroraOrange = Color(0xFFFBAE2D)
val AuroraCoral = Color(0xFFF57A45)
val AuroraTerracotta = Color(0xFFBF5C4F)
val AuroraMaroon = Color(0xFF9F5153)
val AuroraMauve = Color(0xFF865A7A)
val AuroraPlum = Color(0xFF523059)
val AuroraViolet = Color(0xFF4C3D69)
val AuroraIndigo = Color(0xFF4F4C8E)

// ─────────────────────────────────────────────────────────────────────────────
// Signals — reserved for state, never decoration
// ─────────────────────────────────────────────────────────────────────────────

/** RiskLevel.SAFE · step completed. */
val SignalSafe = Color(0xFF7CE0B0)

/** RiskLevel.SENSITIVE · firewall gate. */
val SignalCaution = Color(0xFFFFB020)

/** RiskLevel.HIGH_RISK · blocked or failed. */
val SignalDanger = Color(0xFFFF5A5F)

/** Permission granted · assistant ready. */
val SignalSky = Color(0xFF56C2FD)

/** Confirmation split. */
val SignalMagenta = Color(0xFFFF91EB)

/** Model voice. */
val SignalLilac = Color(0xFFBE9CD3)

// ─────────────────────────────────────────────────────────────────────────────
// Halftone texture
// ─────────────────────────────────────────────────────────────────────────────

private fun halftoneBrush(cellPx: Float, dotColor: Color, alpha: Float): ShaderBrush {
    val size = cellPx.toInt().coerceIn(3, 64)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint().apply {
        isAntiAlias = true
        color = dotColor.copy(alpha = alpha).toArgb()
    }
    canvas.drawCircle(size / 2f, size / 2f, size * 0.30f, paint)
    return ShaderBrush(
        android.graphics.BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    )
}

/**
 * Builds the tiled halftone dot shader. Exposed so canvas-based components such as
 * the aurora orb can clip it to their own geometry in a single layer.
 */
fun halftoneShaderBrush(cellPx: Float, dotColor: Color, alpha: Float): ShaderBrush =
    halftoneBrush(cellPx, dotColor, alpha)

/**
 * The one piece of texture in the product — a repeating dot screen lifted from the
 * retro halftone poster reference. Drawn as a single tiled shader so it costs one
 * draw call rather than one per dot.
 */
fun Modifier.halftone(
    cell: Dp = 3.5.dp,
    dotColor: Color = Color.Black,
    alpha: Float = 0.35f
): Modifier = this.drawWithCache {
    val brush = halftoneBrush(cell.toPx(), dotColor, alpha)
    onDrawWithContent {
        drawContent()
        drawRect(brush = brush, blendMode = BlendMode.Overlay)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Aurora gradients
// ─────────────────────────────────────────────────────────────────────────────

/** The five-stop sweep used by the orb, ordered warm → cool. */
val AuroraSweep: List<Color> = listOf(
    AuroraLime, AuroraAmber, AuroraCoral, AuroraMauve, AuroraIndigo
)

/**
 * The two-voice axis exposed by the live client. The user's voice runs warm, the
 * model's voice runs cool — the same distinction the assistant reference draws
 * between the question and the gradient response blob.
 */
enum class AuroraVoice { USER, MODEL }

fun auroraBrush(
    stops: List<Color>,
    center: Offset,
    radius: Float
): Brush = Brush.radialGradient(
    colors = stops,
    center = center,
    radius = radius
)

// ─────────────────────────────────────────────────────────────────────────────
// Semantic tones
// ─────────────────────────────────────────────────────────────────────────────

/**
 * The five semantic roles a component can ask for. Components ask for a tone, never a colour,
 * so the two climates can re-tune signals without every screen being rewritten.
 */
enum class AuroraTone { SKY, CAUTION, SAFE, DANGER, MAGENTA, LILAC }

/** Resolves a semantic tone against the active climate. */
fun AuroraColors.tone(tone: AuroraTone): Color = when (tone) {
    AuroraTone.SKY -> sky
    AuroraTone.CAUTION -> caution
    AuroraTone.SAFE -> safe
    AuroraTone.DANGER -> danger
    AuroraTone.MAGENTA -> gate
    AuroraTone.LILAC -> lilac
}

// ─────────────────────────────────────────────────────────────────────────────
// Theme holder
// ─────────────────────────────────────────────────────────────────────────────

data class AuroraColors(
    val canvas: Color = Ink,
    val surface: Color = InkSurface,
    val raised: Color = InkRaised,
    val border: Color = InkBorder,
    val hairline: Color = InkHairline,
    val textPrimary: Color = Cream,
    val textSecondary: Color = Cream2,
    val textMuted: Color = CreamMuted,
    val safe: Color = SignalSafe,
    val caution: Color = SignalCaution,
    val danger: Color = SignalDanger,
    val sky: Color = SignalSky,
    /** Gate held for the user. Distinct from [danger] so "waiting on you" never reads as "it failed". */
    val gate: Color = SignalMagenta,
    /** Model voice. */
    val lilac: Color = SignalLilac,
    val isDark: Boolean = true
)

/** Daylight climate — the sky-blue canvas of the "Hello Martin" reference. */
val AuroraDaylightColors = AuroraColors(
    canvas = Color(0xFFF2F4F7),
    surface = Color(0xFFFFFFFF),
    raised = Color(0xFFE9EDF2),
    border = Color(0xFFDCE2EA),
    hairline = Color(0xFFE7ECF2),
    textPrimary = Color(0xFF14171E),
    textSecondary = Color(0xFF3A4256),
    textMuted = Color(0xFF6E7684),
    safe = Color(0xFF2E9E6B),
    caution = Color(0xFFB87309),
    danger = Color(0xFFD63B40),
    sky = Color(0xFF0B74B8),
    gate = Color(0xFFB03FA1),
    lilac = Color(0xFF7B5494),
    isDark = false
)

val LocalAurora = staticCompositionLocalOf { AuroraColors() }

object Aurora {
    val colors: AuroraColors
        @Composable @ReadOnlyComposable get() = LocalAurora.current
}
