package com.example.mcp

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.BuildConfig
import com.example.accessibility.PulseAccessibilityService
import com.example.agent.AgentOrchestrator
import com.example.agent.DeviceStateReader
import com.example.agent.PulseState
import com.example.agent.ondevice.OnDeviceModelBench
import com.example.mobilerun.MobileActionExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * An MCP (Model Context Protocol) server that runs *inside the phone*.
 *
 * Any MCP client — a desktop agent, a CLI, another model — can connect over
 * `adb forward tcp:8765 tcp:8765` and drive this device through standard MCP
 * tool calls: read real
 * sensor state, inspect the accessibility tree, tap/swipe/type, launch apps, and
 * run a prompt through the Pulse agent (including answering the firewall's
 * confirmation question).
 *
 * Why this exists: the console UI is one surface, but the actual product is the
 * device. Putting a protocol boundary on the device itself means the agent loop
 * can be driven, inspected and verified from outside without simulating touches.
 *
 * Safety posture:
 *  - Binds to `127.0.0.1` only. Nothing on the network can reach it; the only way
 *    in is `adb forward` from the host (or another app already on this device).
 *    Note the direction: this side *listens on the device*, so the host forwards
 *    *to* it (`adb forward`), it does not `adb reverse`.
 *  - Only starts in debug builds. A release build never listens on a socket.
 *
 * Protocol notes: this speaks the Streamable HTTP transport — `POST /mcp` for
 * JSON-RPC, `GET /mcp` answered with 405 because server-initiated streams are not
 * offered, `DELETE /mcp` to end a session. Responses are `application/json`;
 * notifications get `202 Accepted` with no body.
 */
object PulseMcpServer {

    private const val TAG = "PulseMcp"

    /** Loopback only. Reachable from the host with `adb forward tcp:8765 tcp:8765`. */
    const val DEFAULT_PORT = 8765

    private const val PROTOCOL_VERSION = "2025-06-18"
    private val SUPPORTED_VERSIONS = setOf("2025-06-18", "2025-03-26", "2024-11-05")

