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
        readBackTask(userPrompt, deviceContext)?.let { task ->
            currentSession = SessionContext(
                lastTask = task,
                lastResults = emptyList(),
                lastTimestampMs = System.currentTimeMillis()
            )
            return task
        }

        val result = geminiPlanner.planWithLLM(userPrompt, deviceContext)
        val task = result.getOrElse {
            plan(userPrompt, deviceContext)
        }

        currentSession = SessionContext(
            lastTask = task,
            lastResults = emptyList(),
            lastTimestampMs = System.currentTimeMillis()
        )

        return task
    }

    /**
     * @return a read-back task when [userPrompt] is a question about this device, else null.
     *         Guarded by ACTION_VERBS so "turn off bluetooth" stays an action while
     *         "is bluetooth on" is answered.
     */
    private fun readBackTask(userPrompt: String, deviceContext: DeviceContext?): AgentTask? {
        val lower = userPrompt.trim().lowercase()
        if (ACTION_VERBS.containsMatchIn(lower)) return null
        val facts = detectReadFacts(lower)
        if (facts.isEmpty()) return null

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
        if (isSessionActive() && currentSession.lastTask != null) {
            val prevTask = currentSession.lastTask!!

            // Follow-up: "Open the second one", "Select 2nd option", etc.
            if (lower.contains("second one") || lower.contains("2nd") || lower.contains("option 2")) {
                val chosen = currentSession.lastResults.getOrNull(1)
                val goal = if (chosen != null) {
                    "Open option #2 ($chosen) from previous search"
                } else {
                    "Open option #2 from the previous search"
                }
                val task = AgentTask(
                    id = taskId,
                    userRequest = trimmed,
                    goal = goal,
                    deviceContext = deviceContext,
                    constraints = listOf("Refer back to previous query: ${prevTask.userRequest}"),
                    confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                    riskLevel = RiskLevel.SAFE,
                    // One step only: the runner dispatches on step text, and the other
                    // two were narration, not actions.
                    plannedSteps = listOf("Opening details view"),
                    targetApp = prevTask.targetApp ?: "Web",
                    payloadPreview = chosen ?: "Option 2"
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

        // 10. Safe: Device settings (Bluetooth, WiFi, Volume, Flashlight)
        if (lower.contains("bluetooth") || lower.contains("wifi") || lower.contains("flashlight") ||
            lower.contains("torch") || lower.contains("volume")) {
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

        // Generic / Fallback Autonomous Task
        val task = AgentTask(
            id = taskId,
            userRequest = userPrompt,
            goal = "Execute instruction: $userPrompt",
            deviceContext = deviceContext,
            constraints = listOf("Deconstruct instruction into atomic OS actions", "Verify execution"),
            confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
            riskLevel = RiskLevel.SAFE,
            // Deliberately not padded with narration: nothing here is a device action,
            // so the run fails immediately and honestly instead of pretending to work.
            plannedSteps = listOf("Executing requested instruction"),
            targetApp = "Pulse Agent",
            payloadPreview = userPrompt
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
        if (lower.contains("what app is open") || lower.contains("which app am i in") ||
            lower.contains("current app") || lower.contains("what's on screen")) {
            facts += DeviceFact.FOREGROUND_APP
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
            Regex("""\"([^\"]+)\"""")
        )
        for (pattern in patterns) {
            val m = pattern.find(text)
            if (m != null) return m.groupValues.last().trim()
        }
        if (text.contains("20 minutes late", ignoreCase = true)) {
            return "Hey, I'm running 20 minutes late."
        }
        return text.trim()
    }

    private companion object {
        /**
         * If any of these appear, the user wants something *done*, not answered —
         * so the read-back path must stand aside. Without this, "turn off bluetooth"
         * would be answered with the current bluetooth state instead of changing it.
         */
        val ACTION_VERBS = Regex(
            "\\b(turn|toggle|switch|enable|disable|set|open|launch|start|stop|play|call|dial|ring|send|message|" +
                "text|whatsapp|buy|purchase|order|pay|transfer|delete|remove|create|add|schedule|book|navigate|" +
                "remind|alarm|timer|increase|decrease|raise|lower|mute|unmute|flashlight|torch)\\b"
        )
    }
}
