package com.example.assistant

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.agent.AgentOrchestrator
import com.example.mcp.AgentRuntime
import com.example.ui.AssistOverlay

/**
 * Official Assist Activity invoked when the user triggers the assist action
 * (e.g. long-pressing the side key, power button, or assist gesture).
 *
 * Rather than opening a full-screen console that disrupts the user's workflow,
 * AssistActivity hovers a floating assistant capsule with the Aurora Orb over the screen,
 * listens to the voice command, executes the planned actions in the background, reports
 * truthful facts and status, and dismisses cleanly.
 */
class AssistActivity : ComponentActivity() {

    private lateinit var orchestrator: AgentOrchestrator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        orchestrator = AgentRuntime.getOrCreate(this)

        handleAssistTrigger(intent)

        setContent {
            AssistOverlay(
                orchestrator = orchestrator,
                onDismiss = { finish() }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAssistTrigger(intent)
    }

    private fun handleAssistTrigger(intent: Intent?) {
        val shouldListen = intent?.getBooleanExtra("EXTRA_AUTO_LISTEN", true) ?: true
        if (shouldListen) {
            orchestrator.startListening()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (orchestrator.state.value == com.example.agent.PulseState.LISTENING) {
            orchestrator.speechEngine.stopListening()
        }
    }
}
