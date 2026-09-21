package com.example.gemini

import android.util.Log
import com.example.BuildConfig
import com.example.agent.AgentTask
import com.example.agent.ConfirmationPolicy
import com.example.agent.DeviceContext
import com.example.agent.RiskLevel
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

class GeminiAgentPlanner(
    private val apiService: GeminiApiService = GeminiApiClient.service
) {
    private val tag = "GeminiAgentPlanner"
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val planAdapter = moshi.adapter(LLMPlanResponse::class.java)

    data class ConversationTurn(
        val role: String,
        val text: String
    )

    private val conversationHistory = mutableListOf<ConversationTurn>()

    fun clearHistory() {
        conversationHistory.clear()
    }

    suspend fun planWithLLM(
        userPrompt: String,
        deviceContext: DeviceContext? = null
    ): Result<AgentTask> = withContext(Dispatchers.IO) {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isNullOrBlank() || apiKey == "MY_GEMINI_API_KEY") {
            return@withContext Result.failure(
                IllegalStateException("Gemini API key is not configured. Please set GEMINI_API_KEY in the AI Studio Secrets panel.")
            )
        }

        val systemPrompt = """
            You are Pulse, an autonomous AI operating system agent running on an Android smartphone.
            Your task is to analyze user requests, break them down into an atomic sequence of operating system and application actions, and strictly classify security risk.
            
            RISK CLASSIFICATION RULES:
            1. "HIGH_RISK":
               - Any financial transaction, purchase, money transfer, bank payment, or account deletion.
               - confirmationPolicy MUST be "ALWAYS_ASK".
            2. "SENSITIVE":
               - Messaging contacts (WhatsApp, SMS, Slack, Telegram, Email), creating/updating calendar events, modifying contacts.
               - confirmationPolicy MUST be "SMART_FIREWALL".
               - The planned steps MUST include a step: "FIREWALL CHECK: Awaiting confirmation to proceed".
            3. "SAFE":
               - Search (flights, travel, maps, web), navigation, playback media (Spotify, music), reading information, toggling device settings (Bluetooth, WiFi, volume, flashlight).
               - confirmationPolicy can be "SMART_FIREWALL" or "AUTONOMOUS".
            
            OUTPUT FORMAT:
            You MUST return ONLY valid JSON matching this schema:
            {
              "goal": "Brief description of the end goal",
              "targetApp": "Name of app (e.g. WhatsApp, Google Maps, Spotify, Flight Search, Shopping, System Settings, etc.)",
              "riskLevel": "SAFE" | "SENSITIVE" | "HIGH_RISK",
              "confirmationPolicy": "SMART_FIREWALL" | "ALWAYS_ASK" | "AUTONOMOUS",
              "payloadPreview": "Quoted message text, items to buy, flight summary, or action details",
              "plannedSteps": [
                "Step 1...",
                "Step 2...",
                "FIREWALL CHECK: Awaiting confirmation to send" (if sensitive/high risk),
                "Final Step..."
              ],
              "constraints": ["Constraint 1", "Constraint 2"],
              "spokenNarration": "Short spoken sentence for TTS narration"
            }
            Do NOT include markdown formatting or backticks. Return raw JSON only.
        """.trimIndent()

        val contextInfo = buildString {
            append("User Request: $userPrompt\n")
            if (deviceContext != null) {
                append("Device Context: currentTime=${deviceContext.currentTime}, networkAvailable=${deviceContext.isNetworkAvailable}, battery=${deviceContext.batteryPercent}%, locked=${deviceContext.isDeviceLocked}\n")
            }
            if (conversationHistory.isNotEmpty()) {
                append("Previous turns:\n")
                conversationHistory.takeLast(4).forEach {
                    append("${it.role}: ${it.text}\n")
                }
            }
        }

        val request = GeminiRequest(
            contents = listOf(
                GeminiContent(
                    parts = listOf(GeminiPart(text = contextInfo))
                )
            ),
            systemInstruction = GeminiContent(
                parts = listOf(GeminiPart(text = systemPrompt))
            ),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.2f,
                responseMimeType = "application/json"
            )
        )

        try {
            Log.d(tag, "Sending request to Gemini API (gemini-3.5-flash)...")
            val response = apiService.generateContent(apiKey = apiKey, request = request)

            if (response.error != null) {
                Log.e(tag, "Gemini API error: ${response.error.message}")
                return@withContext Result.failure(Exception(response.error.message ?: "Gemini API error"))
            }

            val textResponse = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text
            if (textResponse.isNullOrBlank()) {
                return@withContext Result.failure(Exception("Gemini returned an empty response"))
            }

            Log.d(tag, "Gemini raw response: $textResponse")

            // Clean any potential markdown wrapping
            val cleanedJson = textResponse
                .replace("```json", "")
                .replace("```", "")
                .trim()

            val plan = planAdapter.fromJson(cleanedJson)
                ?: return@withContext Result.failure(Exception("Failed to parse LLM plan JSON"))

            val taskId = UUID.randomUUID().toString().take(8)
            val mappedRisk = when (plan.riskLevel.uppercase()) {
                "HIGH_RISK" -> RiskLevel.HIGH_RISK
                "SENSITIVE" -> RiskLevel.SENSITIVE
                else -> RiskLevel.SAFE
            }
            val mappedPolicy = when (plan.confirmationPolicy.uppercase()) {
                "ALWAYS_ASK" -> ConfirmationPolicy.ALWAYS_ASK
                "AUTONOMOUS" -> ConfirmationPolicy.AUTONOMOUS
                else -> ConfirmationPolicy.SMART_FIREWALL
            }

            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = plan.goal,
                deviceContext = deviceContext,
                constraints = plan.constraints ?: emptyList(),
                confirmationPolicy = mappedPolicy,
                riskLevel = mappedRisk,
                plannedSteps = if (plan.plannedSteps.isNotEmpty()) plan.plannedSteps else listOf("Executing requested instruction"),
                targetApp = plan.targetApp,
                payloadPreview = plan.payloadPreview,
                resultSummary = plan.spokenNarration
            )

            // Save in conversation memory
            conversationHistory.add(ConversationTurn("user", userPrompt))
            conversationHistory.add(ConversationTurn("agent", plan.goal))

            Result.success(task)
        } catch (e: Exception) {
            Log.e(tag, "Failed to call Gemini API: ${e.message}", e)
            Result.failure(e)
        }
    }
}
