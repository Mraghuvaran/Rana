package com.example.mobilerun

import android.content.Context
import com.example.agent.AgentTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

class MobilerunExecutionEngine(
    private val context: Context? = null,
    private val coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) : MobileExecutionEngine {

    private val _currentSteps = MutableStateFlow<List<ExecutionStep>>(emptyList())
    override val currentSteps: StateFlow<List<ExecutionStep>> = _currentSteps.asStateFlow()

    private val _currentStatus = MutableStateFlow(ExecutionStatus.CREATED)
    override val currentStatus: StateFlow<ExecutionStatus> = _currentStatus.asStateFlow()

    private val _activeStepTitle = MutableStateFlow("")
    override val activeStepTitle: StateFlow<String> = _activeStepTitle.asStateFlow()

    private var activeJob: Job? = null
    private var activeHandle: ExecutionHandle? = null
    private var confirmationDeferred: CompletableDeferred<Boolean>? = null

    override suspend fun start(task: AgentTask): ExecutionHandle {
        activeJob?.cancel()
        val handleId = UUID.randomUUID().toString().take(6)
        val handle = ExecutionHandle(taskId = task.id, handleId = handleId)
        activeHandle = handle

        val steps = task.plannedSteps.mapIndexed { index, stepTitle ->
            ExecutionStep(
                index = index,
                title = stepTitle,
                state = if (index == 0) StepState.RUNNING else StepState.PENDING
            )
        }
        _currentSteps.value = steps
        _currentStatus.value = ExecutionStatus.RUNNING
        _activeStepTitle.value = steps.firstOrNull()?.title ?: "Starting execution"

        activeJob = coroutineScope.launch {
            try {
                for (i in steps.indices) {
                    val step = _currentSteps.value[i]
                    _activeStepTitle.value = step.title

                    // Update steps: current is RUNNING
                    _currentSteps.value = _currentSteps.value.mapIndexed { idx, s ->
                        when {
                            idx < i -> s.copy(state = StepState.COMPLETED)
                            idx == i -> s.copy(state = StepState.RUNNING)
                            else -> s.copy(state = StepState.PENDING)
                        }
                    }

                    var stepDetail: String? = null

                    // Check if this step requires confirmation pause
                    if (step.title.contains("FIREWALL CHECK", ignoreCase = true) ||
                        step.title.contains("Awaiting confirmation", ignoreCase = true)) {
                        _currentStatus.value = ExecutionStatus.PAUSED
                        confirmationDeferred = CompletableDeferred()
                        // A paused run must not live forever: 5 minutes with no
                        // answer auto-cancels so a stale confirmation can't fire later.
                        val confirmed = withTimeoutOrNull(300_000L) {
                            confirmationDeferred?.await()
                        } ?: false
                        if (!confirmed) {
                            _currentSteps.value = _currentSteps.value.mapIndexed { idx, s ->
                                if (idx == i) s.copy(state = StepState.FAILED, detail = "Action cancelled by user") else s
                            }
                            _currentStatus.value = ExecutionStatus.CANCELLED
                            _activeStepTitle.value = "Action cancelled"
                            return@launch
                        }
                        _currentStatus.value = ExecutionStatus.RUNNING
                        stepDetail = "User confirmed action"
                    } else {
                        // Execute mobile device or accessibility action, bounded so
                        // one hung screen read can't wedge the whole run.
                        stepDetail = withTimeoutOrNull(30_000L) {
                            MobileActionExecutor.executeStepAction(
                                context = context,
                                stepTitle = step.title,
                                targetApp = task.targetApp,
                                payloadPreview = task.payloadPreview
                            )
                        } ?: (MobileActionExecutor.FAILURE_PREFIX + "the step timed out after 30 seconds")
                    }

                    // A FAILED: prefix means the step genuinely did not happen.
                    // Mark it failed and stop: reporting success here is a lie.
                    if (stepDetail.startsWith(MobileActionExecutor.FAILURE_PREFIX)) {
                        val reason = stepDetail.removePrefix(MobileActionExecutor.FAILURE_PREFIX)
                        _currentSteps.value = _currentSteps.value.mapIndexed { idx, s ->
                            if (idx == i) s.copy(state = StepState.FAILED, detail = reason) else s
                        }
                        _currentStatus.value = ExecutionStatus.FAILED
                        _activeStepTitle.value = "Execution failed: $reason"
                        return@launch
                    }

                    // Mark completed with action detail
                    _currentSteps.value = _currentSteps.value.mapIndexed { idx, s ->
                        if (idx == i) s.copy(state = StepState.COMPLETED, detail = stepDetail) else s
                    }
                }

                _currentStatus.value = ExecutionStatus.COMPLETED
                _activeStepTitle.value = "Completed successfully"
            } catch (e: CancellationException) {
                _currentStatus.value = ExecutionStatus.CANCELLED
                _activeStepTitle.value = "Execution stopped"
            } catch (e: Exception) {
                _currentStatus.value = ExecutionStatus.FAILED
                _activeStepTitle.value = "Execution failed: ${e.message}"
            }
        }

        return handle
    }

    /**
     * Runs a single step and suspends for its real outcome, returning the step
     * detail — or [MobileActionExecutor.FAILURE_PREFIX] + reason when the step
     * genuinely did not happen. This backs the orchestrator's
     * decide → act → observe loop; the multi-step [start] pipeline is untouched.
     *
     * The step is *appended* to the visible timeline rather than replacing it, so
     * a looped run shows everything it tried, in order. Status returns to
     * RUNNING on the next call: a looped run is a sequence of single-step runs.
     */
    suspend fun executeSingleStep(
        stepTitle: String,
        targetApp: String? = null,
        payloadPreview: String? = null
    ): String {
        val index = _currentSteps.value.size
        _currentSteps.value = _currentSteps.value +
            ExecutionStep(index = index, title = stepTitle, state = StepState.RUNNING)
        _currentStatus.value = ExecutionStatus.RUNNING
        _activeStepTitle.value = stepTitle

        // Bounded so one hung screen read can't wedge the loop, same rule as start().
        val detail = withTimeoutOrNull(30_000L) {
            MobileActionExecutor.executeStepAction(
                context = context,
                stepTitle = stepTitle,
                targetApp = targetApp,
                payloadPreview = payloadPreview
            )
        } ?: (MobileActionExecutor.FAILURE_PREFIX + "the step timed out after 30 seconds")

        val failed = detail.startsWith(MobileActionExecutor.FAILURE_PREFIX)
        val recordedDetail =
            if (failed) detail.removePrefix(MobileActionExecutor.FAILURE_PREFIX) else detail
        _currentSteps.value = _currentSteps.value.map {
            if (it.index == index) {
                it.copy(
                    state = if (failed) StepState.FAILED else StepState.COMPLETED,
                    detail = recordedDetail
                )
            } else it
        }
        if (failed) {
            _currentStatus.value = ExecutionStatus.FAILED
            _activeStepTitle.value = "Execution failed: $recordedDetail"
        } else {
            _currentStatus.value = ExecutionStatus.COMPLETED
        }
        return detail
    }

    override suspend fun status(handle: ExecutionHandle): ExecutionStatus {
        return _currentStatus.value
    }

    override suspend fun cancel(handle: ExecutionHandle) {
        confirmationDeferred?.complete(false)
        activeJob?.cancel()
        _currentStatus.value = ExecutionStatus.CANCELLED
        _activeStepTitle.value = "Task cancelled by user"
    }

    override suspend fun resumeAfterConfirmation(handle: ExecutionHandle) {
        confirmationDeferred?.complete(true)
    }

    override fun reset() {
        activeJob?.cancel()
        activeJob = null
        activeHandle = null
        confirmationDeferred?.complete(false)
        confirmationDeferred = null
        _currentSteps.value = emptyList()
        _currentStatus.value = ExecutionStatus.CREATED
        _activeStepTitle.value = ""
    }
}
