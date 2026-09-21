package com.example.speech

import kotlinx.coroutines.flow.StateFlow

interface SpeechEngine {
    val isListening: StateFlow<Boolean>
    val isSpeaking: StateFlow<Boolean>
    val audioLevel: StateFlow<Float> // 0.0f .. 1.0f for orb reactivity
    val transcript: StateFlow<String>
    val partialTranscript: StateFlow<String>

    suspend fun listen(): String
    suspend fun speak(text: String)
    fun stopListening()
    fun stopSpeaking()
    fun simulateVoiceInput(text: String)
    fun destroy()
}
