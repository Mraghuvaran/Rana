package com.example.mobilerun

import com.example.agent.AgentTask
import kotlinx.coroutines.flow.StateFlow

interface MobileExecutionEngine {
    val currentSteps: StateFlow<List<ExecutionStep>>
    val currentStatus: StateFlow<ExecutionStatus>
    val activeStepTitle: StateFlow<String>

    suspend fun start(task: AgentTask): ExecutionHandle
    suspend fun status(handle: ExecutionHandle): ExecutionStatus
    suspend fun cancel(handle: ExecutionHandle)

    suspend fun resumeAfterConfirmation(handle: ExecutionHandle)

    /**
     * Clears the previous run's plan. A new turn must not inherit the old timeline:
     * showing a stale plan next to today's confirmation question misrepresents what
     * is about to happen.
     */
    fun reset()
}
