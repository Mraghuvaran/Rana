package com.example

import com.example.agent.ActionFirewall
import com.example.agent.AgentTask
import com.example.agent.ConfirmationPolicy
import com.example.agent.DeviceContext
import com.example.agent.DeviceFact
import com.example.agent.RiskLevel
import com.example.agent.TaskPlanner
import com.example.gemini.GeminiAgentPlanner
import com.example.gemini.GeminiApiService
import com.example.gemini.GeminiCandidate
import com.example.gemini.GeminiContent
import com.example.gemini.GeminiPart
import com.example.gemini.GeminiRequest
import com.example.gemini.GeminiResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * PulseAgentTest verifies both online Gemini planning and resilient on-device
 * offline rule engine fallback. Read-backs are answered from sensors; device
 * control actions (calls, camera, settings, apps) work completely offline;
 * firewall security classification is strictly enforced.
 */
class PulseAgentTest {

    class ScriptedGeminiService : GeminiApiService {
        val requests = mutableListOf<GeminiRequest>()
        var plannerAnswer: String = ACTION_PLAN_JSON
        var failAll: Boolean = false

        override suspend fun generateContent(model: String, apiKey: String, request: GeminiRequest): GeminiResponse {
            requests += request
            if (failAll) throw IOException("offline")
            return GeminiResponse(
                candidates = listOf(
                    GeminiCandidate(GeminiContent(parts = listOf(GeminiPart(text = plannerAnswer))))
                )
            )
        }

        fun planningRequests(): List<GeminiRequest> = requests

        companion object {
            val ACTION_PLAN_JSON = """
                {
                  "goal": "Open Maps",
                  "targetApp": "Maps",
                  "riskLevel": "SAFE",
                  "confirmationPolicy": "AUTONOMOUS",
                  "payloadPreview": null,
                  "plannedSteps": ["Open Maps"],
                  "constraints": [],
                  "spokenNarration": "Opening Maps."
                }
            """.trimIndent()
        }
    }

    private lateinit var service: ScriptedGeminiService
    private lateinit var planner: TaskPlanner
    private lateinit var firewall: ActionFirewall

    @Before
    fun setup() {
        service = ScriptedGeminiService()
        planner = TaskPlanner(GeminiAgentPlanner(apiService = service))
        firewall = ActionFirewall()
    }

    private fun assumeApiKey() = assumeTrue(
        "LLM-path tests need a configured key (the code gates on it before the HTTP seam)",
        !BuildConfig.GEMINI_API_KEY.isNullOrBlank() && BuildConfig.GEMINI_API_KEY != "MY_GEMINI_API_KEY"
    )

    // -------------------------------------------------------------- sensor read-backs

    @Test
    fun `what time is it is answered from device state not executed`() = runTest {
        val task = planner.planAsync("What time is it?")
        assertTrue("time question must be a read-back", task.isReadBack)
        assertTrue(task.readBackFacts.contains(DeviceFact.TIME))
    }

    @Test
    fun `check battery is answered from device state`() = runTest {
        val task = planner.planAsync("Check my battery")
        assertTrue("battery question must be a read-back", task.isReadBack)
        assertTrue(task.readBackFacts.contains(DeviceFact.BATTERY))
    }

    @Test
    fun `turn off bluetooth stays an action not an answer`() = runTest {
        val task = planner.planAsync("Turn off bluetooth")
        assertFalse("action verbs must not route to read-back", task.isReadBack)
    }

    // -------------------------------------------------------------- online LLM planning

    @Test
    fun `app launch is answered on-device without consulting the model`() = runTest {
        assumeApiKey()
        val task = planner.planAsync("Open Maps")

        assertFalse(task.isReadBack)
        assertEquals(listOf("Open Maps"), task.plannedSteps)
        assertEquals("Maps", task.targetApp)
        assertEquals(ConfirmationPolicy.AUTONOMOUS, task.confirmationPolicy)
        assertTrue(
            "launching an app is a package lookup, not a planning task",
            service.planningRequests().isEmpty()
        )
    }

