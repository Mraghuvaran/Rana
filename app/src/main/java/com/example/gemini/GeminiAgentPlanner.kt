package com.example.gemini

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.accessibility.PulseAccessibilityService
import com.example.agent.AgentOrchestrator
import com.example.agent.AgentTask
import com.example.agent.ConfirmationPolicy
import com.example.agent.DeviceContext
import com.example.agent.DeviceFact
import com.example.agent.PulsePreferences
import com.example.agent.RiskLevel
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.util.UUID

class GeminiAgentPlanner(
    private val context: Context? = null,
    private val apiService: GeminiApiService? = null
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

    fun getEffectiveService(): GeminiApiService {
        if (apiService != null) return apiService
        val customUrl = context?.let { PulsePreferences.getCustomBaseUrl(it) }
        return if (!customUrl.isNullOrBlank()) {
            GeminiApiClient.createService(customUrl)
        } else {
            GeminiApiClient.service
        }
    }

    fun getEffectiveApiKey(): String? {
        val customKey = context?.let { PulsePreferences.getCustomApiKey(it) }
        if (!customKey.isNullOrBlank()) return customKey
        val buildKey = BuildConfig.GEMINI_API_KEY
        if (!buildKey.isNullOrBlank() && buildKey != "MY_GEMINI_API_KEY") return buildKey
        if (apiService != null) return "mock-api-key"
        return null
    }

    suspend fun planWithLLM(
        userPrompt: String,
        deviceContext: DeviceContext? = null
    ): Result<AgentTask> = withContext(Dispatchers.IO) {
        val ctx = context
        if (ctx != null && PulsePreferences.isAirgapMode(ctx)) {
            Log.i(tag, "planWithLLM: air-gap mode active, zero data leaves the device.")
            return@withContext Result.failure(
                IllegalStateException("Air-gap mode active: zero network data allowed.")
            )
        }
        val apiKey = getEffectiveApiKey()
        if (apiKey.isNullOrBlank()) {
            _apiStatus.value = "Local Cognitive Engine (API key not set)"
            return@withContext Result.failure(
                IllegalStateException("Gemini API key is not configured.")
            )
        }
        val activeService = getEffectiveService()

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
              * Deleting user data (photos, files, messages, contacts) is HIGH_RISK — never autonomous.
              * confirmationPolicy MUST be "ALWAYS_ASK".
              * plannedSteps MUST include: "FIREWALL CHECK: Awaiting confirmation to proceed".
            - "SENSITIVE":
              * Messaging (WhatsApp, SMS, Slack, Telegram, Email), phone calls, creating/updating contacts, modifying calendar events.
              * confirmationPolicy MUST be "SMART_FIREWALL".
              * plannedSteps MUST include: "FIREWALL CHECK: Awaiting confirmation to proceed".
            - "SAFE":
              * Opening apps, search (web, maps, flights), scrolling, media playback (Spotify, music, YouTube), volume, brightness, timers, turn-by-turn navigation, camera/photos.
              * confirmationPolicy is "AUTONOMOUS" or "SMART_FIREWALL".
            - Destructive actions (factory reset, wipe phone, root, unlock bootloader) are NEVER allowed.

            ## 6. EXECUTABLE VOCABULARY (colon payloads are MANDATORY)
            Every planned step is dispatched on its literal text by an executor that has no
            language understanding of its own, so each step MUST be drawn from this vocabulary
            and carry its payload after the colon where one is shown:
              "Call: <contact name or number>"
              "Navigate to: <destination>"
              "Search for: <query>"
              "Type: <text>"
              "Tap: <label>"
              "Open <app>"
              "Set volume to <n>%"
              "Set brightness to <n>%"
              "Take a photo" | "Take a selfie"
              "FIREWALL CHECK: <action>"
            Route app launches with "Open <app>" ONLY — never "Navigate to: https://…",
            never "Search for: <app>". A request that is just "open/launch/show me <app>"
            plans as a single step ["Open <app>"] with riskLevel SAFE and confirmationPolicy
            AUTONOMOUS. "Navigate to: <destination>" is reserved for turn-by-turn navigation
            to a physical place (an address or the name of a real-world destination), which
            starts driving directions; it is never the way to reach a website or an app.
            Also supported: "Dial <number>", "Open URL: <url or query>",
              "Send SMS to <name>: <body>", "Compose email: <addr + subject>",
              "Create contact: <name>", "Schedule event: <title>", "Setting alarm: <time>",
              "Armed system countdown timer for <sec> seconds", "Toggle flashlight",
              "Long-press <label>", "Scroll down" | "Scroll up",
              "Press back" | "Press home" | "Open recent apps",
              "Open notifications" | "Open quick settings", "Read screen", "Take screenshot",
              "Media: Pause music|Play music|Next track|Previous track",
              "Open accessibility settings", "Open permission settings: <name>",
              "Open settings: <setting>", "Open app info: <app>" | "Uninstall app: <app>"
            Whatever follows a colon is exactly what gets dialled, typed, searched, or
            navigated to — never omit it, never move it into prose. Never emit non-executable
            thinking steps like "Understanding request" or "Checking availability".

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
            val isFollowUp = userPrompt.contains("Session context", ignoreCase = true) ||
                Regex("""(?i)\b(again|that|those|these|it|them|instead|same|previous|last|earlier|also|next|option\s*\d+|more)\b""").containsMatchIn(userPrompt)
            if (conversationHistory.isNotEmpty() && isFollowUp) {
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
                val response = activeService.generateContent(model = model, apiKey = apiKey, request = request)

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
                if (e.code() == 402) {
                    Log.w(tag, "Gemini API prepayment credits depleted (HTTP 402). Falling back to local engine.")
                    lastError = Exception("HTTP 402: Prepayment credits depleted. Manage billing at ai.studio", e)
                    break
                }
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
     * Agent-loop interface used by AgentOrchestrator's decide → act → observe loop.
     *
     * Returns the NEXT single executable step for [goal], given the steps already
     * executed ([history] as "step → result" lines) and a [deviceStateSummary].
     *
     * 'Done' convention: returns **null** — never a sentinel string — when the
     * goal is complete or nothing further can be done. The model is instructed to
     * answer with the literal DONE in that case; this function maps DONE (and any
     * output outside the executable vocabulary, which the executor could only
     * choke on, and total model-chain failure) to null, so callers only ever see
     * an executable step or null. The iteration budget is enforced by the caller.
     *
     * The signature is deliberately non-suspending — the loop codes against it
     * exactly as declared. The network call blocks on [Dispatchers.IO]
     * internally, so never invoke this on the main thread.
     */
    fun decideNextStep(goal: String, history: List<String>, deviceStateSummary: String): String? =
        runBlocking(Dispatchers.IO) {
            decideNextStepInternal(goal, history, deviceStateSummary)
        }

    /**
     * Picks the one line of [raw] that is a genuinely NEW next step.
     *
     * A small local planner answers the decide prompt by echoing its own prompt:
     * the history bullets follow "Executed steps so far", so its first line is often
     * `- Open YouTube -> Launched YouTube (app.revanced...)`. Taking the first line
     * re-runs a step that already ran — it looked executable because it starts with
     * "Open" — and the run burns its whole turn budget repeating itself. So a
     * candidate is skipped when it is a history entry, carries a result arrow, or
     * merely restates the goal. If no line survives, there is nothing NEW to do,
     * which is exactly the null (DONE) contract.
     */
    private fun selectDecideCandidate(raw: String, goal: String, history: List<String>): String? {
        val goalLower = goal.trim().lowercase()
        val historyLower = history.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim().trimStart('-', '*', '•').trim().trimEnd('.')
            if (line.isEmpty()) continue
            val lower = line.lowercase()
            if (lower == "done") return AgentOrchestrator.DONE_TOKEN
            if ("→" in line || "->" in line) continue
            if (line.contains('<') && line.contains('>')) continue
            if (historyLower.any { it == lower || it.contains(lower) || lower.contains(it) }) continue
            if (goalLower.isNotEmpty() && lower == goalLower) continue
            // An answer outside the executable vocabulary cannot be run, so it is
            // not a next step — but a later line may be.
            if (!isExecutableStep(lower)) continue
            return line
        }
        return null
    }

    private suspend fun decideNextStepInternal(
        goal: String,
        history: List<String>,
        deviceStateSummary: String
    ): String? {
        val isSimpleLaunch = goal.trim().matches(Regex("(?i)^(?:open|launch|start|go to)\\s+[a-zA-Z0-9 ]+$"))
        if (isSimpleLaunch && history.isEmpty()) {
            return null
        }

        val apiKey = getEffectiveApiKey()
        if (apiKey.isNullOrBlank()) {
            return tryOnDevicePlanner(goal, history, deviceStateSummary)
        }
        val activeService = getEffectiveService()

        val systemPrompt = """
            You are the decision core of Pulse, an Android phone-control agent, operating in a
            decide → act → observe loop. Given the user's goal, the steps already executed with
            their results, and the current device state, decide the SINGLE next step.
            An image frame of the current device screen and structured UI elements are provided.

            RULES FOR GROUNDING IN SCREEN REALITY (NO ASSUMPTIONS):
            1. GROUND DECISIONS IN WHAT IS ACTUALLY ON SCREEN:
               - Inspect the current foreground app and visible controls before acting.
               - If the target app or screen is ALREADY in the foreground, do NOT emit "Open <app>". Act directly on the visible controls on screen.
               - If the user's desired outcome is ALREADY satisfied on screen (e.g. the toggle is already ON, the requested alarm already exists and is active, or the requested page is already loaded), output DONE immediately. Do not make duplicate actions.
               - If a confirmation, permission, or error dialog is currently visible, address it first (e.g. Tap: Allow / Continue / OK / Discard).
               - Match exact visible labels or button text. Never invent buttons or controls that are not on screen.

            2. EXECUTABLE VOCABULARY (colon payload is mandatory where shown):
               "Call: <contact name or number>", "Navigate to: <destination>", "Search for: <query>",
               "Type: <text>", "Tap: <label>", "Open <app>", "Set volume to <n>%",
               "Set brightness to <n>%", "Take a photo", "Take a selfie", "FIREWALL CHECK: <action>"
               Or the literal word DONE when the goal is complete or nothing further can be done.
            Never explain yourself. Never emit narration-only steps. Never invent results.
        """.trimIndent()

        val service = PulseAccessibilityService.instance.value
        val screenState = service?.getScreenState()
        val visibleTextElements = service?.getVisibleElements()
            ?.filter { it.isClickable || !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank() || it.isCheckable }
            ?.mapNotNull { el ->
                val label = el.effectiveLabel.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                when {
                    el.isCheckable -> "[$label: ${if (el.isChecked) "ON" else "OFF"}]"
                    el.isSelected -> "[$label (Selected)]"
                    el.isEditable -> if (el.isFocused) "[$label (Input Focused)]" else "[$label (Input)]"
                    el.isClickable -> "[$label]"
                    else -> label
                }
            }?.distinct()?.take(40)?.joinToString(", ")

        val userContent = buildString {
            append("Goal: ").append(goal).append('\n')
            if (screenState != null) {
                append("Live Screen State: ").append(screenState.summary).append('\n')
            }
            append("Device state: ").append(deviceStateSummary.ifBlank { "unavailable" }).append('\n')
            if (!visibleTextElements.isNullOrBlank()) {
                append("Visible UI elements: ").append(visibleTextElements).append('\n')
            }
            append("Executed steps so far:")
            if (history.isEmpty()) append(" none")
            history.forEach { append("\n- ").append(it) }
            append("\nNext step:")
        }

        // 1. Try on-device System 1 neural decider first if available & preferred
        if (isOnDeviceAvailable() && (context == null || PulsePreferences.isPreferOnDevicePlanning(context))) {
            val onDeviceStep = tryOnDevicePlanner(goal, history, deviceStateSummary)
            if (!onDeviceStep.isNullOrBlank()) {
                Log.i(tag, "decideNextStep: using on-device System 1 neural decision: $onDeviceStep")
                return onDeviceStep
            }
        }

        val ctx = context
        if (ctx != null && PulsePreferences.isAirgapMode(ctx)) {
            Log.i(tag, "decideNextStep: air-gap mode active; refusing cloud fallback to ensure zero data leaves the device.")
            return null
        }

        val screenBitmap = service?.captureScreenBitmap()
        val screenBase64 = screenBitmap?.let { bmp ->
            val b64 = service.compressBitmapToBase64(bmp, maxDim = 800, quality = 75)
            bmp.recycle()
            b64
        }

        val parts = mutableListOf<GeminiPart>()
        parts.add(GeminiPart(text = userContent))
        if (!screenBase64.isNullOrBlank()) {
            parts.add(GeminiPart(inlineData = GeminiInlineData(mimeType = "image/jpeg", data = screenBase64)))
            Log.d(tag, "Attached screen image frame (${screenBase64.length} chars) to decide request")
        }

        val request = GeminiRequest(
            contents = listOf(GeminiContent(parts = parts)),
            systemInstruction = GeminiContent(parts = listOf(GeminiPart(text = systemPrompt))),
            generationConfig = GeminiGenerationConfig(temperature = 0.1f)
        )

        var lastError: Exception? = null
        for (model in orderedModels()) {
            try {
                val response = activeService.generateContent(model = model, apiKey = apiKey, request = request)
                if (response.error != null) {
                    lastError = Exception(response.error.message ?: "Gemini API error")
                    continue
                }
                val text = response.candidates?.firstOrNull()?.content?.parts
                    ?.firstOrNull { !it.text.isNullOrBlank() }?.text ?: continue
                preferredModel = model
                return selectDecideCandidate(text, goal, history)
            } catch (e: HttpException) {
                Log.e(tag, "decideNextStep HttpException for model $model (${e.code()})")
                if (e.code() == 402) {
                    Log.w(tag, "decideNextStep: Prepayment credits depleted (HTTP 402).")
                    break
                }
                if (e.code() == 404 && preferredModel == model) preferredModel = null
                lastError = Exception("HTTP ${e.code()}", e)
            } catch (e: Exception) {
                Log.e(tag, "decideNextStep failed for model $model: ${e.message}")
                lastError = e
            }
        }
        Log.e(tag, "decideNextStep: all models failed (${lastError?.message}); trying on-device planner")
        return tryOnDevicePlanner(goal, history, deviceStateSummary)
    }

    private var onDevicePlanner: com.example.agent.ondevice.OnDeviceSystem1Planner? = null

    fun isOnDeviceAvailable(): Boolean {
        val ctx = context ?: return false
        if (onDevicePlanner == null) {
            onDevicePlanner = com.example.agent.ondevice.OnDeviceSystem1Planner(ctx)
        }
        return onDevicePlanner?.isModelAvailable() == true
    }

    fun isPreferOnDevice(): Boolean {
        val ctx = context ?: return false
        return PulsePreferences.isPreferOnDevicePlanning(ctx)
    }

    private fun tryOnDevicePlanner(goal: String, history: List<String>, deviceStateSummary: String): String? {
        val ctx = context ?: return null
        if (onDevicePlanner == null) {
            onDevicePlanner = com.example.agent.ondevice.OnDeviceSystem1Planner(ctx)
        }
        return try {
            if (onDevicePlanner?.isModelAvailable() == true) {
                _apiStatus.value = "Neural planning active"
                onDevicePlanner?.decideNextStep(goal, history, deviceStateSummary)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(tag, "On-device neural planner failed: ${e.message}")
            null
        }
    }

    /**
     * Classifies whether [userPrompt] is a read-back question about this device
     * and, if so, which [DeviceFact]s answer it. The model never answers the
     * question — it only names facts from a closed vocabulary, and the answer
     * itself is composed from real sensor reads by DeviceStateReader
     * (AGENTS.md rule 3). Returns an empty list for action requests and on any
     * failure, so callers fall through to action planning instead of
     * fabricating an answer.
     */
    suspend fun classifyReadBackFacts(userPrompt: String): List<DeviceFact> = withContext(Dispatchers.IO) {
        val ctx = context
        if (ctx != null && PulsePreferences.isAirgapMode(ctx)) {
            return@withContext emptyList()
        }
        val apiKey = getEffectiveApiKey()
        if (apiKey.isNullOrBlank()) {
            return@withContext emptyList()
        }
        val activeService = getEffectiveService()

        val factNames = DeviceFact.values().joinToString(", ") { it.name }
        val systemPrompt = """
            You classify requests for Pulse, an Android phone-control agent.
            Decide whether the user's request is a QUESTION about the current state of the
            phone it runs on, as opposed to an ACTION to perform on the phone or in an app.
            - "Turn off bluetooth" is an action -> NONE. "Is bluetooth on?" is a question -> BLUETOOTH.
            - "Set an alarm for 7" -> NONE. "How much battery do I have left?" -> BATTERY.
            - "Call the last person who phoned me" is an action -> NONE.
              "Who called me today?" is a question -> CALL_LOG.
            - Questions answerable from general knowledge ("what's the capital of France") -> NONE.
            Reply with ONLY a comma-separated list of applicable fact names chosen from:
            $factNames
            or the single word NONE when the request is not a device-state question.
            Never answer the question itself.
        """.trimIndent()

        val request = GeminiRequest(
            contents = listOf(GeminiContent(parts = listOf(GeminiPart(text = "Request: $userPrompt")))),
            systemInstruction = GeminiContent(parts = listOf(GeminiPart(text = systemPrompt))),
            generationConfig = GeminiGenerationConfig(temperature = 0f)
        )

        for (model in orderedModels()) {
            try {
                val response = activeService.generateContent(model = model, apiKey = apiKey, request = request)
                if (response.error != null) continue
                val text = response.candidates?.firstOrNull()?.content?.parts
                    ?.firstOrNull { !it.text.isNullOrBlank() }?.text ?: continue
                preferredModel = model
                return@withContext parseFactList(text)
            } catch (e: HttpException) {
                Log.e(tag, "Read-back classification HttpException for model $model (${e.code()})")
                if (e.code() == 402) {
                    Log.w(tag, "classifyReadBackFacts: Prepayment credits depleted (HTTP 402).")
                    break
                }
            } catch (e: Exception) {
                Log.e(tag, "Read-back classification failed for model $model: ${e.message}")
            }
        }
        emptyList()
    }

    /**
     * Parses the classifier's constrained output ("BATTERY, TIME" or "NONE").
     * Matching enum names against our own declared output vocabulary is not
     * intent parsing — the ban is on parsing USER intent with keywords.
     */
    private fun parseFactList(text: String): List<DeviceFact> {
        val known = DeviceFact.values().associateBy { it.name }
        return text.uppercase()
            .split(Regex("[^A-Z_]+"))
            .mapNotNull { known[it] }
            .distinct()
    }

    /**
     * Drops narration-only steps the runner cannot perform ("Understanding
     * request", "Checking availability"). The run used to halt on the first one
     * and report failure; now the plan keeps only executable vocabulary and the
     * FIREWALL CHECK token. Must stay in step with MobileActionExecutor.
     */
    private fun sanitizeSteps(raw: List<String>): List<String> {
        if (raw.isEmpty()) return listOf("Executing requested instruction")
        val kept = raw.map { it.trim() }.filter { it.isNotBlank() }
            .filter { step -> isExecutableStep(step.lowercase()) }
        return kept.ifEmpty { listOf("Executing requested instruction") }
    }

    /**
     * The executable-vocabulary check, applied to OUR OWN structured planner
     * output — prefix matching on model output we prompted for is fine; the ban
     * is on parsing USER intent with keywords. Covers the colon-payload forms
     * ("Call: …", "Type: …", "Tap: …") the system prompt now mandates, plus the
     * legacy space-separated forms the model still sometimes emits. Must stay
     * in step with MobileActionExecutor.
     *
     * The shape guards matter as much as the vocabulary: a small local model
     * can answer a decide-loop prompt with a whole JSON plan blob or an XML
     * <thinking> ramble instead of one line. Such blobs always *mention* an
     * action word ("volume", "tap") mid-text, so without the guards they pass
     * the contains checks below, become the "step", and the loop never
     * converges. A real step is one short line, never JSON/XML.
     */
    private fun isExecutableStep(l: String): Boolean {
        val t = l.trim()
        if (t.startsWith("{") || t.startsWith("[") || t.startsWith("<")) return false
        if (t.length > 300) return false
        return t.contains("firewall check") ||
            t.startsWith("call:") || t.startsWith("call ") || t.startsWith("dial ") ||
            t.startsWith("open ") || t.startsWith("launch ") ||
            t.startsWith("search for") || t.startsWith("searching for") ||
            t.startsWith("type:") || t.startsWith("type ") ||
            t.startsWith("tap:") || t.startsWith("tap ") ||
            t.startsWith("click:") || t.startsWith("click ") ||
            t.startsWith("swipe:") || t.startsWith("swipe ") ||
            t.startsWith("long-press") || t.startsWith("long press") || t.startsWith("scroll") ||
            t.startsWith("press ") || t.startsWith("open notification") ||
            t.startsWith("open quick") || t.startsWith("open recent") ||
            t.startsWith("read screen") || t.startsWith("take screenshot") ||
            t.startsWith("navigate ") || t.startsWith("navigation ") ||
            t.startsWith("take a photo") || t.startsWith("take a selfie") ||
            t.startsWith("take a picture") ||
            t.startsWith("send sms") || t.startsWith("compose email") ||
            t.startsWith("create contact") || t.startsWith("setting alarm") ||
            t.startsWith("start ") || t == "send" || t.startsWith("send ") ||
            t.startsWith("set volume") || t.startsWith("set brightness") ||
            t.contains("flashlight") || t.contains("torch") ||
            t.contains("volume") || t.contains("brightness") ||
            t.contains("do not disturb") || t.contains("timer") ||
            t.contains("alarm") || t.startsWith("media:") ||
            t.startsWith("open url") || t.startsWith("open app info") ||
            t.startsWith("uninstall") || t.contains("applying requested change") ||
            t.contains("permission") || t.startsWith("enable ") ||
            t.startsWith("schedule ") || t.startsWith("locate ") ||
            t.startsWith("resolve ") || t.startsWith("dispatch ")
    }

}
