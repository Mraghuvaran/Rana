package com.example.agent

import android.content.Context
import android.util.Log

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

    companion object {
        private const val TAG = "ActionFirewall"
        private const val PREFS = "pulse_firewall"
        private const val KEY_STRICT = "strict_mode"

        /** Destructive actions no voice command may perform, even with confirmation. */
        private val BLOCKED = listOf(
            "factory reset", "factory-reset", "wipe data", "wipe my phone",
            "format phone", "format device", "flash rom", "flash firmware",
            "root my phone", "unlock bootloader", "disable play protect",
            "revoke admin", "remove device admin", "delete system"
        )

        fun loadStrictMode(context: Context): Boolean {
            return try {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_STRICT, false)
            } catch (_: Exception) { false }
        }

        fun saveStrictMode(context: Context, enabled: Boolean) {
            try {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_STRICT, enabled).apply()
            } catch (e: Exception) {
                Log.w(TAG, "Could not persist strict mode: ${e.message}")
            }
        }
    }

    fun evaluate(task: AgentTask, context: DeviceContext? = task.deviceContext): Evaluation {
        val lower = "${task.goal} ${task.userRequest} ${task.payloadPreview ?: ""}".lowercase()
        // Blocked first: no confirmation can authorize a wipe.
        BLOCKED.firstOrNull { lower.contains(it) }?.let { hit ->
            Log.w(TAG, "Blocked destructive request ($hit): ${task.userRequest.take(80)}")
            return Evaluation.Blocked("That action is never allowed by voice: $hit.")
        }
        // High Risk always triggers mandatory confirmation or block
        if (task.riskLevel == RiskLevel.HIGH_RISK) {
            Log.i(TAG, "RequiresConfirmation HIGH_RISK: ${task.goal.take(80)}")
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