    private const val SERVER_NAME = "pulse-device-bridge"
    private const val SERVER_VERSION = "1.0.0"

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val workers = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "pulse-mcp-worker").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var boundPort: Int = DEFAULT_PORT

    val isRunning: Boolean get() = running.get()
    val port: Int get() = boundPort

    /**
     * Unit tests must not open real sockets. `PulseApplication` builds during
     * Robolectric tests, so without this a test run would bind a port on the
     * developer's machine — and collide with a live `adb forward` on 8765.
     * Detected by classpath, since `BuildConfig.DEBUG` is true for tests too.
     */
    private val isUnderTest: Boolean by lazy {
        try {
            Class.forName("org.robolectric.Robolectric")
            true
        } catch (e: ClassNotFoundException) {
            false
        }
    }

    /**
     * Starts the bridge. Idempotent: calling it twice does not open a second socket.
     *
     * @return the port actually bound, or null when the bridge is unavailable
     *         (release build, already running, or the port is taken).
     */
    @Synchronized
    fun start(requestedPort: Int = DEFAULT_PORT): Int? {
        if (!BuildConfig.DEBUG) {
            Log.i(TAG, "Device bridge is debug-only and stays off in release builds")
            return null
        }
        if (isUnderTest) return null
        if (running.get()) return boundPort

        return try {
            // SO_REUSEADDR has to be set before bind, otherwise a recent restart can fail
            // on TIME_WAIT and the bridge silently never comes back.
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), requestedPort), 8)
            serverSocket = socket
            boundPort = socket.localPort
            running.set(true)

            acceptThread = Thread({
                Log.i(TAG, "Device bridge listening on 127.0.0.1:${socket.localPort}")
                while (running.get()) {
                    val client = try {
                        socket.accept()
                    } catch (e: Exception) {
                        if (running.get()) Log.w(TAG, "Accept failed: ${e.message}")
                        break
                    }
                    workers.execute { handleConnection(client) }
                }
                Log.i(TAG, "Device bridge stopped")
            }, "pulse-mcp-accept").apply {
                isDaemon = true
                start()
            }
            boundPort
        } catch (e: Exception) {
            Log.e(TAG, "Could not start device bridge: ${e.message}")
            running.set(false)
            null
        }
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false)) return
        try {
            serverSocket?.close()
        } catch (ignored: Exception) {
        }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
    }

    // ------------------------------------------------------------- connection

    private fun handleConnection(socket: Socket) {
        try {
            socket.soTimeout = 120_000
            val input = socket.getInputStream()
            val (requestLine, headers) = readRequest(input)
            if (requestLine.isBlank()) return

            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore('?')

            val body = when {
                method == "POST" -> String(
                    readFully(input, headers["content-length"]?.toIntOrNull() ?: 0),
                    Charsets.UTF_8
                )
                else -> ""
            }

            when {
                path == "/health" && method == "GET" ->
                    write(socket, 200, "OK", json = """{"ok":true,"server":"$SERVER_NAME","version":"$SERVER_VERSION"}""")

                path == "/mcp" && method == "OPTIONS" ->
                    write(socket, 204, "No Content", body = ByteArray(0), extra = CORS_HEADERS)

                path == "/mcp" && method == "GET" ->
                    // We do not offer a server-initiated SSE stream; the spec says say so plainly.
                    write(socket, 405, "Method Not Allowed", body = ByteArray(0), extra = mapOf("Allow" to "POST, DELETE, OPTIONS"))

                path == "/mcp" && method == "DELETE" ->
                    write(socket, 200, "OK", json = "{}")

                path == "/mcp" && method == "POST" ->
                    handlePost(socket, body)

                else -> write(socket, 404, "Not Found", json = """{"error":"not found"}""")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Connection error: ${e.message}")
            try {
                write(socket, 400, "Bad Request", json = """{"error":"${e.message?.replace('"', '\'')}"}""")
            } catch (ignored: Exception) {
            }
        } finally {
            try {
                socket.close()
            } catch (ignored: Exception) {
            }
        }
    }

    private fun handlePost(socket: Socket, body: String) {
        if (body.isBlank()) {
            write(socket, 400, "Bad Request", json = rpcError(null, -32700, "Parse error").toString())
            return
        }

        val responses = JSONArray()
        var responseCount = 0

        val messages: List<JSONObject> = try {
            val trimmed = body.trim()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                (0 until arr.length()).map { arr.getJSONObject(it) }
            } else {
                listOf(JSONObject(trimmed))
            }
        } catch (e: Exception) {
            write(socket, 400, "Bad Request", json = rpcError(null, -32700, "Parse error: ${e.message}").toString())
            return
        }

        for (message in messages) {
            val reply = dispatch(message) ?: continue // notification: no reply
            responses.put(reply)
            responseCount++
        }

        when (responseCount) {
            0 -> write(socket, 202, "Accepted", body = ByteArray(0))
            1 -> write(socket, 200, "OK", json = responses.getJSONObject(0).toString())
            else -> write(socket, 200, "OK", json = responses.toString())
        }
    }

    /** @return a JSON-RPC reply, or null when the message was a notification. */
    private fun dispatch(message: JSONObject): JSONObject? {
        val hasId = message.has("id") && !message.isNull("id")
        val id: Any = if (hasId) message.get("id") else JSONObject.NULL
        val method = message.optString("method")

        if (method.isEmpty()) {
            return if (hasId) rpcError(id, -32600, "Invalid request: no method") else null
        }

        // Notifications get an empty 202, never a body.
        if (!hasId && method.startsWith("notifications/")) return null

        val params = message.optJSONObject("params") ?: JSONObject()

        val result: Any? = try {
            when (method) {
                "initialize" -> initializeResult(params)
                "ping" -> JSONObject()
                "tools/list" -> JSONObject().put("tools", toolDefinitions())
                "tools/call" -> toolsCall(params)
                "notifications/initialized" -> null
                else -> return rpcError(id, -32601, "Method not found: $method")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error handling $method: ${e.message}")
            return rpcError(id, -32603, "Internal error: ${e.message}")
        }

        if (!hasId) return null
        return JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("result", result ?: JSONObject())
    }

    private fun initializeResult(params: JSONObject): JSONObject {
        val requested = params.optString("protocolVersion")
        val negotiated = if (requested in SUPPORTED_VERSIONS) requested else PROTOCOL_VERSION
        return JSONObject()
            .put("protocolVersion", negotiated)
            .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
            .put(
                "serverInfo",
                JSONObject().put("name", SERVER_NAME).put("title", "Pulse Device Bridge").put("version", SERVER_VERSION)
            )
            .put(
                "instructions",
                "Controls a real Android device running Pulse. Read device_state first to see what is " +
                    "actually true on the phone; ui_tree shows what is on screen; agent_run sends a " +
                    "prompt through the Pulse agent and returns its state, plan and firewall decision. " +
                    "agent_run returns state CONFIRMATION_REQUIRED when the firewall is asking — reply " +
                    "with agent_confirm or agent_cancel. Never claim an action happened that this tools " +
                    "did not report as completed."
            )
    }

    private fun rpcError(id: Any?, code: Int, message: String): JSONObject = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id ?: JSONObject.NULL)
        .put("error", JSONObject().put("code", code).put("message", message))

    // ---------------------------------------------------------------- tools

    private fun toolDefinitions(): JSONArray {
        val arr = JSONArray()

        arr.put(
            tool(
                "device_state", "Read live device state from real sensors: battery, charging, network, " +
                    "Bluetooth, storage, clock, and the foreground package. Never estimates.",
                obj()
            )
        )

        arr.put(
            tool(
                "ui_tree", "Dump the visible accessibility tree of the foreground window as readable lines " +
                    "(class, text or content description, bounds, whether it is clickable).",
                obj()
            )
        )

        arr.put(
            tool(
                "ui_tap", "Tap a screen coordinate in pixels (0,0 is the top-left corner).",
                obj()
                    .put("x", prop("integer", "X coordinate in pixels"))
                    .put("y", prop("integer", "Y coordinate in pixels"))
                    .put("long_press", prop("boolean", "Hold instead of a quick tap")),
                required = listOf("x", "y")
            )
        )

        arr.put(
            tool(
                "ui_swipe", "Drag from one screen coordinate to another.",
                obj()
                    .put("x1", prop("integer", "Start X"))
                    .put("y1", prop("integer", "Start Y"))
                    .put("x2", prop("integer", "End X"))
                    .put("y2", prop("integer", "End Y"))
                    .put("duration_ms", prop("integer", "Gesture duration in milliseconds")),
                required = listOf("x1", "y1", "x2", "y2")
            )
        )

        arr.put(
            tool(
                "ui_type", "Type text into whatever text field is editable on screen, focusing it first.",
                obj()
                    .put("text", prop("string", "Text to type"))
                    .put("submit", prop("boolean", "Press the field's IME action (search/send) afterwards")),
                required = listOf("text")
            )
        )

        arr.put(
            tool(
                "ui_action", "Perform a global navigation action or click a control by its visible label.",
                obj().put(
                    "action",
                    prop(
                        "string",
                        "One of: back, home, recents, click_text. click_text presses the first control whose " +
                            "text or content description contains 'text'."
                    )
                )
                    .put("text", prop("string", "Label to click when action is click_text")),
                required = listOf("action")
            )
        )

        arr.put(
            tool(
                "app_launch", "Launch an installed app by its spoken name or display label (for example " +
                    "\"youtube\", \"settings\", \"chrome\", \"calculator\").",
                obj()
                    .put("name", prop("string", "App name or label"))
                    .put("query", prop("string", "Optional search query for apps that support deep linking")),
                required = listOf("name")
            )
        )

        arr.put(
            tool(
                "agent_run", "Send a prompt through the Pulse agent and wait for it to settle. Returns the " +
                    "final state, the honest status text, the planned steps with their real outcomes, and any " +
                    "pending firewall confirmation. States: SUCCESS, ERROR, CONFIRMATION_REQUIRED, IDLE.",
                obj()
                    .put("prompt", prop("string", "The user's request, in natural language"))
                    .put("timeout_ms", prop("integer", "Give up waiting after this long (5000-180000)")),
                required = listOf("prompt")
            )
        )

        arr.put(
            tool(
                "agent_status", "Snapshot the agent right now without submitting anything: state, honest " +
                    "status text, the current task, its steps and any pending confirmation.",
                obj()
            )
        )

        arr.put(
            tool(
                "agent_confirm", "Authorize the action the firewall is currently holding for confirmation.",
                obj()
            )
        )

        arr.put(
            tool(
                "agent_cancel", "Refuse or stop whatever the agent is currently doing.",
                obj()
            )
        )

        arr.put(
            tool(
                "bench_models", "Developer benchmark: time the on-device System 1 neural models on " +
                    "this phone. Returns, per model file and thread count: load time, warmup runs, and " +
                    "min/p50/p90/max latency for a single decision, split into tokenizer and inference " +
                    "time, plus the decisions themselves and process memory. Input state is the live " +
                    "screen unless a state string is supplied. Runs for minutes; the device must be " +
                    "awake and unlocked. This is instrumentation, not a user feature.",
                obj()
                    .put("models", prop("array", "Model file names in the app's external files dir; omit for every .onnx staged"))
                    .put("threads", prop("array", "CPU thread counts to try, e.g. [4, 8]"))
                    .put("nnapi", prop("boolean", "Also allow the NNAPI execution provider (accelerator)"))
                    .put("runs", prop("integer", "Measured runs per configuration (1-50, default 7)"))
                    .put("warmup", prop("integer", "Warmup runs excluded from the stats (0-10, default 2)"))
                    .put("goal", prop("string", "Goal used to build the state string from the live screen"))
                    .put("state", prop("string", "Explicit state JSON to measure instead of the live screen"))
            )
        )

        return arr
    }

    private fun tool(name: String, description: String, schema: JSONObject, required: List<String> = emptyList()): JSONObject =
        JSONObject()
            .put("name", name)
            .put("title", name)
            .put("description", description)
            .put("inputSchema", if (required.isEmpty()) schema else schema.put("required", JSONArray(required)))

    private fun obj(): JSONObject = JSONObject().put("type", "object")

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().put("type", type).put("description", description)

    private fun toolsCall(params: JSONObject): JSONObject {
        val name = params.optString("name")
        val args = params.optJSONObject("arguments") ?: JSONObject()

        val result = try {
            when (name) {
                "device_state" -> textResult(deviceState())
                "ui_tree" -> textResult(uiTree())
                "ui_tap" -> textResult(uiTap(args))
                "ui_swipe" -> textResult(uiSwipe(args))
                "ui_type" -> textResult(uiType(args))
                "ui_action" -> textResult(uiAction(args))
                "app_launch" -> textResult(appLaunch(args))
                "agent_run" -> textResult(agentRun(args))
                "agent_status" -> textResult(agentSnapshot().toString(2))
                "agent_confirm" -> textResult(agentCommand("confirm"))
                "agent_cancel" -> textResult(agentCommand("cancel"))
                "bench_models" -> textResult(benchModels(args))
                else -> errorResult("Unknown tool: $name")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Tool $name failed", e)
            errorResult("${e.javaClass.simpleName}: ${e.message}")
        }
        return result
    }

    private fun textResult(text: String): JSONObject = JSONObject()
        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
        .put("isError", false)

    private fun errorResult(text: String): JSONObject = JSONObject()
        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
        .put("isError", true)

    // ------------------------------------------------------------ tool impls

    /**
     * Runs the on-device model benchmark. Blocking and slow by design — it measures
     * real inference on a real phone, so it takes minutes; the caller is a worker
     * thread, never the main thread.
     */
    private fun benchModels(args: JSONObject): String {
        val context = AgentRuntime.context ?: return errorText("Pulse is not running on this device yet.")
        val models = args.optJSONArray("models")?.let { arr ->
            (0 until arr.length()).map { arr.getString(it) }
        } ?: emptyList()
        val threads = args.optJSONArray("threads")?.let { arr ->
            (0 until arr.length()).map { arr.getInt(it) }
        } ?: listOf(4)
        val options = OnDeviceModelBench.Options(
            models = models,
            threads = threads,
            nnapi = args.optBoolean("nnapi", false),
            warmup = args.optInt("warmup", 2).coerceIn(0, 10),
            runs = args.optInt("runs", 7).coerceIn(1, 50),
            goal = args.optString("goal").ifBlank { "Turn on Wi-Fi" },
            stateOverride = args.optString("state").takeIf { it.isNotBlank() },
        )
        return OnDeviceModelBench.run(context, options).toString(2)
    }

    private fun deviceState(): String {
        val context = AgentRuntime.context ?: return errorText("Pulse is not running on this device yet.")
        val facts = DeviceStateReader.read(context)
        val serviceUp = PulseAccessibilityService.isRunning()
        val bridge = JSONObject()
            .put("battery_percent", facts.batteryPercent)
            .put("is_charging", facts.isCharging)
            .put("network_available", facts.isNetworkAvailable)
            .put("bluetooth_enabled", facts.bluetoothEnabled)
            .put("local_time", facts.currentTime)
            .put("date", DeviceStateReader.date(context))
            .put("storage_free_gb", DeviceStateReader.freeStorageGb())
            .put("foreground_package", PulseAccessibilityService.foregroundPackage.value)
            .put("screen_control", serviceUp)
            .put("accessibility_granted", PulseAccessibilityService.isAccessibilityEnabled(context))
            .put("device_locale", facts.deviceLocale)
        return bridge.toString(2)
    }

    private fun uiTree(): String {
        val service = PulseAccessibilityService.instance.value
            ?: return errorText(
                "Screen control is not enabled, so the window cannot be read. " +
                    "Enable Pulse under Settings > Accessibility."
            )
        val elements = service.getVisibleElements()
        if (elements.isEmpty()) return "(the foreground window exposed no readable elements)"
        return elements.take(400).joinToString("\n") { e ->
            val label = listOfNotNull(e.text, e.contentDescription).filter { it.isNotBlank() }.joinToString(" | ")
            val bounds = "[${e.bounds.left},${e.bounds.top}][${e.bounds.right},${e.bounds.bottom}]"
            val clickable = if (e.isClickable) " clickable" else ""
            "${e.className.substringAfterLast('.')}$clickable $bounds" + if (label.isBlank()) "" else "  $label"
        }
    }

    private fun uiTap(args: JSONObject): String {
        val x = args.optInt("x", Int.MIN_VALUE)
        val y = args.optInt("y", Int.MIN_VALUE)
        if (x == Int.MIN_VALUE || y == Int.MIN_VALUE) return errorText("Both x and y are required.")
        val service = PulseAccessibilityService.instance.value ?: return noScreenControl()

        return if (args.optBoolean("long_press", false)) {
            // A long press is a stroke that stays put; the service only exposes taps and swipes,
            // so a zero-length swipe at the same point is the honest equivalent.
            val ok = onMain { service.swipe(x.toFloat(), y.toFloat(), x.toFloat(), y.toFloat(), 900L) }
            if (ok) "Held at ($x, $y)" else "The gesture at ($x, $y) was cancelled"
        } else {
            val ok = onMain { service.tap(x.toFloat(), y.toFloat()) }
            if (ok) "Tapped ($x, $y)" else "The tap at ($x, $y) was cancelled"
        }
    }

    private fun uiSwipe(args: JSONObject): String {
        val service = PulseAccessibilityService.instance.value ?: return noScreenControl()
        val duration = args.optLong("duration_ms", 300L).coerceIn(100L, 5_000L)
        val ok = onMain {
            service.swipe(
                args.optInt("x1").toFloat(), args.optInt("y1").toFloat(),
                args.optInt("x2").toFloat(), args.optInt("y2").toFloat(),
                duration
            )
        }
        return if (ok) "Swiped (${args.optInt("x1")},${args.optInt("y1")}) -> (${args.optInt("x2")},${args.optInt("y2")})"
        else "The swipe was cancelled"
    }

    private fun uiType(args: JSONObject): String {
        val text = args.optString("text")
        if (text.isBlank()) return errorText("text is required.")
        val service = PulseAccessibilityService.instance.value ?: return noScreenControl()

        // Look for the field on main; if there is none, tap anything labelled
        // "search" to reveal a collapsed search bar. The wait happens on this
        // worker thread — never on main, where a 400ms stall is jank waiting to
        // happen (this whole tool is already called off the UI thread).
        var field = onMain { service.findEditableNode() }
        if (field == null && service.clickByText("search")) {
            // Off main on purpose: this polls with a sleep (see awaitEditableNode).
            field = service.awaitEditableNode()
        }
        val target = field ?: return errorText("No editable text field is on screen.")

        // A launcher-style bar (Settings' homepage) takes focus but rejects
        // ACTION_SET_TEXT; tap it to open the real editor and type there.
        if (!onMain { service.focusAndInputText(target, text) }) {
            onMain { service.clickNode(target) }
            val editor = service.awaitEditableNode() ?: return errorText("The text field refused input.")
            if (!onMain { service.focusAndInputText(editor, text) }) {
                return errorText("The text field refused input.")
            }
            if (args.optBoolean("submit", false)) onMain { service.submitText(editor) }
            return typed(text, args.optBoolean("submit", false))
        }

        return onMain {
            if (args.optBoolean("submit", false)) service.submitText(target)
            typed(text, args.optBoolean("submit", false))
        }
    }

    private fun typed(text: String, submitted: Boolean): String =
        "Typed \"${text.take(60)}\"" + if (submitted) " and submitted it" else ""

    private fun uiAction(args: JSONObject): String {
        val action = args.optString("action")
        val text = args.optString("text")
        // Marshalled to the main thread like every other UI tool here: the node
        // hierarchy and the gesture dispatcher are read/written against a live
        // Compose semantics tree that only settles on main.
        return onMain {
            val service = PulseAccessibilityService.instance.value ?: return@onMain noScreenControl()
            when (action) {
                "back" -> if (service.globalBack()) "Pressed Back" else "Back was not dispatched"
                "home" -> if (service.globalHome()) "Pressed Home" else "Home was not dispatched"
                "recents" -> if (service.globalRecents()) "Opened Recents" else "Recents was not dispatched"
                "click_text" -> {
                    if (text.isBlank()) return@onMain errorText("text is required for click_text.")
                    if (service.clickByText(text)) "Clicked \"$text\"" else "Nothing labelled \"$text\" was on screen"
                }
                else -> errorText("Unknown action: $action")
            }
        }
    }

    private fun appLaunch(args: JSONObject): String {
        val context = AgentRuntime.context ?: return errorText("Pulse is not running on this device yet.")
        val name = args.optString("name")
        if (name.isBlank()) return errorText("name is required.")
        val query = args.optString("query").takeIf { it.isNotBlank() }
        return MobileActionExecutor.launchApp(context, name, query)
    }

    private fun resolveOrchestrator(): AgentOrchestrator? =
        AgentRuntime.orchestrator ?: AgentRuntime.context?.let { AgentRuntime.getOrCreate(it) }

    private fun agentRun(args: JSONObject): String {
        val orchestrator = resolveOrchestrator() ?: return errorText("The Pulse agent is not available.")
        val prompt = args.optString("prompt")
        if (prompt.isBlank()) return errorText("prompt is required.")
        val timeoutMs = args.optLong("timeout_ms", 45_000L).coerceIn(5_000L, 180_000L)
        val previous = orchestrator.state.value
        postToMain { orchestrator.submitPrompt(prompt) }

        // One loop, two things watched for: the turn must first move away from the
        // state it started in, and only then can a terminal state be trusted. Without
        // that ordering a refusal was invisible — the first poll still saw the old
        // CONFIRMATION_REQUIRED and reported the pending ask as if nothing happened.
        val startedAt = System.currentTimeMillis()
        var sawChange = false
        var settled = false
        while (System.currentTimeMillis() - startedAt < timeoutMs) {
            val state = orchestrator.state.value
            if (state != previous) sawChange = true
            if (sawChange && (state == PulseState.SUCCESS || state == PulseState.ERROR ||
                    state == PulseState.CONFIRMATION_REQUIRED || state == PulseState.IDLE)
            ) {
                settled = true
                break
            }
            Thread.sleep(150)
        }

        val snapshot = agentSnapshot()
        if (!settled) {
            snapshot.put("note", "Still running when the ${timeoutMs}ms timeout expired; state is a live snapshot.")
        }
        return snapshot.toString(2)
    }

    private fun agentCommand(command: String): String {
        val orchestrator = resolveOrchestrator() ?: return errorText("The Pulse agent is not available.")
        val before = orchestrator.state.value
        postToMain {
            when (command) {
                "confirm" -> orchestrator.confirmAction()
                else -> orchestrator.cancelAction()
            }
        }
        // Confirm/cancel hand off to a new coroutine, so give it a moment to take effect.
        val deadline = System.currentTimeMillis() + 4_000L
        while (System.currentTimeMillis() < deadline && orchestrator.state.value == before) {
            Thread.sleep(100)
        }
        return agentSnapshot().toString(2)
    }

    private fun agentSnapshot(): JSONObject {
        val orchestrator = resolveOrchestrator() ?: return JSONObject().put("error", "agent not available")
        val task = orchestrator.currentTask.value
        val out = JSONObject()
            .put("state", orchestrator.state.value.name)
            .put("status_message", orchestrator.statusMessage.value)

        if (task != null) {
            out.put(
                "task",
                JSONObject()
                    .put("goal", task.goal)
                    .put("risk_level", task.riskLevel.name)
                    .put("confirmation_policy", task.confirmationPolicy.name)
                    .put("target_app", task.targetApp)
                    .put("payload_preview", task.payloadPreview)
                    .put("is_read_back", task.isReadBack)
                    .put("read_back_facts", JSONArray(task.readBackFacts.map { it.name }))
            )
        }

        val steps = JSONArray()
        for (step in orchestrator.executionEngine.currentSteps.value) {
            steps.put(
                JSONObject()
                    .put("index", step.index)
                    .put("title", step.title)
                    .put("state", step.state.name)
                    .put("detail", step.detail)
            )
        }
        out.put("steps", steps)
        out.put("engine_status", orchestrator.executionEngine.currentStatus.value.name)

        val prompt = orchestrator.confirmationPrompt.value
        out.put(
            "confirmation",
            if (prompt == null) JSONObject.NULL else JSONObject()
                .put("title", prompt.title)
                .put("description", prompt.description)
                .put("payload", prompt.payload)
                .put("risk_level", prompt.riskLevel.name)
        )
        return out
    }

    private fun noScreenControl(): String =
        errorText("Screen control is not enabled, so nothing can be tapped or typed. Enable Pulse under Settings > Accessibility.")

    private fun errorText(message: String): String = "ERROR: $message"

    // -------------------------------------------------------------- plumbing

    /** Marshals onto the main looper, because SpeechRecognizer and the agent scope live there. */
    private fun postToMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    /**
     * Runs a suspend block that must happen on the main thread, from a worker thread.
     * Not itself suspend: callers are plain tool handlers running on pool threads.
     */
    private fun <T> onMain(block: suspend () -> T): T =
        runBlocking { withContext(Dispatchers.Main) { block() } }

    private fun readRequest(input: InputStream): Pair<String, Map<String, String>> {
        val raw = StringBuilder()
        val one = ByteArray(1)
        while (raw.length < 64 * 1024) {
            if (input.read(one, 0, 1) <= 0) break
            // Header bytes are masked to 0..255: a stray non-ASCII byte must not
            // produce a negative code point, which the Char constructor rejects.
            raw.append(Char(one[0].toInt() and 0xFF))
            val len = raw.length
            val ended = (len >= 4 && raw.substring(len - 4) == "\r\n\r\n") ||
                (len >= 2 && raw.substring(len - 2) == "\n\n")
            if (ended) break
        }
        val lines = raw.toString().split("\r\n", "\n")
        val requestLine = lines.firstOrNull().orEmpty()
        val headers = mutableMapOf<String, String>()
        for (line in lines.drop(1)) {
            if (line.isBlank()) break
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        return requestLine to headers
    }

    private fun readFully(input: InputStream, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(out, offset, length - offset)
            if (read < 0) break
            offset += read
        }
        return if (offset == length) out else out.copyOf(offset)
    }

    private val CORS_HEADERS = mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Allow-Methods" to "POST, GET, DELETE, OPTIONS",
        "Access-Control-Allow-Headers" to "Content-Type, Accept, Mcp-Session-Id, MCP-Protocol-Version, Mcp-Protocol-Version",
        "Access-Control-Expose-Headers" to "Mcp-Session-Id"
    )

    private fun write(
        socket: Socket,
        code: Int,
        reason: String,
        json: String? = null,
        body: ByteArray? = null,
        extra: Map<String, String> = emptyMap()
    ) {
        val payload = when {
            json != null -> json.toByteArray(Charsets.UTF_8)
            body != null -> body
            else -> ByteArray(0)
        }
        val contentType = if (json != null) "application/json; charset=utf-8" else "text/plain; charset=utf-8"

        val head = StringBuilder()
        head.append("HTTP/1.1 $code $reason\r\n")
        head.append("Content-Type: $contentType\r\n")
        head.append("Content-Length: ${payload.size}\r\n")
        head.append("Connection: close\r\n")
        head.append("Cache-Control: no-store\r\n")
        for ((k, v) in extra) head.append("$k: $v\r\n")
        head.append("\r\n")

        try {
            val out = socket.getOutputStream()
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (payload.isNotEmpty()) out.write(payload)
            out.flush()
        } catch (e: Exception) {
            Log.w(TAG, "Write failed: ${e.message}")
        }
    }
}
