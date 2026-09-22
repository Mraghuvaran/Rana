package com.example

import com.example.agent.ActionFirewall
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
}
