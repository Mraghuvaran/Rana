package com.example.ui

import com.example.agent.PulseState
import com.example.ui.theme.AuroraTone

/**
 * The one place that knows what a [PulseState] is called and how it should read.
 *
 * This mapping used to exist three times — the header pill said "THINK" and "GATE", the floating
 * overlay said "PROCESSING" and "NEEDS REVIEW", and both painted the firewall gate in the same red
 * as a hard failure, so "waiting on you" and "it broke" were indistinguishable at a glance. It is
 * plain Kotlin with no Compose in it, which also makes it unit-testable on the JVM.
 */
data class StatePresentation(
    /** Upper-case telemetry word, e.g. "NEEDS REVIEW". */
    val label: String,
    /** Semantic tone, never a literal colour. */
    val tone: AuroraTone,
    /** True when the agent is asking the user to do something. */
    val awaitsUser: Boolean
)

fun presentationFor(state: PulseState): StatePresentation = when (state) {
    // Sky: permissioned and waiting, not working.
    PulseState.IDLE -> StatePresentation("READY", AuroraTone.SKY, awaitsUser = false)
    // Amber: the microphone is open and something is being recorded.
    PulseState.LISTENING -> StatePresentation("LISTENING", AuroraTone.CAUTION, awaitsUser = false)
    // Lilac: the model voice's colour, so planning reads as "thinking in the machine's voice".
    PulseState.THINKING -> StatePresentation("PLANNING", AuroraTone.LILAC, awaitsUser = false)
    PulseState.EXECUTING -> StatePresentation("RUNNING", AuroraTone.CAUTION, awaitsUser = false)
    // Magenta, not danger: the run is paused on a decision, nothing has gone wrong.
    PulseState.CONFIRMATION_REQUIRED ->
        StatePresentation("NEEDS REVIEW", AuroraTone.MAGENTA, awaitsUser = true)
    PulseState.SUCCESS -> StatePresentation("COMPLETED", AuroraTone.SAFE, awaitsUser = false)
    PulseState.ERROR -> StatePresentation("ATTENTION", AuroraTone.DANGER, awaitsUser = false)
}
