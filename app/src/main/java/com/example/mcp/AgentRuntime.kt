package com.example.mcp

import android.content.Context
import com.example.agent.AgentOrchestrator

/**
 * Process-wide handle on the live agent.
 *
 * [MainActivity] creates a fresh [AgentOrchestrator] on every recreation, but the
 * on-device bridge (see [PulseMcpServer]) is process-scoped: it must always point
 * at whatever orchestrator is currently on screen. Attaching here is what keeps the
 * two from drifting apart.
 */
object AgentRuntime {

    @Volatile
    var orchestrator: AgentOrchestrator? = null
        private set

    @Volatile
    private var appContext: Context? = null

    /** Application context, never an Activity — the bridge must outlive rotation. */
    val context: Context?
        get() = appContext

    fun attach(context: Context, orchestrator: AgentOrchestrator) {
        appContext = context.applicationContext
        this.orchestrator = orchestrator
    }

    /** Called when the console is going away for good. The bridge stays up but reports unavailable. */
    fun detach(orchestrator: AgentOrchestrator) {
        if (this.orchestrator === orchestrator) {
            this.orchestrator = null
        }
    }
}
