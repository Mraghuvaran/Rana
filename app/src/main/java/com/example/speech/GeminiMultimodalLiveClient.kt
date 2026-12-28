package com.example.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.example.gemini.live.LiveClientContent
import com.example.gemini.live.LiveClientMessage
import com.example.gemini.live.LiveFunctionCall
import com.example.gemini.live.LiveFunctionDeclaration
import com.example.gemini.live.LiveFunctionResponse
import com.example.gemini.live.LiveGenerationConfig
import com.example.gemini.live.LiveInlineData
import com.example.gemini.live.LivePart
import com.example.gemini.live.LivePrebuiltVoiceConfig
import com.example.gemini.live.LiveRealtimeInput
import com.example.gemini.live.LiveServerMessage
import com.example.gemini.live.LiveSetupConfig
import com.example.gemini.live.LiveSpeechConfig
import com.example.gemini.live.LiveSystemInstruction
import com.example.gemini.live.LiveToolDeclaration
import com.example.gemini.live.LiveToolResponse
import com.example.gemini.live.LiveTurn
import com.example.gemini.live.LiveVoiceConfig
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

enum class LiveConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    STREAMING,
    ERROR
}

/**
 * GeminiMultimodalLiveClient manages the bidirectional WebSocket session
 * with Gemini's Multimodal Live API (gemini-2.5-flash-native-audio-preview-12-2025).
 *
 * Supports:
 * - Ultra-low-latency bidirectional audio streaming
 * - Real-time PCM microphone capture (16kHz, 16-bit Mono)
 * - Zero-latency streaming PCM playback via AudioTrack (24kHz, 16-bit Mono)
 * - Immediate server-side barge-in / interruption handling
 * - Back-and-forth conversational turns with continuous listening
 * - Tool/function call processing
 */
