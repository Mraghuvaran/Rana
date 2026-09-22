package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.util.Log
import com.example.assistant.AssistActivity

/**
 * PulseVoiceSession represents an active session of voice interaction with Pulse.
 * When invoked via system assist triggers (such as long-pressing the power button or home button),
 * this session brings forward Pulse's assistant floating overlay with auto-listening activated.
 */
class PulseVoiceSession(context: Context) : VoiceInteractionSession(context) {

    private val tag = "PulseVoiceSession"

    override fun onCreate() {
        super.onCreate()
        Log.d(tag, "PulseVoiceSession created.")
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        Log.d(tag, "PulseVoiceSession shown with flags: $showFlags")

        // Launch AssistActivity as a floating assistant overlay
        val intent = Intent(context, AssistActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("EXTRA_ASSIST_INVOKED", true)
            putExtra("EXTRA_AUTO_LISTEN", true)
        }
        context.startActivity(intent)
        hide()
    }

    override fun onHide() {
        super.onHide()
        Log.d(tag, "PulseVoiceSession hidden.")
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(tag, "PulseVoiceSession destroyed.")
    }
}
