package com.example.agent.ondevice

import android.content.Context
import android.graphics.Rect
import android.os.PowerManager
import android.util.Log
import com.example.accessibility.PulseAccessibilityService
import com.example.agent.AgentOrchestrator
import com.example.accessibility.UiElementInfo
import org.json.JSONArray
import java.io.File
import java.util.regex.Pattern

/**
 * On-device neural action decider for Pulse.
 *
 * Runs the local quantized INT8 System 1 ONNX model directly on the Android device
 * via ONNX Runtime Android without any network connection or PC server.
 *
 * Adheres strictly to AGENTS.md rules:
 * - Capability descriptions, no model names in user-facing strings
 * - Emits colon-payload executable steps matching MobileActionExecutor vocabulary
 * - Returns null convention for 'DONE' / goal completed
 */
class OnDeviceSystem1Planner(private val context: Context) : AutoCloseable {

    companion object {
        private const val TAG = "OnDeviceSystem1"

        /**
         * Staged model files, **best first** — the first existing file over
         * [MIN_MODEL_BYTES] is the one loaded, and a device can hold several at once.
         *
         * The order is measured, not aesthetic. The encoder-only INT8 exports score
         * 96.6% (L=256) and 95.4% (L=512) on the held-out set, while the full-graph
         * static PTQ export drifts (its quantised attention changes decisions, not just
         * latency) and exists only as a last-resort fallback. A previous ordering put
         * `laya.static.int8.onnx` first, so a phone carrying both files silently ran
         * the weakest one.
         */
        private val MODEL_CANDIDATES = listOf(
            "laya_int8.onnx",              // encoder INT8, L=256 — 96.6%
            "laya.encoder.int8.256.onnx",  // same export, original name
            "laya.encoder.int8.onnx",      // encoder INT8, L=512 — 95.4%
            "laya.static.onnx",            // FP32 reference
            "laya.onnx",
            "laya.static.int8.ptq.onnx",   // full-graph static PTQ — drifts; fallback only
            "laya.static.int8.onnx",
        )

        private const val MIN_MODEL_BYTES = 1_000_000L

        /**
         * "The goal is achieved" — the pipeline's completion signal, shared with
         * [AgentOrchestrator.DONE_TOKEN] so there is exactly one spelling of it.
         * Distinct from null, which means this planner could not decide.
         */
        const val DONE = AgentOrchestrator.DONE_TOKEN

        /**
         * "I should not continue on my own" — a distinct outcome from null ("I could not
         * decide"). The run used to report one generic failure for every one of these, so
         * a locked device, a missing model and a genuine need for a human all looked
         * identical to the user. Payload is a short, capability-level reason.
         */
        const val ESCALATE = "ESCALATE"

        /**
         * Where the model's `is_goal_achieved` head flips from "not yet" to "done".
         *
         * Measured, not chosen: over the 400 held-out trajectories (`ds_test.json`) the head
         * is sharply bimodal — incomplete cases top out at 0.0374 (median 0.022) while
         * complete ones start at 0.8936 — so any threshold in that gap works and 0.45 sits
         * at its midpoint (0.4655). Re-derive it with `tools/bench/eval_laya_accuracy.py`
         * after any retrain or re-export; do not hand-tune it.
         */
        private const val GOAL_ACHIEVED_THRESHOLD = 0.45f

        /** Grace period before concluding a screen is genuinely unreadable. */
        private const val SCREEN_REREAD_DELAY_MS = 400L

        /** Every staged model file, in the order [ensureLoaded] would try them. */
        fun availableModelFiles(context: Context): List<File> {
            val searchDirs = listOfNotNull(
                context.getExternalFilesDir(null),
                context.filesDir
            )
            val found = mutableListOf<File>()
            for (candidate in MODEL_CANDIDATES) {
                for (dir in searchDirs) {
                    val file = File(dir, candidate)
                    if (file.isFile && file.length() > MIN_MODEL_BYTES && found.none { it.name == file.name }) {
                        found.add(file)
                        break
                    }
                }
            }
            return found
        }

        /** The model the planner would load right now, or null when none is staged. */
        fun selectedModelFile(context: Context): File? = availableModelFiles(context).firstOrNull()

        /**
         * Per-model sampling temperatures `[choice, score, noul]`, from
         * `laya_temperature.json` when present. Shared with the benchmark so both
         * measure the same model configuration.
         */
        internal fun loadTemperatures(context: Context): FloatArray {
            val defaults = floatArrayOf(1.0406f, 1.0290f, 1.0441f)
            return try {
                val f = File(context.getExternalFilesDir(null), "laya_temperature.json")
                if (!f.exists()) return defaults
                val arr = JSONArray(f.readText())
                if (arr.length() < 3) return defaults
                floatArrayOf(
                    arr.getDouble(0).toFloat(),
                    arr.getDouble(1).toFloat(),
                    arr.getDouble(2).toFloat()
                )
            } catch (e: Exception) {
                Log.w(TAG, "Bad temperature configuration, using defaults", e)
                defaults
            }
        }
    }

