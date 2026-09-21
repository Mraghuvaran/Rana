package com.example.gemini

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class LLMPlanResponse(
    val goal: String,
    val targetApp: String,
    val riskLevel: String, // "SAFE", "SENSITIVE", "HIGH_RISK"
    val confirmationPolicy: String, // "SMART_FIREWALL", "ALWAYS_ASK", "AUTONOMOUS"
    val payloadPreview: String?,
    val plannedSteps: List<String>,
    val constraints: List<String>?,
    val spokenNarration: String?
)
