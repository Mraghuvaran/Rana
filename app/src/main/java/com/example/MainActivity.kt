package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.example.agent.ActionFirewall
import com.example.agent.AgentOrchestrator
import com.example.agent.TaskPlanner
import com.example.assistant.AssistantRoleManager
import com.example.mobilerun.MobilerunExecutionEngine
import com.example.mcp.AgentRuntime
import com.example.mcp.PulseMcpServer
import com.example.speech.GeminiLiveSpeechEngine
import com.example.ui.PulseScreen
import com.example.ui.theme.MyApplicationTheme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.ui.theme.PulseThemeType

class MainActivity : ComponentActivity() {

    private lateinit var speechEngine: GeminiLiveSpeechEngine
    private lateinit var executionEngine: MobilerunExecutionEngine
    private lateinit var orchestrator: AgentOrchestrator
    private lateinit var roleManager: AssistantRoleManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        roleManager = AssistantRoleManager(this)
        speechEngine = GeminiLiveSpeechEngine(this)
        executionEngine = MobilerunExecutionEngine(this)
        orchestrator = AgentOrchestrator(
            speechEngine = speechEngine,
            executionEngine = executionEngine,
            taskPlanner = TaskPlanner(),
            firewall = ActionFirewall(),
            appContext = applicationContext
        )

        // The bridge is started by PulseApplication (process-scoped). This is a
        // deliberate re-assert: it is idempotent, so rotation cannot flap the
        // socket, and it points the bridge at whichever console is alive now.
        AgentRuntime.attach(this, orchestrator)
        PulseMcpServer.start()

        handleAssistIntent(intent)

        val autoListen = intent?.getBooleanExtra("EXTRA_AUTO_LISTEN", false) == true

        setContent {
            var currentTheme by remember { mutableStateOf(PulseThemeType.AURORA) }
            MyApplicationTheme(themeType = currentTheme) {
                PulseScreen(
                    orchestrator = orchestrator,
                    roleManager = roleManager,
                    autoStartListening = autoListen,
                    currentTheme = currentTheme,
                    onThemeChanged = { currentTheme = it }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAssistIntent(intent)
    }

    private fun handleAssistIntent(intent: Intent?) {
        if (intent == null) return
        val isAssist = intent.action == Intent.ACTION_ASSIST ||
                intent.getBooleanExtra("EXTRA_ASSIST_INVOKED", false) ||
                intent.getBooleanExtra("EXTRA_AUTO_LISTEN", false)
        if (isAssist) {
            orchestrator.startListening()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            // The console is going away for good; the bridge stays listening but
            // reports the agent as unavailable rather than pointing at a dead one.
            AgentRuntime.detach(orchestrator)
        }
        speechEngine.destroy()
    }
}

@Composable
fun Greeting(name: String) {
    // Retained for test compatibility
    androidx.compose.material3.Text(text = "Hello $name!")
}

@Preview(showBackground = true)
@Composable
fun GreetingPreview() {
    MyApplicationTheme { Greeting("Pulse") }
}