    data class ElementInfo(
        val id: Int,
        val label: String,
        val bounds: IntArray, // [left, top, right, bottom]
        val clickable: Boolean,
        val scrollable: Boolean,
        val className: String,
        val isChecked: Boolean = false,
        val isCheckable: Boolean = false,
        val isSelected: Boolean = false,
        val isEditable: Boolean = false,
        val isFocused: Boolean = false,
        /** The element's own text, kept for filled-field phrasing ("Search bar: 'milk'"). */
        val text: String? = null
    ) {
        val centerX: Int get() = (bounds[0] + bounds[2]) / 2
        val centerY: Int get() = (bounds[1] + bounds[3]) / 2
    }

    private var session: OnnxSystem1? = null
    private var tokenizer: LayaTokenizer? = null
    private var loadError: String? = null

    val isReady: Boolean get() = session != null

    fun isModelAvailable(): Boolean = selectedModelFile(context) != null

    private fun loadTemperatures(): FloatArray = loadTemperatures(context)

    @Synchronized
    fun ensureLoaded(): Boolean {
        if (session != null) return true
        loadError = null
        return try {
            val tok = LayaTokenizer(LayaByteBpe.fromAssets(context))
            tokenizer = tok

            val f = selectedModelFile(context)
                ?: throw IllegalStateException(
                    "No on-device neural model found in ${context.getExternalFilesDir(null)?.absolutePath}."
                )

            session = OnnxSystem1(
                modelPath = f.absolutePath,
                tokenizer = tok,
                temperatures = loadTemperatures(),
                enableNnapi = false
            )
            Log.i(TAG, "Loaded on-device neural model: ${f.name} (${f.length() / 1_048_576} MB)")
            true
        } catch (e: Exception) {
            loadError = e.message ?: e.toString()
            Log.e(TAG, "On-device model load failed", e)
            false
        }
    }

    /**
     * The elements the state serializer would describe for the current screen, in
     * the order it ranks them (`elem_0` … `elem_4`). Developer instrumentation:
     * it lets a benchmark check *which* control a decision refers to instead of
     * trusting a label. Same ranking the model is given — not a second opinion.
     */
    fun currentElements(goal: String): List<ElementInfo> {
        val svc = PulseAccessibilityService.instance.value ?: return emptyList()
        return try {
            readElements(svc, goal)
        } catch (e: Exception) {
            Log.w(TAG, "Element read failed", e)
            emptyList()
        }
    }

    /**
     * The exact training-format state string for the screen that is up right now.
     *
     * Developer instrumentation ([OnDeviceModelBench]) measures the model on this
     * string, so a measured input is the same input a real decision would carry —
     * same element ranking, same labels, same serialization. Returns null when no
     * screen is readable (no accessibility service, or a locked device).
     */
    fun currentStateString(goal: String): String? {
        val svc = PulseAccessibilityService.instance.value ?: return null
        val app = try {
            svc.getScreenState().appLabel
        } catch (e: Exception) {
            Log.w(TAG, "Screen state unavailable", e)
            return null
        }
        return buildStateDescription(app, readElements(svc, goal), goal, emptyList())
    }

