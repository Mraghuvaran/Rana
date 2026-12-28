package com.example.agent

import android.content.Context
import com.example.gemini.GeminiAgentPlanner
import com.example.mobilerun.ExecutionHandle
import com.example.mobilerun.ExecutionStatus
import com.example.mobilerun.MobileActionExecutor
import com.example.mobilerun.MobileExecutionEngine
import com.example.mobilerun.MobilerunExecutionEngine
import com.example.speech.SpeechEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
    /**
     * The step-by-step decider behind the agent loop. Shared with [taskPlanner]
     * by the runtime so planning history and loop decisions see the same
     * conversation. The default keeps existing construction sites source-compatible.
     */
    private val agentPlanner: GeminiAgentPlanner = GeminiAgentPlanner(),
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

    /**
     * Non-null while the agent loop is parked at a firewall gate mid-run.
     * [confirmAction] completes it `true`, [cancelAction] completes it `false`
     * (and kills the loop's job). A 5-minute timeout auto-refuses so a stale
     * confirmation can't fire an action the user has forgotten about.
     */
    private var loopConfirmation: CompletableDeferred<Boolean>? = null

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
            val msg = task.resultSummary?.takeIf { it.isNotBlank() }
                ?: "I couldn't plan that action offline. Please connect to the internet or try a device command like 'call Mom' or 'open camera'."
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
                runAgentLoop(task, trimmed)
            }
        }
    }

    fun confirmAction() {
        val task = _currentTask.value ?: return
        _confirmationPrompt.value = null
        authorizedTaskIds.add(task.id)
        // The agent loop parks on a deferred instead of an engine pause: resume it
        // in place so it continues with the step the user just authorised.
        val pendingLoop = loopConfirmation
        if (pendingLoop != null && pendingLoop.isActive) {
            loopConfirmation = null
            _state.value = PulseState.EXECUTING
            _statusMessage.value = "Executing…"
            pendingLoop.complete(true)
            return
        }
        coroutineScope.launch {
            // If already started and paused at firewall step, resume
            val handle = activeExecutionHandle
            if (handle != null && executionEngine.currentStatus.value == ExecutionStatus.PAUSED) {
                _state.value = PulseState.EXECUTING
                _statusMessage.value = "Executing…"
                executionEngine.resumeAfterConfirmation(handle)
                monitorExecution(task)
            } else {
                runAgentLoop(task, task.userRequest)
            }
        }
    }

    fun cancelAction() {
        val handle = activeExecutionHandle
        // Refuse a parked loop gate before killing the job, so a loop that
        // outlives its job can never read a stale authorisation.
        loopConfirmation?.complete(false)
        loopConfirmation = null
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

    /**
     * The decide → act → observe loop. The planner decides ONE step at a time from
     * the goal, the history of what already happened, and a live device snapshot;
     * the firewall vets that step; the engine performs it; the real outcome —
     * including honest `FAILED:` results — is appended to the history the next
     * decision sees. The loop ends when the planner says the goal is done, when a
     * step cannot be made to work, or when the step budget runs out.
     *
     * `null` (or the literal "DONE") from the planner means *goal complete*. A
     * planner that cannot be reached at all looks identical, so before anything
     * has run, a no-decision falls back to the static plan rather than claiming
     * victory over work that never happened.
     */
    private suspend fun runAgentLoop(task: AgentTask, userPrompt: String) {
        val engine = executionEngine as? MobilerunExecutionEngine
        if (engine == null) {
            // Test doubles and any non-device engine keep the static-plan path.
            executeTask(task)
            return
        }

        _state.value = PulseState.EXECUTING
        _statusMessage.value = "Executing ${task.targetApp ?: "task"}…"
        _confirmationPrompt.value = null

        val history = mutableListOf<String>()
        var iterations = 0
        var failedAttempts = 0
        var previousStep: String? = null
        var sameStepCount = 0
        // Screens already visited, by fingerprint -> the iteration that saw them.
        val seenScreens = HashMap<String, Int>()
        var oscillationCount = 0
        var abortMessage: String? = null
        var goalComplete = false

        while (iterations < MAX_LOOP_ITERATIONS) {
            iterations++

            // OBSERVE: a real snapshot, read now — never a cached or invented one.
            val deviceSummary = appContext?.let { ctx ->
                try {
                    DeviceStateReader.summary(ctx)
                } catch (e: Exception) {
                    "Device state unavailable."
                }
            } ?: "Device state unavailable."

            // DECIDE: off the main thread; the decision may hit the network.
            val decided = try {
                withContext(Dispatchers.IO) {
                    agentPlanner.decideNextStep(userPrompt, history.toList(), deviceSummary)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                null
            }
            // DONE is resolved BEFORE the decision is filtered down to null. The two
            // outcomes have to stay distinguishable or completion becomes
            // indistinguishable from "no idea" — which is the bug this split fixes.
            val decidedToken = decided?.trim()
            if (decidedToken != null && decidedToken.equals(DONE_TOKEN, ignoreCase = true)) {
                goalComplete = true
                break
            }
            // ESCALATE is a third outcome: not a step, not completion, and not "no idea".
            // It carries its own reason so the user hears what actually happened.
            if (decidedToken != null && decidedToken.startsWith(ESCALATE_TOKEN, ignoreCase = true)) {
                val reason = decidedToken.substringAfter(":", "").trim()
                abortMessage = if (reason.isBlank()) "I need you to take over from here"
                else "I need you to take over: $reason"
                break
            }
            val step = decidedToken?.takeIf { it.isNotBlank() }

            if (step == null) {
                if (history.isEmpty() && task.plannedSteps.isNotEmpty()) {
                    val firstStep = task.plannedSteps.firstOrNull() ?: ""
                    if (firstStep.startsWith("Neural plan:", ignoreCase = true)) {
                        abortMessage = "I couldn't find an interactive element on screen for that"
                        break
                    }
                    // Nothing has happened and the loop planner produced no first
                    // step (unreachable offline, or no decision). Run the static
                    // plan the turn was scaffolded with — reporting "done" here
                    // would claim success for work that never happened.
                    executeTask(task)
                    return
                }
                // A null decision means "this planner could not decide" — NOT "the goal
                // is met". Only DONE_TOKEN means complete (see the planner contract).
                // Treating null as completion made runs report success having done
                // nothing: the on-device planner returns null when its model is not
                // loaded, the device is locked, inference throws, or it cannot name a
                // tappable element. Say so instead of claiming the work happened.
                abortMessage = "I couldn't decide what to do next on this screen"
                break
            }

            // No-progress guard: the same action requested over and over is a
            // planner that has lost the thread, not a plan.
            if (step.equals(previousStep, ignoreCase = true)) {
                sameStepCount++
            } else {
                previousStep = step
                sameStepCount = 1
            }
            if (sameStepCount >= MAX_SAME_STEP_ATTEMPTS) {
                abortMessage = "Execution failed: \"$step\" was attempted $sameStepCount times without progress"
                break
            }

            // Oscillation guard: an identical-repeat check misses a planner that alternates
            // between two actions. Measured on device — asked to "set an alarm for 7am" the
            // planner tapped an alarm row and collapsed it, eight times, changing the screen
            // every step and returning to a state it had already been in. Screen fingerprints
            // catch that: a screen seen before, two or more steps ago, means no net progress.
            val hereNow = screenFingerprint()
            if (hereNow != null) {
                val seenAt = seenScreens[hereNow]
                if (seenAt != null && iterations - seenAt >= 2) {
                    oscillationCount++
                } else {
                    seenScreens[hereNow] = iterations
                }
                if (oscillationCount >= MAX_OSCILLATIONS) {
                    abortMessage = "I was going back and forth without making progress"
                    break
                }
            }

            // FIREWALL: the step is vetted on its own, inheriting the task's risk
            // class. A plan-level FIREWALL CHECK token is a request to pause here.
            val stepTask = AgentTask(
                id = task.id,
                userRequest = userPrompt,
                goal = step,
                deviceContext = task.deviceContext,
                confirmationPolicy = task.confirmationPolicy,
                riskLevel = task.riskLevel,
                plannedSteps = listOf(step),
                targetApp = task.targetApp,
                payloadPreview = task.payloadPreview
            )
            val evaluation = firewall.evaluate(stepTask)
            if (evaluation is ActionFirewall.Evaluation.Blocked) {
                _state.value = PulseState.ERROR
                _statusMessage.value = evaluation.reason
                speechEngine.speak("Action blocked by safety firewall: ${evaluation.reason}")
                return
            }
            val isFirewallToken = step.contains("FIREWALL CHECK", ignoreCase = true)
            // The firewall's own verdict is the gate — never the token's
            // presence. A small planner model emits "FIREWALL CHECK" as a
            // reflex even on SAFE/AUTONOMOUS goals; gating on that alone made
            // benign runs ask paperwork questions the firewall had already
            // cleared. SENSITIVE/HIGH_RISK still arrive here as
            // RequiresConfirmation, so the real gates are untouched.
            val needsConsent = evaluation is ActionFirewall.Evaluation.RequiresConfirmation
            if (needsConsent && task.id !in authorizedTaskIds) {
                val confirmed = requestLoopConfirmation(
                    task, step,
                    evaluation as? ActionFirewall.Evaluation.RequiresConfirmation
                )
                if (!confirmed) return // refusal/timeout already reported honestly
                authorizedTaskIds.add(task.id)
                _state.value = PulseState.EXECUTING
                _statusMessage.value = "Executing…"
            }
            if (isFirewallToken) {
                // The token is a gate, not an action: the verdict was the whole step.
                history += "$step → ${if (needsConsent) "confirmed by user" else "allowed by firewall"}"
                continue
            }

            // ACT + OBSERVE: the outcome, success or FAILED:, goes into history.
            _statusMessage.value = step
            val detail = engine.executeSingleStep(step, task.targetApp, task.payloadPreview)
            history += "$step → $detail"
            if (detail.startsWith(MobileActionExecutor.FAILURE_PREFIX)) {
                failedAttempts++
                if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
                    abortMessage = "Execution failed: ${detail.removePrefix(MobileActionExecutor.FAILURE_PREFIX)}"
                    break
                }
                // Otherwise the failure stays in history and the planner decides
                // whether a different route can still reach the goal.
            }
        }

        if (!goalComplete && abortMessage == null) {
            abortMessage = "Stopped before finishing: the $MAX_LOOP_ITERATIONS-step limit was reached"
        }
        finishAgentLoop(task, history, abortMessage)
    }

    /**
     * Parks the loop at a firewall gate until the user answers. Mirrors the
     * engine's own pause rule: five minutes with no answer is a refusal, so a
     * stale confirmation can never fire an action later.
     */
    private suspend fun requestLoopConfirmation(
        task: AgentTask,
        step: String,
        evaluation: ActionFirewall.Evaluation.RequiresConfirmation?
    ): Boolean {
        _state.value = PulseState.CONFIRMATION_REQUIRED
        _statusMessage.value = "Confirmation Required"
        _confirmationPrompt.value = if (evaluation != null) {
            ConfirmationPrompt(
                title = evaluation.summary,
                description = evaluation.reason,
                payload = evaluation.payload,
                riskLevel = evaluation.riskLevel
            )
        } else {
            ConfirmationPrompt(
                title = "Verify: ${task.goal}",
                description = "Please confirm before this action is executed.",
                payload = task.payloadPreview,
                riskLevel = task.riskLevel
            )
        }
        val who = task.payloadPreview?.take(40)?.trim().takeIf { !it.isNullOrBlank() } ?: step
        speechEngine.speak("Ready to proceed with $who. Say confirm or tap below.")

        val deferred = CompletableDeferred<Boolean>()
        loopConfirmation = deferred
        val confirmed = try {
            withTimeoutOrNull(CONFIRMATION_TIMEOUT_MS) { deferred.await() } == true
        } finally {
            loopConfirmation = null
        }
        if (!confirmed && _state.value == PulseState.CONFIRMATION_REQUIRED) {
            // Timed out with no answer. An explicit refusal goes through
            // cancelAction, which reports for itself.
            _state.value = PulseState.IDLE
            _statusMessage.value = "Action cancelled"
            _confirmationPrompt.value = null
        }
        return confirmed
    }

    /**
     * Terminal reporting for the loop. Only two honest endings exist: the planner
     * declared the goal complete (SUCCESS), or it did not (ERROR with the real
     * reason). A run that stopped early is never narrated as success.
     */
    /**
     * A cheap identity for what is on screen: the visible controls and their positions.
     * Used to notice that the agent has returned to a state it already visited, which the
     * identical-step guard cannot see (see MAX_OSCILLATIONS).
     */
    private fun screenFingerprint(): String? = try {
        val service = com.example.accessibility.PulseAccessibilityService.instance.value ?: return null
        service.getVisibleElements()
            .take(40)
            .joinToString("|") { "${it.effectiveLabel}@${it.bounds.left},${it.bounds.top},${it.bounds.right},${it.bounds.bottom}" }
    } catch (_: Exception) {
        null
    }

    private suspend fun finishAgentLoop(task: AgentTask, history: List<String>, abortMessage: String?) {
        // Feed step outcomes back so follow-ups ("open it", "scroll more") have
        // something to refer to.
        try {
            val outcomes = history.map { it.substringAfter("→").trim() }
                .filter { it.isNotBlank() }
                .take(10)
            taskPlanner.recordResults(outcomes)
        } catch (_: Exception) { }

        if (abortMessage != null) {
            _state.value = PulseState.ERROR
            _statusMessage.value = abortMessage
            speechEngine.speak("Sorry. $abortMessage.")
            return
        }
        _state.value = PulseState.SUCCESS
        _statusMessage.value = "Done"
        // Speak only what is known: the plan's own summary, or a plain ack.
        val narration = if (!task.resultSummary.isNullOrBlank()) task.resultSummary else "Done."
        speechEngine.speak(narration)
        if (_continuousDialogue.value) {
            delay(400)
            startListening()
        }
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
        loopConfirmation?.complete(false)
        loopConfirmation = null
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

    /**
     * Internal rather than private: the completion sentinel in here is part of the
     * planner contract, and every planner — on-device and LLM — has to be able to
     * return exactly the same spelling of it.
     */
    internal companion object {
        /** Hard budget for the decide → act → observe loop. */
        const val MAX_LOOP_ITERATIONS = 8

        /** Failures the planner may route around before the run stops honestly. */
        const val MAX_FAILED_ATTEMPTS = 3

        /** The same step requested this many times in a row means no progress. */
        const val MAX_SAME_STEP_ATTEMPTS = 3

        /** A parked firewall gate auto-refuses after this long. */
        const val CONFIRMATION_TIMEOUT_MS = 300_000L

        /** Planner output (besides null) that means the goal is complete. */
        const val DONE_TOKEN = "DONE"

        /**
         * Planner output meaning "stop and hand over to the user" — a locked device, an
         * unavailable planner, or a step the model judges needs a human. Distinct from a
         * null decision, which means the planner simply could not decide.
         */
        const val ESCALATE_TOKEN = "ESCALATE"

        /** Times the screen may return to an earlier state before the run is called off. */
        const val MAX_OSCILLATIONS = 2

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
