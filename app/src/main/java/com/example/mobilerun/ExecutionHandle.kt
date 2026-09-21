package com.example.mobilerun

data class ExecutionHandle(
    val taskId: String,
    val handleId: String,
    val startTimeMs: Long = System.currentTimeMillis()
)
