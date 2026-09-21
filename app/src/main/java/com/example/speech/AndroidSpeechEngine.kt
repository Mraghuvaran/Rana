package com.example.speech

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.sin

class AndroidSpeechEngine(
    private val context: Context,
    private val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Main)
) : SpeechEngine {

    private val tag = "PulseSpeechEngine"

    private val _isListening = MutableStateFlow(false)
    override val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    override val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _transcript = MutableStateFlow("")
    override val transcript: StateFlow<String> = _transcript.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    override val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var isTtsReady = false

    private var recognitionDeferred: CompletableDeferred<String>? = null
    private var audioSimulationJob: Job? = null

    init {
        initTts()
        initSpeechRecognizer()
    }

    private fun initTts() {
        try {
            textToSpeech = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    textToSpeech?.language = Locale.getDefault()
                    isTtsReady = true
                    Log.d(tag, "TextToSpeech initialized successfully")
                } else {
                    Log.w(tag, "TextToSpeech initialization failed: $status")
                }
            }
        } catch (e: Exception) {
            Log.e(tag, "Failed to initialize TTS", e)
        }
    }

    private fun initSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Log.w(tag, "Speech recognition not available on this device/environment")
            return
        }
        try {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _isListening.value = true
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {
                        // Map rmsdB (-2 to 10) to 0.0 .. 1.0
                        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        _audioLevel.value = normalized
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        _isListening.value = false
                    }

                    override fun onError(error: Int) {
                        _isListening.value = false
                        _audioLevel.value = 0f
                        Log.d(tag, "Speech recognition error code: $error")
                        // If recognition times out or errors, complete with current transcript or fallback
                        if (recognitionDeferred?.isActive == true) {
                            val current = _partialTranscript.value
                            if (current.isNotBlank()) {
                                _transcript.value = current
                                recognitionDeferred?.complete(current)
                            } else {
                                recognitionDeferred?.complete("")
                            }
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        _isListening.value = false
                        _audioLevel.value = 0f
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull() ?: ""
                        _transcript.value = text
                        _partialTranscript.value = text
                        recognitionDeferred?.complete(text)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull() ?: ""
                        if (text.isNotBlank()) {
                            _partialTranscript.value = text
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        } catch (e: Exception) {
            Log.e(tag, "Failed to create SpeechRecognizer", e)
        }
    }

    override suspend fun listen(): String = withContext(Dispatchers.Main) {
        _partialTranscript.value = ""
        _transcript.value = ""
        _isListening.value = true

        recognitionDeferred = CompletableDeferred()
        startAudioWaveSimulation()

        if (speechRecognizer != null && SpeechRecognizer.isRecognitionAvailable(context)) {
            try {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                }
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                Log.e(tag, "Error starting speech recognition", e)
            }
        }

        val result = try {
            recognitionDeferred?.await() ?: ""
        } finally {
            _isListening.value = false
            audioSimulationJob?.cancel()
            _audioLevel.value = 0f
        }
        result
    }

    override suspend fun speak(text: String) = withContext(Dispatchers.Main) {
        if (text.isBlank()) return@withContext
        _isSpeaking.value = true
        startSpeakingWaveSimulation(text.length * 70L)

        if (isTtsReady && textToSpeech != null) {
            textToSpeech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "PulseUtterance")
        }
        // Wait proportional to length
        val durationMs = (text.length * 65L).coerceIn(1200L, 5000L)
        delay(durationMs)
        _isSpeaking.value = false
        _audioLevel.value = 0f
    }

    override fun stopListening() {
        _isListening.value = false
        audioSimulationJob?.cancel()
        _audioLevel.value = 0f
        try {
            speechRecognizer?.stopListening()
        } catch (e: Exception) {
            Log.e(tag, "Error stopping recognizer", e)
        }
        if (recognitionDeferred?.isActive == true) {
            recognitionDeferred?.complete(_partialTranscript.value)
        }
    }

    override fun stopSpeaking() {
        _isSpeaking.value = false
        try {
            textToSpeech?.stop()
        } catch (e: Exception) {
            Log.e(tag, "Error stopping TTS", e)
        }
    }

    override fun simulateVoiceInput(text: String) {
        coroutineScope.launch {
            _isListening.value = true
            startAudioWaveSimulation()
            // Stream words
            val words = text.split(" ")
            val sb = StringBuilder()
            for (word in words) {
                if (sb.isNotEmpty()) sb.append(" ")
                sb.append(word)
                _partialTranscript.value = sb.toString()
                delay(120)
            }
            delay(300)
            _transcript.value = text
            _isListening.value = false
            audioSimulationJob?.cancel()
            _audioLevel.value = 0f
            recognitionDeferred?.complete(text)
        }
    }

    private fun startAudioWaveSimulation() {
        audioSimulationJob?.cancel()
        audioSimulationJob = coroutineScope.launch {
            var step = 0f
            while (_isListening.value) {
                val wave = ((sin(step) + 1f) / 2f) * 0.7f + 0.15f
                _audioLevel.value = wave.coerceIn(0.1f, 0.95f)
                step += 0.4f
                delay(60)
            }
            _audioLevel.value = 0f
        }
    }

    private fun startSpeakingWaveSimulation(durationMs: Long) {
        audioSimulationJob?.cancel()
        audioSimulationJob = coroutineScope.launch {
            val endTime = System.currentTimeMillis() + durationMs
            var step = 0f
            while (System.currentTimeMillis() < endTime && _isSpeaking.value) {
                val wave = ((sin(step * 1.5f) + 1f) / 2f) * 0.8f + 0.1f
                _audioLevel.value = wave.coerceIn(0.1f, 0.9f)
                step += 0.5f
                delay(60)
            }
            _audioLevel.value = 0f
        }
    }

    override fun destroy() {
        audioSimulationJob?.cancel()
        try {
            speechRecognizer?.destroy()
            textToSpeech?.shutdown()
        } catch (e: Exception) {
            Log.e(tag, "Error destroying speech engine", e)
        }
    }
}
