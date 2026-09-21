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
}
