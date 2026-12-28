package com.example.agent.ondevice

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.util.Log
import com.example.accessibility.PulseAccessibilityService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.measureTimeMillis

/**
 * On-device speed benchmark for the System 1 decision models.
 *
 * This is developer instrumentation, driven from the host over the debug-only MCP
 * bridge (`bench_models` tool). It answers one question with measurements instead
 * of assumptions: how long does a single decision take on *this* phone, for each
 * model file, at each thread count — and what does that model decide on a real
 * screen.
 *
 * Why it runs inside the app rather than from a shell: the number that matters is
 * the one the product pays. Measured here, that includes the app's own tokenizer,
 * the model's real tensor shapes, and the ONNX Runtime build the APK ships.
 *
 * House rules it keeps (AGENTS.md): every number is measured, never estimated;
 * failures are reported as failures rather than as zeroes; and nothing here is
 * reachable from the UI — model file names appear only in this developer report,
 * never in a user-facing string.
 */
object OnDeviceModelBench {

    private const val TAG = "ModelBench"

    /**
     * A real state captured from a live Pulse screen (Calculator, Samsung SM8650),
     * used only when no live screen is readable. It is verbatim output of
     * [OnDeviceSystem1Planner.buildStateDescription], not a hand-written sample.
     */
    const val FALLBACK_STATE =
        """{"user_goal": "Tap the number seven", "activity": "Calculator", "screen_summary": "Screen showing 5 interactive elements, starting with Input field (focused): Calculator input field 0 Times.", "visible_elements": {"elem_0": "Input field (focused): Calculator input field 0 Times", "elem_1": "Button: History", "elem_2": "Button: Unit converter", "elem_3": "Button: Scientific mode", "elem_4": "Button: C"}, "focused_element": "none", "last_action": "Tap: Calculator input field 0 Times"}"""

    private const val MIN_MODEL_BYTES = 1_000_000L

    data class Options(
        /** Model file names in the app's external files dir; empty means every `.onnx` found. */
        val models: List<String> = emptyList(),
        val threads: List<Int> = listOf(4),
        val nnapi: Boolean = false,
        val warmup: Int = 2,
        val runs: Int = 7,
        val goal: String = "Turn on Wi-Fi",
        val stateOverride: String? = null,
    )

    // ------------------------------------------------------------------ public

    /** Every staged model file, or the named subset that exists. */
    fun resolveModels(context: Context, names: List<String>): List<File> {
        val dir = context.getExternalFilesDir(null) ?: return emptyList()
        if (names.isEmpty()) {
            val found = dir.listFiles { f -> f.isFile && f.name.endsWith(".onnx", ignoreCase = true) }
            return (found ?: emptyArray())
                .filter { it.length() > MIN_MODEL_BYTES }
                .sortedBy { it.name }
        }
        return names.map { File(dir, it) }.filter { it.isFile }
    }

