package com.example.agent

class ActionFirewall(
    var strictMode: Boolean = false
) {
    sealed class Evaluation {
        object AllowedAutonomously : Evaluation()
        data class RequiresConfirmation(
            val reason: String,
            val riskLevel: RiskLevel,
            val summary: String,
            val payload: String?
        ) : Evaluation()
        data class Blocked(val reason: String) : Evaluation()
    }

    fun evaluate(task: AgentTask, context: DeviceContext? = task.deviceContext): Evaluation {
        // High Risk always triggers mandatory confirmation or block
        if (task.riskLevel == RiskLevel.HIGH_RISK) {
            return Evaluation.RequiresConfirmation(
                reason = "Financial transaction or high-consequence action detected.",
                riskLevel = RiskLevel.HIGH_RISK,
                summary = "Ready to authorize: ${task.goal}",
                payload = task.payloadPreview ?: "Irreversible action requested."
            )
        }

        // Locked device check: sensitive or write actions require device unlock confirmation
        if (context?.isDeviceLocked == true && task.riskLevel != RiskLevel.SAFE) {
            return Evaluation.RequiresConfirmation(
                reason = "Device is locked. User authentication required.",
                riskLevel = task.riskLevel,
                summary = task.goal,
                payload = task.payloadPreview
            )
        }

        // Sensitive actions require user confirmation unless explicitly in Autonomous mode
        if (task.riskLevel == RiskLevel.SENSITIVE) {
            if (task.confirmationPolicy == ConfirmationPolicy.AUTONOMOUS && !strictMode) {
                return Evaluation.AllowedAutonomously
            }
            return Evaluation.RequiresConfirmation(
                reason = "External communication or data modification.",
                riskLevel = RiskLevel.SENSITIVE,
                summary = task.goal,
                payload = task.payloadPreview
            )
        }

        // In Strict mode, even safe actions require confirmation
        if (strictMode) {
            return Evaluation.RequiresConfirmation(
                reason = "Strict Mode: All automations require approval.",
                riskLevel = RiskLevel.SAFE,
                summary = task.goal,
                payload = null
            )
        }

        return Evaluation.AllowedAutonomously
    }
}
