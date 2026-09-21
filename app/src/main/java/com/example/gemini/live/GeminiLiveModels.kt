package com.example.gemini.live

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class LiveClientMessage(
    val setup: LiveSetupConfig? = null,
    val realtimeInput: LiveRealtimeInput? = null,
    val clientContent: LiveClientContent? = null,
    val toolResponse: LiveToolResponse? = null
)

@JsonClass(generateAdapter = true)
data class LiveSetupConfig(
    val model: String = "models/gemini-2.5-flash-native-audio-preview-12-2025",
    val generationConfig: LiveGenerationConfig? = null,
    val systemInstruction: LiveSystemInstruction? = null,
    val tools: List<LiveToolDeclaration>? = null
)

@JsonClass(generateAdapter = true)
data class LiveGenerationConfig(
    val responseModalities: List<String>? = listOf("AUDIO"),
    val speechConfig: LiveSpeechConfig? = null,
    val temperature: Float? = 0.7f
)

@JsonClass(generateAdapter = true)
data class LiveSpeechConfig(
    val voiceConfig: LiveVoiceConfig? = null
)

@JsonClass(generateAdapter = true)
data class LiveVoiceConfig(
    val prebuiltVoiceConfig: LivePrebuiltVoiceConfig? = null
)

@JsonClass(generateAdapter = true)
data class LivePrebuiltVoiceConfig(
    val voiceName: String = "Puck"
)

@JsonClass(generateAdapter = true)
data class LiveSystemInstruction(
    val parts: List<LivePart> = emptyList()
)

@JsonClass(generateAdapter = true)
data class LivePart(
    val text: String? = null,
    val inlineData: LiveInlineData? = null
)

@JsonClass(generateAdapter = true)
data class LiveInlineData(
    val mimeType: String,
    val data: String
)

@JsonClass(generateAdapter = true)
data class LiveRealtimeInput(
    val mediaChunks: List<LiveInlineData>
)

@JsonClass(generateAdapter = true)
data class LiveClientContent(
    val turns: List<LiveTurn>,
    val turnComplete: Boolean = true
)

@JsonClass(generateAdapter = true)
data class LiveTurn(
    val role: String = "user",
    val parts: List<LivePart> = emptyList()
)

@JsonClass(generateAdapter = true)
data class LiveToolDeclaration(
    val functionDeclarations: List<LiveFunctionDeclaration>
)

@JsonClass(generateAdapter = true)
data class LiveFunctionDeclaration(
    val name: String,
    val description: String,
    val parameters: Map<String, Any?>? = null
)

@JsonClass(generateAdapter = true)
data class LiveToolResponse(
    val functionResponses: List<LiveFunctionResponse>
)

@JsonClass(generateAdapter = true)
data class LiveFunctionResponse(
    val id: String,
    val response: Map<String, Any?>
)

@JsonClass(generateAdapter = true)
data class LiveServerMessage(
    val setupComplete: Map<String, Any?>? = null,
    val serverContent: LiveServerContent? = null,
    val toolCall: LiveServerToolCall? = null,
    val toolCallCancellation: LiveToolCallCancellation? = null
)

@JsonClass(generateAdapter = true)
data class LiveServerContent(
    val modelTurn: LiveTurn? = null,
    val interrupted: Boolean? = false,
    val turnComplete: Boolean? = false
)

@JsonClass(generateAdapter = true)
data class LiveServerToolCall(
    val functionCalls: List<LiveFunctionCall>? = null
)

@JsonClass(generateAdapter = true)
data class LiveFunctionCall(
    val id: String? = null,
    val name: String? = null,
    val args: Map<String, Any?>? = null
)

@JsonClass(generateAdapter = true)
data class LiveToolCallCancellation(
    val ids: List<String>? = null
)
