package com.example.voice

import android.content.Context
import android.service.voice.VoiceInteractionService
import android.util.Log

/**
 * Base VoiceInteractionService implementation for Pulse.
 * Registered with BIND_VOICE_INTERACTION permission and linked to voice_interaction_service.xml
 * allowing Pulse to be selected and registered as the default digital assistant in Android system settings.
 */
class PulseVoiceInteractionService : VoiceInteractionService() {

    companion object {
        private const val TAG = "PulseVoiceService"

        /**
         * Verifies whether this service is currently active as the system's selected VoiceInteractionService.
         */
        fun isActive(context: Context): Boolean {
            return isActiveService(context, java.lang.Class.forName("com.example.voice.PulseVoiceInteractionService").asSubclass(VoiceInteractionService::class.java).componentName(context))
        }

        private fun Class<out VoiceInteractionService>.componentName(context: Context): android.content.ComponentName {
            return android.content.ComponentName(context, this)
        }
    }

    override fun onReady() {
        super.onReady()
        Log.i(TAG, "PulseVoiceInteractionService is ready for assistant invocation.")
    }

    override fun onShutdown() {
        super.onShutdown()
        Log.i(TAG, "PulseVoiceInteractionService has shut down.")
    }
}

