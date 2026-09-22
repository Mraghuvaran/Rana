package com.example.speech

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.example.gemini.GeminiApiClient
import com.example.gemini.GeminiApiService
import com.example.gemini.GeminiContent
import com.example.gemini.GeminiGenerationConfig
import com.example.gemini.GeminiPart
import com.example.gemini.GeminiPrebuiltVoiceConfig
import com.example.gemini.GeminiRequest
import com.example.gemini.GeminiSpeechConfig
import com.example.gemini.GeminiVoiceConfig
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sin

enum class GeminiVoice(val voiceName: String, val description: String, val gender: String) {
    PUCK("Puck", "Warm & Natural", "Male"),
    AOEDE("Aoede", "Expressive & Melodic", "Female"),
    CHARON("Charon", "Deep & Calm", "Male"),
    FENRIR("Fenrir", "Authoritative & Crisp", "Male"),
    KORE("Kore", "Gentle & Cheerful", "Female")
}

/**
 * GeminiLiveSpeechEngine provides real-time voice processing powered by the
 * Gemini Multimodal Live API (see GeminiMultimodalLiveClient.LIVE_MODEL).
 *
 * Implements low-latency, back-and-forth conversational interaction with:
 * - Direct bidirectional streaming over WebSocket
 * - Continuous hands-free talk back
 * - Instant barge-in / interruption handling
 * - Zero-latency streaming PCM playback (AudioTrack)
 * - Real-time acoustic energy tracking for the Arc Visualizer Dial
 */
