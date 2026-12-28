package com.example.gemini

import com.example.agent.AgentTask
import com.example.agent.ConfirmationPolicy
import com.example.agent.DeviceContext
import com.example.agent.RiskLevel
import java.util.UUID

/**
 * Formal Gemini Tool Declarations for Android Phone Operation.
 *
 * Implements Google Gemini Function Calling schema to bridge natural language
 * and real-world on-device actions without brittle regex guessing.
 */
object GeminiTools {

    val allFunctionDeclarations = listOf(
        GeminiFunctionDeclaration(
            name = "get_device_state",
            description = "Reads live state of the device it runs on (battery, time, date, network, storage, bluetooth, foreground app, ringer, do-not-disturb, recent calls). Answers about the device MUST originate from this tool's real sensor snapshot, never from the model's own knowledge. Note: the snapshot itself is produced by DeviceStateReader on the read-back path (TaskPlanner → AgentTask.readBackFacts); this declaration names the capability in the tool vocabulary.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "fact" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Which fact to read (e.g. 'battery', 'time', 'network'), or 'all' for a full snapshot"
                    )
                ),
                required = listOf("fact")
            )
        ),
        GeminiFunctionDeclaration(
            name = "call_contact",
            description = "Initiates a phone call to a named contact on the device.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "name" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Name of the person or contact to call (e.g. 'Mom', 'Rahul', 'Dr. Smith')"
                    )
                ),
                required = listOf("name")
            )
        ),
        GeminiFunctionDeclaration(
            name = "send_sms",
            description = "Drafts or sends an SMS text message to a contact.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "recipient" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Name of the recipient or phone number"
                    ),
                    "message" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Text message content to send"
                    )
                ),
                required = listOf("recipient", "message")
            )
        ),
        GeminiFunctionDeclaration(
            name = "open_app",
            description = "Launches or switches to an installed Android application by name.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "app_name" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Name of the app to launch (e.g. 'Spotify', 'WhatsApp', 'Google Maps', 'YouTube', 'Settings', 'Camera', 'Clock')"
                    )
                ),
                required = listOf("app_name")
            )
        ),
        GeminiFunctionDeclaration(
            name = "open_url",
            description = "Opens a web URL or performs a web search in the default browser.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "url_or_query" to GeminiPropertySchema(
                        type = "STRING",
                        description = "The URL to open (e.g. 'https://...') or the web search query"
                    )
                ),
                required = listOf("url_or_query")
            )
        ),
        GeminiFunctionDeclaration(
            name = "tap_element",
            description = "Taps or clicks a visible UI element or button on the screen by its text label.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "label" to GeminiPropertySchema(
                        type = "STRING",
                        description = "The exact visible label, text, or content description of the control to tap (e.g. 'Send', 'Continue', 'Search', 'Play')"
                    )
                ),
                required = listOf("label")
            )
        ),
        GeminiFunctionDeclaration(
            name = "long_press_element",
            description = "Long-presses (touch and hold) a visible element on screen.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "label" to GeminiPropertySchema(
                        type = "STRING",
                        description = "The visible label of the element to hold"
                    )
                ),
                required = listOf("label")
            )
        ),
        GeminiFunctionDeclaration(
            name = "type_text",
            description = "Types text into the currently active or editable input field on screen.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "text" to GeminiPropertySchema(
                        type = "STRING",
                        description = "The real text string to type into the active field"
                    )
                ),
                required = listOf("text")
            )
        ),
        GeminiFunctionDeclaration(
            name = "scroll_screen",
            description = "Scrolls the currently visible screen content up or down.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "direction" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Direction to scroll: 'down' (forward) or 'up' (backward)"
                    )
                ),
                required = listOf("direction")
            )
        ),
        GeminiFunctionDeclaration(
            name = "press_system_key",
            description = "Performs global Android system navigation actions.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "key" to GeminiPropertySchema(
                        type = "STRING",
                        description = "System key action: 'back', 'home', 'recents', 'notifications', or 'quick_settings'"
                    )
                ),
                required = listOf("key")
            )
        ),
        GeminiFunctionDeclaration(
            name = "read_screen",
            description = "Reads visible text content on the current screen to inspect UI state.",
            parameters = GeminiFunctionSchema(
                properties = emptyMap()
            )
        ),
        GeminiFunctionDeclaration(
            name = "take_screenshot",
            description = "Takes a screenshot of the current device screen.",
            parameters = GeminiFunctionSchema(
                properties = emptyMap()
            )
        ),
        GeminiFunctionDeclaration(
            name = "set_timer",
            description = "Arms a system countdown timer for a specified duration in seconds.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "duration_seconds" to GeminiPropertySchema(
                        type = "INTEGER",
                        description = "Timer duration in seconds (e.g. 300 for 5 minutes)"
                    )
                ),
                required = listOf("duration_seconds")
            )
        ),
        GeminiFunctionDeclaration(
            name = "set_alarm",
            description = "Sets an alarm clock for a specific time of day.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "time" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Alarm time (e.g. '7:30 AM', '06:00 PM')"
                    )
                ),
                required = listOf("time")
            )
        ),
        GeminiFunctionDeclaration(
            name = "adjust_volume",
            description = "Sets device media/ring volume level as a percentage.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "percent" to GeminiPropertySchema(
                        type = "INTEGER",
                        description = "Target volume percentage from 0 to 100"
                    )
                ),
                required = listOf("percent")
            )
        ),
        GeminiFunctionDeclaration(
            name = "adjust_brightness",
            description = "Sets device screen brightness level as a percentage.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "percent" to GeminiPropertySchema(
                        type = "INTEGER",
                        description = "Target brightness percentage from 0 to 100"
                    )
                ),
                required = listOf("percent")
            )
        ),
        GeminiFunctionDeclaration(
            name = "toggle_flashlight",
            description = "Turns the device camera flashlight / torch on or off.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "turn_on" to GeminiPropertySchema(
                        type = "BOOLEAN",
                        description = "'true' to turn flashlight ON, 'false' to turn OFF"
                    )
                ),
                required = listOf("turn_on")
            )
        ),
        GeminiFunctionDeclaration(
            name = "media_control",
            description = "Controls media playback (play, pause, next track, previous track).",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "action" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Action: 'play', 'pause', 'next', or 'previous'"
                    )
                ),
                required = listOf("action")
            )
        ),
        GeminiFunctionDeclaration(
            name = "open_settings",
            description = "Opens a system settings screen so user can adjust radios or configuration.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "setting_type" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Settings screen: 'accessibility', 'wifi', 'bluetooth', 'display', 'sound', 'notifications', or 'apps'"
                    )
                ),
                required = listOf("setting_type")
            )
        ),
        GeminiFunctionDeclaration(
            name = "request_permission",
            description = "Prompts the user to grant necessary permissions or opens the permission configuration page.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "permission_name" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Required permission: 'contacts', 'accessibility', 'notifications', or 'display'"
                    )
                ),
                required = listOf("permission_name")
            )
        ),
        GeminiFunctionDeclaration(
            name = "require_confirmation",
            description = "Triggers the security Action Firewall gate to require explicit user approval before sensitive or high-risk actions proceed.",
            parameters = GeminiFunctionSchema(
                properties = mapOf(
                    "reason" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Explanation of why user confirmation is required"
                    ),
                    "risk_level" to GeminiPropertySchema(
                        type = "STRING",
                        description = "'SENSITIVE' (e.g. messaging, contacts, calendar) or 'HIGH_RISK' (financial, purchases, data deletion)"
                    ),
                    "summary" to GeminiPropertySchema(
                        type = "STRING",
                        description = "Concise summary of the action awaiting authorization"
                    )
                ),
                required = listOf("reason", "risk_level", "summary")
            )
        )
    )

    val defaultTool = GeminiTool(functionDeclarations = allFunctionDeclarations)

    /**
     * Converts a Gemini FunctionCall into an executable physical step string
     * dispatched by [com.example.mobilerun.MobileActionExecutor].
     */
    fun functionCallToStep(call: GeminiFunctionCall): String {
        val args = call.args ?: emptyMap()
        return when (call.name) {
            "call_contact" -> {
                val name = args["name"]?.toString() ?: "Contact"
                "Call $name"
            }
            "send_sms" -> {
                val recipient = args["recipient"]?.toString() ?: "Contact"
                val message = args["message"]?.toString() ?: ""
                "Send SMS to $recipient: $message"
            }
            "open_app" -> {
                val app = args["app_name"]?.toString() ?: "App"
                "Open $app"
            }
            "open_url" -> {
                val query = args["url_or_query"]?.toString() ?: ""
                "Open URL: $query"
            }
            "tap_element" -> {
                val label = args["label"]?.toString() ?: ""
                "Tap $label"
            }
            "long_press_element" -> {
                val label = args["label"]?.toString() ?: ""
                "Long-press $label"
            }
            "type_text" -> {
                val text = args["text"]?.toString() ?: ""
                "Type $text"
            }
            "scroll_screen" -> {
                val dir = args["direction"]?.toString()?.lowercase() ?: "down"
                if (dir.contains("up")) "Scroll up" else "Scroll down"
            }
            "press_system_key" -> {
                val key = args["key"]?.toString()?.lowercase() ?: "back"
                when {
                    key.contains("home") -> "Press home"
                    key.contains("recent") -> "Open recent apps"
                    key.contains("notif") -> "Open notifications"
                    key.contains("quick") -> "Open quick settings"
                    else -> "Press back"
                }
            }
            "read_screen" -> "Read screen"
            "take_screenshot" -> "Take screenshot"
            "set_timer" -> {
                val sec = args["duration_seconds"]?.toString()?.toDoubleOrNull()?.toInt() ?: 60
                "Armed system countdown timer for $sec seconds"
            }
            "set_alarm" -> {
                val time = args["time"]?.toString() ?: "07:00 AM"
                "Setting alarm: $time"
            }
            "adjust_volume" -> {
                val pct = args["percent"]?.toString()?.toDoubleOrNull()?.toInt() ?: 50
                "Set volume to $pct%"
            }
            "adjust_brightness" -> {
                val pct = args["percent"]?.toString()?.toDoubleOrNull()?.toInt() ?: 50
                "Set brightness to $pct%"
            }
            "toggle_flashlight" -> {
                val on = args["turn_on"]?.toString()?.lowercase() in listOf("true", "on", "1")
                if (on) "Toggle flashlight (turn on)" else "Toggle flashlight (turn off)"
            }
            "media_control" -> {
                val act = args["action"]?.toString()?.lowercase() ?: "play"
                when {
                    act.contains("pause") -> "Media: Pause music"
                    act.contains("next") -> "Media: Next track"
                    act.contains("prev") -> "Media: Previous track"
                    else -> "Media: Play music"
                }
            }
            "open_settings" -> {
                val setting = args["setting_type"]?.toString() ?: "settings"
                "Open settings: $setting"
            }
            "request_permission" -> {
                val perm = args["permission_name"]?.toString() ?: "permission"
                "Open permission settings: $perm"
            }
            "require_confirmation" -> {
                val reason = args["reason"]?.toString() ?: "Confirmation required"
                "FIREWALL CHECK: $reason"
            }
            else -> "Executing requested instruction"
        }
    }

    /**
     * Converts a collection of Gemini function calls into an [AgentTask].
     */
    fun functionCallsToTask(
        userPrompt: String,
        calls: List<GeminiFunctionCall>,
        deviceContext: DeviceContext? = null,
        spokenNarration: String? = null
    ): AgentTask {
        val steps = calls.map { functionCallToStep(it) }

        var riskLevel = RiskLevel.SAFE
        var confirmationPolicy = ConfirmationPolicy.AUTONOMOUS
        var targetApp: String? = null
        var payloadPreview: String? = null

        for (call in calls) {
            val args = call.args ?: emptyMap()
            when (call.name) {
                "require_confirmation" -> {
                    val r = args["risk_level"]?.toString()?.uppercase()
                    if (r == "HIGH_RISK") {
                        riskLevel = RiskLevel.HIGH_RISK
                        confirmationPolicy = ConfirmationPolicy.ALWAYS_ASK
                    } else {
                        riskLevel = RiskLevel.SENSITIVE
                        confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL
                    }
                    payloadPreview = args["summary"]?.toString()
                }
                "send_sms", "call_contact" -> {
                    if (riskLevel != RiskLevel.HIGH_RISK) {
                        riskLevel = RiskLevel.SENSITIVE
                        confirmationPolicy = ConfirmationPolicy.SMART_FIREWALL
                    }
                    if (call.name == "call_contact") {
                        targetApp = "Phone"
                        payloadPreview = args["name"]?.toString()
                    } else {
                        targetApp = "Messages"
                        payloadPreview = args["message"]?.toString()
                    }
                }
                "open_app" -> {
                    targetApp = args["app_name"]?.toString()
                }
                "type_text" -> {
                    if (payloadPreview == null) {
                        payloadPreview = args["text"]?.toString()
                    }
                }
            }
        }

        val finalSteps = if (riskLevel != RiskLevel.SAFE && steps.none { it.contains("FIREWALL CHECK") }) {
            listOf("FIREWALL CHECK: Awaiting confirmation to proceed") + steps
        } else {
            steps
        }

        val goal = when {
            targetApp != null && payloadPreview != null -> "$targetApp: $payloadPreview"
            targetApp != null -> "Open $targetApp"
            else -> userPrompt.take(60)
        }

        val narration = spokenNarration ?: when {
            calls.any { it.name == "call_contact" } -> "Calling ${payloadPreview ?: "contact"}."
            calls.any { it.name == "open_app" } -> "Opening $targetApp."
            calls.any { it.name == "set_timer" } -> "Timer armed."
            calls.any { it.name == "set_alarm" } -> "Alarm set."
            calls.any { it.name == "send_sms" } -> "Ready to send message."
            else -> "Executing request."
        }

        return AgentTask(
            id = UUID.randomUUID().toString().take(8),
            userRequest = userPrompt,
            goal = goal,
            deviceContext = deviceContext,
            constraints = emptyList(),
            confirmationPolicy = confirmationPolicy,
            riskLevel = riskLevel,
            plannedSteps = finalSteps,
            targetApp = targetApp,
            payloadPreview = payloadPreview,
            resultSummary = narration
        )
    }
}
