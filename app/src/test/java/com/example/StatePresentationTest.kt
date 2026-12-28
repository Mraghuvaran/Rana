package com.example

import com.example.agent.PulseState
import com.example.ui.presentationFor
import com.example.ui.theme.TelemetryFloorSp
import com.example.ui.theme.auroraLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The console's shared vocabulary, on the JVM.
 *
 * [presentationFor] is deliberately free of Compose so the wording and the tone of every state are
 * testable without a device. The failure this guards against is not exotic: the header pill and the
 * floating overlay used to name the same state three different ways, and a user could not tell
 * "waiting on you" from "it went wrong" because both were drawn in the alarm colour.
 */
class StatePresentationTest {

    @Test
    fun `every state has a non-blank label`() {
        PulseState.entries.forEach { state ->
            assertTrue(
                "label for $state must not be blank",
                presentationFor(state).label.isNotBlank()
            )
        }
    }

    @Test
    fun `the gate is not painted as a failure`() {
        val gate = presentationFor(PulseState.CONFIRMATION_REQUIRED)
        val failure = presentationFor(PulseState.ERROR)

        assertTrue("the gate is waiting on the user", gate.awaitsUser)
        assertFalse("a failure is not waiting on the user", failure.awaitsUser)
        assertTrue("the gate must not share the failure tone", gate.tone != failure.tone)
    }

    @Test
    fun `no two states are called the same word`() {
        val labels = PulseState.entries.map { presentationFor(it).label }
        assertEquals("state labels must be unique", labels.size, labels.toSet().size)
    }

    @Test
    fun `the gate is the only state labelled as awaiting the user`() {
        val awaiting = PulseState.entries.filter { presentationFor(it).awaitsUser }
        assertEquals(
            listOf(PulseState.CONFIRMATION_REQUIRED),
            awaiting
        )
    }
}

/** The telemetry floor exists because 8–9sp mono is not readable; this keeps it from sliding back. */
class TelemetryFloorTest {

    @Test
    fun `telemetry never draws below the floor`() {
        (0..14).forEach { requested ->
            val style = auroraLabel(requested)
            assertTrue(
                "auroraLabel($requested) must be at least ${TelemetryFloorSp}sp, was ${style.fontSize}",
                style.fontSize.value >= TelemetryFloorSp
            )
        }
    }

    @Test
    fun `telemetry sizes above the floor are honoured`() {
        assertEquals(12f, auroraLabel(12).fontSize.value, 0.001f)
    }

    @Test
    fun `telemetry tracking stays relative`() {
        // Tracking is in em on purpose: a call site that overrides it in sp silently tightens the word.
        assertEquals(0.14f, auroraLabel(10).letterSpacing.value, 0.001f)
    }
}
