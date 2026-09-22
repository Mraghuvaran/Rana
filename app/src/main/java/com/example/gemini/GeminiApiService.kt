package com.example.gemini

import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface GeminiApiService {

    /**
     * Model is a path parameter so callers can walk a fallback chain — the newest
     * models are frequently saturated (HTTP 503) and the planner must degrade
     * gracefully rather than fail the turn.
     */
    @POST("v1beta/models/{model}:generateContent")
    suspend fun generateContent(
        @Path("model") model: String,
        @Query("key") apiKey: String,
        @Body request: GeminiRequest
    ): GeminiResponse
}
