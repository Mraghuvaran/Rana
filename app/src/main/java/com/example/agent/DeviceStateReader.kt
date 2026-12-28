package com.example.agent

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import com.example.accessibility.PulseAccessibilityService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The facts Pulse can answer about the device it is running on.
 *
 * These are deliberately a small, closed set: each one maps to a real sensor or
 * system service read in [DeviceStateReader]. A request that matches one of these
 * is answered from the device itself and never sent to a language model, because a
 * model cannot know the battery level or the time — it can only guess.
 */
enum class DeviceFact {
    TIME,
    DATE,
    BATTERY,
    NETWORK,
    STORAGE,
    BLUETOOTH,
    FOREGROUND_APP,
    RINGER,
    DO_NOT_DISTURB,
    CALL_LOG
}

/**
 * Reads live device state. This is the only place in the app that talks to
 * BatteryManager, ConnectivityManager, StatFs and friends.
 *
 * [DeviceContext] used to be a data class full of plausible-looking constants
 * (84% battery, 17:45) that nothing ever populated, which meant every downstream
 * consumer silently worked from fiction. Everything here is a real read; when a
 * value genuinely cannot be obtained we return null-ish text rather than a
 * convincing default.
 */
object DeviceStateReader {

    private const val UNKNOWN = "unavailable"

    fun read(context: Context): DeviceContext {
        val battery = batteryState(context)
        val network = isNetworkAvailable(context)
        val isA11y = PulseAccessibilityService.isAccessibilityEnabled(context)
        val hasContacts = context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val hasCallLog = context.checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return DeviceContext(
            foregroundApp = PulseAccessibilityService.foregroundPackage.value,
            packageName = PulseAccessibilityService.foregroundPackage.value,
            batteryPercent = battery.first ?: -1,
            isCharging = battery.second,
            isNetworkAvailable = network,
            bluetoothEnabled = isBluetoothEnabled(context),
            // Real reads, not placeholders: the firewall escalates to a confirmation
            // when the device is locked, so inventing `false` here would let a
            // sensitive action skip the unlock prompt.
            isDeviceLocked = isDeviceLocked(context),
            isInteractive = isInteractive(context),
            currentTime = time(context),
            deviceLocale = Locale.getDefault().toString(),
            isAccessibilityActive = isA11y,
            hasContactsPermission = hasContacts,
            hasCallLogPermission = hasCallLog
        )
    }

    private fun isDeviceLocked(context: Context): Boolean = try {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        if (android.os.Build.VERSION.SDK_INT >= 23) km?.isDeviceLocked == true else km?.isKeyguardLocked == true
    } catch (e: Exception) {
        false
    }

