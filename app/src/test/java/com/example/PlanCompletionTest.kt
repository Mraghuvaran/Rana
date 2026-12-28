package com.example

import com.example.agent.ondevice.PlanCompletion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Completion logic is where a phone agent is most tempted to guess, and a guess becomes
 * fabricated success. These tests pin the exact cases the on-device runs produced, so the
 * behaviour cannot silently drift back.
 */
class PlanCompletionTest {

    // ---------------------------------------------------------------- toggle intent

    @Test
    fun `reads a turn-on goal as wanting the control on, keyed by subject`() {
        val intent = PlanCompletion.toggleIntent("Turn on Wi-Fi")
        assertEquals(true, intent?.wantOn)
        // Not "turn", which is what a length-3 token filter left behind.
        assertEquals("wifi", intent?.subject)
    }

    @Test
    fun `reads a turn-off goal as wanting the control off`() {
        val intent = PlanCompletion.toggleIntent("turn off Bluetooth")
        assertEquals(false, intent?.wantOn)
        assertEquals("bluetooth", intent?.subject)
    }

    @Test
    fun `handles synonyms, filler words and multi-word subjects`() {
        assertEquals("batterysaver", PlanCompletion.toggleIntent("please enable battery saver")?.subject)
        assertEquals(true, PlanCompletion.toggleIntent("activate airplane mode")?.wantOn)
        assertEquals(false, PlanCompletion.toggleIntent("switch off mobile data")?.wantOn)
    }

    @Test
    fun `is not a toggle goal when it names no state, or both states`() {
        assertNull(PlanCompletion.toggleIntent("open Settings"))
        assertNull(PlanCompletion.toggleIntent("what is my battery level"))
        // Asking for both states is ambiguous — never guess one from it.
        assertNull(PlanCompletion.toggleIntent("turn on Wi-Fi and turn off Bluetooth"))
    }

    // ----------------------------------------------------------- last action text

    @Test
    fun `describes what the last action did, not the step text`() {
        val entry = "Tap: × → Tapped on \"×\" [Verified: New on screen: [Calculator input field 0 Times]]"
        val described = PlanCompletion.describeLastAction(entry)
        assertTrue("should carry the effect", described.contains("Tapped on"))
        assertFalse("should not be bare step text", described == "Tap: ×")
        // The verification is folded in, not dropped: it is the evidence the action worked.
        assertTrue(described.contains("New on screen"))
    }

    @Test
    fun `keeps the no-visible-change signal the model needs to change course`() {
        val entry = "Tap: × → Tapped on \"×\" at (911, 1446) [Verified: No visible change detected]"
        val described = PlanCompletion.describeLastAction(entry)
        assertTrue(described.contains("No visible change detected"))
    }

    @Test
    fun `falls back to the step when there is no detail`() {
        assertEquals("Press home", PlanCompletion.describeLastAction("Press home →"))
        assertEquals("none", PlanCompletion.describeLastAction(""))
    }

    // The repeat-tap completion rule was removed after the emulator showed it fabricating
    // success ("set an alarm for 7am" reported Done without an alarm being set). Its tests
    // are gone with it; the behaviour it used to cover is now an honest failure.
}