    /**
     * Runs the full sweep and returns the report. Also writes it to
     * `<external files>/bench/laya_bench_<timestamp>.json` so results survive the
     * bridge connection and can be pulled later.
     */
    fun run(context: Context, options: Options): JSONObject {
        val report = JSONObject()
            .put("device", deviceInfo(context))
            .put("tool", "bench_models")
            .put("warmup_runs", options.warmup)
            .put("measured_runs", options.runs)
            .put("nnapi", options.nnapi)
            .put("threads", JSONArray(options.threads))

        val tokenizer: PhoneTokenizer = try {
            LayaTokenizer(LayaByteBpe.fromAssets(context))
        } catch (e: Exception) {
            Log.e(TAG, "Tokenizer load failed", e)
            return report.put("error", "Tokenizer load failed: ${e.message}")
        }

        val (state, stateSource) = resolveState(context, options.goal, options.stateOverride)
        report.put("state_source", stateSource)
        report.put("state_chars", state.length)
        report.put("state_sha256", sha256(state))
        // Always recorded, not just for caller-supplied states: this exact string is the
        // benchmark's input, and decisions turn out to be sensitive to it (a different
        // `last_action` line can flip a choice), so a result is only reproducible if the
        // input is written down.
        report.put("state_text", state)
        report.put("state_elements", describeElements(context, options.goal))

        val overhead = plannerOverheadMs(context, options.goal, stateSource)
        report.put("planner_overhead_ms", overhead)
            .put(
                "planner_overhead_note",
                "Accessibility read + state build, model-independent: what a step costs " +
                    "before any inference runs. -1 means no screen was readable."
            )

        val temperatures = OnDeviceSystem1Planner.loadTemperatures(context)
        report.put("temperatures", JSONArray(temperatures.toList()))

        val models = resolveModels(context, options.models)
        if (models.isEmpty()) {
            val dir = context.getExternalFilesDir(null)?.absolutePath
            return report.put("error", "No ONNX model found in $dir")
        }
        report.put("selected_by_planner", OnDeviceSystem1Planner.selectedModelFile(context)?.name ?: "none")

        val results = JSONArray()
        for (file in models) {
            for (threads in options.threads) {
                Log.i(TAG, "Benchmarking ${file.name} threads=$threads nnapi=${options.nnapi}")
                val result = measureConfig(
                    file = file,
                    tokenizer = tokenizer,
                    temperatures = temperatures,
                    threads = threads,
                    nnapi = options.nnapi,
                    state = state,
                    warmup = options.warmup,
                    runs = options.runs,
                )
                results.put(result)
                Log.i(TAG, "Result: $result")
            }
        }
        report.put("results", results)

        return try {
            val dir = File(context.getExternalFilesDir(null), "bench").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val out = File(dir, "laya_bench_$stamp.json")
            report.put("report_path", out.absolutePath)
            out.writeText(report.toString(2))
            report
        } catch (e: Exception) {
            Log.w(TAG, "Could not persist report: ${e.message}")
            report
        }
    }