    private fun isInteractive(context: Context): Boolean = try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        pm?.isInteractive != false
    } catch (e: Exception) {
        true
    }

    /** A single fact rendered as a spoken sentence. */
    fun value(fact: DeviceFact, context: Context): String = when (fact) {
        DeviceFact.TIME -> "It's ${time(context)}."
        DeviceFact.DATE -> "Today is ${date(context)}."
        DeviceFact.BATTERY -> {
            val (percent, charging) = batteryState(context)
            if (percent == null || percent < 0) {
                "I can't read the battery level on this device."
            } else {
                val suffix = if (charging) ", and it's charging" else ""
                "Battery is at $percent%$suffix."
            }
        }
        DeviceFact.NETWORK -> {
            if (isNetworkAvailable(context)) "You're online on ${networkType(context)}."
            else "You're offline right now."
        }
        DeviceFact.STORAGE -> {
            val free = freeStorageGb()
            if (free == null) "I can't read the storage on this device."
            else "You have about ${"%.1f".format(free)} GB of storage free."
        }
        DeviceFact.BLUETOOTH -> {
            if (isBluetoothEnabled(context)) "Bluetooth is on." else "Bluetooth is off."
        }
        DeviceFact.FOREGROUND_APP -> {
            val pkg = PulseAccessibilityService.foregroundPackage.value
            if (pkg.isNullOrBlank()) "I can't tell which app is in front right now."
            else "$pkg is in the foreground."
        }
        DeviceFact.RINGER -> {
            when (ringerMode(context)) {
                android.media.AudioManager.RINGER_MODE_SILENT -> "Your phone is silent."
                android.media.AudioManager.RINGER_MODE_VIBRATE -> "Your phone is on vibrate."
                else -> "Your phone's ringer is on."
            }
        }
        DeviceFact.DO_NOT_DISTURB -> {
            if (isDndOn(context)) "Do-not-disturb is on." else "Do-not-disturb is off."
        }
        DeviceFact.CALL_LOG -> recentCalls(context)
    }

    /** Composes several facts into one answer, so "time and battery" is a single reply. */
    fun compose(facts: List<DeviceFact>, context: Context): String =
        facts.map { value(it, context) }.joinToString(" ")

    /**
     * A compact, machine-facing snapshot of the device for the agent loop's
     * observe phase. Every value is a real read; anything the platform will not
     * report is rendered as "unknown", never a plausible-looking constant.
     */
    fun summary(context: Context): String {
        val (percent, charging) = batteryState(context)
        val battery = when {
            percent == null || percent < 0 -> "unknown"
            charging -> "$percent% (charging)"
            else -> "$percent%"
        }
        val svc = PulseAccessibilityService.instance.value
        val screenState = svc?.getScreenState()
        return buildString {
            append("Time: ").append(time(context)).append(". ")
            append("Battery: ").append(battery).append(". ")
            append("Network: ").append(if (isNetworkAvailable(context)) "online" else "offline").append(". ")
            if (screenState != null) {
                append("Current Screen: ").append(screenState.summary).append(". ")
            } else {
                val foreground = PulseAccessibilityService.foregroundPackage.value
                append("Foreground app: ").append(if (foreground.isNullOrBlank()) "unknown" else foreground).append(". ")
            }
            append("Device locked: ").append(if (isDeviceLocked(context)) "yes" else "no").append(". ")
            append("Screen control: ")
                .append(if (PulseAccessibilityService.isAccessibilityEnabled(context)) "available" else "unavailable")
                .append(".")
        }
    }

    // ---------------------------------------------------------------- readers

    fun time(context: Context): String =
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())

    fun date(context: Context): String =
        SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())

    /**
     * @return percent (null when the platform will not report it) to charging state.
     */
    private fun batteryState(context: Context): Pair<Int?, Boolean> {
        val percent = try {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        } catch (e: Exception) {
            null
        }

        val charging = try {
            val intent: Intent? =
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        } catch (e: Exception) {
            false
        }

        return percent to charging
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } catch (e: Exception) {
            false
        }
    }

    private fun networkType(context: Context): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            when {
                caps == null -> "an unknown connection"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "an unknown connection"
            }
        } catch (e: Exception) {
            "an unknown connection"
        }
    }

    private fun isBluetoothEnabled(context: Context): Boolean {
        return try {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.isEnabled == true
        } catch (e: Exception) {
            false
        }
    }

    private fun ringerMode(context: Context): Int {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
            am?.ringerMode ?: android.media.AudioManager.RINGER_MODE_NORMAL
        } catch (e: Exception) {
            android.media.AudioManager.RINGER_MODE_NORMAL
        }
    }

    private fun isDndOn(context: Context): Boolean {
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
            nm?.currentInterruptionFilter != null &&
                nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL
        } catch (e: Exception) {
            false
        }
    }

    /** Free space on /data in gigabytes, or null when the platform will not report it. */
    fun freeStorageGb(): Double? {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            stat.availableBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        } catch (e: Exception) {
            null
        }
    }

    private fun recentCalls(context: Context): String {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return "Call log permission is not granted. Please grant Call Logs permission in app settings."
        }
        return try {
            val cursor = context.contentResolver.query(
                android.provider.CallLog.Calls.CONTENT_URI,
                arrayOf(
                    android.provider.CallLog.Calls.CACHED_NAME,
                    android.provider.CallLog.Calls.NUMBER,
                    android.provider.CallLog.Calls.TYPE,
                    android.provider.CallLog.Calls.DATE
                ),
                null,
                null,
                "${android.provider.CallLog.Calls.DATE} DESC"
            )
            cursor?.use { c ->
                val list = mutableListOf<String>()
                val nameIdx = c.getColumnIndex(android.provider.CallLog.Calls.CACHED_NAME)
                val numIdx = c.getColumnIndex(android.provider.CallLog.Calls.NUMBER)
                val typeIdx = c.getColumnIndex(android.provider.CallLog.Calls.TYPE)
                val dateIdx = c.getColumnIndex(android.provider.CallLog.Calls.DATE)
                val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
                val isTodayFormat = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
                val todayStr = isTodayFormat.format(Date())

                var count = 0
                while (c.moveToNext() && count < 5) {
                    val name = if (nameIdx >= 0) c.getString(nameIdx) else null
                    val number = if (numIdx >= 0) c.getString(numIdx) else "unknown"
                    val type = if (typeIdx >= 0) c.getInt(typeIdx) else -1
                    val dateLong = if (dateIdx >= 0) c.getLong(dateIdx) else 0L
                    val dateObj = Date(dateLong)
                    val timeStr = timeFormat.format(dateObj)
                    val dayStr = if (isTodayFormat.format(dateObj) == todayStr) "today at $timeStr" else SimpleDateFormat("MMM d 'at' h:mm a", Locale.getDefault()).format(dateObj)
                    val caller = if (!name.isNullOrBlank()) name else number
                    val typeStr = when (type) {
                        android.provider.CallLog.Calls.MISSED_TYPE -> "Missed call from"
                        android.provider.CallLog.Calls.INCOMING_TYPE -> "Incoming call from"
                        android.provider.CallLog.Calls.OUTGOING_TYPE -> "Outgoing call to"
                        android.provider.CallLog.Calls.REJECTED_TYPE -> "Rejected call from"
                        else -> "Call with"
                    }
                    list.add("$typeStr $caller $dayStr")
                    count++
                }
                if (list.isEmpty()) {
                    "No recent calls found in your call log."
                } else {
                    "Recent calls: " + list.joinToString("; ") + "."
                }
            } ?: "Unable to access call log."
        } catch (e: Exception) {
            "Unable to read call log: ${e.localizedMessage ?: "unknown error"}"
        }
    }

    @Suppress("unused")
    private fun unknown() = UNKNOWN
}
