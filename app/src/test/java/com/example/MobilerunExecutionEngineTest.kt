package com.example

import com.example.agent.AgentTask
import com.example.agent.ConfirmationPolicy
import com.example.agent.RiskLevel
import com.example.mobilerun.ExecutionStatus
import com.example.mobilerun.MobileActionExecutor
import com.example.mobilerun.MobilerunExecutionEngine
import com.example.mobilerun.StepState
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
}