    @Test
    fun `action request routes to agent planning when online`() = runTest {
        assumeApiKey()
        val task = planner.planAsync("Turn off bluetooth")

        assertFalse(task.isReadBack)
        assertEquals(1, service.planningRequests().size)
    }

    @Test
    fun `follow-up hands the previous turn to the agent as session context`() = runTest {
        assumeApiKey()
        planner.planAsync("Open Maps")
        planner.planAsync("Do that again")

        val followUp = service.planningRequests().last()
        val body = followUp.contents.flatMap { it.parts }.mapNotNull { it.text }.joinToString("\n")
        assertTrue("agent must see the session, was: $body", body.contains("Session context"))
        assertTrue(body.contains("Open Maps"))
        assertTrue(body.contains("Do that again"))
    }

    @Test
    fun `a fresh request is planned without the previous turn`() = runTest {
        assumeApiKey()
        planner.planAsync("Delete my photos")
        service.requests.clear()
        planner.planAsync("Set a timer for 5 minutes")

        val body = service.planningRequests().last().contents.flatMap { it.parts }
            .mapNotNull { it.text }.joinToString("\n")
        assertFalse(
            "an unrelated request must not inherit the old goal, was: $body",
            body.contains("Session context")
        )
        assertTrue(body.contains("Set a timer for 5 minutes"))
    }

    @Test
    fun `a plan that merges the previous goal is planned again from the request alone`() = runTest {
        assumeApiKey()
        planner.planAsync("Delete my photos")
        // Exactly the failure seen on-device: the local planner answered
        // "Set a timer for 5 minutes" with a goal stitched from the last turn.
        service.plannerAnswer = """
            {
              "goal": "Delete the user's photos by setting the volume to 50 percent",
              "targetApp": "Gallery",
              "riskLevel": "SAFE",
              "confirmationPolicy": "SMART_FIREWALL",
              "payloadPreview": "Delete all photos",
              "plannedSteps": ["Open Gallery", "Select all photos"]
            }
        """.trimIndent()

        val task = planner.planAsync("Set a timer for 5 minutes")
        assertFalse(
            "a goal about the previous turn must not be executed, was: ${task.goal}",
            task.goal.contains("Delete", ignoreCase = true)
        )
    }

    // -------------------------------------------------------------- offline fallback

    @Test
    fun `unreachable agent falls back to on-device rule engine for calls`() = runTest {
        service.failAll = true
        val task = planner.planAsync("Call Akka")

        assertFalse(task.isReadBack)
        assertEquals("Phone", task.targetApp)
        assertEquals(RiskLevel.SENSITIVE, task.riskLevel)
        assertEquals("Akka", task.payloadPreview)
        assertTrue(task.plannedSteps.any { it.contains("Call Akka") })

        val eval = firewall.evaluate(task)
        assertTrue(eval is ActionFirewall.Evaluation.RequiresConfirmation)
    }

    @Test
    fun `unreachable agent falls back to on-device rule engine for opening apps`() = runTest {
        service.failAll = true
        val task = planner.planAsync("Open Camera")

        assertFalse(task.isReadBack)
        assertEquals(listOf("Open Camera"), task.plannedSteps)
        assertEquals("Camera", task.targetApp)
    }

    @Test
    fun `unreachable agent falls back to on-device rule engine for Spotify`() = runTest {
        service.failAll = true
        val task = planner.planAsync("Open Spotify")

        assertFalse(task.isReadBack)
        assertEquals("Spotify", task.targetApp)
        assertTrue(task.plannedSteps.any { it.contains("Spotify") })
    }

    @Test
    fun `unreachable agent falls back to on-device rule engine for music on YouTube`() = runTest {
        service.failAll = true
        val task = planner.planAsync("Play Bohemian Rhapsody on YouTube")

        assertEquals("YouTube", task.targetApp)
        assertTrue(task.payloadPreview?.contains("Bohemian Rhapsody", ignoreCase = true) == true)
    }

