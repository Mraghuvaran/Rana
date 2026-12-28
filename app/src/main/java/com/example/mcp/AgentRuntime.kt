package com.example.mcp

import android.content.Context
import com.example.agent.ActionFirewall
import com.example.agent.AgentOrchestrator
import com.example.agent.TaskPlanner
import com.example.gemini.GeminiAgentPlanner
import com.example.mobilerun.MobilerunExecutionEngine
import com.example.speech.GeminiLiveSpeechEngine

/**
 * Process-wide handle on the live agent.
 *
 * [MainActivity] creates or reuses an [AgentOrchestrator], and the
 * on-device bridge (see [PulseMcpServer]) is process-scoped: it must always point
 * at whatever orchestrator is currently active. Attaching here is what keeps the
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

    fun getOrCreate(context: Context): AgentOrchestrator {
        orchestrator?.let { return it }
        return synchronized(this) {
            orchestrator?.let { return it }
            val appCtx = context.applicationContext
            val speechEngine = GeminiLiveSpeechEngine(appCtx)
            val executionEngine = MobilerunExecutionEngine(appCtx)
            val firewall = ActionFirewall(
                strictMode = ActionFirewall.loadStrictMode(appCtx)
            )
            // One planner instance serves both the turn-level plan and the agent
            // loop's step decisions, so they share conversation history.
            val sharedPlanner = GeminiAgentPlanner(context = appCtx)
            val newOrchestrator = AgentOrchestrator(
                speechEngine = speechEngine,
                executionEngine = executionEngine,
                taskPlanner = TaskPlanner(sharedPlanner),
                firewall = firewall,
                appContext = appCtx,
                agentPlanner = sharedPlanner
            )
            attach(appCtx, newOrchestrator)
            newOrchestrator
        }
    }
}
