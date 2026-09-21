package com.example.agent

data class AgentTask(
    val id: String,
    val userRequest: String,
    val goal: String,
    val deviceContext: DeviceContext? = null,
    val constraints: List<String> = emptyList(),
    val confirmationPolicy: ConfirmationPolicy = ConfirmationPolicy.SMART_FIREWALL,
    val riskLevel: RiskLevel = RiskLevel.SAFE,
    val plannedSteps: List<String> = emptyList(),
    val currentStepIndex: Int = 0,
    val targetApp: String? = null,
    val payloadPreview: String? = null,
    val resultSummary: String? = null
)
