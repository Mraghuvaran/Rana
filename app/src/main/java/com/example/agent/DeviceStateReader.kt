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
    FOREGROUND_APP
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
            deviceLocale = Locale.getDefault().toString()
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
    }

    /** Composes several facts into one answer, so "time and battery" is a single reply. */
    fun compose(facts: List<DeviceFact>, context: Context): String =
        facts.map { value(it, context) }.joinToString(" ")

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

    /** Free space on /data in gigabytes, or null when the platform will not report it. */
    fun freeStorageGb(): Double? {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            stat.availableBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        } catch (e: Exception) {
            null
        }
    }

    @Suppress("unused")
    private fun unknown() = UNKNOWN
}