    /**
     * Decides the single next step for [goal] given [history] and the current accessibility screen.
     * Returns null if goal is completed or no action can be decided.
     */
    /**
     * Decides the single next step for [goal] given [history] and the current accessibility screen.
     *
     * Return contract — the two outcomes mean different things and must not be confused:
     *  - a step string: run it;
     *  - [AgentOrchestrator.DONE_TOKEN]: the goal is genuinely achieved or already satisfied;
     *  - `null`: **this planner could not decide** (model not loaded, device locked,
     *    inference failed, no usable target). The orchestrator reports that honestly
     *    instead of claiming success — returning null used to end the run as "Done"
     *    having done nothing.
     */
    fun decideNextStep(
        goal: String,
        history: List<String>,
        deviceStateSummary: String
    ): String? {
        if (!ensureLoaded()) {
            Log.w(TAG, "On-device neural model is not loaded: $loadError")
            return "$ESCALATE: my on-device planner is not available"
        }
        wakeScreenIfNeeded()

        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        if (km?.isKeyguardLocked == true) {
            Log.w(TAG, "Device is locked — cannot perform accessibility actions")
            return "$ESCALATE: the device is locked"
        }

        val lowerGoal = goal.trim().lowercase()
        if ((lowerGoal == "press home" || lowerGoal == "go home" || lowerGoal == "home")) {
            return if (history.any { it.contains("Pressed Home", ignoreCase = true) }) DONE else "Press home"
        }
        if ((lowerGoal == "press back" || lowerGoal == "go back" || lowerGoal == "back")) {
            return if (history.any { it.contains("Pressed Back", ignoreCase = true) }) DONE else "Press back"
        }

        // If goal is a single atomic UI interaction and was already performed successfully in the immediately preceding step
        val lastOutcome = history.lastOrNull() ?: ""
        val lastSucceeded = lastOutcome.isNotBlank() && !lastOutcome.contains("FAILED", ignoreCase = true)
        if (lastSucceeded) {
            val tapTarget = Regex("(?i)^(?:tap|click|press|select|switch to)\\s+(?:the\\s+|on\\s+)?(.+)").find(goal.trim())?.groupValues?.getOrNull(1)?.trim()
            if (tapTarget != null && lastOutcome.contains(tapTarget, ignoreCase = true)) {
                Log.i(TAG, "Goal complete: '$goal' was successfully performed in previous step.")
                return DONE
            }
        }

        // Pure app-launch goals are handled via Android launch intents by the engine.
        // Deliberately null, not DONE: with no history the orchestrator hands the goal
        // to the static plan, which is what actually launches the app.
        val isSimpleLaunch = goal.trim().matches(Regex("(?i)^(?:open|launch|start|go to)\\s+[a-zA-Z0-9 ]+$"))
        if (isSimpleLaunch && history.isEmpty()) {
            return null
        }

        val svc = PulseAccessibilityService.instance.value
        val rootPkg = svc?.rootInActiveWindow?.packageName?.toString()
        val fgPkg = PulseAccessibilityService.foregroundPackage.value

        // Never interact with Pulse's own internal console UI
        if (rootPkg == context.packageName || fgPkg == context.packageName) {
            return null
        }

        // GROUNDING IN SCREEN REALITY (NO ASSUMPTIONS):
        if (svc != null) {
            val screenState = svc.getScreenState()
            Log.d(TAG, "Grounded screen state: ${screenState.summary}")

            // A. Dialog handling: address modal or permission dialogs first
            if (screenState.activeWindowType == "Dialog") {
                val dialogAction = screenState.interactiveElements.firstOrNull { el ->
                    el.isClickable && (el.effectiveLabel.equals("Allow", true) ||
                            el.effectiveLabel.equals("While using the app", true) ||
                            el.effectiveLabel.equals("OK", true) ||
                            el.effectiveLabel.equals("Continue", true) ||
                            el.effectiveLabel.equals("Confirm", true))
                }
                if (dialogAction != null) {
                    Log.i(TAG, "Screen shows dialog — resolving with '${dialogAction.effectiveLabel}'")
                    return "Tap: ${dialogAction.effectiveLabel}"
                }
            }

            // B. Toggle goals: the screen itself says whether the requested state already
            //    holds, and which control owns it. Both facts are read, never guessed.
            val toggleGoal = resolveToggle(lowerGoal, screenState.interactiveElements)
            if (toggleGoal != null) {
                if (toggleGoal.satisfied) {
                    Log.i(
                        TAG,
                        "Goal already satisfied by screen state: " +
                            "'${toggleGoal.toggle.effectiveLabel}' reads ${if (toggleGoal.wantOn) "ON" else "OFF"}"
                    )
                    return DONE
                }
                // The goal names this control and the screen shows it, so tap it where it
                // actually is instead of asking the model to guess. Measured on device:
                // asked to turn Wi-Fi OFF, the model tapped the switch's "On" *label*
                // (no effect), then wandered to an unrelated row and failed the run.
                Log.i(TAG, "Grounded toggle control for '$goal': '${toggleGoal.toggle.effectiveLabel}'")
                val cx = (toggleGoal.toggle.bounds.left + toggleGoal.toggle.bounds.right) / 2
                val cy = (toggleGoal.toggle.bounds.top + toggleGoal.toggle.bounds.bottom) / 2
                return "Tap: [$cx, $cy]"
            }

            // C. Direct visible control match: if target control is already on screen, act on it directly
            val tapTarget = Regex("(?i)^(?:tap|click|press|select|switch to)\\s+(?:the\\s+|on\\s+)?(.+)").find(goal.trim())?.groupValues?.getOrNull(1)?.trim()
            val targetLabel = tapTarget ?: goal.trim()
            val directMatch = screenState.interactiveElements.firstOrNull { el ->
                el.isClickable && (
                    el.effectiveLabel.equals(targetLabel, ignoreCase = true) ||
                    el.text?.trim()?.equals(targetLabel, ignoreCase = true) == true ||
                    el.contentDescription?.trim()?.equals(targetLabel, ignoreCase = true) == true
                )
            }
            if (directMatch != null && directMatch.effectiveLabel.isNotBlank()) {
                Log.i(TAG, "Grounded direct match on screen: '${directMatch.effectiveLabel}'")
                return "Tap: ${directMatch.effectiveLabel}"
            }
        }

        // An unreadable screen leaves the model nothing to work with, and it responds with
        // guesses ("Type: <the goal text>") that burn three attempts before failing. Seen on
        // device with a system overlay in front. Re-read once — an empty tree during a screen
        // transition is normal — and only then hand over to the user.
        var visibleElements = if (svc != null) readElements(svc, goal) else emptyList()
        if (svc != null && visibleElements.isEmpty()) {
            Thread.sleep(SCREEN_REREAD_DELAY_MS)
            visibleElements = readElements(svc, goal)
            if (visibleElements.isEmpty()) {
                Log.w(TAG, "No readable elements on screen — escalating instead of guessing")
                return "$ESCALATE: I can't read what's on screen right now"
            }
        }

        val currentApp = svc?.let {
            PulseAccessibilityService.foregroundPackage.value?.let { pkg ->
                runCatching {
                    context.packageManager
                        .getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0))
                        .toString()
                }.getOrNull() ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            }
        } ?: "home"

        val stateStr = buildStateDescription(currentApp, visibleElements, goal, history)
        Log.d(TAG, "State string: $stateStr")

        val decision: OnnxSystem1.Decision = try {
            session!!.decide(stateStr, LayaQuestions.ALL)
        } catch (e: Exception) {
            Log.e(TAG, "Neural inference failed", e)
            return null
        }

        val screenElements = try { svc?.getVisibleElements() ?: emptyList() } catch (e: Exception) { emptyList() }
        return postProcessToStep(decision, goal, visibleElements, history, screenElements)
    }

    private fun postProcessToStep(
        d: OnnxSystem1.Decision,
        goal: String,
        elements: List<ElementInfo>,
        history: List<String>,
        screenElements: List<UiElementInfo> = emptyList()
    ): String? {
        val lastOutcome = history.lastOrNull() ?: ""
        val lastSucceeded = lastOutcome.isNotBlank() && !lastOutcome.contains("FAILED", ignoreCase = true)

        // Multi-step completion check:
        // 1. Explicit task_complete or high goalAchieved score — the model declaring the
        //    goal met. That is completion, so it must say DONE rather than null.
        if (d.actionType == "task_complete" || d.goalAchieved > GOAL_ACHIEVED_THRESHOLD) {
            return DONE
        }
        // 2. Terminal action check (Save, Done, Submit, Create, Send) that already succeeded
        val terminalActions = listOf("save", "done", "submit", "create", "send", "confirm")
        val isTerminalCompleted = terminalActions.any { act ->
            lastOutcome.contains("tap: $act", ignoreCase = true) ||
            lastOutcome.contains("tapped element '$act", ignoreCase = true) ||
            lastOutcome.contains("tapped on \"$act", ignoreCase = true)
        }
        if (isTerminalCompleted && lastSucceeded) {
            Log.i(TAG, "Goal complete: terminal action succeeded.")
            return DONE
        }

        // Same measured threshold: the head separates the classes so cleanly that the
        // narrower 0.30 this used to carry was equivalent in practice (no complete case
        // scores below 0.89, no incomplete case above 0.04).
        if (d.goalAchieved > GOAL_ACHIEVED_THRESHOLD && history.isNotEmpty() && d.actionType != "tap") {
            return DONE
        }

        // "Ask a human" is a request for help, not a completed goal — and not the same
        // thing as "no idea". Escalate says so explicitly.
        if (d.actionType == "escalate_human") {
            return "$ESCALATE: this step needs your judgment"
        }

        var targetEl: ElementInfo? = null
        if (d.targetElement.startsWith("elem_")) {
            val idx = d.targetElement.removePrefix("elem_").toIntOrNull()
            if (idx != null && idx < elements.size) {
                targetEl = elements[idx]
            }
        }

        val step: String? = when (d.actionType) {
            "tap" -> {
                if (targetEl == null) {
                    return null
                }
                // A tap only means something if the point it aims at is interactive.
                // Measured on device: this model picks non-interactive text at ~0.9
                // confidence (e.g. the Wi-Fi screen's hint sentence) about as often as it
                // picks the right control, so tapping blind would execute dead space and
                // then blame the executor. Refuse instead — unless the same point lands
                // on a clickable container, in which case the tap really would work.
                if (!isTappable(targetEl, screenElements)) {
                    Log.w(TAG, "Refusing non-interactive tap target '${targetEl.label}'")
                    return null
                }
                val label = targetEl.label.trim()
                val isGeneric = label.isBlank() ||
                    label.equals("Button", ignoreCase = true) ||
                    label.equals("Element", ignoreCase = true) ||
                    label.equals("Icon", ignoreCase = true) ||
                    label.equals("Unknown element", ignoreCase = true) ||
                    label.equals("Confirm", ignoreCase = true)

                if (isGeneric && targetEl.centerX > 0 && targetEl.centerY > 0) {
                    "Tap: [${targetEl.centerX}, ${targetEl.centerY}]"
                } else {
                    "Tap: $label"
                }
            }
            "type_text" -> {
                val targetLabel = targetEl?.label ?: "Input field"
                val typedText = extractTextToType(goal, targetLabel)
                if (typedText.isNotBlank()) "Type: $typedText" else {
                    if (targetEl != null) "Tap: ${targetEl.label}" else null
                }
            }
            "scroll_down" -> "Scroll down"
            "scroll_up" -> "Scroll up"
            "press_back" -> "Press back"
            "press_home" -> "Press home"
            "wait" -> "Wait"
            else -> null
        }

        // There is deliberately no "the same tap already had an effect, so the goal must be
        // done" rule here. There was one, and the emulator showed it fabricating success:
        // asked to "set an alarm for 7am" the model tapped an existing alarm's row, the tap
        // visibly changed the screen, the rule declared completion — and no alarm was ever
        // set. "Something changed" is not "the goal is met". Completion for a goal with no
        // checkable control is left to the model's own task_complete / is_goal_achieved
        // heads, which the 400-case eval shows are reliable *when the state carries the
        // effect of the last action* (8/12 by the action head, 12/12 by the goal head).
        // A run that cannot get there now fails honestly via the no-progress guard.
        return step
    }

    private fun extractTextToType(goal: String, targetLabel: String): String {
        val quoted = Pattern.compile("'([^']+)'").matcher(goal).let { if (it.find()) it.group(1) else null }
            ?: Pattern.compile("\"([^\"]+)\"").matcher(goal).let { if (it.find()) it.group(1) else null }
        if (!quoted.isNullOrBlank()) return quoted

        val match = Pattern.compile("(?i)(?:saying|message|text|type|search for)\\s+(.+?)(?:\\s+to|$)").matcher(goal)
        if (match.find()) return match.group(1)?.trim('\'', '"', ' ') ?: ""

        val cleanGoal = goal.replace(Pattern.compile("(?i)^open\\s+|^go\\s+to\\s+|^launch\\s+").toRegex(), "")
        return cleanGoal.take(40)
    }

    /**
     * Resolves a toggle goal against the live screen: which control it names, and whether
     * that control already reads the state the goal asks for.
     *
     * Pairing follows *containment*, not name equality. On a real Settings screen the
     * switch carries no name of its own (its only identity is the view id "switch widget"),
     * while the goal's subject matches several containers — including a header that happens
     * to be named exactly "Bluetooth" but does not contain the switch. So each toggle is
     * paired with the **smallest** named element that actually contains it, which is the
     * row the user sees it in.
     *
     * Measured harm from getting this wrong: asked to turn Bluetooth ON while it was already
     * on, no pairing was found, the model was consulted instead, it tapped the toggle, and
     * the phone turned Bluetooth OFF — reporting success.
     */
    private fun resolveToggle(goal: String, elements: List<UiElementInfo>): ToggleGoal? {
        val intent = PlanCompletion.toggleIntent(goal) ?: return null
        val checkables = elements.filter { it.isCheckable }
        if (checkables.isEmpty()) return null
        val named = elements.filter { PlanCompletion.normalize(elementNames(it)).contains(intent.subject) }
        if (named.isEmpty()) return null

        val pairs = checkables.mapNotNull { toggle ->
            val cx = (toggle.bounds.left + toggle.bounds.right) / 2
            val cy = (toggle.bounds.top + toggle.bounds.bottom) / 2
            val holder = named
                .filter { it.bounds.contains(cx, cy) || sameRow(it, toggle) }
                .minByOrNull { it.bounds.width().toLong() * it.bounds.height().toLong() }
            if (holder == null) null else toggle to holder
        }
        val chosen = when {
            pairs.isNotEmpty() -> pairs.first()
            // A control that exposes no name at all is still the only toggle on the screen,
            // and the goal names something on it. Pairing it is strictly safer than letting
            // the model flip an arbitrary control.
            checkables.size == 1 -> checkables.first() to named.first()
            else -> return null
        }
        val toggle = chosen.first
        return ToggleGoal(toggle, intent.wantOn, toggle.isChecked == intent.wantOn)
    }

    private data class ToggleGoal(
        val toggle: UiElementInfo,
        val wantOn: Boolean,
        val satisfied: Boolean
    )

    /** Every name an element answers to, joined for matching. */
    private fun elementNames(el: UiElementInfo): String = listOfNotNull(
        el.text,
        el.contentDescription,
        el.viewId?.substringAfterLast('/')
    ).joinToString(" ")

    /** Same visual row: vertical overlap of at least half the shorter element. */
    private fun sameRow(a: UiElementInfo, b: UiElementInfo): Boolean {
        val overlap = minOf(a.bounds.bottom, b.bounds.bottom) - maxOf(a.bounds.top, b.bounds.top)
        if (overlap <= 0) return false
        return overlap * 2 >= minOf(a.bounds.height(), b.bounds.height())
    }

    /**
     * Whether a tap aimed at [el]'s centre would actually reach something interactive.
     *
     * True when the element itself is clickable/checkable/editable, or when its centre
     * falls inside a clickable container (a label inside a tappable row is a legitimate
     * target — the touch lands on the row). [screenElements] is the full visible set;
     * passing only the ranked five would produce false refusals.
     */
    private fun isTappable(el: ElementInfo, screenElements: List<UiElementInfo>): Boolean {
        if (el.clickable || el.isCheckable || el.isEditable) return true
        val cx = el.centerX
        val cy = el.centerY
        if (cx <= 0 && cy <= 0) return false
        return screenElements.any { other ->
            other.isClickable && other.bounds.contains(cx, cy)
        }
    }

    private fun readElements(svc: PulseAccessibilityService, goal: String): List<ElementInfo> {
        val uiElements = svc.getVisibleElements()
        val dm = context.resources.displayMetrics
        val screenArea = (dm.widthPixels.toLong() * dm.heightPixels.toLong()).toFloat()
        val goalTokens = goal.lowercase().split(Regex("[^a-zA-Z0-9]+")).filter { it.length > 2 }

        fun score(el: UiElementInfo): Float {
            val area = (el.bounds.width().toLong() * el.bounds.height().toLong()).toFloat()
            var s = 0f
            val label = el.effectiveLabel
            if (label.isNotBlank() && label != "Unknown element") s += 2f
            if (el.isClickable) s += 2f
            if (el.isCheckable) s += 3f
            if (el.isSelected) s += 4f
            if (el.isFocused) s += 5f
            if (area < screenArea * 0.25f) s += 1f
            // Goal relevance must be matched against EVERY name an element has, not just
            // the label we display. `effectiveLabel` is text-first, so a control whose
            // visible text is a glyph keeps its real name in contentDescription: the
            // calculator's multiply key shows "×" and is described as "Multiplication".
            // Matching only the display label meant the goal's own control never got the
            // relevance boost and was ranked out of the 5-element window the model sees —
            // measured on device: with the goal "Tap Multiplication" the key was absent
            // from the state, so no model could have chosen it.
            val names = listOfNotNull(
                el.text,
                el.contentDescription,
                el.viewId?.substringAfterLast('/')?.replace('_', ' ')
            ).joinToString(" ").lowercase()
            if (goalTokens.any { it in names }) {
                s += 12f
            }
            return s
        }

        val ranked = uiElements
            .filter { it.bounds.width() > 0 && it.bounds.height() > 0 }
            .sortedWith(
                compareByDescending<UiElementInfo> { score(it) }
                    .thenBy { it.bounds.top }
                    .thenBy { it.bounds.left }
            )
            .take(5)

        return ranked.mapIndexed { idx, it ->
            // A control with no name of its own — a switch usually exposes only its view id
            // ("switch widget") — is identified by the row it sits in. Training states name
            // controls that way ("Alarm tab (active)", "Cart icon (0 items)"), and the model
            // has to be able to tell the user's target from the label it is given.
            val label = if (it.text.isNullOrBlank() && it.contentDescription.isNullOrBlank()) {
                sameRowLabel(it, uiElements) ?: it.effectiveLabel
            } else {
                it.effectiveLabel
            }.ifBlank { "Button" }

            ElementInfo(
                id = idx,
                label = label,
                bounds = intArrayOf(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom),
                clickable = it.isClickable,
                scrollable = it.className.contains("Scroll", ignoreCase = true) || it.className.contains("List", ignoreCase = true),
                className = it.className,
                isChecked = it.isChecked,
                isCheckable = it.isCheckable,
                isSelected = it.isSelected,
                isEditable = it.isEditable,
                isFocused = it.isFocused,
                text = it.text
            )
        }
    }

    /**
     * The label of the row an unnamed control sits in, or null when the row carries none.
     * Matches on the vertical band (the control's centre inside the other element's bounds).
     */
    private fun sameRowLabel(el: UiElementInfo, all: List<UiElementInfo>): String? {
        val cy = (el.bounds.top + el.bounds.bottom) / 2
        val cx = (el.bounds.left + el.bounds.right) / 2
        return all.asSequence()
            .filter { other -> other !== el }
            .filter { other -> !other.text.isNullOrBlank() || !other.contentDescription.isNullOrBlank() }
            .filter { other -> cy >= other.bounds.top && cy <= other.bounds.bottom }
            .sortedBy { other -> kotlin.math.abs((other.bounds.left + other.bounds.right) / 2 - cx) }
            .map { other -> other.effectiveLabel }
            .firstOrNull { it.isNotBlank() }
    }

    private fun prettifyResId(resId: String?): String? {
        if (resId.isNullOrBlank()) return null
        val last = resId.substringAfterLast('/')
        val words = last.split('_').filter { it.isNotBlank() && it.any { c -> !c.isDigit() } }
        val res = words.joinToString(" ").trim()
        return if (res.isNotBlank()) res else null
    }

    private fun buildStateDescription(
        app: String,
        elements: List<ElementInfo>,
        goal: String,
        hist: List<String>
    ): String {
        val visible = elements.take(5)
        val sb = StringBuilder(256)
        sb.append("{\"user_goal\": \"").append(jsonEscape(goal)).append("\", ")
        sb.append("\"activity\": \"").append(jsonEscape(app)).append("\", ")
        sb.append("\"screen_summary\": \"").append(jsonEscape(screenSummary(app, visible))).append("\", ")
        sb.append("\"visible_elements\": {")
        for ((i, el) in visible.withIndex()) {
            if (i > 0) sb.append(", ")
            sb.append("\"elem_").append(i).append("\": \"")
                .append(jsonEscape(describeElement(el))).append("\"")
        }
        sb.append("}, ")
        // Training names the focused element by id ("elem_1") or "none"; this used to be
        // hardcoded to "none" even when an element in the window held focus.
        val focusedId = visible.indexOfFirst { it.isFocused }
            .takeIf { it >= 0 }?.let { "elem_$it" } ?: "none"
        sb.append("\"focused_element\": \"").append(focusedId).append("\", ")
        sb.append("\"last_action\": \"").append(jsonEscape(lastActionText(hist))).append("\"}")
        return sb.toString()
    }

    /**
     * The element as the model expects to read it. Delegates to [StateFormat] so the
     * phrasing matches the training distribution, and passes the element's own text
     * through for filled input fields ("Message input field: 'Type a message...'").
     */
    private fun describeElement(el: ElementInfo): String = StateFormat.describe(
        StateFormat.Element(
            label = el.label,
            className = el.className,
            clickable = el.clickable,
            checkable = el.isCheckable,
            checked = el.isChecked,
            editable = el.isEditable,
            focused = el.isFocused,
            selected = el.isSelected,
            scrollable = el.scrollable,
            text = el.text,
        )
    )

    private fun screenSummary(where: String, visible: List<ElementInfo>): String =
        StateFormat.screenSummary(where, visible.map { describeElement(it) })

    private fun lastActionText(hist: List<String>): String {
        val last = hist.lastOrNull() ?: return "none"
        return PlanCompletion.describeLastAction(last)
    }

    private fun jsonEscape(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun wakeScreenIfNeeded() {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (pm.isInteractive) return
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "pulse:screen"
            )
            wl.acquire(10_000L)
        } catch (e: Exception) {
            Log.w(TAG, "wakeScreen failed", e)
        }
    }

    override fun close() {
        session?.close()
        session = null
    }
}