    @Test
    fun `unreachable agent falls back to on-device rule engine for generic music`() = runTest {
        service.failAll = true
        val task = planner.planAsync("Play some music")

        assertEquals("Spotify", task.targetApp)
    }

    @Test
    fun `unreachable agent falls back for WhatsApp messaging`() = runTest {
        service.failAll = true
        val task = planner.planAsync("Send Rahul a WhatsApp saying I'm running 20 minutes late")

        assertEquals("WhatsApp", task.targetApp)
        assertEquals(RiskLevel.SENSITIVE, task.riskLevel)
        assertTrue(task.payloadPreview?.contains("20 minutes late") == true)
    }

    @Test
    fun `unreachable agent treats deletes as sensitive even with strict mode off`() = runTest {
        service.failAll = true
        val task = planner.planAsync("Delete my photos")

        assertFalse(task.isReadBack)
        assertEquals(RiskLevel.SENSITIVE, task.riskLevel)
        val eval = firewall.evaluate(task)
        assertTrue("deletes must ask, was: $eval", eval is ActionFirewall.Evaluation.RequiresConfirmation)
    }

    @Test
    fun `unreachable agent yields honest empty plan for unexecutable query`() = runTest {
        service.failAll = true
        val task = planner.planAsync("Explain quantum computing in detail")

        assertTrue(task.plannedSteps.isEmpty())
        assertFalse(task.isReadBack)
        assertTrue(
            "the fallback must state offline planner limitations, was: ${task.resultSummary}",
            task.resultSummary?.contains("offline", ignoreCase = true) == true
        )
    }

    // -------------------------------------------------------------- firewall & safety

    private fun task(risk: RiskLevel, policy: ConfirmationPolicy) = AgentTask(
        id = "t1",
        userRequest = "request",
        goal = "goal",
        constraints = emptyList(),
        confirmationPolicy = policy,
        riskLevel = risk,
        plannedSteps = listOf("FIREWALL CHECK: Awaiting confirmation to proceed"),
        targetApp = "WhatsApp"
    )

    @Test
    fun `sensitive tasks require confirmation`() {
        val eval = firewall.evaluate(task(RiskLevel.SENSITIVE, ConfirmationPolicy.SMART_FIREWALL))
        assertTrue(eval is ActionFirewall.Evaluation.RequiresConfirmation)
        assertEquals(
            RiskLevel.SENSITIVE,
            (eval as ActionFirewall.Evaluation.RequiresConfirmation).riskLevel
        )
    }

    @Test
    fun `high risk tasks always require explicit authorization`() {
        val eval = firewall.evaluate(task(RiskLevel.HIGH_RISK, ConfirmationPolicy.ALWAYS_ASK))
        assertTrue(eval is ActionFirewall.Evaluation.RequiresConfirmation)
        assertEquals(
            RiskLevel.HIGH_RISK,
            (eval as ActionFirewall.Evaluation.RequiresConfirmation).riskLevel
        )
    }

    @Test
    fun `strict mode intercepts even safe tasks`() {
        val strictFirewall = ActionFirewall(strictMode = true)
        val eval = strictFirewall.evaluate(task(RiskLevel.SAFE, ConfirmationPolicy.AUTONOMOUS))
        assertTrue("strict mode must intercept safe actions", eval is ActionFirewall.Evaluation.RequiresConfirmation)
    }

    @Test
    fun `safe tasks run autonomously when strict mode is off`() {
        val eval = firewall.evaluate(task(RiskLevel.SAFE, ConfirmationPolicy.SMART_FIREWALL))
        assertTrue("safe tasks must not ask by default, was: $eval", eval is ActionFirewall.Evaluation.AllowedAutonomously)
    }

    @Test
    fun `locked device requires confirmation for sensitive tasks`() {
        val locked = DeviceContext(isDeviceLocked = true, isInteractive = false)
        val sensitive = task(RiskLevel.SENSITIVE, ConfirmationPolicy.SMART_FIREWALL)
        val eval = firewall.evaluate(sensitive, locked)
        assertTrue(eval is ActionFirewall.Evaluation.RequiresConfirmation)
    }
}
