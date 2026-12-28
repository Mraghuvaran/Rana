package com.example.agent.ondevice

/**
 * Renders screen state the way the model was trained to read it.
 *
 * Why this file exists
 * --------------------
 * The 400 held-out training states describe elements in **label-first, role-suffixed
 * phrases**: "Send button (green circle with white paper plane)", "Alarm tab (active)",
 * "Cart icon (0 items)", "Message input field: 'Type a message...'", and plain rows as
 * bare labels ("Network & Internet", "Display & Brightness"). Measured over all 2000
 * element descriptions in `ds_test.json`: **zero** use a class-name prefix, and 1846 of
 * 2000 are label-first.
 *
 * The app was feeding the opposite: "Button: Send", "Toggle (ON): switch widget",
 * "Text: Alarm" — a distribution the model never saw in training. That mismatch is why
 * on-device decisions and completions looked worse than the model's measured 88.5% action
 * accuracy (§1b), and it is the kind of thing that shows up as the model "typing the goal
 * into a field" or failing to notice it is done.
 *
 * These functions are pure so the contract can be unit-tested against real training
 * strings without a device. Keep them in step with the training distribution: if the model
 * is ever retrained, re-derive the vocabulary from the new dataset before changing this.
 */
internal object StateFormat {

    /** How a control reads to the model. */
    data class Element(
        val label: String,
        val className: String = "",
        val clickable: Boolean = false,
        val checkable: Boolean = false,
        val checked: Boolean = false,
        val editable: Boolean = false,
        val focused: Boolean = false,
        val selected: Boolean = false,
        val scrollable: Boolean = false,
        val text: String? = null,
    )

    /**
     * One element, phrased the way training states phrase it.
     *
     * Roles come from the training vocabulary (button, icon, input field, toggle, tab, list,
     * header, grid) and are placed *after* the label, because that is what 92% of the
     * training descriptions do. Plain text keeps its bare label — training renders a settings
     * row as "Network & Internet", not "Text: Network & Internet".
     */
    fun describe(el: Element): String {
        val label = el.label.trim()
        val role = role(el)
        val body = when {
            label.isEmpty() -> role
            role.isEmpty() -> label
            // Training: "Message input field: 'Type a message...'" — the role names the
            // control and the colon carries its content.
            el.editable -> if (el.text.isNullOrBlank()) "$label $role" else "$label $role: '${el.text.trim()}'"
            else -> "$label $role"
        }
        val qualifier = qualifier(el)
        return if (qualifier.isEmpty()) body else "$body $qualifier"
    }

    private fun role(el: Element): String {
        val cls = el.className.substringAfterLast('.')
        return when {
            el.editable -> "input field"
            el.checkable -> "toggle"
            el.selected -> "tab"
            el.scrollable || cls.contains("RecyclerView", true) || cls.contains("ListView", true) -> "list"
            cls.contains("EditText", true) || cls.contains("AutoComplete", true) -> "input field"
            cls.contains("Switch", true) || cls.contains("CheckBox", true) || cls.contains("ToggleButton", true) -> "toggle"
            cls.contains("ImageButton", true) || cls.contains("ImageView", true) -> "icon"
            cls.contains("Button", true) -> "button"
            cls.contains("TabLayout", true) -> "tab"
            else -> if (el.clickable) "button" else ""
        }
    }

    /** State markers, in training's parenthetical style: "(active)", "(on)", "(focused)". */
    private fun qualifier(el: Element): String {
        val marks = buildList {
            if (el.checkable) add(if (el.checked) "on" else "off")
            if (el.selected) add("active")
            if (el.focused) add("focused")
        }
        return if (marks.isEmpty()) "" else marks.joinToString(", ", "(", ")")
    }

    /**
     * A short sentence about the screen, in the training's summary style ("Spotify search
     * tab.", "Shopping app home screen with search bar."). Human phrasing cannot be
     * reproduced from an accessibility tree; this states the same facts in the same shape.
     */
    fun screenSummary(where: String, elements: List<String>): String {
        val place = where.trim().ifEmpty { "This" }
        if (elements.isEmpty()) return "$place screen with no readable controls."
        val shown = elements.take(3).joinToString(", ")
        val more = if (elements.size > 3) " and ${elements.size - 3} more" else ""
        return "$place screen showing $shown$more."
    }
}
