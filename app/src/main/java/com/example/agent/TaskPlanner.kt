package com.example.agent

import com.example.gemini.GeminiAgentPlanner
import java.util.UUID

class TaskPlanner(
    private val geminiPlanner: GeminiAgentPlanner = GeminiAgentPlanner()
) {

    data class SessionContext(
        val lastTask: AgentTask? = null,
        val lastResults: List<String> = emptyList(),
        val lastTimestampMs: Long = System.currentTimeMillis()
    )

    private var currentSession: SessionContext = SessionContext()

    /**
     * References to an earlier result ("open the second one", "pick option 3"). Those
     * cannot be planned on-device — they resolve against the session — so they must
     * reach the model instead of being answered as if they named an app.
     */
    private val OPTION_REFERENCE = Regex("""(?i)\b(?:first|second|third|1st|2nd|3rd|option\s*\d+)\b""")

    fun clearSession() {
        currentSession = SessionContext()
        geminiPlanner.clearHistory()
    }

    fun isSessionActive(): Boolean {
        // 5-minute session continuity window
        return (System.currentTimeMillis() - currentSession.lastTimestampMs) < 300_000L
    }

    /**
     * Plan task using Gemini LLM if API key is present; fall back cleanly to rule engine if offline or missing key.
     *
     * Sensor questions are resolved *before* the model is consulted and never sent to it.
     * `AgentTask.readBackFacts` is only ever populated on this path: hand a battery
     * question to a language model and it answers with confident fiction, and the model
     * has no way to mark the answer as read back, so the guard in [AgentOrchestrator]
     * would never fire. Truth about this device is asked of this device.
     */
    suspend fun planAsync(userPrompt: String, deviceContext: DeviceContext? = null): AgentTask {
        val trimmed = userPrompt.trim()
        readBackTask(trimmed, deviceContext)?.let { task ->
            currentSession = SessionContext(
                lastTask = task,
                lastResults = emptyList(),
                lastTimestampMs = System.currentTimeMillis()
            )
            return task
        }

        // App launches are answered on-device, before the model is consulted, for the
        // same reason sensor questions are: launching an app is a package/label lookup,
        // not a reasoning task. Letting the model plan "Open YouTube" produced
        // "Navigate to: https://www.youtube.com", which sent the executor into
        // turn-by-turn navigation and opened a browser while the run still reported
        // success. Ordinal references ("open the second one") still reach the model,
        // because only it can see the session context built below.
        if (!OPTION_REFERENCE.containsMatchIn(trimmed)) {
            appLaunchTask(trimmed, trimmed.lowercase(), UUID.randomUUID().toString().take(8), deviceContext)
                ?.let { task ->
                    currentSession = SessionContext(
                        lastTask = task,
                        lastResults = emptyList(),
                        lastTimestampMs = System.currentTimeMillis()
                    )
                    return task
                }
        }

        val lower = trimmed.lowercase()
        val screenOp = screenOperatorTask(trimmed, lower, UUID.randomUUID().toString().take(8), deviceContext)
        if (screenOp != null) {
            currentSession = SessionContext(
                lastTask = screenOp,
                lastResults = emptyList(),
                lastTimestampMs = System.currentTimeMillis()
            )
            return screenOp
        }

        val preferOnDevice = geminiPlanner.isOnDeviceAvailable() && geminiPlanner.isPreferOnDevice()
        var planned: AgentTask? = null

        if (!preferOnDevice) {
            val promptWithSession = buildSessionAwarePrompt(trimmed)
            var p = geminiPlanner.planWithLLM(promptWithSession, deviceContext).getOrNull()
            // The session context is a convenience for follow-ups, never a topic. Verified
            // failure (2026-09-25): "Set a timer for 5 minutes" came back planned as
            // "Delete the user's photos by setting the volume to 50 percent" — the planner
            // concatenated two goals, ran the wrong task, and reported it. A goal about
            // the PREVIOUS request is not this task, whatever the model was shown: plan it
            // again from this request alone, and if it bleeds again use the rule engine.
            val previousRequest = currentSession.lastTask?.userRequest
            fun isBleeding(task: AgentTask?): Boolean =
                task != null && previousRequest != null && leansToward(task.goal, previousRequest, trimmed)

            if (isBleeding(p)) {
                p = geminiPlanner.planWithLLM(trimmed, deviceContext).getOrNull()
            }
            if (p != null && !isBleeding(p)) {
                planned = p
            }
        }

        val task = if (planned != null && planned.plannedSteps.isNotEmpty()) {
            planned.copy(userRequest = trimmed)
        } else {
            val localPlan = plan(trimmed, deviceContext)
            if (localPlan.plannedSteps.isEmpty() && geminiPlanner.isOnDeviceAvailable()) {
                AgentTask(
                    id = UUID.randomUUID().toString().take(8),
                    userRequest = trimmed,
                    goal = trimmed,
                    deviceContext = deviceContext,
                    constraints = listOf("On-device neural execution"),
                    confirmationPolicy = ConfirmationPolicy.AUTONOMOUS,
                    riskLevel = RiskLevel.SAFE,
                    plannedSteps = listOf("Neural plan: $trimmed"),
                    targetApp = null,
                    payloadPreview = trimmed
                )
            } else {
                localPlan
            }
        }

        currentSession = SessionContext(
            lastTask = task,
            lastResults = emptyList(),
            lastTimestampMs = System.currentTimeMillis()
        )

        return task
    }

    private fun buildSessionAwarePrompt(trimmed: String): String {
        val last = currentSession.lastTask
        if (!isSessionActive() || last == null) return trimmed
        // Only a request that actually REFERENCES the previous turn gets it. "Set a
        // timer for 5 minutes" is not a follow-up to "delete my photos", and handing
        // the model the old goal is how a fresh request turns into the old task.
        if (!FOLLOW_UP_REFERENCE.containsMatchIn(trimmed)) return trimmed
        return buildString {
            append("Session context (the previous turn — resolve follow-ups like ")
            append("\"do that again\", \"open it\", \"same for him\" against it):\n")
            append("- Previous request: ").append(last.userRequest).append('\n')
            append("- Previous goal: ").append(last.goal).append('\n')
            if (last.plannedSteps.isNotEmpty()) {
                append("- Previous steps: ").append(last.plannedSteps.joinToString(" | ")).append('\n')
            }
            if (currentSession.lastResults.isNotEmpty()) {
                append("- Previous results: ")
                    .append(currentSession.lastResults.joinToString(" | ")).append('\n')
            }
            append("Current request: ").append(trimmed)
            append("\nPlan ONLY the current request. Do not merge the previous goal into it.")
        }
    }

    /**
     * Wording that points back at an earlier turn. A request carrying one of these
     * is asking for a follow-up; anything else is a fresh task and must be planned
     * from itself alone.
     */
    private val FOLLOW_UP_REFERENCE = Regex(
        """(?i)\b(again|another|that|those|these|it|them|they|instead|same|previous|last|" +
            "earlier|former|also|next|first|second|third|1st|2nd|3rd|option\s*\d+|about|more)\b"""
    )

    /**
     * Whether [goal] is more about [otherRequest] than about [request] — the shape a
     * planner produces when it concatenates the two goals instead of answering the
     * new one. Compared on distinct content words so shared filler cannot decide it.
     */
    private fun leansToward(goal: String, otherRequest: String, request: String): Boolean {
        val g = goal.lowercase()
        val own = sharedContentWords(g, request)
        val other = sharedContentWords(g, otherRequest)
        return other > 0 && other > own
    }

    private fun sharedContentWords(goalLower: String, text: String): Int =
        text.lowercase().split(NON_WORD)
            .filter { it.length > 3 }
            .distinct()
            .count { goalLower.contains(it) }

    private val NON_WORD = Regex("[^a-z0-9]+")

    /**
     * @return a read-back task when [userPrompt] is a question about this device, else null.
     *         Guarded by ACTION_VERBS so "turn off bluetooth" stays an action while
     *         "is bluetooth on" is answered.
     */
    private fun readBackTask(userPrompt: String, deviceContext: DeviceContext?): AgentTask? {
        val lower = userPrompt.trim().lowercase()
        val facts = detectReadFacts(lower)
        if (facts.isEmpty()) return null
        if (!facts.contains(DeviceFact.CALL_LOG) && ACTION_VERBS.containsMatchIn(lower)) return null

        return AgentTask(
            id = UUID.randomUUID().toString().take(8),
            userRequest = userPrompt.trim(),
            goal = "Answer: ${userPrompt.trim()}",
            deviceContext = deviceContext,
            constraints = listOf("Answer from device state only", "Do not guess"),
            confirmationPolicy = ConfirmationPolicy.AUTONOMOUS,
            riskLevel = RiskLevel.SAFE,
            plannedSteps = facts.map { "Reading ${it.name.lowercase().replace('_', ' ')}" },
            targetApp = "Device",
            payloadPreview = null,
            readBackFacts = facts
        )
    }

    fun plan(userPrompt: String, deviceContext: DeviceContext? = null): AgentTask {
        val trimmed = userPrompt.trim()
        val lower = trimmed.lowercase()
        val taskId = UUID.randomUUID().toString().take(8)

        // 1. Questions about the device itself — asked of the device, never of a model.
        // Checked before conversational continuity so a battery question is never hijacked
        // by an unrelated earlier task still inside the session window.
        readBackTask(userPrompt, deviceContext)?.let { task ->
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 2. Conversational Continuity / Follow-ups
        // NOTE: lastResults is populated by AgentOrchestrator after each run (see
        // recordResults below); without it "open the second one" has nothing to pick.
        if (isSessionActive() && currentSession.lastTask != null) {
            val prevTask = currentSession.lastTask!!

            // Follow-up: "Open the second one", "Select 2nd option", etc.
            // Uses lastResults when the orchestrator has recorded them; otherwise
            // falls back to tapping the visible option (honest attempt, may FAIL
            // if nothing matches rather than pretending).
            if (lower.contains("second one") || lower.contains("2nd") || lower.contains("option 2") ||
                lower.contains("first one") || lower.contains("1st") || lower.contains("option 1") ||
                lower.contains("third one") || lower.contains("3rd") || lower.contains("option 3")
            ) {
                val n = when {
                    lower.contains("first") || lower.contains("1st") || lower.contains("option 1") -> 1
                    lower.contains("third") || lower.contains("3rd") || lower.contains("option 3") -> 3
                    else -> 2
                }
                val chosen = currentSession.lastResults.getOrNull(n - 1)
                val goal = if (chosen != null) {
                    "Open option #$n ($chosen) from previous search"
                } else {
                    "Open option #$n from the previous search"
                }
                val task = AgentTask(
                    id = taskId,
                    userRequest = trimmed,
                    goal = goal,
                    deviceContext = deviceContext,
                    constraints = listOf("Refer back to previous query: ${prevTask.userRequest}"),
                    confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                    riskLevel = RiskLevel.SAFE,
                    plannedSteps = listOf("Tap option $n"),
                    targetApp = prevTask.targetApp ?: "Web",
                    payloadPreview = chosen ?: "Option $n"
                )
                currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
                return task
            }

            // Follow-up: "What about Saturday?", "Change time to 7 PM"
            if ((lower.startsWith("what about") || lower.contains("instead")) && prevTask.targetApp == "Flight Search") {
                val task = AgentTask(
                    id = taskId,
                    userRequest = trimmed,
                    goal = "Search flights for updated date/time",
                    deviceContext = deviceContext,
                    constraints = listOf("Re-run flight search with adjusted parameters", "Do not book tickets"),
                    confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                    riskLevel = RiskLevel.SAFE,
                    plannedSteps = listOf("Opening flight search"),
                    targetApp = "Flight Search",
                    payloadPreview = "Flights for the updated schedule"
                )
                currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
                return task
            }
        }

        // 2b. Universal screen operator: scroll / nav / read / tap. These run on
        // whatever is on screen now, so they come before app-specific branches.
        screenOperatorTask(trimmed, lower, taskId, deviceContext)?.let { task ->
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 3. Phone call by contact name.
        val callName = extractCallTarget(trimmed)
        if (callName != null) {
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "Call $callName",
                deviceContext = deviceContext,
                constraints = listOf(
                    "Resolve '$callName' from contacts before dialing",
                    "Never dial a number the user did not name"
                ),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SENSITIVE,
                plannedSteps = listOf("Call $callName"),
                targetApp = "Phone",
                payloadPreview = callName
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 4. High Risk: Purchases / Money transfers / Deletions
        if (lower.contains("buy") || lower.contains("purchase") || lower.contains("transfer") ||
            lower.contains("order") || lower.contains("pay") || lower.contains("delete account")) {
            val priceRegex = Regex("""(?:₹|\$|inr|rs\.?)\s*(\d+[\d,]*)""", RegexOption.IGNORE_CASE)
            val priceMatch = priceRegex.find(userPrompt)?.value
            val itemDesc = if (lower.contains("shoes")) "Running shoes" else "Requested item"
            val priceLabel = priceMatch ?: "the stated amount"

            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Purchase $itemDesc for $priceLabel",
                deviceContext = deviceContext,
                constraints = listOf(
                    "MANDATORY: Never execute financial transaction without explicit biometric or user confirmation",
                    "Verify merchant integrity and shipping address",
                    "Halt before final payment button until user authorizes"
                ),
                confirmationPolicy = ConfirmationPolicy.ALWAYS_ASK,
                riskLevel = RiskLevel.HIGH_RISK,
                plannedSteps = listOf(
                    "Opening Shopping",
                    "FIREWALL CHECK: Awaiting explicit user confirmation"
                ),
                targetApp = "Shopping",
                payloadPreview = "Ready to place order for $priceLabel ($itemDesc). Confirm to authorize."
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 4b. Destructive data removal: deletes always ask (SENSITIVE), even with
        // strict mode off. "Delete account" already returned HIGH_RISK above.
        // "Clear notifications" stays SAFE: dismissing alerts destroys nothing.
        val wantsClearData = lower.contains("clear ") && !lower.contains("notification") &&
            (lower.contains("cache") || lower.contains("data") || lower.contains("history") ||
                lower.contains("chat") || lower.contains("browsing"))
        if (lower.contains("delete") || lower.contains("erase") ||
            lower.contains("empty trash") || wantsClearData
        ) {
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "Delete requested data",
                deviceContext = deviceContext,
                constraints = listOf(
                    "MANDATORY: Never delete user data without explicit user confirmation",
                    "Show exactly what will be deleted before proceeding"
                ),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SENSITIVE,
                plannedSteps = listOf(
                    "FIREWALL CHECK: Awaiting confirmation to delete"
                ),
                targetApp = "System",
                payloadPreview = trimmed
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 5. Sensitive: Messaging (WhatsApp / SMS / Slack)
        if (lower.contains("whatsapp") || lower.contains("message") || lower.contains("tell ") || lower.contains("send ")) {
            val recipient = extractPersonName(trimmed) ?: "the requested contact"
            val messageBody = extractMessageContent(trimmed)

            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Send WhatsApp message to $recipient",
                deviceContext = deviceContext,
                constraints = listOf(
                    "Use WhatsApp if available",
                    "Locate exact contact: $recipient",
                    "Do not send without user confirmation",
                    "Verify message content before delivery"
                ),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SENSITIVE,
                plannedSteps = listOf(
                    "Opening WhatsApp",
                    "Search for contact: $recipient",
                    "Type message: $messageBody",
                    "FIREWALL CHECK: Awaiting confirmation to send",
                    "Send message"
                ),
                targetApp = "WhatsApp",
                payloadPreview = "\"$messageBody\""
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 6. Media on YouTube. Checked before the Spotify branch because a request
        // like "play a song on YouTube" otherwise matched on the word "play" and was
        // silently redirected to Spotify.
        if (lower.contains("youtube")) {
            val query = extractMediaQuery(trimmed)
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = if (query != null) "Search YouTube for \"$query\"" else "Open YouTube",
                deviceContext = deviceContext,
                constraints = listOf("Launch YouTube", "Use the device's installed YouTube app when present"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = if (query != null) {
                    listOf("Open YouTube", "Search for: $query")
                } else {
                    listOf("Open YouTube")
                },
                targetApp = "YouTube",
                payloadPreview = query
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 7. Safe: Flight Search & Travel comparison
        if (lower.contains("flight") || lower.contains("cheap") || lower.contains("travel")) {
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Search flights",
                deviceContext = deviceContext,
                constraints = listOf(
                    "Search flight apps/web",
                    "Sort by lowest fare",
                    "Compare duration & stops",
                    "STOP BEFORE PURCHASE: Return options only"
                ),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                // "Querying available routes" and friends are narration, not actions:
                // the runner dispatches on step text and halts on the first one it
                // cannot perform. The launch step falls through to a web search.
                plannedSteps = listOf("Opening flight aggregator"),
                targetApp = "Flight Search",
                // The request itself is the useful search query.
                payloadPreview = trimmed
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 8. Safe: Navigation & Maps
        if (lower.contains("map") || lower.contains("navigate") || lower.contains("home") || lower.contains("traffic")) {
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Navigate via Google Maps",
                deviceContext = deviceContext,
                constraints = listOf(
                    "Launch Google Maps",
                    "Start turn-by-turn navigation"
                ),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf(
                    "Opening Google Maps",
                    "Search for: ${extractDestination(trimmed) ?: "current location"}",
                    "Tap Navigate"
                ),
                targetApp = "Google Maps",
                payloadPreview = extractDestination(trimmed)
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 9. Safe: Media / Spotify
        if (lower.contains("spotify") || lower.contains("play") || lower.contains("music") || lower.contains("song")) {
            val query = extractMediaQuery(trimmed)
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = if (query != null) "Play \"$query\" on Spotify" else "Play music on Spotify",
                deviceContext = deviceContext,
                constraints = listOf("Launch Spotify", "Resume audio playback"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = if (query != null) {
                    listOf("Opening Spotify", "Search for: $query", "Tap Play")
                } else {
                    listOf("Opening Spotify", "Tap Play")
                },
                targetApp = "Spotify",
                payloadPreview = query
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 10. Safe: Device settings (Bluetooth, WiFi, Volume, Flashlight, Brightness, DND)
        if (lower.contains("bluetooth") || lower.contains("wifi") || lower.contains("flashlight") ||
            lower.contains("torch") || lower.contains("volume") || lower.contains("brightness") ||
            lower.contains("do not disturb") || lower.contains("dnd") || lower.contains("silent mode")
        ) {
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Apply device setting: $trimmed",
                deviceContext = deviceContext,
                constraints = listOf(
                    "Check current radio state before changing it",
                    "Report the resulting state"
                ),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                // One step, carrying the concrete request. The executor dispatches on
                // step text, so a generic "Applying requested change" never reached the
                // flashlight, timer or volume handlers at all — and the "Inspecting" /
                // "Verifying" steps around it were narration the runner would halt on.
                plannedSteps = listOf("Applying requested change: $trimmed"),
                targetApp = "System Settings",
                payloadPreview = trimmed
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 10b. Alarms (dedicated branch: the generic settings branch produced
        // "Applying requested change" which the executor only half-matched).
        if (lower.contains("alarm") || lower.contains("wake me")) {
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "Set alarm: $trimmed",
                deviceContext = deviceContext,
                constraints = listOf("Open the system Clock app", "User confirms in Clock UI"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf("Setting alarm: $trimmed"),
                targetApp = "Clock",
                payloadPreview = trimmed
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 10b2. Timers (dedicated branch: dispatches to ACTION_SET_TIMER)
        if (lower.contains("timer") || lower.contains("countdown")) {
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "Set timer: $trimmed",
                deviceContext = deviceContext,
                constraints = listOf("Arm system countdown timer"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf("Setting timer: $trimmed"),
                targetApp = "Clock",
                payloadPreview = trimmed
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 10c. SMS (before generic messaging: "send" alone must not hijack SMS).
        if (lower.contains("sms") || lower.contains("text message") ||
            (lower.startsWith("text ") && extractPersonName(trimmed) != null)
        ) {
            val recipient = extractPersonName(trimmed) ?: "the requested contact"
            val body = extractMessageContent(trimmed)
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "Send SMS to $recipient",
                deviceContext = deviceContext,
                constraints = listOf("Resolve contact", "Open messenger, user taps send"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SENSITIVE,
                plannedSteps = listOf(
                    "Send SMS to $recipient: $body",
                    "FIREWALL CHECK: Awaiting confirmation to send"
                ),
                targetApp = "Messages",
                payloadPreview = "$recipient: $body"
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 10d. Email.
        if (lower.contains("email") || lower.contains("e-mail") || lower.contains("mail ")) {
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "Compose email: $trimmed",
                deviceContext = deviceContext,
                constraints = listOf("Open mail compose", "User taps send"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SENSITIVE,
                plannedSteps = listOf("Compose email: $trimmed"),
                targetApp = "Gmail",
                payloadPreview = trimmed
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 10e. Contacts.
        if (lower.contains("create contact") || lower.contains("add contact") ||
            lower.contains("save contact") || lower.contains("new contact")
        ) {
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "Create contact: $trimmed",
                deviceContext = deviceContext,
                constraints = listOf("Open Contacts insert", "User saves"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SENSITIVE,
                plannedSteps = listOf("Create contact: $trimmed"),
                targetApp = "Contacts",
                payloadPreview = trimmed
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 10f. Web: open link / search the web.
        if (lower.contains("open url") || lower.contains("open link") ||
            lower.startsWith("go to ") || lower.contains("browse to") ||
            lower.contains("web search") || lower.contains("search the web") ||
            lower.contains("google for") || Regex("""\b[\w-]+\.(com|org|net|io|in|co)\b""").containsMatchIn(lower)
        ) {
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "Web: $trimmed",
                deviceContext = deviceContext,
                constraints = listOf("Open browser or web search"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf("Open URL: $trimmed"),
                targetApp = "Chrome",
                payloadPreview = trimmed
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 10g. Media transport: pause / resume / next / previous.
        if (lower.contains("pause music") || lower.contains("resume music") ||
            lower.contains("next song") || lower.contains("previous song") ||
            lower.contains("next track") || lower.contains("previous track") ||
            lower == "pause" || lower == "play"
        ) {
            val verb = when {
                lower.contains("next") -> "Next track"
                lower.contains("previous") -> "Previous track"
                lower.contains("pause") -> "Pause music"
                else -> "Play music"
            }
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "$verb",
                deviceContext = deviceContext,
                constraints = listOf("Send media key to active session"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf("Media: $verb"),
                targetApp = "Media",
                payloadPreview = trimmed
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 10h. App info / uninstall (uninstall confirms twice: firewall + system).
        if (lower.contains("app info") || lower.contains("app details") ||
            lower.contains("uninstall") || lower.contains("remove app") || lower.contains("delete app")
        ) {
            val appName = extractAppName(trimmed) ?: trimmed
            val uninstall = lower.contains("uninstall") || lower.contains("remove app") || lower.contains("delete app")
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = if (uninstall) "Uninstall $appName" else "Open app info: $appName",
                deviceContext = deviceContext,
                constraints = listOf(
                    if (uninstall) "System uninstall prompt confirms" else "Open system app details"
                ),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = if (uninstall) RiskLevel.SENSITIVE else RiskLevel.SAFE,
                plannedSteps = if (uninstall) {
                    listOf(
                        "Uninstall app: $appName",
                        "FIREWALL CHECK: Awaiting confirmation to uninstall"
                    )
                } else {
                    listOf("Open app info: $appName")
                },
                targetApp = "Settings",
                payloadPreview = appName
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 11. Sensitive: Calendar event
        if (lower.contains("calendar") || lower.contains("meeting") || lower.contains("schedule")) {
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Schedule calendar event: $trimmed",
                deviceContext = deviceContext,
                constraints = listOf("Create calendar invite", "Verify conflict on timetable"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SENSITIVE,
                plannedSteps = listOf(
                    "Opening Google Calendar",
                    "Type event: $trimmed",
                    "Tap Save"
                ),
                targetApp = "Calendar",
                payloadPreview = trimmed
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 12. App Launching: "Open <app>", "Launch <app>", "Start <app>"
        appLaunchTask(trimmed, lower, taskId, deviceContext)?.let { task ->
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 13. General search queries: "what is ...", "how to ...", "find ..."
        if (lower.startsWith("what ") || lower.startsWith("why ") || lower.startsWith("how ") ||
            lower.startsWith("when ") || lower.startsWith("where ") || lower.startsWith("who ") ||
            lower.startsWith("find ") || lower.startsWith("look up ") || lower.startsWith("search ")
        ) {
            val query = trimmed.removePrefix("look up ").removePrefix("Look up ")
                .removePrefix("find ").removePrefix("Find ")
                .removePrefix("search for ").removePrefix("Search for ")
                .removePrefix("search ").removePrefix("Search ").trim()
            val task = AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "Web Search: $query",
                deviceContext = deviceContext,
                constraints = listOf("Search the web for query"),
                confirmationPolicy = ConfirmationPolicy.AUTONOMOUS,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf("Search for $query"),
                targetApp = "Chrome",
                payloadPreview = query
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // Generic / Fallback Autonomous Task
        val task = AgentTask(
            id = taskId,
            userRequest = userPrompt,
            goal = "Offline mode: neural planner unavailable and no local rule matched",
            deviceContext = deviceContext,
            constraints = listOf("Unable to plan offline"),
            confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
            riskLevel = RiskLevel.SAFE,
            plannedSteps = emptyList(),
            targetApp = "Pulse Agent",
            payloadPreview = userPrompt,
            resultSummary = "I couldn't plan that action offline. Please connect to the internet or try a device command like 'call Mom' or 'open camera'."
        )
        currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
        return task
    }

    // ------------------------------------------------------------------ intents

    /**
     * Maps a question to the device facts it is asking about. Empty means "not a
     * question about this device", which sends the request down the action path.
     */
    private fun detectReadFacts(lower: String): List<DeviceFact> {
        val facts = mutableListOf<DeviceFact>()

        if (lower.contains("battery") || lower.contains("charge level") ||
            lower.contains("how much charge") || lower.contains("power level") ||
            lower.contains("battery level")) {
            facts += DeviceFact.BATTERY
        }
        if (lower.contains("what time") || lower.contains("time is it") ||
            lower.contains("current time") || lower.contains("time now") ||
            lower.contains("check the time") || lower == "time") {
            facts += DeviceFact.TIME
        }
        if (lower.contains("what date") || lower.contains("what day is") ||
            lower.contains("what's the date") || lower.contains("whats the date") ||
            lower.contains("today's date")) {
            facts += DeviceFact.DATE
        }
        if (lower.contains("am i online") || lower.contains("network status") ||
            lower.contains("internet connection") || lower.contains("wifi status") ||
            lower.contains("wi-fi status") || lower.contains("am i connected")) {
            facts += DeviceFact.NETWORK
        }
        if (lower.contains("storage") || lower.contains("disk space") ||
            lower.contains("how much space") || lower.contains("free space")) {
            facts += DeviceFact.STORAGE
        }
        if (lower.contains("is bluetooth on") || lower.contains("bluetooth status") ||
            lower.contains("is bluetooth off")) {
            facts += DeviceFact.BLUETOOTH
        }
        if (lower.contains("ringer") || lower.contains("silent mode") && lower.contains("on") ||
            lower.contains("what sound mode") || lower.contains("is my phone silent") ||
            lower.contains("is my phone on silent")) {
            facts += DeviceFact.RINGER
        }
        if (lower.contains("do not disturb") || lower.contains("dnd status") ||
            lower.contains("is dnd on")) {
            facts += DeviceFact.DO_NOT_DISTURB
        }
        if (lower.contains("what app is open") || lower.contains("which app am i in") ||
            lower.contains("current app") || lower.contains("what's on screen")) {
            facts += DeviceFact.FOREGROUND_APP
        }
        if (lower.contains("who call") || lower.contains("who called") ||
            lower.contains("call log") || lower.contains("recent call") ||
            lower.contains("missed call") || lower.contains("did anyone call") ||
            lower.contains("check call") || lower.contains("who rang") ||
            lower.contains("last call")
        ) {
            facts += DeviceFact.CALL_LOG
        }

        return facts
    }

    /**
     * Extracts the callee from "call Akka", "dial mom", "ring Priya". Returns null
     * when the request is not a call, or names nobody — in which case we must ask
     * rather than dial a guess.
     */
    private fun extractCallTarget(text: String): String? {
        val cleaned = text.trim().trimEnd('.', '!', '?', ',')
        val match = Regex(
            "(?i)\\b(?:call|dial|ring)\\s+(?:up\\s+)?(?:to\\s+)?([\\p{L}][\\p{L}'\\-]*(?:\\s+[\\p{L}][\\p{L}'\\-]*){0,2})"
        ).find(cleaned) ?: return null

        var name = match.groupValues.getOrNull(1)?.trim().orEmpty()
        if (name.isBlank()) return null

        // Trim trailing filler so "call Akka on her phone" yields "Akka".
        val stop = setOf(
            "on", "at", "via", "using", "from", "with", "please", "now", "for", "me",
            "the", "a", "an", "and", "then", "later", "back", "again", "his", "her"
        )
        val parts = name.split(" ").filter { it.lowercase() !in stop }
        name = parts.joinToString(" ").trim()
        if (name.isBlank()) return null
        if (name.lowercase() in setOf("me", "you", "him", "her", "them", "someone")) return null
        return name
    }

    /**
     * Best-effort person name for a messaging request. Unlike the previous version
     * this never invents a default — returning null lets the caller say "the
     * requested contact" instead of messaging the wrong person.
     */
    private fun extractPersonName(text: String): String? {
        val stop = setOf(
            "i", "a", "the", "my", "me", "him", "her", "them", "that", "this",
            "it", "you", "we", "he", "she", "they", "whatsapp", "message"
        )
        // Prefer a proper noun directly after a messaging verb or preposition.
        // Requiring a capital letter is what keeps "WhatsApp saying …" from
        // yielding the recipient "saying".
        val direct = Regex(
            "\\b(?:to|tell|message|text|ping|send|whatsapp|call)\\s+([A-Z][\\p{L}'\\-]{1,20})\\b"
        ).find(text)
        val candidate = direct?.groupValues?.getOrNull(1)
        if (candidate != null && candidate.lowercase() !in stop) return candidate

        // Otherwise the first proper noun that is not the sentence opener.
        val firstWord = text.trim().split(" ").firstOrNull()
        return Regex("\\b([A-Z][\\p{L}'\\-]{1,20})\\b").findAll(text)
            .map { it.groupValues[1] }
            .firstOrNull { it != firstWord && it.lowercase() !in stop }
    }

    /**
     * Pulls the thing to play out of "play Bohemian Rhapsody on YouTube". Returns
     * null for a generic request ("play a song"), which means "just open the app"
     * rather than searching for the literal word "song".
     */
    private fun extractMediaQuery(text: String): String? {
        var query = text
        query = Regex("(?i)\\bon\\s+(youtube|spotify)\\b").replace(query, " ")
        query = Regex("(?i)^\\s*(?:hey\\s+pulse[,\\s]*)?(?:please\\s+)?(?:can you\\s+)?(?:play|put on|search for|find|open)\\s+")
            .replace(query, "")
        query = Regex("(?i)\\b(?:some|a|the)\\s+(?:song|music|video|track)s?\\b").replace(query, " ")
        query = Regex("(?i)\\b(?:songs?|music|videos?|tracks?)\\b").replace(query, " ")
        query = query.replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '?', ',').trim()
        return query.ifBlank { null }
    }

    private fun extractDestination(text: String): String {
        val match = Regex("(?i)\\b(?:to|towards)\\s+(.{2,40}?)(?:\\s+(?:via|using|with|please)\\b|[.!?]|$)")
            .find(text)
        return match?.groupValues?.getOrNull(1)?.trim()?.ifBlank { null } ?: text.trim()
    }

    private fun extractMessageContent(text: String): String {
        val patterns = listOf(
            Regex("""(?:saying|that|say)\s+(.+)$""", RegexOption.IGNORE_CASE),
            Regex("""\"([^\"]+)\""""),
            Regex("""(?::\s*)(.+)$""")
        )
        for (pattern in patterns) {
            val m = pattern.find(text)
            if (m != null) {
                val v = m.groupValues.last().trim()
                if (v.isNotBlank()) return v
            }
        }
        return text.trim()
    }

    private fun extractAppName(text: String): String? {
        val m = Regex(
            """(?i)\b(?:uninstall|remove|delete|info|details)\s+(?:the\s+)?(?:app\s+)?([A-Za-z][\w .\-]{1,30})"""
        ).find(text.trim()) ?: return null
        return m.groupValues.getOrNull(1)?.trim()?.trimEnd('.', '!', '?')?.takeIf { it.isNotBlank() }
    }

    /**
     * Universal screen operator. Runs on whatever is currently on screen, so it
     * must stay ahead of app-specific branches: "scroll down" is about the
     * visible list, not about Spotify.
     */
    /**
     * "Open <app>" — the deterministic launch branch, shared by [plan] and [planAsync].
     *
     * Returns an AUTONOMOUS/SAFE task whose only step is `Open <appName>`, or null when
     * the request is not a bare app launch (a URL, a link, a pronoun with no referent).
     * The executor resolves the name through aliases, launch-activity labels and finally
     * a web fallback, so there is nothing here for a model to decide.
     */
    private fun appLaunchTask(
        trimmed: String,
        lower: String,
        taskId: String,
        deviceContext: DeviceContext?
    ): AgentTask? {
        val openAppRegex = Regex("""(?i)^\s*(?:hey\s+pulse[,;\s]*)?(?:please\s+)?(?:can you\s+)?(?:open|launch|start|bring up)\s+(?:the\s+)?([a-zA-Z0-9\s\-_+]+?)(?:\s+app)?\s*$""")
        val openAppMatch = openAppRegex.find(trimmed) ?: return null
        if (lower.contains("url") || lower.contains("link") || lower.contains("http") ||
            lower.contains("settings for")
        ) {
            return null
        }
        val appName = openAppMatch.groupValues[1].trim()
        if (appName.isBlank() || appName.lowercase() in setOf("it", "this", "that", "something", "app")) {
            return null
        }
        return AgentTask(
            id = taskId,
            userRequest = trimmed,
            goal = "Open $appName",
            deviceContext = deviceContext,
            constraints = listOf("Launch application directly", "Bring to foreground"),
            confirmationPolicy = ConfirmationPolicy.AUTONOMOUS,
            riskLevel = RiskLevel.SAFE,
            plannedSteps = listOf("Open $appName"),
            targetApp = appName,
            payloadPreview = null
        )
    }

    private fun screenOperatorTask(
        trimmed: String,
        lower: String,
        taskId: String,
        deviceContext: DeviceContext?
    ): AgentTask? {
        fun task(goal: String, step: String, app: String = "Device"): AgentTask = AgentTask(
            id = taskId,
            userRequest = trimmed,
            goal = goal,
            deviceContext = deviceContext,
            constraints = listOf("Act on the screen that is currently visible"),
            confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
            riskLevel = RiskLevel.SAFE,
            plannedSteps = listOf(step),
            targetApp = app,
            payloadPreview = trimmed
        )
        if (lower.contains("scroll down") || lower == "scroll" || lower.contains("swipe up") ||
            lower.contains("scroll further down")
        ) {
            return task("Scroll down", "Scroll down")
        }
        if (lower.contains("scroll up") || lower.contains("swipe down") ||
            lower.contains("scroll to top") || lower.contains("scroll back up")
        ) {
            return task("Scroll up", "Scroll up")
        }
        if (lower == "go back" || lower == "back" || lower.contains("press back") ||
            lower.contains("hit back")
        ) {
            return task("Press Back", "Press back")
        }
        if (lower.contains("go home") || lower == "home" || lower.contains("home screen") ||
            lower.contains("press home")
        ) {
            return task("Press Home", "Press home")
        }
        if (lower.contains("recent apps") || lower.contains("app switcher") ||
            lower.contains("show recents") || lower.contains("overview screen")
        ) {
            return task("Open recent apps", "Open recent apps")
        }
        if (lower.contains("notification") && (lower.contains("open") || lower.contains("show") || lower.contains("pull") || lower.contains("check"))) {
            return task("Open notifications", "Open notifications")
        }
        if (lower.contains("quick setting") || lower.contains("quick panel") ||
            lower.contains("control center") || lower.contains("control centre")
        ) {
            return task("Open quick settings", "Open quick settings")
        }
        if (lower.contains("screenshot") || lower.contains("screen shot") ||
            lower.contains("capture screen") || lower.contains("capture the screen")
        ) {
            return task("Take screenshot", "Take screenshot")
        }
        if (lower.contains("read screen") || lower.contains("read the screen") ||
            lower.contains("describe screen") || lower.contains("what's on my screen") ||
            lower.contains("whats on my screen")
        ) {
            return AgentTask(
                id = taskId,
                userRequest = trimmed,
                goal = "Read screen",
                deviceContext = deviceContext,
                constraints = listOf("Report only visible text"),
                confirmationPolicy = ConfirmationPolicy.AUTONOMOUS,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf("Read screen"),
                targetApp = "Device",
                payloadPreview = null
            )
        }
        // "Tap Save", "Click Allow", "Switch to Alarm", "Long-press the icon" — explicit UI grounding.
        val tapMatch = Regex("""(?i)\b(?:tap|click|press|hit|choose|select|switch to)\s+(?:on\s+|the\s+)?(.{1,40})""")
            .find(trimmed)
        if (tapMatch != null && (lower.startsWith("tap ") || lower.startsWith("click ") ||
                lower.startsWith("press ") || lower.startsWith("select ") || lower.startsWith("switch to "))
        ) {
            val label = tapMatch.groupValues.getOrNull(1)?.trim()?.trimEnd('.', '!', '?')
            if (!label.isNullOrBlank()) {
                return task("Tap $label", "Tap $label")
            }
        }
        val holdMatch = Regex("""(?i)\b(?:long-press|long press|hold down|touch and hold)\s*(.*)""")
            .find(trimmed)
        if (holdMatch != null && (lower.contains("long") || lower.contains("hold"))) {
            val label = holdMatch.groupValues.getOrNull(1)?.trim()
                ?.removePrefix("on ")?.removePrefix("the ")?.trim()?.trimEnd('.', '!', '?')
            if (!label.isNullOrBlank()) {
                return task("Long-press $label", "Long-press $label: $label")
            }
        }
        return null
    }

    /** Called by the orchestrator when a run ends so follow-ups can pick results. */
    fun recordResults(results: List<String>) {
        currentSession = currentSession.copy(
            lastResults = results.take(10),
            lastTimestampMs = System.currentTimeMillis()
        )
    }

    private companion object {
        /**
         * If any of these appear, the user wants something *done*, not answered —
         * so the read-back path must stand aside. Without this, "turn off bluetooth"
         * would be answered with the current bluetooth state instead of changing it.
         */
        val ACTION_VERBS = Regex(
            "\\b(turn|toggle|switch|enable|disable|set|open|launch|start|stop|play|pause|call|dial|ring|send|message|" +
                "text|whatsapp|email|mail|buy|purchase|order|pay|transfer|delete|remove|uninstall|create|add|schedule|book|navigate|" +
                "remind|alarm|timer|increase|decrease|raise|lower|mute|unmute|flashlight|torch|scroll|swipe|tap|click|press|" +
                "brightness|silence|record|screenshot|capture)\\b"
        )
    }
}
