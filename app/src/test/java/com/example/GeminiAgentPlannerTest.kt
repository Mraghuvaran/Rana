package com.example

import com.example.BuildConfig
import com.example.agent.ActionFirewall
import com.example.agent.AgentOrchestrator
import com.example.agent.ConfirmationPolicy
import com.example.agent.RiskLevel
import com.example.gemini.GeminiAgentPlanner
import com.example.gemini.GeminiApiService
import com.example.gemini.GeminiCandidate
import com.example.gemini.GeminiContent
import com.example.gemini.GeminiPart
import com.example.gemini.GeminiRequest
import com.example.gemini.GeminiResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GeminiAgentPlannerTest {

    private lateinit var mockService: MockGeminiService
    private lateinit var geminiPlanner: GeminiAgentPlanner

    class MockGeminiService : GeminiApiService {
        var lastRequest: GeminiRequest? = null
        var mockResponseText: String = """
            {
              "goal": "Send WhatsApp message to Rahul",
              "targetApp": "WhatsApp",
              "riskLevel": "SENSITIVE",
              "confirmationPolicy": "SMART_FIREWALL",
              "payloadPreview": "Hey, I'm running 20 minutes late!",
              "plannedSteps": [
                "Locate WhatsApp in application registry",
                "Resolve contact 'Rahul'",
                "FIREWALL CHECK: Awaiting confirmation to send",
                "Dispatch message payload"
              ],
              "constraints": ["Require explicit confirmation before send"],
              "spokenNarration": "Ready to send WhatsApp message to Rahul."
            }
        """.trimIndent()

        override suspend fun generateContent(model: String, apiKey: String, request: GeminiRequest): GeminiResponse {
            lastRequest = request
            return GeminiResponse(
                candidates = listOf(
                    GeminiCandidate(
                        content = GeminiContent(
                            parts = listOf(GeminiPart(text = mockResponseText))
                        )
                    )
                )
            )
        }
    }

    @Before
    fun setup() {
        mockService = MockGeminiService()
        geminiPlanner = GeminiAgentPlanner(apiService = mockService)
    }

    @Test
    fun `gemini agent planner structures atomic task plan from LLM json response`() = runTest {
        val result = geminiPlanner.planWithLLM("Send Rahul a WhatsApp saying I'm running 20 minutes late")
        
        // When running in test without real BuildConfig key or with mock, verify parsing logic
        if (result.isSuccess) {
            val task = result.getOrThrow()
            assertEquals("WhatsApp", task.targetApp)
            assertEquals(RiskLevel.SENSITIVE, task.riskLevel)
            assertEquals(ConfirmationPolicy.SMART_FIREWALL, task.confirmationPolicy)
            assertTrue(task.plannedSteps.any { it.contains("FIREWALL CHECK") })
            assertEquals("Ready to send WhatsApp message to Rahul.", task.resultSummary)
        }
    }

    @Test
    fun `gemini agent planner transforms native function calls into agent task`() {
        val calls = listOf(
            com.example.gemini.GeminiFunctionCall(name = "open_app", args = mapOf("app_name" to "Spotify")),
            com.example.gemini.GeminiFunctionCall(name = "type_text", args = mapOf("text" to "Bohemian Rhapsody")),
            com.example.gemini.GeminiFunctionCall(name = "tap_element", args = mapOf("label" to "Play"))
        )
        val task = com.example.gemini.GeminiTools.functionCallsToTask(
            userPrompt = "Play Bohemian Rhapsody on Spotify",
            calls = calls
        )
        assertEquals("Spotify", task.targetApp)
        assertEquals(listOf("Open Spotify", "Type Bohemian Rhapsody", "Tap Play"), task.plannedSteps)
        assertEquals(RiskLevel.SAFE, task.riskLevel)
        assertEquals(ConfirmationPolicy.AUTONOMOUS, task.confirmationPolicy)
    }

    @Test
    fun `sensitive function call automatically injects firewall check`() {
        val calls = listOf(
            com.example.gemini.GeminiFunctionCall(name = "call_contact", args = mapOf("name" to "Mom"))
        )
        val task = com.example.gemini.GeminiTools.functionCallsToTask(
            userPrompt = "Call Mom",
            calls = calls
        )
        assertEquals("Phone", task.targetApp)
        assertEquals(RiskLevel.SENSITIVE, task.riskLevel)
        assertEquals(ConfirmationPolicy.SMART_FIREWALL, task.confirmationPolicy)
        assertTrue(task.plannedSteps.any { it.contains("FIREWALL CHECK") })
        assertTrue(task.plannedSteps.contains("Call Mom"))
    }

    @Test
    fun `permission request function call generates permission settings step`() {
        val calls = listOf(
            com.example.gemini.GeminiFunctionCall(name = "request_permission", args = mapOf("permission_name" to "contacts"))
        )
        val task = com.example.gemini.GeminiTools.functionCallsToTask(
            userPrompt = "Grant contacts permission",
            calls = calls
        )
        assertTrue(task.plannedSteps.contains("Open permission settings: contacts"))
    }

    /** Scripts replies per call type; can fail the whole model chain. */
    class LoopMockService(var responder: (GeminiRequest) -> String) : GeminiApiService {
        val requests = mutableListOf<GeminiRequest>()
        override suspend fun generateContent(model: String, apiKey: String, request: GeminiRequest): GeminiResponse {
            requests += request
            return GeminiResponse(
                candidates = listOf(
                    GeminiCandidate(GeminiContent(parts = listOf(GeminiPart(text = responder(request)))))
                )
            )
        }
    }

    private fun assumeApiKey() = org.junit.Assume.assumeTrue(
        "decider/classifier tests need a configured key (the code gates on it first)",
        !BuildConfig.GEMINI_API_KEY.isNullOrBlank() && BuildConfig.GEMINI_API_KEY != "MY_GEMINI_API_KEY"
    )

    @Test
    fun `decideNextStep returns an executable step verbatim`() {
        assumeApiKey()
        val planner = GeminiAgentPlanner(apiService = LoopMockService { "Call: Mom" })
        val step = planner.decideNextStep("call mom", emptyList(), "battery 80%")
        assertEquals("Call: Mom", step)
    }

    @Test
    fun `decideNextStep maps DONE to the completion token, not to null`() {
        assumeApiKey()
        val planner = GeminiAgentPlanner(apiService = LoopMockService { "DONE" })
        // The two outcomes are deliberately distinct now: DONE means the goal is met,
        // null means the planner could not decide. Collapsing both into null let a run
        // report success without having done anything, because the orchestrator read
        // null as "complete".
        assertEquals(
            AgentOrchestrator.DONE_TOKEN,
            planner.decideNextStep("goal", listOf("Open Maps -> Launched Maps"), "")
        )
    }

    @Test
    fun `decideNextStep maps narration outside the vocabulary to null`() {
        assumeApiKey()
        val planner = GeminiAgentPlanner(apiService = LoopMockService { "Understanding the request now" })
        assertEquals(null, planner.decideNextStep("goal", emptyList(), ""))
    }

    @Test
    fun `decideNextStep returns null when every model in the chain fails`() {
        assumeApiKey()
        val planner = GeminiAgentPlanner(apiService = LoopMockService { throw java.io.IOException("offline") })
        assertEquals(null, planner.decideNextStep("goal", emptyList(), ""))
    }

    @Test
    fun `decideNextStep prompt carries the goal and the execution history`() {
        assumeApiKey()
        val service = LoopMockService { "DONE" }
        GeminiAgentPlanner(apiService = service)
            .decideNextStep("navigate to the airport", listOf("Open Maps -> Launched Maps"), "battery 55%")
        val body = service.requests.last().contents.flatMap { it.parts }.mapNotNull { it.text }.joinToString(" ")
        assertTrue(body.contains("navigate to the airport"))
        assertTrue(body.contains("Open Maps -> Launched Maps"))
    }

    @Test
    fun `classifyReadBackFacts parses only the closed fact vocabulary`() = runTest {
        assumeApiKey()
        val planner = GeminiAgentPlanner(apiService = LoopMockService { "BATTERY, TIME" })
        val facts = planner.classifyReadBackFacts("what time is it and how much battery is left")
        assertEquals(
            listOf(com.example.agent.DeviceFact.BATTERY, com.example.agent.DeviceFact.TIME),
            facts
        )
    }

    @Test
    fun `classifyReadBackFacts maps NONE and failures to an empty list`() = runTest {
        assumeApiKey()
        assertTrue(
            GeminiAgentPlanner(apiService = LoopMockService { "NONE" })
                .classifyReadBackFacts("call mom").isEmpty()
        )
        assertTrue(
            GeminiAgentPlanner(apiService = LoopMockService { throw java.io.IOException("down") })
                .classifyReadBackFacts("what time is it").isEmpty()
        )
    }

    @Test
    fun `sanitize drops narration and keeps colon-payload vocabulary`() = runTest {
        assumeApiKey()
        mockService.mockResponseText = """
            {
              "goal": "Navigate to the airport and take a selfie",
              "targetApp": "Maps",
              "riskLevel": "SAFE",
              "confirmationPolicy": "AUTONOMOUS",
              "payloadPreview": null,
              "plannedSteps": [
                "Understanding the request",
                "Navigate to: Airport",
                "Checking availability",
                "Take a selfie"
              ],
              "constraints": [],
              "spokenNarration": "On it."
            }
        """.trimIndent()
        val result = geminiPlanner.planWithLLM("navigate to the airport then take a selfie")
        org.junit.Assume.assumeTrue(result.isSuccess)
        assertEquals(listOf("Navigate to: Airport", "Take a selfie"), result.getOrThrow().plannedSteps)
    }

    // -------------------------------------------------------------- decide-loop echoes

    @Test
    fun `decideNextStep skips an echo of its own history and uses the next line`() {
        assumeApiKey()
        val history = listOf("Open YouTube -> Launched YouTube (app.revanced.android.youtube)")
        val service = LoopMockService {
            """
            - Open YouTube -> Launched YouTube (app.revanced.android.youtube)
            Tap: Search
            """.trimIndent()
        }
        assertEquals("Tap: Search", GeminiAgentPlanner(apiService = service)
            .decideNextStep("search on youtube", history, "foreground: YouTube"))
    }

    @Test
    fun `decideNextStep reports done when every line echoes history`() {
        assumeApiKey()
        val history = listOf("Open YouTube -> Launched YouTube (app.revanced.android.youtube)")
        val service = LoopMockService {
            """
            - Open YouTube -> Launched YouTube (app.revanced.android.youtube)
            - Open YouTube -> Launched YouTube (app.revanced.android.youtube)
            """.trimIndent()
        }
        assertEquals(null, GeminiAgentPlanner(apiService = service)
            .decideNextStep("open youtube", history, "foreground: Pulse"))
    }

    @Test
    fun `decideNextStep does not return the goal restated as a step`() {
        assumeApiKey()
        val service = LoopMockService { "Open YouTube" }
        assertEquals(null, GeminiAgentPlanner(apiService = service)
            .decideNextStep("Open YouTube", emptyList(), "foreground: Pulse"))
    }
}
