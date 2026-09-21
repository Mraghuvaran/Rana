package com.example.mobilerun

enum class StepState {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED,
    SKIPPED
}

data class ExecutionStep(
    val index: Int,
    val title: String,
    val state: StepState = StepState.PENDING,
    val detail: String? = null
)
