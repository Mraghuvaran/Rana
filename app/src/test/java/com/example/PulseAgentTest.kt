package com.example

import com.example.agent.ActionFirewall
import com.example.agent.ConfirmationPolicy
import com.example.agent.DeviceContext
import com.example.agent.RiskLevel
import com.example.agent.TaskPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PulseAgentTest {

    private lateinit var planner: TaskPlanner
    private lateinit var firewall: ActionFirewall

    @Before
    fun setup() {
        planner = TaskPlanner()
        firewall = ActionFirewall()
    }

    @Test
    fun `whatsapp messaging task is classified sensitive and requires confirmation`() {
        val task = planner.plan("Send Rahul a WhatsApp saying I'm running 20 minutes late")

        assertEquals("WhatsApp", task.targetApp)
        assertEquals(RiskLevel.SENSITIVE, task.riskLevel)
        assertTrue(task.payloadPreview?.contains("20 minutes late") == true)

        val eval = firewall.evaluate(task)
        assertTrue(eval is ActionFirewall.Evaluation.RequiresConfirmation)
        val confirmation = eval as ActionFirewall.Evaluation.RequiresConfirmation
        assertEquals(RiskLevel.SENSITIVE, confirmation.riskLevel)
    }

    @Test
    fun `flight comparison task executes autonomously as safe`() {
        val prompt = "Find the cheapest flight from Bangalore to Delhi this Friday after 6 PM, show me the three best options, and don't book anything"
        val task = planner.plan(prompt)

        assertEquals("Flight Search", task.targetApp)
        assertEquals(RiskLevel.SAFE, task.riskLevel)

        val eval = firewall.evaluate(task)
        assertTrue("Safe tasks should be allowed autonomously", eval is ActionFirewall.Evaluation.AllowedAutonomously)
    }

    @Test
    fun `purchase task is classified high risk and always requires explicit authorization`() {
        val prompt = "Buy these running shoes for ₹2,499"
        val task = planner.plan(prompt)

        assertEquals(RiskLevel.HIGH_RISK, task.riskLevel)
        assertEquals(ConfirmationPolicy.ALWAYS_ASK, task.confirmationPolicy)

        val eval = firewall.evaluate(task)
        assertTrue(eval is ActionFirewall.Evaluation.RequiresConfirmation)
        val confirmation = eval as ActionFirewall.Evaluation.RequiresConfirmation
        assertEquals(RiskLevel.HIGH_RISK, confirmation.riskLevel)
    }

    @Test
    fun `strict mode requires confirmation for all actions including safe ones`() {
        val strictFirewall = ActionFirewall(strictMode = true)
        val task = planner.plan("Open Maps and navigate home")

        assertEquals(RiskLevel.SAFE, task.riskLevel)
        val eval = strictFirewall.evaluate(task)
        assertTrue("Strict mode should intercept safe actions", eval is ActionFirewall.Evaluation.RequiresConfirmation)
    }

    @Test
    fun `locked device context requires confirmation even for sensitive background tasks`() {
        val lockedContext = DeviceContext(isDeviceLocked = true, isInteractive = false)
        val task = planner.plan("Create a meeting tomorrow at 3 PM called Product Review", deviceContext = lockedContext)

        val eval = firewall.evaluate(task, lockedContext)
        assertTrue(eval is ActionFirewall.Evaluation.RequiresConfirmation)
    }

    @Test
    fun `conversational continuity resolves follow up query`() {
        // First run flight search
        planner.plan("Find the cheapest flight from Bangalore to Delhi this Friday after 6 PM, show me the three best options, and don't book anything")

        // Follow up query
        val followUp = planner.plan("Open the second one")
        assertTrue(followUp.goal.contains("option #2", ignoreCase = true))
    }
}
