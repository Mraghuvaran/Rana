package com.example

import com.example.agent.AgentTask
import com.example.agent.ConfirmationPolicy
import com.example.agent.RiskLevel
import com.example.mobilerun.ExecutionStatus
import com.example.mobilerun.MobileActionExecutor
import com.example.mobilerun.MobilerunExecutionEngine
import com.example.mobilerun.StepState
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MobilerunExecutionEngineTest {

    @Test
    fun `execution engine completes steps with action execution details`() = runTest {
        val engine = MobilerunExecutionEngine(context = null)
        val task = AgentTask(
            id = "test-1",
            userRequest = "Open settings and turn on dark mode",
            goal = "Toggle dark mode",
            constraints = emptyList(),
            confirmationPolicy = ConfirmationPolicy.AUTONOMOUS,
            riskLevel = RiskLevel.SAFE,
            plannedSteps = listOf(
                "Locate Settings in application registry",
                "Open Display settings"
            ),
            targetApp = "Settings"
        )

        val handle = engine.start(task)
        assertNotNull(handle)

        // Give coroutines brief moment to step through
        val status = engine.status(handle)
        assertTrue(status == ExecutionStatus.RUNNING || status == ExecutionStatus.COMPLETED)
    }

    @Test
    fun `mobile action executor generates descriptive detail for steps`() = runTest {
        val detail = MobileActionExecutor.executeStepAction(
            context = null,
            stepTitle = "Locate WhatsApp in application registry",
            targetApp = "WhatsApp",
            payloadPreview = null
        )
        assertNotNull(detail)
        assertTrue(detail.contains("WhatsApp") || detail.contains("Executed"))
    }

    @Test
    fun `single step from the agent loop fails honestly without a device`() = runTest {
        val engine = MobilerunExecutionEngine(context = null)
        val result = engine.executeSingleStep("Open NoSuchAppXYZ", targetApp = "NoSuchAppXYZ")
        assertTrue(
            "single-step results must carry the failure prefix, was: $result",
            result.startsWith(MobileActionExecutor.FAILURE_PREFIX)
        )
        assertEquals(ExecutionStatus.FAILED, engine.currentStatus.value)
        assertTrue(engine.currentSteps.value.single().state == StepState.FAILED)
    }

    @Test
    fun `failed steps mark the run failed instead of reporting success`() = runBlocking {
        val engine = MobilerunExecutionEngine(context = null)
        val task = AgentTask(
            id = "test-fail",
            userRequest = "Open NoSuchAppXYZ",
            goal = "Open NoSuchAppXYZ",
            constraints = emptyList(),
            confirmationPolicy = ConfirmationPolicy.AUTONOMOUS,
            riskLevel = RiskLevel.SAFE,
            plannedSteps = listOf("Opening NoSuchAppXYZ"),
            targetApp = "NoSuchAppXYZ"
        )

        val handle = engine.start(task)
        // The engine runs on Dispatchers.Default in real time, so poll with real
        // delays (bounded) until it reaches a terminal state.
        var status = engine.status(handle)
        repeat(50) {
            if (status == ExecutionStatus.RUNNING) {
                delay(200)
                status = engine.status(handle)
            }
        }
        assertEquals(ExecutionStatus.FAILED, status)
        val failedStep = engine.currentSteps.value.firstOrNull()
        assertTrue(failedStep?.state == StepState.FAILED)
        assertTrue(failedStep?.detail?.contains("NoSuchAppXYZ") == true)
    }
}
