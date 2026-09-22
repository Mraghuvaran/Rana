package com.example.agent

import android.content.Context
import com.example.mobilerun.ExecutionHandle
import com.example.mobilerun.ExecutionStatus
import com.example.mobilerun.MobileExecutionEngine
import com.example.speech.SpeechEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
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
    private val appContext: Context? = null,
    private val coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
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

    /**
     * Tasks the user has already authorised at the firewall gate.
     *
     * The plan usually contains its own `FIREWALL CHECK` step, which pauses the run a
     * second time. Asking for the same permission twice turns a deliberate act of
     * consent into a reflexive double-tap, so an authorisation is remembered for the
     * life of exactly one task and cleared when the next turn begins.
     */
    private val authorizedTaskIds = mutableSetOf<String>()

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

        // Check if user is speaking a voice confirmation while confirmation is pending.
        //
        // Refusal is checked FIRST and with word boundaries, deliberately. Matching
        // substrings in declaration order used to mean "no, don't send it" contained
        // "send" and therefore *authorized* the send — the one outcome a firewall
        // must never produce.
        if (_state.value == PulseState.CONFIRMATION_REQUIRED) {
            if (REFUSAL.containsMatchIn(lower)) {
                cancelAction()
                return
            }
            if (AUTHORIZATION.containsMatchIn(lower)) {
                confirmAction()
                return
            }
        }

        // A new turn supersedes whatever was running: stop it and clear its plan,
        // otherwise two runs interleave and the timeline reports the wrong task.
        abandonActiveExecution()
        authorizedTaskIds.clear()

        _state.value = PulseState.THINKING
        _statusMessage.value = "Working out how to do that…"

        // 1. UNDERSTAND & PLAN (Calling real Gemini API if configured, with resilient fallbacks)
        val deviceContext = appContext?.let { DeviceStateReader.read(it) }
        val task = taskPlanner.planAsync(userPrompt = userText, deviceContext = deviceContext)
        _currentTask.value = task

        // 1b. READ-BACK: a question about the device is answered from sensors,
        // never executed and never firewalled. Reading has no side effects.
        if (task.isReadBack) {
            val ctx = appContext
            val answer = if (ctx != null) {
                DeviceStateReader.compose(task.readBackFacts, ctx)
            } else {
                "I can't read the device state right now."
            }
            _state.value = PulseState.SUCCESS
            _statusMessage.value = answer
            speechEngine.speak(answer)
            return
        }

        // 1c. EMPTY PLAN: If offline and unable to plan atomic device steps, report honestly
        if (task.plannedSteps.isEmpty()) {
            _state.value = PulseState.IDLE
            val msg = "I couldn't plan that action in offline mode."
            _statusMessage.value = msg
            speechEngine.speak(msg)
            return
        }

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
                    val what = firewallEval.payload?.take(30)?.trim().takeIf { !it.isNullOrBlank() }
                        ?: "this purchase"
                    "This is a high risk action for $what. Say confirm to authorize."
                } else {
                    val who = task.payloadPreview?.take(40)?.trim().takeIf { !it.isNullOrBlank() }
                        ?: task.goal.take(60)
                    "Ready to proceed with $who. Say confirm or tap below."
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
        _confirmationPrompt.value = null
        authorizedTaskIds.add(task.id)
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
        // The planning job must die with the refusal. Without this, a turn the user
        // just cancelled kept running in the background: it would finish calling the
        // planner, raise its own confirmation, and could act tens of seconds after
        // the user had already said no.
        orchestratorJob?.cancel()
        orchestratorJob = null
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
        // Collect the engine status instead of polling: no 300ms lag, no battery spin,
        // and the headline tracks the live step title while RUNNING.
        val headlineJob = coroutineScope.launch {
            executionEngine.activeStepTitle.collect { title ->
                if (executionEngine.currentStatus.value == ExecutionStatus.RUNNING &&
                    title.isNotBlank()
                ) {
                    _statusMessage.value = title
                }
            }
        }
        try {
            // The engine sets RUNNING synchronously in start(), so first() suspends
            // until the first terminal-adjacent state rather than returning stale CREATED.
            val terminal = if (executionEngine.currentStatus.value == ExecutionStatus.PAUSED ||
                executionEngine.currentStatus.value == ExecutionStatus.COMPLETED ||
                executionEngine.currentStatus.value == ExecutionStatus.FAILED ||
                executionEngine.currentStatus.value == ExecutionStatus.CANCELLED
            ) {
                executionEngine.currentStatus.value
            } else {
                executionEngine.currentStatus.first {
                    it == ExecutionStatus.PAUSED || it == ExecutionStatus.COMPLETED ||
                        it == ExecutionStatus.FAILED || it == ExecutionStatus.CANCELLED
                }
            }
            when (terminal) {
                ExecutionStatus.PAUSED -> {
                    if (task.id in authorizedTaskIds) {
                        // Authorised at the gate already — this is the plan's own
                        // FIREWALL CHECK step echoing the same permission back.
                        executionEngine.resumeAfterConfirmation(activeExecutionHandle ?: return)
                        monitorExecution(task)
                        return
                    }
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
                    _state.value = PulseState.SUCCESS
                    _statusMessage.value = "Done"
                    // Feed step details back so follow-ups ("open it", "scroll more")
                    // have something to refer to.
                    try {
                        val details = executionEngine.currentSteps.value.mapNotNull { it.detail }
                            .filter { it.isNotBlank() }.take(10)
                        taskPlanner.recordResults(details)
                    } catch (_: Exception) { }
                    // Only speak what we know: the planner's own summary, if it gave
                    // one, otherwise a plain acknowledgement. The old per-app lines
                    // ("Order placed successfully", "Rahul has been notified")
                    // asserted outcomes nobody had verified.
                    val narration = if (!task.resultSummary.isNullOrBlank()) {
                        task.resultSummary
                    } else {
                        "Done."
                    }
                    speechEngine.speak(narration)
                    if (_continuousDialogue.value) {
                        delay(400)
                        startListening()
                    }
                }
                ExecutionStatus.FAILED -> {
                    _state.value = PulseState.ERROR
                    // The engine records the real reason in activeStepTitle
                    // ("Execution failed: <reason>"). Surface it instead of a
                    // generic message so the user knows what actually happened.
                    val reason = executionEngine.activeStepTitle.value
                        .takeIf { it.startsWith("Execution failed") }
                        ?: "Execution failed"
                    _statusMessage.value = reason
                    speechEngine.speak("Sorry. $reason.")
                }
                ExecutionStatus.CANCELLED -> {
                    _state.value = PulseState.IDLE
                    _statusMessage.value = "Stopped"
                }
                else -> {
                    _statusMessage.value = executionEngine.activeStepTitle.value
                }
            }
        } finally {
            headlineJob.cancel()
        }
    }

    fun stopCurrentTask() {
        val handle = activeExecutionHandle
        orchestratorJob?.cancel()
        orchestratorJob = null
        coroutineScope.launch {
            if (handle != null) {
                executionEngine.cancel(handle)
            }
            executionEngine.reset()
            speechEngine.stopSpeaking()
            speechEngine.stopListening()
            _state.value = PulseState.IDLE
            _statusMessage.value = "Ready"
            _confirmationPrompt.value = null
        }
    }

    /** Cancels the owned scope. Call from the host Activity's onDestroy. */
    fun destroy() {
        orchestratorJob?.cancel()
        orchestratorJob = null
        coroutineScope.cancel()
    }

    /**
     * Stops a run that is still going and empties its plan, so the next turn starts
     * from a clean slate. Silently — the user asked for something new, they did not
     * ask to be told the previous thing was abandoned.
     */
    private suspend fun abandonActiveExecution() {
        val handle = activeExecutionHandle
        if (handle != null) {
            val status = executionEngine.currentStatus.value
            if (status == ExecutionStatus.RUNNING || status == ExecutionStatus.PAUSED) {
                executionEngine.cancel(handle)
            }
        }
        activeExecutionHandle = null
        _confirmationPrompt.value = null
        executionEngine.reset()
    }

    private companion object {
        /** "no", "don't", "cancel", "stop" — anything that must beat an authorization. */
        val REFUSAL = Regex(
            "\\b(no|nope|nah|cancel|stop|abort|wait|hold on|don['’]?t|do not|dont|never mind|nevermind|wrong one)\\b",
            RegexOption.IGNORE_CASE
        )

        /** Whole words only: "Send Sarah…" is not an answer to "do you confirm?". */
        val AUTHORIZATION = Regex(
            "\\b(yes|yeah|yep|yup|confirm|confirmed|okay|ok|proceed|approve|authorized|authorize|go ahead|do it)\\b",
            RegexOption.IGNORE_CASE
        )
    }
}