    fun deviceInfo(context: Context): JSONObject {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return JSONObject()
            .put("model", Build.MODEL)
            .put("device", Build.DEVICE)
            .put("soc", if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE)
            .put("soc_manufacturer", if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else "")
            .put("android", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("abis", Build.SUPPORTED_ABIS.joinToString(","))
            .put("cores", Runtime.getRuntime().availableProcessors())
            .put("total_ram_mb", mi.totalMem / 1_048_576)
            .put("avail_ram_mb", mi.availMem / 1_048_576)
            .put("low_memory", mi.lowMemory)
    }

    // ----------------------------------------------------------------- private

    private fun measureConfig(
        file: File,
        tokenizer: PhoneTokenizer,
        temperatures: FloatArray,
        threads: Int,
        nnapi: Boolean,
        state: String,
        warmup: Int,
        runs: Int,
    ): JSONObject {
        val out = JSONObject()
            .put("model", file.name)
            .put("size_mb", Math.round(file.length() / 1_048_576.0))
            .put("threads", threads)
            .put("nnapi", nnapi)

        var handle: OnnxSystem1? = null
        try {
            val loadStart = System.currentTimeMillis()
            val engine = OnnxSystem1(
                modelPath = file.absolutePath,
                tokenizer = tokenizer,
                temperatures = temperatures,
                enableNnapi = nnapi,
                intraOpThreads = threads,
            )
            handle = engine
            out.put("load_ms", System.currentTimeMillis() - loadStart)
            out.put("pss_after_load_kb", Debug.getPss())

            // Warmup runs are reported but excluded from the stats: the first forward
            // pass pays lazy kernel setup and page faults over the mapped weights.
            val warmupMs = ArrayList<Long>(warmup)
            repeat(warmup) { warmupMs.add(measureTimeMillis { engine.decide(state) }) }
            out.put("warmup_ms", JSONArray(warmupMs))

            val totals = ArrayList<Long>(runs)
            val tokenizeMs = ArrayList<Long>(runs)
            val inferMs = ArrayList<Long>(runs)
            val decisions = JSONArray()
            for (i in 0 until runs) {
                var decision: OnnxSystem1.Decision? = null
                totals.add(measureTimeMillis { decision = engine.decide(state) })
                decision?.let { d ->
                    tokenizeMs.add(d.tokenizeMs)
                    inferMs.add(d.runMs)
                    decisions.put(
                        JSONObject()
                            .put("action", d.actionType)
                            .put("target", d.targetElement)
                            .put("confidence", round4(d.confidence))
                            .put("goal_achieved", round4(d.goalAchieved))
                            .put("needs_confirmation", round4(d.needsConfirmation))
                            .put("risk", round4(d.riskScore))
                    )
                }
            }

            out.put("total_ms", stats(totals))
            out.put("tokenize_ms", stats(tokenizeMs))
            out.put("inference_ms", stats(inferMs))
            out.put("pss_after_runs_kb", Debug.getPss())
            out.put("native_heap_mb", Math.round(Debug.getNativeHeapAllocatedSize() / 1_048_576.0))
            out.put("decisions", decisions)
            out.put("stable_decision", distinctDecisions(decisions) == 1)
        } catch (e: Throwable) {
            // An OOM loading a 660 MB model must surface as a failure, not as a fast zero.
            Log.e(TAG, "Benchmark failed for ${file.name} threads=$threads", e)
            out.put("error", "${e.javaClass.simpleName}: ${e.message}")
        } finally {
            try {
                handle?.close()
            } catch (_: Exception) {
            }
        }
        return out
    }

    /**
     * Times the model-independent part of a step: reading the accessibility tree and
     * serializing it into the training-format state string. Reported once.
     */
    private fun plannerOverheadMs(context: Context, goal: String, stateSource: String): Long {
        if (stateSource != "live_screen") return -1L
        val planner = OnDeviceSystem1Planner(context)
        val samples = ArrayList<Long>(3)
        repeat(3) {
            try {
                samples.add(measureTimeMillis { planner.currentStateString(goal) })
            } catch (_: Exception) {
            }
        }
        if (samples.isEmpty()) return -1L
        return samples.sorted()[samples.size / 2]
    }

    private fun resolveState(context: Context, goal: String, override: String?): Pair<String, String> {
        override?.takeIf { it.isNotBlank() }?.let { return it to "caller" }
        val live = try {
            OnDeviceSystem1Planner(context).currentStateString(goal)
        } catch (e: Exception) {
            Log.w(TAG, "Live screen state unavailable: ${e.message}")
            null
        }
        if (!live.isNullOrBlank()) return live to "live_screen"
        return FALLBACK_STATE to "builtin_sample"
    }

    /**
     * The ranked elements (`elem_0` … `elem_4`) the live state string describes, with
     * the screen-pixel bounds a decision's target can be checked against. Empty when
     * no live screen is readable.
     */
    private fun describeElements(context: Context, goal: String): JSONArray {
        val arr = JSONArray()
        return try {
            OnDeviceSystem1Planner(context).currentElements(goal).forEach { el ->
                arr.put(
                    JSONObject()
                        .put("id", "elem_${el.id}")
                        .put("label", el.label)
                        .put("bounds", JSONArray(listOf(el.bounds[0], el.bounds[1], el.bounds[2], el.bounds[3])))
                        .put("clickable", el.clickable)
                        .put("checkable", el.isCheckable)
                        .put("checked", el.isChecked)
                        .put("center", JSONArray(listOf(el.centerX, el.centerY)))
                )
            }
            arr
        } catch (e: Exception) {
            Log.w(TAG, "Element snapshot failed: ${e.message}")
            arr
        }
    }

    private fun distinctDecisions(decisions: JSONArray): Int {
        val seen = HashSet<String>()
        for (i in 0 until decisions.length()) {
            val d = decisions.getJSONObject(i)
            seen.add("${d.optString("action")}|${d.optString("target")}")
        }
        return seen.size
    }

    private fun stats(values: List<Long>): JSONObject {
        if (values.isEmpty()) return JSONObject().put("n", 0)
        val sorted = values.sorted()
        fun pct(p: Double): Long =
            sorted[((sorted.size - 1) * p).toInt().coerceIn(0, sorted.size - 1)]
        return JSONObject()
            .put("n", sorted.size)
            .put("min", sorted.first())
            .put("p50", pct(0.50))
            .put("p90", pct(0.90))
            .put("max", sorted.last())
            .put("mean", round4(sorted.average()))
    }

    private fun round4(v: Float): Double = round4(v.toDouble())

    private fun round4(v: Double): Double = Math.round(v * 10_000.0) / 10_000.0

    private fun sha256(text: String): String = try {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    } catch (_: Exception) {
        "unavailable"
    }

    /** True when the accessibility service can currently see a screen. */
    fun canReadScreen(): Boolean = PulseAccessibilityService.instance.value != null
}
