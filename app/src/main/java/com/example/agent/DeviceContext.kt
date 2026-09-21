package com.example.agent

data class DeviceContext(
    val foregroundApp: String? = null,
    val packageName: String? = null,
    val batteryPercent: Int = 84,
    val isCharging: Boolean = false,
    val isNetworkAvailable: Boolean = true,
    val bluetoothEnabled: Boolean = false,
    val isDeviceLocked: Boolean = false,
    val isInteractive: Boolean = true,
    val currentTime: String = "17:45",
    val deviceLocale: String = "en-IN"
)
