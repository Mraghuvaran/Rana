package com.example

import com.example.agent.ondevice.StateFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The state the model reads must match the state it was trained on.
 *
 * Measured over the 400 held-out training states: 2000/2000 element descriptions are
 * label-first role phrases ("Send button (green circle with white paper plane)", "Alarm tab
 * (active)", "Cart icon (0 items)"), plain rows are bare labels ("Network & Internet"), and
 * **none** use a class-name prefix. The app previously emitted "Button: Send" and
 * "Toggle (ON): switch widget", a distribution the model never saw.
 *
 * These tests use strings in the training's own style so a regression is caught here rather
 * than on a phone.
 */
class StateFormatTest {

    private fun button(label: String) = StateFormat.Element(
        label = label, className = "android.widget.Button", clickable = true
    )

    @Test
    fun `buttons are label-first, not class-prefixed`() {
        assertEquals("Send button", StateFormat.describe(button("Send")))
        assertEquals("Navigate up icon", StateFormat.describe(
            StateFormat.Element(label = "Navigate up", className = "android.widget.ImageButton", clickable = true)
        ))
        // The old format, kept out on purpose.
        assertTrue(StateFormat.describe(button("Send")) != "Button: Send")
    }

    @Test
    fun `plain text keeps its bare label, as training rows do`() {
        assertEquals("Network & Internet", StateFormat.describe(
            StateFormat.Element(label = "Network & Internet", className = "android.widget.TextView")
        ))
        assertEquals("Display & Brightness", StateFormat.describe(
            StateFormat.Element(label = "Display & Brightness", className = "android.widget.TextView")
        ))
    }

    @Test
    fun `toggles carry their state as a parenthetical`() {
        assertEquals("Use Bluetooth toggle (off)", StateFormat.describe(
            StateFormat.Element(label = "Use Bluetooth", className = "android.widget.Switch", checkable = true, checked = false)
        ))
        assertEquals("8:30 AM alarm toggle (on)", StateFormat.describe(
            StateFormat.Element(label = "8:30 AM alarm", className = "android.widget.Switch", checkable = true, checked = true)
        ))
    }

    @Test
    fun `filled input fields name the control and quote the content`() {
        // Training: "Message input field: 'Type a message...'"
        assertEquals(
            "Message input field: 'Type a message...'",
            StateFormat.describe(
                StateFormat.Element(
                    label = "Message", className = "android.widget.EditText",
                    editable = true, text = "Type a message..."
                )
            )
        )
        assertEquals("Search input field", StateFormat.describe(
            StateFormat.Element(label = "Search", className = "android.widget.EditText", editable = true)
        ))
    }

    @Test
    fun `the selected tab reads as active`() {
        assertEquals("Alarm tab (active)", StateFormat.describe(
            StateFormat.Element(label = "Alarm", className = "android.widget.TextView", clickable = true, selected = true)
        ))
    }

    @Test
    fun `scrollable containers read as lists`() {
        assertEquals("Browse cards list", StateFormat.describe(
            StateFormat.Element(
                label = "Browse cards", className = "androidx.recyclerview.widget.RecyclerView", scrollable = true
            )
        ))
    }

    @Test
    fun `an unnamed control still produces something the model can choose`() {
        assertEquals("toggle (off)", StateFormat.describe(
            StateFormat.Element(label = "", className = "android.widget.Switch", checkable = true)
        ))
        assertEquals("button", StateFormat.describe(button("")))
    }

    @Test
    fun `summary is a sentence naming the screen and its controls`() {
        val s = StateFormat.screenSummary("Bluetooth", listOf("Use Bluetooth toggle (off)", "Pair new device button"))
        assertEquals("Bluetooth screen showing Use Bluetooth toggle (off), Pair new device button.", s)
        assertTrue(StateFormat.screenSummary("Clock", emptyList()).contains("no readable controls"))
    }
}