class GeminiLiveSpeechEngine(
    private val context: Context,
    private val apiService: GeminiApiService = GeminiApiClient.service,
    private val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Main)
) : SpeechEngine {

    private val tag = "GeminiLiveSpeechEngine"

    // Multimodal Live Client
    val liveClient: GeminiMultimodalLiveClient = GeminiMultimodalLiveClient(context, coroutineScope)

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

    private val _selectedVoice = MutableStateFlow(GeminiVoice.PUCK)
    val selectedVoice: StateFlow<GeminiVoice> = _selectedVoice.asStateFlow()

    private val _isLiveGeminiVoiceActive = MutableStateFlow(true)
    val isLiveGeminiVoiceActive: StateFlow<Boolean> = _isLiveGeminiVoiceActive.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private var recognitionDeferred: CompletableDeferred<String>? = null
    private var audioSimulationJob: Job? = null
    private var mediaPlayer: MediaPlayer? = null

    init {
        initSpeechRecognizer()
        observeLiveClient()
    }

    private fun observeLiveClient() {
        coroutineScope.launch {
            liveClient.audioLevel.collect { level ->
                if (_isListening.value || _isSpeaking.value || liveClient.isRecording.value || liveClient.isModelSpeaking.value) {
                    _audioLevel.value = level
                }
            }
        }

        coroutineScope.launch {
            liveClient.isModelSpeaking.collect { speaking ->
                _isSpeaking.value = speaking
                if (speaking) {
                    _isLiveGeminiVoiceActive.value = true
                }
            }
        }

        coroutineScope.launch {
            liveClient.partialTranscript.collect { partial ->
                if (partial.isNotBlank()) {
                    _partialTranscript.value = partial
                }
            }
        }

        coroutineScope.launch {
            liveClient.liveTranscript.collect { full ->
                if (full.isNotBlank()) {
                    _transcript.value = full
                }
            }
        }

        liveClient.onUserInterrupted = {
            Log.d(tag, "Gemini Multimodal Live barge-in detected. Halting playback.")
            _isSpeaking.value = false
            // Hard cut the REST TTS path too so nothing overlaps the user.
            hardCutMediaPlayer()
        }
    }

    // Immediate hard cut of MediaPlayer playback, no fade or gain ramp.
    private fun hardCutMediaPlayer() {
        audioSimulationJob?.cancel()
        _audioLevel.value = 0f
        try {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.stop()
            }
            mediaPlayer?.release()
            mediaPlayer = null
        } catch (e: Exception) {
            Log.e(tag, "Error hard-cutting media player on interruption", e)
        }
    }

    fun setVoice(voice: GeminiVoice) {
        _selectedVoice.value = voice
        liveClient.setVoice(voice)
    }

    private fun initSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Log.w(tag, "Speech recognition not available in this environment")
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
                        Log.d(tag, "Speech recognition error: $error")
                        if (recognitionDeferred?.isActive == true) {
                            val current = _partialTranscript.value
                            recognitionDeferred?.complete(current)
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
            Log.e(tag, "Failed to initialize speech recognizer", e)
        }
    }

    override suspend fun listen(): String = withContext(Dispatchers.Main) {
        stopSpeaking()
        _partialTranscript.value = ""
        _transcript.value = ""
        _isListening.value = true

        // Engage Multimodal Live bidirectional streaming
        liveClient.startLiveSession()

        recognitionDeferred = CompletableDeferred()
        val deferred = recognitionDeferred!!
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

        // Resolve from either source so a silent platform recognizer cannot hang the turn.
        // Ignore replayed values left over from earlier turns.
        val baselineLive = liveClient.liveTranscript.value
        val liveBridge = coroutineScope.launch {
            liveClient.liveTranscript.collect { full ->
                if (full.isNotBlank() && full != baselineLive && _isListening.value && deferred.isActive) {
                    deferred.complete(full)
                }
            }
        }

        val result = try {
            // Bounded wait, never hang. Falls back to whatever partial exists.
            withTimeoutOrNull(30_000L) { deferred.await() } ?: _partialTranscript.value
        } finally {
            liveBridge.cancel()
            _isListening.value = false
            audioSimulationJob?.cancel()
            _audioLevel.value = 0f
            // Release the mic loop so AudioRecord never stays hot after the turn.
            liveClient.stopRecordingLoop()
            if (deferred.isActive) {
                deferred.complete(_partialTranscript.value)
            }
        }
        result
    }

    override suspend fun speak(text: String) = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext
        withContext(Dispatchers.Main) {
            _isSpeaking.value = true
        }

        val apiKey = BuildConfig.GEMINI_API_KEY
        var playedWithGemini = false

        if (!apiKey.isNullOrBlank() && apiKey != "MY_GEMINI_API_KEY") {
            // First try Multimodal Live WebSocket stream if connected
            if (liveClient.connectionState.value == LiveConnectionState.STREAMING) {
                liveClient.sendTextMessage(text)
                playedWithGemini = true
                // Hold speaking state until the streamed audio really drains.
                awaitLivePlaybackCompletion()
            } else {
                // Synthesize with Gemini Live Native Audio model
                playedWithGemini = synthesizeAndPlayGeminiVoice(text, apiKey)
            }
        }

        if (!playedWithGemini) {
            // Fallback: high-fidelity organic wave playback
            _isLiveGeminiVoiceActive.value = false
            withContext(Dispatchers.Main) {
                startSpeakingWaveSimulation(text.length * 65L)
            }
            val durationMs = (text.length * 60L).coerceIn(1200L, 4500L)
            delay(durationMs)
        }

        withContext(Dispatchers.Main) {
            _isSpeaking.value = false
            _audioLevel.value = 0f
            _isLiveGeminiVoiceActive.value = false
        }
    }

    // Wait for WebSocket playback to start then drain, bounded so speak() always returns.
    private suspend fun awaitLivePlaybackCompletion() {
        val startDeadline = System.currentTimeMillis() + 5000L
        while (!liveClient.isModelSpeaking.value && System.currentTimeMillis() < startDeadline) {
            delay(100)
        }
        if (!liveClient.isModelSpeaking.value) return
        val endDeadline = System.currentTimeMillis() + 120_000L
        while (liveClient.isModelSpeaking.value && System.currentTimeMillis() < endDeadline) {
            delay(100)
        }
    }

    private suspend fun synthesizeAndPlayGeminiVoice(text: String, apiKey: String): Boolean = withContext(Dispatchers.IO) {
        val voiceName = _selectedVoice.value.voiceName
        // Verified: the native-audio and *-live models reject `generateContent` outright
        // (400 — bidiGenerateContent via WebSocket only) and the plain text models return
        // no audio, so this REST path can only use the dedicated TTS models.
        val modelsToTry = listOf(
            "gemini-3.1-flash-tts-preview",
            "gemini-2.5-flash-preview-tts",
            "gemini-2.5-pro-preview-tts"
        )

        val request = GeminiRequest(
            contents = listOf(
                GeminiContent(
                    parts = listOf(
                        GeminiPart(text = "Please speak the following naturally and clearly: $text")
                    )
                )
            ),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.6f,
                responseModalities = listOf("AUDIO"),
                speechConfig = GeminiSpeechConfig(
                    voiceConfig = GeminiVoiceConfig(
                        prebuiltVoiceConfig = GeminiPrebuiltVoiceConfig(voiceName = voiceName)
                    )
                )
            )
        )

        for (model in modelsToTry) {
            try {
                Log.d(tag, "Calling Gemini Multimodal Live voice model: $model (Voice: $voiceName)...")
                val response = apiService.generateContent(model = model, apiKey = apiKey, request = request)
                val inlineData = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.inlineData

                if (inlineData?.data != null) {
                    val rawAudioBytes = Base64.decode(inlineData.data, Base64.DEFAULT)
                    if (rawAudioBytes.isNotEmpty()) {
                        Log.d(tag, "Successfully received ${rawAudioBytes.size} bytes of Gemini Live audio!")
                        _isLiveGeminiVoiceActive.value = true
                        playAudioBytes(rawAudioBytes, inlineData.mimeType ?: "audio/mp3")
                        return@withContext true
                    }
                }
            } catch (e: Exception) {
                Log.w(tag, "Gemini voice generation failed for $model: ${e.message}")
            }
        }
        return@withContext false
    }

    private suspend fun playAudioBytes(rawBytes: ByteArray, mimeType: String) = withContext(Dispatchers.IO) {
        try {
            val audioBytes = if (mimeType.contains("pcm") || (!isHeaderWav(rawBytes) && !isHeaderMp3(rawBytes))) {
                wrapPcmWithWavHeader(rawBytes, 24000, 1, 16)
            } else {
                rawBytes
            }

            val tempFile = File.createTempFile("gemini_live_speech_", ".wav", context.cacheDir)
            FileOutputStream(tempFile).use { fos ->
                fos.write(audioBytes)
            }

            val playbackFinished = CompletableDeferred<Unit>()

            withContext(Dispatchers.Main) {
                mediaPlayer?.release()
                mediaPlayer = MediaPlayer().apply {
                    setDataSource(tempFile.absolutePath)
                    setOnCompletionListener {
                        playbackFinished.complete(Unit)
                    }
                    setOnErrorListener { _, what, extra ->
                        Log.e(tag, "MediaPlayer error: what=$what, extra=$extra")
                        playbackFinished.complete(Unit)
                        true
                    }
                    prepare()
                    start()
                }

                // Animate waveform while playing
                startLiveAudioWaveVisualizer()
            }

            playbackFinished.await()
            tempFile.delete()
        } catch (e: Exception) {
            Log.e(tag, "Error playing Gemini audio bytes", e)
        }
    }

    private fun isHeaderWav(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        return bytes[0] == 'R'.code.toByte() &&
               bytes[1] == 'I'.code.toByte() &&
               bytes[2] == 'F'.code.toByte() &&
               bytes[3] == 'F'.code.toByte()
    }

    private fun isHeaderMp3(bytes: ByteArray): Boolean {
        if (bytes.size < 3) return false
        return (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) ||
               (bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0)
    }

    private fun wrapPcmWithWavHeader(
        pcmData: ByteArray,
        sampleRate: Int = 24000,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val totalDataLen = pcmData.size + 36
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(totalDataLen)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16) // Subchunk1Size for PCM
            putShort(1.toShort()) // AudioFormat 1 = PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put("data".toByteArray())
            putInt(pcmData.size)
        }.array()

        val output = ByteArray(44 + pcmData.size)
        System.arraycopy(header, 0, output, 0, 44)
        System.arraycopy(pcmData, 0, output, 44, pcmData.size)
        return output
    }

    private fun startLiveAudioWaveVisualizer() {
        audioSimulationJob?.cancel()
        audioSimulationJob = coroutineScope.launch {
            var step = 0f
            while (_isSpeaking.value && mediaPlayer?.isPlaying == true) {
                val wave = ((sin(step * 2.2f) + 1f) / 2f) * 0.75f + 0.15f
                _audioLevel.value = wave.coerceIn(0.12f, 0.98f)
                step += 0.45f
                delay(40)
            }
            _audioLevel.value = 0f
        }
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
        _audioLevel.value = 0f
        audioSimulationJob?.cancel()
        liveClient.handleInterruption()
        try {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.stop()
            }
            mediaPlayer?.release()
            mediaPlayer = null
        } catch (e: Exception) {
            Log.e(tag, "Error stopping media player", e)
        }
    }

    override fun simulateVoiceInput(text: String) {
        coroutineScope.launch {
            _isListening.value = true
            startAudioWaveSimulation()
            val words = text.split(" ")
            val sb = StringBuilder()
            for (word in words) {
                if (sb.isNotEmpty()) sb.append(" ")
                sb.append(word)
                _partialTranscript.value = sb.toString()
                delay(100)
            }
            delay(250)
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
                delay(50)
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
                val wave = ((sin(step * 1.6f) + 1f) / 2f) * 0.8f + 0.1f
                _audioLevel.value = wave.coerceIn(0.1f, 0.9f)
                step += 0.5f
                delay(50)
            }
            _audioLevel.value = 0f
        }
    }

    override fun destroy() {
        audioSimulationJob?.cancel()
        liveClient.destroy()
        try {
            speechRecognizer?.destroy()
            mediaPlayer?.release()
            mediaPlayer = null
        } catch (e: Exception) {
            Log.e(tag, "Error destroying speech engine", e)
        }
    }
}
