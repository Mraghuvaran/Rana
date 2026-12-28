package com.example.gemini

import android.util.Log
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

object GeminiApiClient {
    const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/"

    // BASIC logs the request URL, which carries ?key=<api key>. Redact it so
    // the key never lands in logcat (emulator logs are trivially readable).
    private val loggingInterceptor = HttpLoggingInterceptor { message ->
        Log.d(
            "GeminiApi",
            message.replace(Regex("([?&]key=)[^&\\s]+"), "$1***")
        )
    }.apply {
        level = HttpLoggingInterceptor.Level.BASIC
    }

    // Hard air-gap firewall interceptor: in Air-Gap mode, reject any external network request.
    // Loopback (127.0.0.1 / localhost / 10.0.2.2) is permitted only for local dev bridge.
    private val airgapInterceptor = okhttp3.Interceptor { chain ->
        val host = chain.request().url.host
        val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "10.0.2.2"
        val context = com.example.mcp.AgentRuntime.context
        val isAirgap = context == null || com.example.agent.PulsePreferences.isAirgapMode(context)
        if (isAirgap && !isLoopback) {
            throw java.io.IOException("AIR-GAP ACTIVE: Outbound connection to $host blocked. Zero data leaves this device.")
        }
        chain.proceed(chain.request())
    }

    private val okHttpClient = OkHttpClient.Builder()
        .addInterceptor(airgapInterceptor)
        .addInterceptor(loggingInterceptor)
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    fun createService(baseUrl: String? = null): GeminiApiService {
        val raw = baseUrl?.takeIf { it.isNotBlank() } ?: DEFAULT_BASE_URL
        val effective = if (raw.endsWith("/")) raw else "$raw/"
        return Retrofit.Builder()
            .baseUrl(effective)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(GeminiApiService::class.java)
    }

    val service: GeminiApiService by lazy { createService() }
}
