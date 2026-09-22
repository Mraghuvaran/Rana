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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.util.UUID

class GeminiAgentPlanner(
    private val apiService: GeminiApiService = GeminiApiClient.service
) {
    private val tag = "GeminiAgentPlanner"
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val planAdapter = moshi.adapter(LLMPlanResponse::class.java)

    private val _apiStatus = MutableStateFlow("Ready")
    val apiStatus: StateFlow<String> = _apiStatus.asStateFlow()

    data class ConversationTurn(
        val role: String,
        val text: String
    )

    private val conversationHistory = mutableListOf<ConversationTurn>()

    /**
     * Fallback chain, newest first. Verified against the live API:
     * 3.6-flash / 3.5-flash-lite / 3.1-flash-lite answer 200; the newest three are
     * frequently saturated and return 503. `gemini-2.5-flash` was retired (404) and
     * must never appear here again.
     */
    private val modelChain = listOf(
        "gemini-3.8-flash",
        "gemini-3.7-flash",
        "gemini-3.6-flash",
        "gemini-3.5-flash",
        "gemini-3.5-flash-lite",
        "gemini-3.1-flash-lite"
    )

    /**
     * The first model that answered successfully, tried first on subsequent turns.
     * Without this, every turn would re-pay the 503 latency of the saturated models
     * at the head of the chain.
     */
    @Volatile
    private var preferredModel: String? = null

    private fun orderedModels(): List<String> {
        val preferred = preferredModel ?: return modelChain
        return listOf(preferred) + modelChain.filter { it != preferred }
    }

    fun clearHistory() {
        conversationHistory.clear()
    }

    suspend fun planWithLLM(
        userPrompt: String,
        deviceContext: DeviceContext? = null
    ): Result<AgentTask> = withContext(Dispatchers.IO) {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isNullOrBlank() || apiKey == "MY_GEMINI_API_KEY") {
            _apiStatus.value = "Local Cognitive Engine (API key not set)"
            return@withContext Result.failure(
                IllegalStateException("Gemini API key is not configured.")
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

            plannedSteps ARE EXECUTED, NOT NARRATED. The on-device runner dispatches on the
            literal text of each step, so every step must be one physical action phrased as:
              "Call <contact>"
              "Open <app>"                 launch or switch app, nothing more
              "Search for <text>"          types <text> into the field on screen now
              "Type <text>"                types <text> into the field on screen now
              "Tap <control label>"        taps the visible control carrying that exact label
              "Send"
              "Toggle flashlight" | "Set volume to <n>%" | "Start <n> minute timer"
              "FIREWALL CHECK: <reason>"   the runner pauses here until the user answers
            Whatever follows a colon in a Search or Type step is what gets typed — write the
            real words there, not a description of them.

            Never emit a step that only describes thinking, checking, verifying or reporting
            ("Understanding request", "Checking availability", "Verifying the change",
            "Accessing quick controls", "Presenting results"). The device cannot perform
            those, the run halts on the first one, and the user is told it failed. Emit the
            fewest steps that actually perform the request.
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

        val modelsToTry = orderedModels()
        var lastError: Exception? = null

        for (model in modelsToTry) {
            try {
                Log.d(tag, "Sending request to Gemini API with model $model...")
                val response = apiService.generateContent(model = model, apiKey = apiKey, request = request)

                if (response.error != null) {
                    val errMsg = response.error.message ?: "Gemini API error"
                    Log.e(tag, "Model $model error: $errMsg")
                    lastError = Exception(errMsg)
                    continue
                }

                val textResponse = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text
                if (textResponse.isNullOrBlank()) {
                    lastError = Exception("Gemini returned empty text")
                    continue
                }

                Log.d(tag, "Gemini $model response received: $textResponse")

                // Extract JSON object safely
                val startIndex = textResponse.indexOf('{')
                val endIndex = textResponse.lastIndexOf('}')
                val cleanedJson = if (startIndex != -1 && endIndex != -1 && endIndex > startIndex) {
                    textResponse.substring(startIndex, endIndex + 1)
                } else {
                    textResponse.replace("```json", "").replace("```", "").trim()
                }

                val plan = planAdapter.fromJson(cleanedJson)
                    ?: throw Exception("Failed to parse LLM plan JSON")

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

                _apiStatus.value = "Neural planning active"
                preferredModel = model
                return@withContext Result.success(task)
            } catch (e: HttpException) {
                val errorBody = e.response()?.errorBody()?.string()
                Log.e(tag, "HttpException for model $model (${e.code()}): $errorBody")
                // A 404 means the model was retired — never prefer it again.
                if (e.code() == 404 && preferredModel == model) preferredModel = null
                lastError = Exception("HTTP ${e.code()}: $errorBody", e)
            } catch (e: Exception) {
                Log.e(tag, "Exception calling model $model: ${e.message}", e)
                lastError = e
            }
        }

        _apiStatus.value = "Local Cognitive Engine (Fallback: ${lastError?.message?.take(30) ?: "offline"})"
        return@withContext Result.failure(lastError ?: Exception("Unknown error in GeminiAgentPlanner"))
    }
}
