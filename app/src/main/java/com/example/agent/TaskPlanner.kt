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
     */
    suspend fun planAsync(userPrompt: String, deviceContext: DeviceContext? = null): AgentTask {
        val result = geminiPlanner.planWithLLM(userPrompt, deviceContext)
        val task = result.getOrElse {
            plan(userPrompt, deviceContext)
        }

        // Cache session context for conversational continuity
        val results = when {
            task.targetApp?.contains("Flight", ignoreCase = true) == true -> listOf(
                "IndiGo 6E-2134 (₹4,850, departs 18:45)",
                "Air India AI-506 (₹5,420, departs 19:30)",
                "Akasa Air QP-1122 (₹5,100, departs 20:15)"
            )
            else -> emptyList()
        }

        currentSession = SessionContext(
            lastTask = task,
            lastResults = results,
            lastTimestampMs = System.currentTimeMillis()
        )

        return task
    }

    fun plan(userPrompt: String, deviceContext: DeviceContext? = null): AgentTask {
        val trimmed = userPrompt.trim()
        val lower = trimmed.lowercase()
        val taskId = UUID.randomUUID().toString().take(8)

        // 1. Check for Conversational Continuity / Follow-ups
        if (isSessionActive() && currentSession.lastTask != null) {
            val prevTask = currentSession.lastTask!!

            // Follow-up: "Open the second one", "Select 2nd option", etc.
            if (lower.contains("second one") || lower.contains("2nd") || lower.contains("option 2")) {
                val chosen = currentSession.lastResults.getOrNull(1) ?: "Option 2"
                val task = AgentTask(
                    id = taskId,
                    userRequest = trimmed,
                    goal = "Open option #2 ($chosen) from previous search",
                    deviceContext = deviceContext,
                    constraints = listOf("Refer back to previous query: ${prevTask.userRequest}"),
                    confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                    riskLevel = RiskLevel.SAFE,
                    plannedSteps = listOf(
                        "Resolving session context for '${prevTask.goal}'",
                        "Selecting option #2 ($chosen)",
                        "Opening details view"
                    ),
                    targetApp = prevTask.targetApp ?: "Web",
                    payloadPreview = "Selected: $chosen"
                )
                currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
                return task
            }

            // Follow-up: "What about Saturday?", "Change time to 7 PM"
            if ((lower.startsWith("what about") || lower.contains("instead")) && prevTask.targetApp == "Flight Search") {
                val updatedQuery = "${prevTask.userRequest} (Adjusted: $trimmed)"
                val task = AgentTask(
                    id = taskId,
                    userRequest = trimmed,
                    goal = "Search flights for updated date/time",
                    deviceContext = deviceContext,
                    constraints = listOf("Re-run flight search with adjusted parameters", "Do not book tickets"),
                    confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                    riskLevel = RiskLevel.SAFE,
                    plannedSteps = listOf(
                        "Updating flight search filter to Saturday",
                        "Comparing airline fares & timings",
                        "Listing top 3 options"
                    ),
                    targetApp = "Flight Search",
                    payloadPreview = "Flights for updated schedule"
                )
                currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
                return task
            }
        }

        // 2. High Risk: Purchases / Money transfers / Deletions
        if (lower.contains("buy") || lower.contains("purchase") || lower.contains("transfer") || 
            lower.contains("order") || lower.contains("pay") || lower.contains("delete account")) {
            val priceRegex = Regex("""(?:₹|\$|inr|rs\.?)\s*(\d+[\d,]*)""", RegexOption.IGNORE_CASE)
            val priceMatch = priceRegex.find(userPrompt)?.value ?: "₹2,499"
            val itemDesc = if (lower.contains("shoes")) "Running shoes" else "Requested item"

            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Purchase $itemDesc for $priceMatch",
                deviceContext = deviceContext,
                constraints = listOf(
                    "MANDATORY: Never execute financial transaction without explicit biometric or user confirmation",
                    "Verify merchant integrity and shipping address",
                    "Halt before final payment button until user authorizes"
                ),
                confirmationPolicy = ConfirmationPolicy.ALWAYS_ASK,
                riskLevel = RiskLevel.HIGH_RISK,
                plannedSteps = listOf(
                    "Locating merchant listing for $itemDesc",
                    "Applying verified promo codes and selecting standard delivery",
                    "Preparing checkout at $priceMatch",
                    "FIREWALL CHECK: Awaiting explicit user confirmation"
                ),
                targetApp = "Shopping",
                payloadPreview = "Ready to place order for $priceMatch ($itemDesc). Say 'Confirm' to authorize."
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 3. Sensitive: Messaging (WhatsApp / SMS / Slack)
        if (lower.contains("whatsapp") || lower.contains("message") || lower.contains("tell ") || lower.contains("send ")) {
            val recipient = extractRecipient(userPrompt)
            val messageBody = extractMessageContent(userPrompt)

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
                    "Understanding request",
                    "Opening WhatsApp",
                    "Finding $recipient",
                    "Composing message",
                    "FIREWALL CHECK: Awaiting confirmation to send",
                    "Delivering message"
                ),
                targetApp = "WhatsApp",
                payloadPreview = "\"$messageBody\""
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 4. Safe: Flight Search & Travel comparison
        if (lower.contains("flight") || lower.contains("cheap") || lower.contains("travel")) {
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Search flights: Bangalore to Delhi (Friday after 6 PM)",
                deviceContext = deviceContext,
                constraints = listOf(
                    "Search flight apps/web",
                    "Filter after 18:00 Friday",
                    "Sort by lowest fare",
                    "Compare duration & stops",
                    "STOP BEFORE PURCHASE: Return top 3 options only"
                ),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf(
                    "Opening flight aggregator",
                    "Querying BLR → DEL for Friday post 6 PM",
                    "Comparing airline tariffs & durations",
                    "Compiling 3 best recommendations",
                    "Presenting results"
                ),
                targetApp = "Flight Search",
                payloadPreview = "Top options: 1. IndiGo 19:15 (₹4,850), 2. Air India 20:00 (₹5,120), 3. Akasa 21:30 (₹4,690)"
            )
            currentSession = currentSession.copy(
                lastTask = task,
                lastResults = listOf("IndiGo 19:15 non-stop", "Air India 20:00 non-stop", "Akasa 21:30 non-stop"),
                lastTimestampMs = System.currentTimeMillis()
            )
            return task
        }

        // 5. Safe: Navigation & Maps
        if (lower.contains("map") || lower.contains("navigate") || lower.contains("home") || lower.contains("traffic")) {
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Navigate to Home via Google Maps",
                deviceContext = deviceContext,
                constraints = listOf(
                    "Launch Google Maps",
                    "Select Home address preset",
                    "Start turn-by-turn navigation with live traffic updates"
                ),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf(
                    "Opening Google Maps",
                    "Resolving primary home address",
                    "Calculating optimal route with live traffic",
                    "Initiating turn-by-turn navigation"
                ),
                targetApp = "Google Maps",
                payloadPreview = "Optimal route: 24 mins via Outer Ring Rd (Typical traffic)"
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 6. Safe: Media / Spotify
        if (lower.contains("spotify") || lower.contains("play") || lower.contains("music") || lower.contains("song")) {
            val playlist = if (lower.contains("workout")) "Workout Mix" else "Liked Songs"
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Play $playlist on Spotify",
                deviceContext = deviceContext,
                constraints = listOf("Launch Spotify", "Find $playlist", "Resume audio playback"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf(
                    "Opening Spotify",
                    "Locating '$playlist'",
                    "Starting playback via device speaker"
                ),
                targetApp = "Spotify",
                payloadPreview = "Playing: $playlist on Spotify"
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 7. Safe: Device settings (Bluetooth, WiFi, Volume, Flashlight)
        if (lower.contains("bluetooth") || lower.contains("wifi") || lower.contains("flashlight") || lower.contains("volume")) {
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Toggle Bluetooth and open Headphones companion app",
                deviceContext = deviceContext,
                constraints = listOf(
                    "Check current Bluetooth state",
                    "Enable Bluetooth adapter if disabled",
                    "Launch paired headphones companion app"
                ),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SAFE,
                plannedSteps = listOf(
                    "Inspecting Bluetooth radio status",
                    "Activating Bluetooth hardware adapter",
                    "Connecting to paired Sony WH-1000XM5",
                    "Launching Headphones Connect"
                ),
                targetApp = "System Settings",
                payloadPreview = "Bluetooth is active. Connected to Sony headphones."
            )
            currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
            return task
        }

        // 8. Sensitive: Calendar event
        if (lower.contains("calendar") || lower.contains("meeting") || lower.contains("schedule")) {
            val task = AgentTask(
                id = taskId,
                userRequest = userPrompt,
                goal = "Schedule 'Product Review' meeting tomorrow at 3:00 PM",
                deviceContext = deviceContext,
                constraints = listOf("Create calendar invite", "Verify conflict on timetable"),
                confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
                riskLevel = RiskLevel.SENSITIVE,
                plannedSteps = listOf(
                    "Opening Google Calendar",
                    "Checking availability for tomorrow 15:00 - 16:00",
                    "Creating event: 'Product Review'",
                    "FIREWALL CHECK: Awaiting confirmation to save"
                ),
                targetApp = "Calendar",
                payloadPreview = "Product Review on Calendar: Tomorrow, 3:00 PM - 4:00 PM"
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
            plannedSteps = listOf(
                "Understanding instruction",
                "Formulating execution steps",
                "Executing via device engine",
                "Verifying completion"
            ),
            targetApp = "Pulse Agent",
            payloadPreview = userPrompt
        )
        currentSession = currentSession.copy(lastTask = task, lastTimestampMs = System.currentTimeMillis())
        return task
    }

    private fun extractRecipient(text: String): String {
        val names = listOf("Rahul", "Alex", "Sarah", "Priya", "Mom", "Dad", "John")
        for (name in names) {
            if (text.contains(name, ignoreCase = true)) return name
        }
        val match = Regex("""(?:to|tell|message)\s+([A-Z][a-z]+)""").find(text)
        return match?.groupValues?.getOrNull(1) ?: "Rahul"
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
        return "Hey, I'm running a bit late."
    }
}
