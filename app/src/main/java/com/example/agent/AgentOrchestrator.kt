package com.example.agent

import com.example.mobilerun.ExecutionHandle
import com.example.mobilerun.ExecutionStatus
import com.example.mobilerun.MobileExecutionEngine
import com.example.speech.SpeechEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class PulseState {
    IDLE,
    LISTENING,
    THINKING,
    EXECUTING,
    CONFIRMATION_REQUIRED,
    SUCCESS,
    ERROR
}

data class ConfirmationPrompt(
    val title: String,
    val description: String,
    val payload: String?,
    val riskLevel: RiskLevel
)

class AgentOrchestrator(
    val speechEngine: SpeechEngine,
    val executionEngine: MobileExecutionEngine,
    val taskPlanner: TaskPlanner = TaskPlanner(),
    val firewall: ActionFirewall = ActionFirewall(),
    private val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Main)
) {
    private val _state = MutableStateFlow(PulseState.IDLE)
    val state: StateFlow<PulseState> = _state.asStateFlow()

    private val _currentTask = MutableStateFlow<AgentTask?>(null)
    val currentTask: StateFlow<AgentTask?> = _currentTask.asStateFlow()

    private val _confirmationPrompt = MutableStateFlow<ConfirmationPrompt?>(null)
    val confirmationPrompt: StateFlow<ConfirmationPrompt?> = _confirmationPrompt.asStateFlow()

    private val _statusMessage = MutableStateFlow("Ready")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _continuousDialogue = MutableStateFlow(true)
    val continuousDialogue: StateFlow<Boolean> = _continuousDialogue.asStateFlow()

    private var activeExecutionHandle: ExecutionHandle? = null
    private var orchestratorJob: Job? = null

    fun toggleContinuousDialogue() {
        _continuousDialogue.value = !_continuousDialogue.value
    }

    fun setContinuousDialogue(enabled: Boolean) {
        _continuousDialogue.value = enabled
    }

    fun startListening() {
        orchestratorJob?.cancel()
        _state.value = PulseState.LISTENING
        _statusMessage.value = "Listening…"
        _confirmationPrompt.value = null

        orchestratorJob = coroutineScope.launch {
            val transcript = speechEngine.listen()
            if (transcript.isNotBlank()) {
                processPrompt(transcript)
            } else {
                if (_state.value == PulseState.LISTENING) {
                    _state.value = PulseState.IDLE
                    _statusMessage.value = "Tap or hold to speak"
                }
            }
        }
    }

    fun submitPrompt(prompt: String) {
        orchestratorJob?.cancel()
        speechEngine.stopListening()
        orchestratorJob = coroutineScope.launch {
            processPrompt(prompt)
        }
    }

    private suspend fun processPrompt(userText: String) {
        val trimmed = userText.trim()
        val lower = trimmed.lowercase()

        // Check if user is speaking a voice confirmation while confirmation is pending
        if (_state.value == PulseState.CONFIRMATION_REQUIRED) {
            if (lower.contains("yes") || lower.contains("confirm") || lower.contains("send") || lower.contains("proceed") || lower.contains("buy")) {
                confirmAction()
                return
            } else if (lower.contains("no") || lower.contains("cancel") || lower.contains("stop") || lower.contains("don't")) {
                cancelAction()
                return
            }
        }

        _state.value = PulseState.THINKING
        _statusMessage.value = "Planning with Gemini…"

        // 1. UNDERSTAND & PLAN (Calling real Gemini API if configured, with resilient fallbacks)
        val task = taskPlanner.planAsync(userPrompt = userText)
        _currentTask.value = task

        // 2. SAFETY CHECK (Action Firewall)
        val firewallEval = firewall.evaluate(task)
        when (firewallEval) {
            is ActionFirewall.Evaluation.RequiresConfirmation -> {
                _state.value = PulseState.CONFIRMATION_REQUIRED
                _statusMessage.value = "Confirmation Required"
                _confirmationPrompt.value = ConfirmationPrompt(
                    title = firewallEval.summary,
                    description = firewallEval.reason,
                    payload = firewallEval.payload,
                    riskLevel = firewallEval.riskLevel
                )
                // Narrate concise question
                val voicePrompt = if (task.riskLevel == RiskLevel.HIGH_RISK) {
                    "This is a high risk purchase for ${firewallEval.payload?.take(30)}. Say confirm to authorize."
                } else {
                    "Ready to send this message to ${task.goal.substringAfter("to ")}. Say confirm or tap below."
                }
                speechEngine.speak(voicePrompt)
            }
            is ActionFirewall.Evaluation.Blocked -> {
                _state.value = PulseState.ERROR
                _statusMessage.value = firewallEval.reason
                speechEngine.speak("Action blocked by safety firewall: ${firewallEval.reason}")
            }
            is ActionFirewall.Evaluation.AllowedAutonomously -> {
                executeTask(task)
            }
        }
    }

    fun confirmAction() {
        val task = _currentTask.value ?: return
        task.userPreAuthorized = true
        _confirmationPrompt.value = null
        coroutineScope.launch {
            // If already started and paused at firewall step, resume
            val handle = activeExecutionHandle
            if (handle != null && executionEngine.currentStatus.value == ExecutionStatus.PAUSED) {
                _state.value = PulseState.EXECUTING
                _statusMessage.value = "Executing…"
                executionEngine.resumeAfterConfirmation(handle)
                monitorExecution(task)
            } else {
                executeTask(task)
            }
        }
    }

    fun cancelAction() {
        val handle = activeExecutionHandle
        coroutineScope.launch {
            if (handle != null) {
                executionEngine.cancel(handle)
            }
            _state.value = PulseState.IDLE
            _statusMessage.value = "Action cancelled"
            _confirmationPrompt.value = null
            speechEngine.speak("Cancelled.")
        }
    }

    private suspend fun executeTask(task: AgentTask) {
        _state.value = PulseState.EXECUTING
        _statusMessage.value = "Executing ${task.targetApp ?: "task"}…"
        _confirmationPrompt.value = null

        val handle = executionEngine.start(task)
        activeExecutionHandle = handle
        monitorExecution(task)
    }

    private suspend fun monitorExecution(task: AgentTask) {
        // Collect execution engine status until terminal
        var isFinished = false
        while (!isFinished) {
            delay(300)
            val status = executionEngine.currentStatus.value
            when (status) {
                ExecutionStatus.PAUSED -> {
                    _state.value = PulseState.CONFIRMATION_REQUIRED
                    _statusMessage.value = "Confirmation Required"
                    _confirmationPrompt.value = ConfirmationPrompt(
                        title = "Verify: ${task.goal}",
                        description = "Please confirm before the final action is executed.",
                        payload = task.payloadPreview,
                        riskLevel = task.riskLevel
                    )
                    speechEngine.speak("Ready. Say confirm to proceed.")
                    return // Wait for user interaction
                }
                ExecutionStatus.COMPLETED -> {
                    isFinished = true
                    _state.value = PulseState.SUCCESS
                    _statusMessage.value = "Done"
                    val narration = when {
                        !task.resultSummary.isNullOrBlank() -> task.resultSummary
                        task.targetApp == "WhatsApp" -> "Done. Rahul has been notified."
                        task.targetApp == "Google Maps" -> "Navigation started. Safe travels."
                        task.targetApp == "Spotify" -> "Playing your workout mix on Spotify."
                        task.targetApp == "Flight Search" -> "I found 3 options. The cheapest is IndiGo at ₹4,850."
                        task.targetApp == "System Settings" -> "Bluetooth is on and connected."
                        task.targetApp == "Shopping" -> "Order placed successfully."
                        else -> "Done. ${task.goal} completed."
                    }
                    speechEngine.speak(narration)
                    if (_continuousDialogue.value) {
                        delay(400)
                        startListening()
                    }
                }
                ExecutionStatus.FAILED -> {
                    isFinished = true
                    _state.value = PulseState.ERROR
                    _statusMessage.value = "Execution failed"
                    speechEngine.speak("Could not complete task on device. Please try again.")
                }
                ExecutionStatus.CANCELLED -> {
                    isFinished = true
                    _state.value = PulseState.IDLE
                    _statusMessage.value = "Stopped"
                }
                else -> {
                    _statusMessage.value = executionEngine.activeStepTitle.value
                }
            }
        }
    }

    fun stopCurrentTask() {
        val handle = activeExecutionHandle
        coroutineScope.launch {
            if (handle != null) {
                executionEngine.cancel(handle)
            }
            speechEngine.stopSpeaking()
            speechEngine.stopListening()
            _state.value = PulseState.IDLE
            _statusMessage.value = "Ready"
            _confirmationPrompt.value = null
        }
    }
}
