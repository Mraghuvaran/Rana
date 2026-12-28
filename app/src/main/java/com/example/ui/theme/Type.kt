package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.example.R

/**
 * Type for Pulse Aurora.
 *
 * Three roles, each doing a specific job:
 *  - [AuroraDisplay] (serif) — the agent speaking to you. Greetings and state headlines.
 *  - [PlusJakartaSansFamily] (sans) — body copy.
 *  - [JetBrainsMonoFamily] (mono) — every number and every state word. Machine reporting.
 */

/** Serif display. Uses the platform serif so the app stays dependency-free. */
val AuroraDisplay: FontFamily = FontFamily.Serif

val PlusJakartaSansFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold)
)

val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium)
)

/** Telemetry label: small, uppercase, wide-tracked. Used for every state word. */
fun auroraLabel(size: Int = 10): TextStyle = TextStyle(
    fontFamily = JetBrainsMonoFamily,
    fontSize = size.coerceAtLeast(TelemetryFloorSp).sp,
    letterSpacing = TelemetryTracking,
    fontWeight = FontWeight.Medium
)

/**
 * Smallest type the console is allowed to draw, and the tracking that goes with it.
 *
 * Telemetry used to be drawn at 8–9sp "because it is machine text". Mono at that size is not
 * readable, and it contradicted this file's own `labelSmall` (10sp). Call sites may still ask for
 * a smaller size — the floor is applied here so one change holds the whole system.
 */
const val TelemetryFloorSp: Int = 10

/** Relative tracking. Must stay in `em`: a value in `sp` silently overrides this at the call site. */
val TelemetryTracking: TextUnit = 0.14.em

/** Serif display style for greetings and headlines. */
fun auroraDisplay(size: Int = 40): TextStyle = TextStyle(
    fontFamily = AuroraDisplay,
    fontWeight = FontWeight.Normal,
    fontSize = size.sp,
    lineHeight = (size * 1.12f).sp,
    letterSpacing = (-0.01).em
)

fun createPulseTypography(body: FontFamily = PlusJakartaSansFamily): Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = AuroraDisplay,
        fontWeight = FontWeight.Normal,
        fontSize = 40.sp,
        lineHeight = 44.sp,
        letterSpacing = (-0.01).em
    ),
    headlineMedium = TextStyle(
        fontFamily = AuroraDisplay,
        fontWeight = FontWeight.Normal,
        fontSize = 26.sp,
        lineHeight = 30.sp
    ),
    titleMedium = TextStyle(
        fontFamily = body,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = body,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = body,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp
    ),
    bodySmall = TextStyle(
        fontFamily = body,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.14.em
    )
)

/** Default Material typography, kept for previews and tests. */
val Typography: Typography = androidx.compose.material3.Typography()
