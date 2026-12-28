package com.example.agent.ondevice

/**
 * Pure decision helpers answering one question: **is the goal already achieved?**
 *
 * Deliberately free of Android types. Deciding "done" is where a phone agent is most
 * tempted to guess, and a guess here becomes fabricated success — the one thing this
 * codebase forbids. Everything here is a pure function of strings and of state the screen
 * itself reported, so it can be unit-tested exhaustively without a device.
 *
 * Used by [OnDeviceSystem1Planner] for two specific, evidence-backed cases:
 *  1. a toggle goal whose control already reads the requested state, and
 *  2. a tap that has already run and demonstrably changed the screen, being asked for again.
 */
internal object PlanCompletion {

    /** "turn on…" style requests. Multi-word phrases are checked before single words. */
    private val ON_PHRASES = listOf("turn on", "switch on", "enable", "activate", "unmute")
    private val OFF_PHRASES = listOf("turn off", "switch off", "disable", "deactivate", "mute")

    /**
     * Words that carry no subject meaning. "switch"/"toggle" are here because they describe
     * the widget, not what it controls ("toggle Wi-Fi" → subject "wifi").
     */
    private val FILLER = listOf(
        "the", "a", "an", "my", "your", "to", "me", "please", "for", "of", "and", "it",
        "is", "are", "button", "toggle", "switch", "setting", "settings", "mode", "on", "off"
    )

    data class ToggleIntent(val wantOn: Boolean, val subject: String)

    /** Matches UI text and goals on equal footing: lowercase, letters and digits only. */
    fun normalize(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Reads a toggle goal such as "Turn on Wi-Fi" as *wants the Wi-Fi control ON*, with
     * subject "wifi" — so it can be matched against element names rather than against the
     * switch's own state label.
     *
     * Returns null when the goal is not a toggle request at all, or asks for both states
     * at once (ambiguous) — never a guess.
     */
    fun toggleIntent(goal: String): ToggleIntent? {
        val g = goal.lowercase()
        val wantsOn = ON_PHRASES.any { g.contains(it) }
        val wantsOff = OFF_PHRASES.any { g.contains(it) }
        if (wantsOn == wantsOff) return null

        var rest = g
        (ON_PHRASES + OFF_PHRASES).forEach { rest = rest.replace(it, " ") }
        FILLER.forEach { rest = rest.replace(Regex("\\b$it\\b"), " ") }

        val subject = normalize(rest)
        if (subject.length < 2) return null
        return ToggleIntent(wantsOn, subject)
    }

    /**
     * Splits a loop history entry (`"<step> → <detail>"`, or the legacy `->`) into its parts.
     *
     * Written out rather than chained `substringAfter(...)`: passing an explicit
     * missing-delimiter value of `""` makes `substringAfter` return that empty string
     * instead of the original text, which silently erased the very detail this file
     * exists to preserve.
     */
    private fun splitEntry(entry: String): Pair<String, String> = when {
        entry.contains("→") -> entry.substringBefore("→").trim() to entry.substringAfter("→").trim()
        entry.contains("->") -> entry.substringBefore("->").trim() to entry.substringAfter("->").trim()
        else -> entry.trim() to ""
    }

    /**
     * What the previous action *did*, in the form the model was trained to read.
     *
     * The training states describe effects, not steps — "tapped send button",
     * "opened Clock app", "typed 'I arrived safely, talk soon!' into message field",
     * "switched to Search tab" — because that is how a model knows whether its last
     * action worked. The planner used to pass the step's own text instead
     * (`substringBefore("→")`), which both went off-distribution and discarded the
     * verified outcome, leaving the model unable to tell that a tap had succeeded. It
     * then re-tapped and never emitted `task_complete`, and runs only ended when the
     * no-progress guard failed them.
     *
     * The verification annotation is folded in rather than dropped: "no visible change
     * detected" is precisely the signal that tells the model to try something else.
     *
     * @param historyEntry one loop history entry, `"<step> → <detail>"`
     */
    fun describeLastAction(historyEntry: String): String {
        val entry = historyEntry.trim()
        if (entry.isEmpty()) return "none"
        val (step, detail) = splitEntry(entry)
        if (detail.isEmpty()) return step.ifEmpty { "none" }

        val marker = "[Verified:"
        val idx = detail.indexOf(marker)
        val effect = (if (idx >= 0) detail.substring(0, idx) else detail).trim()
        val verified = if (idx >= 0) {
            detail.substring(idx + marker.length).trim().trimEnd(']', ' ').trim()
        } else {
            ""
        }
        val combined = listOf(effect, verified)
            .filter { it.isNotBlank() }
            .joinToString("; ")
            .ifBlank { step.ifEmpty { "none" } }
        // The trained states are one short phrase; keep it that way.
        return if (combined.length <= MAX_LAST_ACTION_CHARS) combined
        else combined.take(MAX_LAST_ACTION_CHARS).trimEnd() + "…"
    }

    private const val MAX_LAST_ACTION_CHARS = 160

    /**
     * Deliberately absent: a "same tap, visible effect ⇒ done" rule.
     *
     * One existed here and the emulator falsified it — asked to "set an alarm for 7am" the
     * model tapped an existing alarm's row, the tap changed the screen, the rule reported
     * success, and no alarm was set. Progress evidence and goal evidence are different
     * things; only the latter may end a run. See the note in
     * [OnDeviceSystem1Planner.postProcessToStep].
     */
}
