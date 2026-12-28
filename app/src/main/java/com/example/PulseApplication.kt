package com.example

import android.app.Application
import com.example.mcp.AgentRuntime
import com.example.mcp.PulseMcpServer

/**
 * Process entry point.
 *
 * The MCP device bridge is process-scoped, so it belongs here rather than in
 * `MainActivity.onCreate`: Android can start this process for the accessibility
 * service or the assist activity without ever creating the console, and the
 * bridge would otherwise be silently down exactly when an external agent tries
 * to reach it.
 *
 * [PulseMcpServer.start] is idempotent and debug-only, and returns null without
 * throwing when the port is taken — so this is safe to call unconditionally.
 */
class PulseApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AgentRuntime.getOrCreate(this)
        PulseMcpServer.start()
    }
}