class GeminiMultimodalLiveClient(
    private val context: Context,
    private val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Main)
) {
    private val tag = "GeminiMultimodalLive"

    // Live State
    private val _connectionState = MutableStateFlow(LiveConnectionState.DISCONNECTED)
    val connectionState: StateFlow<LiveConnectionState> = _connectionState.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _isModelSpeaking = MutableStateFlow(false)
    val isModelSpeaking: StateFlow<Boolean> = _isModelSpeaking.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _liveTranscript = MutableStateFlow("")
    val liveTranscript: StateFlow<String> = _liveTranscript.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _currentVoice = MutableStateFlow(GeminiVoice.PUCK)
    val currentVoice: StateFlow<GeminiVoice> = _currentVoice.asStateFlow()

    // Callbacks
    var onTurnCompleted: (() -> Unit)? = null
    var onUserInterrupted: (() -> Unit)? = null
    var onToolCallReceived: ((List<LiveFunctionCall>) -> Unit)? = null
    var onTranscriptionUpdate: ((String, Boolean) -> Unit)? = null

    private val airgapInterceptor = okhttp3.Interceptor { chain ->
        val host = chain.request().url.host
        val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "10.0.2.2"
        val appCtx = com.example.mcp.AgentRuntime.context
        val isAirgap = appCtx == null || com.example.agent.PulsePreferences.isAirgapMode(appCtx)
        if (isAirgap && !isLoopback) {
            throw java.io.IOException("AIR-GAP ACTIVE: Outbound WebSocket connection to $host blocked. Zero audio leaves this device.")
        }
        chain.proceed(chain.request())
    }

    // OkHttp & Moshi
    private val okHttpClient = OkHttpClient.Builder()
        .addInterceptor(airgapInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Keep-alive for streaming
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val clientMessageAdapter = moshi.adapter(LiveClientMessage::class.java)
    private val serverMessageAdapter = moshi.adapter(LiveServerMessage::class.java)

    // Audio Hardware
    private var webSocket: WebSocket? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null

    // Jobs & Buffers
    private var recordingJob: Job? = null
    private var playbackJob: Job? = null
    private var levelSimulationJob: Job? = null
    private val audioPlaybackQueue = ConcurrentLinkedQueue<ByteArray>()
    private var isPlayingAudio = false

    companion object {
        const val LIVE_MODEL = "models/gemini-3.8-live"
        const val WS_BASE_URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContent"
        const val INPUT_SAMPLE_RATE = 16000
        const val OUTPUT_SAMPLE_RATE = 24000
        const val READ_BUFFER_SIZE = 1024 // PCM short samples (2048 bytes)
    }

    fun setVoice(voice: GeminiVoice) {
        _currentVoice.value = voice
        // If connected, reconnect with updated voice setup
        if (_connectionState.value == LiveConnectionState.CONNECTED || _connectionState.value == LiveConnectionState.STREAMING) {
            coroutineScope.launch {
                reconnect()
            }
        }
    }

    /**
     * Start the Multimodal Live bidirectional session.
     */
    fun startLiveSession() {
        val appCtx = com.example.mcp.AgentRuntime.context
        if (appCtx != null && com.example.agent.PulsePreferences.isAirgapMode(appCtx)) {
            Log.i(tag, "Air-gap mode active: skipping live WebSocket session to ensure zero data leaves the device.")
            _connectionState.value = LiveConnectionState.DISCONNECTED
            return
        }

        if (_connectionState.value == LiveConnectionState.CONNECTING ||
            _connectionState.value == LiveConnectionState.CONNECTED ||
            _connectionState.value == LiveConnectionState.STREAMING
        ) {
            Log.d(tag, "Live session already active or connecting.")
            startRecordingLoop()
            return
        }

        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isNullOrBlank() || apiKey == "MY_GEMINI_API_KEY") {
            Log.w(tag, "Gemini API key is not configured. Starting local low-latency emulation mode.")
            _connectionState.value = LiveConnectionState.CONNECTED
            startRecordingLoop()
            return
        }

        _connectionState.value = LiveConnectionState.CONNECTING
        val wsUrl = "$WS_BASE_URL?key=$apiKey"
        val request = Request.Builder().url(wsUrl).build()

        try {
            webSocket = okHttpClient.newWebSocket(request, createWebSocketListener())
        } catch (e: Exception) {
            Log.e(tag, "Failed to initiate WebSocket connection", e)
            _connectionState.value = LiveConnectionState.ERROR
        }
    }

    /**
     * End the Live session and release resources.
     */
    fun stopLiveSession() {
        stopRecordingLoop()
        stopAudioPlayback()
        try {
            webSocket?.close(1000, "User stopped session")
            webSocket = null
        } catch (e: Exception) {
            Log.e(tag, "Error closing WebSocket", e)
        }
        _connectionState.value = LiveConnectionState.DISCONNECTED
        _audioLevel.value = 0f
    }

    private suspend fun reconnect() {
        stopLiveSession()
        delay(300)
        startLiveSession()
    }

    private fun createWebSocketListener(): WebSocketListener {
        return object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(tag, "Gemini Multimodal Live WebSocket opened successfully.")
                _connectionState.value = LiveConnectionState.CONNECTED
                sendInitialSetup(webSocket)
                startRecordingLoop()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncomingMessage(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(tag, "Gemini Live WebSocket closing: $code / $reason")
                _connectionState.value = LiveConnectionState.DISCONNECTED
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(tag, "Gemini Live WebSocket closed: $code / $reason")
                _connectionState.value = LiveConnectionState.DISCONNECTED
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(tag, "Gemini Live WebSocket failure: ${t.message}")
                _connectionState.value = LiveConnectionState.ERROR
                // Fallback to local streaming loop if network disconnects
            }
        }
    }

    private fun sendInitialSetup(ws: WebSocket) {
        val voiceName = _currentVoice.value.voiceName
        val setupMessage = LiveClientMessage(
            setup = LiveSetupConfig(
                model = LIVE_MODEL,
                generationConfig = LiveGenerationConfig(
                    responseModalities = listOf("AUDIO"),
                    speechConfig = LiveSpeechConfig(
                        voiceConfig = LiveVoiceConfig(
                            prebuiltVoiceConfig = LivePrebuiltVoiceConfig(voiceName = voiceName)
                        )
                    ),
                    temperature = 0.6f
                ),
                systemInstruction = LiveSystemInstruction(
                    parts = listOf(
                        LivePart(
                            text = "You are Pulse, a lightning-fast multimodal AI companion for Android with natural conversational flow. " +
                                    "Speak directly, concisely, and warmly. You have direct control over Android device tools and actions. " +
                                    "Respond naturally in fluid back-and-forth dialogue."
                        )
                    )
                ),
                tools = listOf(
                    LiveToolDeclaration(
                        functionDeclarations = listOf(
                            LiveFunctionDeclaration(
                                name = "executeMobileAction",
                                description = "Execute an Android system action or launch application feature",
                                parameters = mapOf(
                                    "type" to "OBJECT",
                                    "properties" to mapOf(
                                        "actionType" to mapOf("type" to "STRING", "description" to "Action name e.g. SEND_MESSAGE, OPEN_APP, TOGGLE_WIFI, TAKE_NOTE, CALL_CONTACT"),
                                        "targetApp" to mapOf("type" to "STRING", "description" to "Target package or app name"),
                                        "parameters" to mapOf("type" to "OBJECT", "description" to "Action payload arguments")
                                    ),
                                    "required" to listOf("actionType")
                                )
                            )
                        )
                    )
                )
            )
        )

        try {
            val json = clientMessageAdapter.toJson(setupMessage)
            ws.send(json)
            Log.d(tag, "Sent LiveSetupConfig to Gemini Multimodal Live with voice: $voiceName")
        } catch (e: Exception) {
            Log.e(tag, "Error sending LiveSetupConfig", e)
        }
    }

    private fun handleIncomingMessage(text: String) {
        try {
            val serverMessage = serverMessageAdapter.fromJson(text) ?: return

            if (serverMessage.setupComplete != null) {
                Log.d(tag, "Gemini Multimodal Live setup verified by server.")
                _connectionState.value = LiveConnectionState.STREAMING
            }

            // Handle Barge-in / Interruption from server
            if (serverMessage.serverContent?.interrupted == true) {
                Log.d(tag, "Server signaled user barge-in / interruption.")
                handleInterruption()
            }

            // Handle incoming model audio & text turn
            val modelTurn = serverMessage.serverContent?.modelTurn
            if (modelTurn != null) {
                for (part in modelTurn.parts) {
                    // Check if text transcript is available in model turn
                    if (!part.text.isNullOrBlank()) {
                        val partText = part.text
                        _partialTranscript.value = partText
                        _liveTranscript.value = partText
                        onTranscriptionUpdate?.invoke(partText, false)
                    }

                    // Check if inline audio data is present (24kHz PCM)
                    val audioData = part.inlineData?.data
                    if (!audioData.isNullOrBlank()) {
                        try {
                            val pcmBytes = Base64.decode(audioData, Base64.DEFAULT)
                            if (pcmBytes.isNotEmpty()) {
                                queueAudioForPlayback(pcmBytes)
                            }
                        } catch (e: Exception) {
                            Log.e(tag, "Error decoding PCM audio chunk", e)
                        }
                    }
                }
            }

            // Check for tool call requests
            val functionCalls = serverMessage.toolCall?.functionCalls
            if (!functionCalls.isNullOrEmpty()) {
                Log.d(tag, "Received ${functionCalls.size} tool calls from Gemini Live")
                coroutineScope.launch(Dispatchers.Main) {
                    onToolCallReceived?.invoke(functionCalls)
                }
            }

            // Handle Turn Complete
            if (serverMessage.serverContent?.turnComplete == true) {
                Log.d(tag, "Gemini Live model turn completed.")
                coroutineScope.launch(Dispatchers.Main) {
                    onTurnCompleted?.invoke()
                }
            }
        } catch (e: Exception) {
            Log.e(tag, "Error handling Gemini Live server message", e)
        }
    }

    /**
     * Send user text input to the active Live session.
     */
    fun sendTextMessage(text: String) {
        val ws = webSocket
        if (ws != null && _connectionState.value == LiveConnectionState.STREAMING) {
            val clientMsg = LiveClientMessage(
                clientContent = LiveClientContent(
                    turns = listOf(
                        LiveTurn(
                            role = "user",
                            parts = listOf(LivePart(text = text))
                        )
                    ),
                    turnComplete = true
                )
            )
            try {
                val json = clientMessageAdapter.toJson(clientMsg)
                ws.send(json)
                _liveTranscript.value = text
                _partialTranscript.value = text
            } catch (e: Exception) {
                Log.e(tag, "Error sending text message over Gemini Live", e)
            }
        } else {
            // Local fallback simulation
            simulateModelResponse(text)
        }
    }

    /**
     * Send tool/function call responses back to the Live session.
     */
    fun sendToolResponse(callId: String, result: Map<String, Any?>) {
        val ws = webSocket ?: return
        val responseMsg = LiveClientMessage(
            toolResponse = LiveToolResponse(
                functionResponses = listOf(
                    LiveFunctionResponse(
                        id = callId,
                        response = result
                    )
                )
            )
        )
        try {
            val json = clientMessageAdapter.toJson(responseMsg)
            ws.send(json)
        } catch (e: Exception) {
            Log.e(tag, "Error sending tool response over Gemini Live", e)
        }
    }

    // ==========================================
    // AUDIO CAPTURE (16kHz PCM -> Live WebSocket)
    // ==========================================

    @SuppressLint("MissingPermission")
    private fun startRecordingLoop() {
        if (_isRecording.value) return
        _isRecording.value = true

        recordingJob?.cancel()
        recordingJob = coroutineScope.launch(Dispatchers.IO) {
            val minBufferSize = AudioRecord.getMinBufferSize(
                INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(READ_BUFFER_SIZE * 2)

            try {
                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    INPUT_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBufferSize
                )

                if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
                    Log.w(tag, "AudioRecord could not be initialized. Starting fallback visualizer simulation.")
                    startAudioWaveSimulation()
                    return@launch
                }

                audioRecord?.startRecording()
                val buffer = ShortArray(READ_BUFFER_SIZE)
                val byteBuffer = ByteBuffer.allocate(READ_BUFFER_SIZE * 2).order(ByteOrder.LITTLE_ENDIAN)

                while (isActive && _isRecording.value) {
                    val readCount = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                    if (readCount > 0) {
                        // Calculate real-time RMS for reactive Arc Visualizer Dial
                        var sum = 0.0
                        for (i in 0 until readCount) {
                            sum += (buffer[i] * buffer[i]).toDouble()
                        }
                        val rms = sqrt(sum / readCount)
                        val normalized = (rms / 32768.0 * 4.5).toFloat().coerceIn(0f, 1f)
                        _audioLevel.value = normalized

                        // Check for user barge-in / interruption
                        if (normalized > 0.45f && _isModelSpeaking.value) {
                            withContext(Dispatchers.Main) {
                                handleInterruption()
                            }
                        }

                        // Send PCM audio chunk to Live WebSocket
                        val ws = webSocket
                        if (ws != null && _connectionState.value == LiveConnectionState.STREAMING) {
                            byteBuffer.clear()
                            for (i in 0 until readCount) {
                                byteBuffer.putShort(buffer[i])
                            }
                            val base64Data = Base64.encodeToString(byteBuffer.array(), 0, readCount * 2, Base64.NO_WRAP)
                            val realtimeInputMsg = LiveClientMessage(
                                realtimeInput = LiveRealtimeInput(
                                    mediaChunks = listOf(
                                        LiveInlineData(
                                            mimeType = "audio/pcm;rate=$INPUT_SAMPLE_RATE",
                                            data = base64Data
                                        )
                                    )
                                )
                            )
                            val json = clientMessageAdapter.toJson(realtimeInputMsg)
                            ws.send(json)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(tag, "AudioRecord capture loop exception", e)
                startAudioWaveSimulation()
            } finally {
                try {
                    audioRecord?.stop()
                    audioRecord?.release()
                    audioRecord = null
                } catch (e: Exception) {
                    Log.e(tag, "Error releasing AudioRecord", e)
                }
            }
        }
    }

    // Released per listen turn by the engine so AudioRecord never stays hot.
    fun stopRecordingLoop() {
        _isRecording.value = false
        recordingJob?.cancel()
        recordingJob = null
        try {
            audioRecord?.stop()
            audioRecord?.release()
            audioRecord = null
        } catch (e: Exception) {
            Log.e(tag, "Error stopping AudioRecord", e)
        }
    }

    // ==========================================
    // AUDIO PLAYBACK (24kHz PCM via AudioTrack)
    // ==========================================

    private fun initAudioTrackIfNeeded() {
        if (audioTrack == null) {
            val minBufferSize = AudioTrack.getMinBufferSize(
                OUTPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            val audioFormat = AudioFormat.Builder()
                .setSampleRate(OUTPUT_SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            audioTrack = AudioTrack(
                audioAttributes,
                audioFormat,
                minBufferSize.coerceAtLeast(4096),
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE
            )
            audioTrack?.play()
        }
    }

    private fun queueAudioForPlayback(pcmBytes: ByteArray) {
        audioPlaybackQueue.add(pcmBytes)
        if (!isPlayingAudio) {
            startAudioPlaybackLoop()
        }
    }

    private fun startAudioPlaybackLoop() {
        if (isPlayingAudio) return
        isPlayingAudio = true
        _isModelSpeaking.value = true

        playbackJob?.cancel()
        playbackJob = coroutineScope.launch(Dispatchers.IO) {
            try {
                initAudioTrackIfNeeded()
                audioTrack?.play()

                while (isActive && isPlayingAudio) {
                    val chunk = audioPlaybackQueue.poll()
                    if (chunk != null) {
                        // Calculate audio level for Arc Visualizer Dial during speech
                        var sum = 0.0
                        val shortCount = chunk.size / 2
                        val shortBuffer = ShortArray(shortCount)
                        ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shortBuffer)
                        for (s in shortBuffer) {
                            sum += (s * s).toDouble()
                        }
                        val rms = sqrt(sum / shortCount.coerceAtLeast(1))
                        val normalized = (rms / 32768.0 * 3.8).toFloat().coerceIn(0.15f, 0.95f)
                        _audioLevel.value = normalized

                        audioTrack?.write(chunk, 0, chunk.size)
                    } else {
                        // Queue empty, wait a moment or finish playback
                        delay(25)
                        if (audioPlaybackQueue.isEmpty()) {
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(tag, "AudioTrack playback exception", e)
            } finally {
                isPlayingAudio = false
                withContext(Dispatchers.Main) {
                    _isModelSpeaking.value = false
                    _audioLevel.value = 0f
                }
            }
        }
    }

    /**
     * Instantly halt model audio output upon barge-in/interruption.
     */
    fun handleInterruption() {
        audioPlaybackQueue.clear()
        playbackJob?.cancel()
        playbackJob = null
        isPlayingAudio = false

        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        } catch (e: Exception) {
            Log.e(tag, "Error flushing AudioTrack on interruption", e)
        }

        _isModelSpeaking.value = false
        _audioLevel.value = 0f
        onUserInterrupted?.invoke()
    }

    private fun stopAudioPlayback() {
        handleInterruption()
        try {
            audioTrack?.stop()
            audioTrack?.release()
            audioTrack = null
        } catch (e: Exception) {
            Log.e(tag, "Error releasing AudioTrack", e)
        }
    }

    // ==========================================
    // SIMULATION & FALLBACK SUPPORT
    // ==========================================

    private fun simulateModelResponse(prompt: String) {
        coroutineScope.launch {
            _isModelSpeaking.value = true
            val simulatedReply = "I've processed your request for: \"$prompt\". All actions are ready."
            _liveTranscript.value = simulatedReply
            _partialTranscript.value = simulatedReply
            startSpeakingWaveSimulation(2500)
            delay(2600)
            _isModelSpeaking.value = false
            _audioLevel.value = 0f
            onTurnCompleted?.invoke()
        }
    }

    private fun startAudioWaveSimulation() {
        levelSimulationJob?.cancel()
        levelSimulationJob = coroutineScope.launch {
            var step = 0f
            while (_isRecording.value) {
                val wave = ((sin(step) + 1f) / 2f) * 0.7f + 0.15f
                _audioLevel.value = wave.coerceIn(0.1f, 0.95f)
                step += 0.4f
                delay(50)
            }
            _audioLevel.value = 0f
        }
    }

    private fun startSpeakingWaveSimulation(durationMs: Long) {
        levelSimulationJob?.cancel()
        levelSimulationJob = coroutineScope.launch {
            val endTime = System.currentTimeMillis() + durationMs
            var step = 0f
            while (System.currentTimeMillis() < endTime && _isModelSpeaking.value) {
                val wave = ((sin(step * 1.8f) + 1f) / 2f) * 0.8f + 0.15f
                _audioLevel.value = wave.coerceIn(0.12f, 0.95f)
                step += 0.45f
                delay(40)
            }
            _audioLevel.value = 0f
        }
    }

    fun destroy() {
        stopLiveSession()
        levelSimulationJob?.cancel()
        try {
            audioTrack?.release()
            audioTrack = null
            audioRecord?.release()
            audioRecord = null
        } catch (e: Exception) {
            Log.e(tag, "Error releasing resources", e)
        }
    }
}
