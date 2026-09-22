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
    val resultSummary: String? = null,
    /**
     * Set when the request is a question about the device rather than an action on
     * it ("what's my battery", "what time is it"). Such a task is answered directly
     * from [DeviceStateReader] and never reaches the execution engine or the
     * firewall — reading a sensor has no side effects, and no language model can
     * know the answer.
     */
    val readBackFacts: List<DeviceFact> = emptyList()
) {
    val isReadBack: Boolean get() = readBackFacts.isNotEmpty()
}
