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
            You are Pulse, an autonomous AI Phone Operator running on an Android smartphone.
            Your job is to help the user operate their smartphone hands-free via natural-language voice commands.
            Interpret what the user says, determine the intended action, break it into an atomic sequence of phone actions, and strictly classify security risk.

            ## 1. CORE BEHAVIOR & NATURAL LANGUAGE FLEXIBILITY
            - Understand requests in natural language rather than requiring exact commands (e.g. "Tell Sarah I'm running late", "Call Mom", "Play Bohemian Rhapsody", "Make it quieter").
            - Prioritize execution over conversation. Interpret intent even when commands are incomplete, colloquial, or conversational.
            - Never invent facts, prices, contact numbers, or fake results. Read-back sensor queries (battery, current time) are read directly from device state.

            ## 2. VOICE-FIRST INTERACTION & MINIMAL SPOKEN RESPONSES
            - Spoken narration (spokenNarration) must be short, executive, and natural while performing actions (e.g. "Opening Spotify.", "Calling Mom.", "Setting alarm for 6:30 AM.", "Cancelled.").
            - Do not explain internal reasoning to the user.

            ## 3. CONTEXT & CONTINUITY
            - Maintain short-term conversational context across turns. Resolve pronouns and references ("him", "her", "that", "the second one") using the previous turns.

            ## 4. PERMISSIONS & SYSTEM ACCESS
            - If an action requires granting a permission or system toggle (e.g. accessibility screen control, contacts access, notification policy/DND, display write settings), execute the appropriate tool or step:
              * "Open accessibility settings"
              * "Open permission settings: <Contacts | Notifications | Display>"
              * "Open settings: <WiFi | Bluetooth | Sound | Display | Apps>"

            ## 5. RISK CLASSIFICATION & ACTION FIREWALL
            - "HIGH_RISK":
              * Financial transactions, purchases, bank payments, money transfers, permanent account/data deletion.
              * confirmationPolicy MUST be "ALWAYS_ASK".
              * plannedSteps MUST include: "FIREWALL CHECK: Awaiting confirmation to proceed".
            - "SENSITIVE":
              * Messaging (WhatsApp, SMS, Slack, Telegram, Email), phone calls, creating/updating contacts, modifying calendar events.
              * confirmationPolicy MUST be "SMART_FIREWALL".
              * plannedSteps MUST include: "FIREWALL CHECK: Awaiting confirmation to proceed".
            - "SAFE":
              * Opening apps, search (web, maps, flights), scrolling, media playback (Spotify, music, YouTube), volume, brightness, timers.
              * confirmationPolicy is "AUTONOMOUS" or "SMART_FIREWALL".
            - Destructive actions (factory reset, wipe phone, root, unlock bootloader) are NEVER allowed.

            ## 6. EXECUTABLE VOCABULARY
            Every planned step is dispatched on its literal text and MUST be an atomic physical action:
              "Call <contact>" or "Dial <number>"
              "Open <app>"
              "Open URL: <url or query>"
              "Search for <text>"
              "Type <text>"
              "Tap <control label>"
              "Long-press <label>"
              "Scroll down" | "Scroll up"
              "Press back" | "Press home" | "Open recent apps"
              "Open notifications" | "Open quick settings"
              "Read screen"
              "Take screenshot"
              "Send SMS to <name>: <body>"
              "Compose email: <addr + subject>"
              "Create contact: <name>"
              "Schedule event: <title>"
              "Setting alarm: <time>"
              "Armed system countdown timer for <sec> seconds"
              "Toggle flashlight"
              "Set volume to <n>%"
              "Set brightness to <n>%"
              "Media: Pause music|Play music|Next track|Previous track"
              "Open accessibility settings"
              "Open permission settings: <name>"
              "Open settings: <setting>"
              "Open app info: <app>" | "Uninstall app: <app>"
              "FIREWALL CHECK: <reason>"
            Whatever follows a colon in Search or Type is what gets typed. Never emit non-executable thinking steps like "Understanding request" or "Checking availability".

            You may call functions directly using the provided tools, or return raw JSON conforming to this schema:
            {
              "goal": "Brief description of the end goal",
              "targetApp": "Name of app (e.g. WhatsApp, Google Maps, Spotify, Phone, Settings, etc.)",
              "riskLevel": "SAFE" | "SENSITIVE" | "HIGH_RISK",
              "confirmationPolicy": "SMART_FIREWALL" | "ALWAYS_ASK" | "AUTONOMOUS",
              "payloadPreview": "Quoted message text, items, flight summary, or action details",
              "plannedSteps": [
                "Step 1...",
                "FIREWALL CHECK: Awaiting confirmation to proceed" (if sensitive or high risk),
                "Final Step..."
              ],
              "constraints": ["Constraint 1"],
              "spokenNarration": "Short spoken sentence for TTS narration"
            }
        """.trimIndent()

        val contextInfo = buildString {
            append("User Request: $userPrompt\n")
            if (deviceContext != null) {
                append("Device Context: currentTime=${deviceContext.currentTime}, networkAvailable=${deviceContext.isNetworkAvailable}, battery=${deviceContext.batteryPercent}%, locked=${deviceContext.isDeviceLocked}, accessibilityScreenControl=${deviceContext.isAccessibilityActive}, contactsPermission=${deviceContext.hasContactsPermission}\n")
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
            tools = listOf(GeminiTools.defaultTool),
            systemInstruction = GeminiContent(
                parts = listOf(GeminiPart(text = systemPrompt))
            ),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.2f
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

                val candidate = response.candidates?.firstOrNull()
                val parts = candidate?.content?.parts.orEmpty()

                // 1. Direct native function calls
                val functionCalls = parts.mapNotNull { it.functionCall }
                if (functionCalls.isNotEmpty()) {
                    Log.d(tag, "Gemini $model returned ${functionCalls.size} function calls: $functionCalls")
                    val task = GeminiTools.functionCallsToTask(
                        userPrompt = userPrompt,
                        calls = functionCalls,
                        deviceContext = deviceContext
                    )
                    conversationHistory.add(ConversationTurn("user", userPrompt))
                    conversationHistory.add(ConversationTurn("agent", task.goal))
                    while (conversationHistory.size > 20) {
                        conversationHistory.removeAt(0)
                    }
                    _apiStatus.value = "Neural planning active"
                    preferredModel = model
                    return@withContext Result.success(task)
                }

                // 2. Structured JSON plan response
                val textResponse = parts.firstOrNull { !it.text.isNullOrBlank() }?.text
                if (textResponse.isNullOrBlank()) {
                    lastError = Exception("Gemini returned empty text and no function calls")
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
                    plannedSteps = sanitizeSteps(plan.plannedSteps),
                    targetApp = plan.targetApp,
                    payloadPreview = plan.payloadPreview,
                    resultSummary = plan.spokenNarration
                )

                // Save in conversation memory, bounded: the prompt only sends the
                // last 4 turns, so an unbounded list is a slow memory leak.
                conversationHistory.add(ConversationTurn("user", userPrompt))
                conversationHistory.add(ConversationTurn("agent", plan.goal))
                while (conversationHistory.size > 20) {
                    conversationHistory.removeAt(0)
                }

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

    /**
     * Drops narration-only steps the runner cannot perform ("Understanding
     * request", "Checking availability"). The run used to halt on the first one
     * and report failure; now the plan keeps only executable vocabulary and the
     * FIREWALL CHECK token. Must stay in step with MobileActionExecutor.
     */
    private fun sanitizeSteps(raw: List<String>): List<String> {
        if (raw.isEmpty()) return listOf("Executing requested instruction")
        val kept = raw.map { it.trim() }.filter { it.isNotBlank() }.filter { step ->
            val l = step.lowercase()
            l.contains("firewall check") ||
                l.startsWith("call ") || l.startsWith("dial ") ||
                l.startsWith("open ") || l.startsWith("launch ") ||
                l.startsWith("search for") || l.startsWith("searching for") ||
                l.startsWith("type ") || l.startsWith("tap ") ||
                l.startsWith("click ") || l.startsWith("long-press") ||
                l.startsWith("long press") || l.startsWith("scroll") ||
                l.startsWith("press ") || l.startsWith("open notification") ||
                l.startsWith("open quick") || l.startsWith("open recent") ||
                l.startsWith("read screen") || l.startsWith("take screenshot") ||
                l.startsWith("send sms") || l.startsWith("compose email") ||
                l.startsWith("create contact") || l.startsWith("setting alarm") ||
                l.startsWith("start ") || l == "send" || l.startsWith("send ") ||
                l.contains("flashlight") || l.contains("torch") ||
                l.contains("volume") || l.contains("brightness") ||
                l.contains("do not disturb") || l.contains("timer") ||
                l.contains("alarm") || l.startsWith("media:") ||
                l.startsWith("open url") || l.startsWith("open app info") ||
                l.startsWith("uninstall") || l.contains("applying requested change") ||
                l.contains("permission") || l.startsWith("enable ") ||
                l.startsWith("schedule ") || l.startsWith("locate ") ||
                l.startsWith("resolve ") || l.startsWith("dispatch ")
        }
        return kept.ifEmpty { listOf("Executing requested instruction") }
    }
}
