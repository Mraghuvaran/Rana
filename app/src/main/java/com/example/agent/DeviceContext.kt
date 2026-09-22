package com.example.agent

/**
 * A snapshot of the device at the moment a request was made.
 *
 * Every field is populated by [DeviceStateReader.read]. The defaults here are
 * deliberately *unset* rather than plausible: an earlier version defaulted to
 * `batteryPercent = 84` and `currentTime = "17:45"`, and because nothing ever
 * called the reader, those invented numbers were passed to the planner as fact.
 * A missing value must look missing.
 */
data class DeviceContext(
    val foregroundApp: String? = null,
    val packageName: String? = null,
    /** Battery percentage, or -1 when the platform will not report it. */
    val batteryPercent: Int = -1,
    val isCharging: Boolean = false,
    val isNetworkAvailable: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val isDeviceLocked: Boolean = false,
    val isInteractive: Boolean = true,
    /** Local wall-clock time, empty when not yet read. */
    val currentTime: String = "",
    val deviceLocale: String = "",
    val isAccessibilityActive: Boolean = false,
    val hasContactsPermission: Boolean = false,
    val hasCallLogPermission: Boolean = false
)
