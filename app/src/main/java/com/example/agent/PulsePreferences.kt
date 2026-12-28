package com.example.agent

import android.content.Context
import android.util.Log

/**
 * Storage for user-configurable preferences in Pulse.
 * Persists custom relay endpoint/key and hardware on-device voice preferences.
 */
object PulsePreferences {
    private const val TAG = "PulsePreferences"
    private const val PREFS_NAME = "pulse_runtime_prefs"

    private const val KEY_CUSTOM_BASE_URL = "custom_base_url"
    private const val KEY_CUSTOM_API_KEY = "custom_api_key"
    private const val KEY_PREFER_ON_DEVICE_VOICE = "prefer_on_device_voice"

    fun getCustomBaseUrl(context: Context): String? {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_CUSTOM_BASE_URL, null)?.takeIf { it.isNotBlank() }
        } catch (_: Exception) { null }
    }

    fun setCustomBaseUrl(context: Context, url: String?) {
        try {
            val trimmed = url?.trim()?.takeIf { it.isNotBlank() }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_CUSTOM_BASE_URL, trimmed).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save customBaseUrl: ${e.message}")
        }
    }

    fun getCustomApiKey(context: Context): String? {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_CUSTOM_API_KEY, null)?.takeIf { it.isNotBlank() }
        } catch (_: Exception) { null }
    }

    fun setCustomApiKey(context: Context, key: String?) {
        try {
            val trimmed = key?.trim()?.takeIf { it.isNotBlank() }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_CUSTOM_API_KEY, trimmed).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save customApiKey: ${e.message}")
        }
    }

    private const val KEY_AIRGAP_MODE = "airgap_offline_mode"

    /**
     * Strict zero-data air-gap mode.
     * When true, guarantees no screen frames, audio, or prompts ever leave the device.
     * External outbound network calls are strictly blocked.
     */
    fun isAirgapMode(context: Context): Boolean {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_AIRGAP_MODE, true)
        } catch (_: Exception) { true }
    }

    fun setAirgapMode(context: Context, enabled: Boolean) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AIRGAP_MODE, enabled).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save airgapMode: ${e.message}")
        }
    }

    fun isPreferOnDeviceVoice(context: Context): Boolean {
        return try {
            if (isAirgapMode(context)) return true
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_PREFER_ON_DEVICE_VOICE, false)
        } catch (_: Exception) { true }
    }

    fun setPreferOnDeviceVoice(context: Context, enabled: Boolean) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PREFER_ON_DEVICE_VOICE, enabled).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save preferOnDeviceVoice: ${e.message}")
        }
    }

    private const val KEY_FLOATING_ORB_ENABLED = "floating_orb_enabled"

    fun isFloatingOrbEnabled(context: Context): Boolean {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_FLOATING_ORB_ENABLED, true)
        } catch (_: Exception) { true }
    }

    fun setFloatingOrbEnabled(context: Context, enabled: Boolean) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_FLOATING_ORB_ENABLED, enabled).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save floatingOrbEnabled: ${e.message}")
        }
    }

    private const val KEY_PREFER_ON_DEVICE_PLANNING = "prefer_on_device_planning"

    fun isPreferOnDevicePlanning(context: Context): Boolean {
        return try {
            if (isAirgapMode(context)) return true
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_PREFER_ON_DEVICE_PLANNING, true)
        } catch (_: Exception) { true }
    }

    fun setPreferOnDevicePlanning(context: Context, enabled: Boolean) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PREFER_ON_DEVICE_PLANNING, enabled).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save preferOnDevicePlanning: ${e.message}")
        }
    }
}
