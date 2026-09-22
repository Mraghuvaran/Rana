package com.example.mobilerun

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.util.Log
import com.example.accessibility.PulseAccessibilityService
import kotlinx.coroutines.delay

object MobileActionExecutor {
    private const val TAG = "MobileActionExecutor"

    /**
     * Prefix a return value with this to tell [MobilerunExecutionEngine] that the
     * step genuinely did not happen. Without it the engine marked every step
     * COMPLETED, so a failed lookup was indistinguishable from a real action.
     */
    const val FAILURE_PREFIX = "FAILED: "

    private var isTorchOn = false

    private const val YOUTUBE_PKG = "com.google.android.youtube"
    private const val WHATSAPP_PKG = "com.whatsapp"

    /**
     * Common spoken names mapped to real package names. Matching a human name
     * against `packageName.contains(name)` does not work: "phone" appears in no
     * dialer package, and "music" matches unrelated apps.
     */
    private val APP_ALIASES = mapOf(
        "phone" to listOf("com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer"),
        "dialer" to listOf("com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer"),
        "youtube" to listOf(YOUTUBE_PKG),
        "whatsapp" to listOf(WHATSAPP_PKG),
        "maps" to listOf("com.google.android.apps.maps"),
        "settings" to listOf("com.android.settings"),
        "messages" to listOf("com.google.android.apps.messaging", "com.samsung.android.messaging"),
        "sms" to listOf("com.google.android.apps.messaging", "com.samsung.android.messaging"),
        "gmail" to listOf("com.google.android.gm"),
        "mail" to listOf("com.google.android.gm"),
        "email" to listOf("com.google.android.gm"),
        "camera" to listOf("com.android.camera", "com.google.android.GoogleCamera", "com.samsung.android.camera"),
        "clock" to listOf("com.google.android.deskclock", "com.android.deskclock", "com.samsung.android.app.clockpack"),
        "spotify" to listOf("com.spotify.music"),
        "chrome" to listOf("com.android.chrome"),
        "browser" to listOf("com.android.chrome"),
        "photos" to listOf("com.google.android.apps.photos"),
        "gallery" to listOf("com.google.android.apps.photos", "com.samsung.android.gallery3d"),
        "calendar" to listOf("com.google.android.calendar", "com.samsung.android.calendar"),
        "calculator" to listOf("com.google.android.calculator", "com.android.calculator2"),
        "contacts" to listOf("com.android.contacts", "com.google.android.contacts", "com.samsung.android.app.contacts")
    )

    suspend fun executeStepAction(
        context: Context?,
        stepTitle: String,
        targetApp: String?,
        payloadPreview: String?
    ): String {
        val service = PulseAccessibilityService.instance.value
        val lowerStep = stepTitle.lowercase()

        // 1. Phone call. Resolves the spoken name against the real contact list
        //    before dialing, and refuses to dial when the name cannot be resolved.
        if ((lowerStep.contains("dial") || lowerStep.contains("call")) && context != null) {
            return placeCall(context, payloadPreview, targetApp)
        }

        // 2. Hardware Toggles (Flashlight)
        if ((lowerStep.contains("flashlight") || lowerStep.contains("torch")) && context != null) {
            try {
                val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                val cameraId = cameraManager?.cameraIdList?.firstOrNull()
                if (cameraManager != null && cameraId != null) {
                    isTorchOn = !isTorchOn
                    cameraManager.setTorchMode(cameraId, isTorchOn)
                    return "Toggled hardware flashlight ${if (isTorchOn) "ON" else "OFF"}"
                }
                return "${FAILURE_PREFIX}no camera with a torch was found on this device"
            } catch (e: Exception) {
                Log.w(TAG, "Camera flashlight toggle: ${e.message}")
                return "${FAILURE_PREFIX}the flashlight could not be toggled (${e.message})"
            }
        }

        // 3. Hardware Timer / Alarm Intent
        if ((lowerStep.contains("timer") || lowerStep.contains("countdown")) && context != null) {
            try {
                val durationSec = extractSeconds(stepTitle)
                val timerIntent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, durationSec)
                    putExtra(AlarmClock.EXTRA_MESSAGE, "Pulse Assistant Timer")
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(timerIntent)
                return "Armed system countdown timer for $durationSec seconds"
            } catch (e: Exception) {
                Log.w(TAG, "Timer intent error: ${e.message}")
                return "${FAILURE_PREFIX}no clock app accepted the timer request"
            }
        }

        // 3b. Hardware volume. Parsed from the request and reported back at the level
        //     the platform actually accepted, never at the level that was asked for.
        if (lowerStep.contains("volume") && context != null) {
            return setVolume(context, stepTitle, payloadPreview)
        }

        // 3c. Radios this app is not allowed to change. Say so plainly and open the
        //     right settings page rather than pretending the toggle happened.
        if ((lowerStep.contains("bluetooth") || lowerStep.contains("wifi") ||
                lowerStep.contains("wi-fi") || lowerStep.contains("airplane")) && context != null
        ) {
            val what = if (lowerStep.contains("bluetooth")) "Bluetooth" else "Wi-Fi"
            return try {
                val action = if (what == "Bluetooth") Settings.ACTION_BLUETOOTH_SETTINGS else Settings.ACTION_WIFI_SETTINGS
                context.startActivity(newTask(Intent(action)))
                "${FAILURE_PREFIX}Android does not let this app change $what itself — the $what settings page was opened instead"
            } catch (e: Exception) {
                "${FAILURE_PREFIX}$what could not be changed by this app (${e.message})"
            }
        }

        // 4. App Launching / Switching / Deep-link search
        if (isLaunchStep(lowerStep, targetApp)) {
            if (context != null && targetApp != null) {
                val launched = launchAppOrIntent(context, targetApp, payloadPreview)
                delay(1200) // Give OS time to bring target window to foreground
                if (!launched) {
                    return "${FAILURE_PREFIX}no installed app matched \"$targetApp\""
                }
                return foregroundReport(targetApp)
            }
        }

        // 5. Direct On-Screen Accessibility Interaction
        if (service != null) {
            val visibleNodes = service.getVisibleElements()
            Log.d(TAG, "Screen inspection found ${visibleNodes.size} visible elements")

            // Global gestures
            if (lowerStep.contains("press home") || lowerStep.contains("go home")) {
                service.globalHome()
                return "Dispatched Home key via Accessibility"
            }
            if (lowerStep.contains("press back") || lowerStep.contains("go back")) {
                service.globalBack()
                return "Dispatched Back key via Accessibility"
            }

            // Text input injection into whatever field is actually editable.
            //
            // Matched on the work the step is doing, not on one exact phrase: the
            // planner writes "Searching for …" and "Finding Rahul", neither of which
            // contains the literal "search for", so those steps used to fall through
            // and fail for no reason.
            // Text after a colon is what this step wants typed; without one the step
            // inherits the task payload. That distinction is what makes "Search for
            // contact: Rahul" type the contact instead of the message body.
            val inlineText = stepTitle.substringAfter(':', "").trim().takeIf { it.isNotBlank() }
            val textToType = inlineText ?: payloadPreview

            if ((lowerStep.contains("type") || lowerStep.contains("enter") ||
                    lowerStep.contains("search") || lowerStep.contains("find") ||
                    lowerStep.contains("look up") || lowerStep.contains("draft") ||
                    lowerStep.contains("compose") || lowerStep.contains("write") ||
                    lowerStep.contains("recipient")) &&
                !textToType.isNullOrBlank()
            ) {
                // A collapsed search bar (Settings, Play Store, most apps) is a plain
                // view until it is tapped: there may be no EditText in the tree yet,
                // so this reported "no editable text field" for a field that was one
                // tap away. Reveal it, then look again before giving up.
                val field = service.findEditableNode() ?: run {
                    if (!service.clickByText("search")) null
                    // Revealing navigates (Settings opens a whole SearchActivity), so
                    // the real field arrives a beat later: poll rather than guess a delay.
                    else service.awaitEditableNode()
                }
                if (field == null) return "${FAILURE_PREFIX}no editable text field was on screen"

                if (!service.focusAndInputText(field, textToType)) {
                    // This field is a launcher, not an editor: Settings' homepage bar
                    // takes focus but rejects ACTION_SET_TEXT. Tap it to open the real
                    // search screen and type into whatever that reveals.
                    service.clickNode(field)
                    val editor = service.awaitEditableNode()
                    if (editor == null || !service.focusAndInputText(editor, textToType)) {
                        return "${FAILURE_PREFIX}the text field refused input"
                    }
                    service.submitText(editor)
                    return "Typed \"${textToType.take(40)}\" into the active field"
                }
                service.submitText(field)
                return "Typed \"${textToType.take(40)}\" into the active field"
            }

            // Click / Tap execution
            if (lowerStep.contains("click") || lowerStep.contains("tap") || lowerStep.contains("select") || lowerStep.contains("send")) {
                // The step names its own control first: "Tap Save" must try "Save",
                // not whatever the task payload happens to start with. The match is
                // case-insensitive — "Tap Create" has a capital T, and a case-sensitive
                // substringAfter silently kept the whole line, matched nothing, and
                // fell through to a guess that opened the wrong screen entirely.
                val labelStart = when {
                    lowerStep.contains("tap") -> lowerStep.indexOf("tap") + 3
                    lowerStep.contains("click") -> lowerStep.indexOf("click") + 5
                    else -> -1
                }
                val rawLabel = if (labelStart in 0 until stepTitle.length) {
                    stepTitle.substring(labelStart)
                } else {
                    ""
                }
                val stepLabel = rawLabel.trim().trimStart(' ', '.', ',', ':')
                    .trimEnd('.', ',', ':')
                    .removePrefix("on ").trim()
                    .takeIf { it.isNotBlank() && !it.equals(stepTitle, ignoreCase = true) }

                val words = listOfNotNull(
                    stepLabel,
                    payloadPreview?.split(" ")?.firstOrNull(),
                    targetApp,
                    "Send",
                    "Search",
                    "Navigate",
                    "Directions",
                    "Start",
                    "Play",
                    "Create",
                    "Save",
                    "Done"
                ).distinct()

                for (word in words) {
                    if (service.clickByText(word)) {
                        return "Tapped on \"$word\" on screen"
                    }
                }

                // Deliberately no blind fallback tap here. Tapping the first clickable
                // node in traversal order hits an arbitrary control and then reported
                // success; an honest miss is better than a confident wrong tap.
                return "${FAILURE_PREFIX}none of the expected controls were on screen"
            }

            return "${FAILURE_PREFIX}screen inspected but nothing on screen matched this step"
        }

        // No screen control and no context: we genuinely cannot act.
        delay(650)
        return "${FAILURE_PREFIX}could not act on $targetApp — screen control is not enabled"
    }

    // ------------------------------------------------------------------ calling

    private fun placeCall(context: Context, contactName: String?, targetApp: String?): String {
        val name = contactName?.trim().orEmpty().ifBlank { targetApp?.takeIf { it != "Phone" }?.trim() }
        if (name.isNullOrBlank()) {
            return "${FAILURE_PREFIX}no contact name was given, so there is nobody to call"
        }

        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return "${FAILURE_PREFIX}contact access is not granted, so \"$name\" cannot be looked up"
        }

        val number = resolveContactNumber(context, name)
            ?: return "${FAILURE_PREFIX}no contact named \"$name\" was found on this device"

        return try {
            val canCallDirectly =
                context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val action = if (canCallDirectly) Intent.ACTION_CALL else Intent.ACTION_DIAL
            val intent = Intent(action, Uri.parse("tel:${Uri.encode(number)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            if (canCallDirectly) {
                "Calling $name"
            } else {
                "Opened the dialer for $name — tap the call button to connect"
            }
        } catch (e: Exception) {
            Log.w(TAG, "Dial intent error: ${e.message}")
            "${FAILURE_PREFIX}the dialer could not be opened (${e.message})"
        }
    }

    /**
     * Looks a spoken name up in the device contact list. An exact display-name match
     * wins; otherwise the first partial match is used. Returns null when contacts
     * are unreadable or nothing matches.
     */
    private fun resolveContactNumber(context: Context, name: String): String? {
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        return try {
            context.contentResolver.query(uri, projection, selection, arrayOf("%$name%"), null)?.use { cursor ->
                val nameIdx =
                    cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIdx =
                    cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                var firstMatch: String? = null
                while (cursor.moveToNext()) {
                    val display = cursor.getString(nameIdx) ?: continue
                    val number = cursor.getString(numberIdx) ?: continue
                    if (display.equals(name, ignoreCase = true)) return@use number
                    if (firstMatch == null) firstMatch = number
                }
                firstMatch
            }
        } catch (e: Exception) {
            Log.w(TAG, "Contact lookup failed for \"$name\": ${e.message}")
            null
        }
    }

    // ----------------------------------------------------------------- launching

    /**
     * Launches an app by spoken name or display label. Public so the on-device bridge
     * can reuse the exact same resolution the agent uses, rather than growing a second,
     * subtly different app lookup.
     *
     * @return an honest result line — [FAILURE_PREFIX] when nothing matched.
     */
    fun launchApp(context: Context, appName: String, query: String? = null): String {
        return try {
            if (launchAppOrIntent(context, appName, query)) {
                "Launched $appName" + (query?.takeIf { it.isNotBlank() }?.let { " with \"$it\"" } ?: "")
            } else {
                "${FAILURE_PREFIX}no installed app matched \"$appName\""
            }
        } catch (e: Exception) {
            Log.e(TAG, "launchApp failed for $appName: ${e.message}")
            "${FAILURE_PREFIX}the launch of \"$appName\" failed (${e.message})"
        }
    }

    private val BROWSER_PACKAGES = setOf(
        "com.android.chrome", "com.google.android.apps.chrome", "org.mozilla.firefox",
        "com.android.browser", "com.brave.browser", "com.microsoft.emmx"
    )

    /**
     * Targets that are meant to be answered on the web. When no app matches, the
     * launch path opens a web search instead of failing, and [foregroundReport]
     * says so rather than pretending an app opened.
     */
    private val WEB_SEARCH_TARGETS = setOf("flight search")

    /** Launcher / SystemUI — never the answer to "what came to the front?". */
    private val SHELL_PACKAGES = setOf(
        "com.android.systemui", "com.google.android.apps.nexuslauncher",
        "com.android.launcher", "com.android.launcher3", "com.android.settings"
    )

    /**
     * Whether a step is genuinely asking to *launch* something.
     *
     * Matching on the bare word "open" was not enough: "Open chat thread with Rahul"
     * re-launched the whole app and then reported the chat as opened — a success the
     * agent never achieved. A step qualifies only when it names the app it wants, or
     * is short enough that it cannot be about anything else.
     */
    private fun isLaunchStep(lowerStep: String, targetApp: String?): Boolean {
        val launchVerb = lowerStep.contains("launch") || lowerStep.contains("open") ||
            lowerStep.contains("locate") || lowerStep.contains("switch to") ||
            lowerStep.contains("bring up")
        if (!launchVerb) return false

        val app = targetApp?.lowercase()
        if (app != null && lowerStep.contains(app)) return true

        // "Opening flight aggregator" names no other object. "Open chat thread with
        // Rahul" does, and must fall through to the on-screen path instead of
        // quietly counting as a launched chat.
        return lowerStep.trim().split(Regex("\\s+")).size <= 4
    }

    /**
     * Describes what actually came to the front after a launch.
     *
     * A missing app silently falling back to a browser used to be reported as
     * `Foreground active: com.android.chrome (WhatsApp)` — true words that read as a
     * success. If a browser opened for a non-browser request, the step failed and says why.
     */
    private fun foregroundReport(targetApp: String): String {
        // The cached StateFlow lags behind the window that just came forward (it is
        // updated from accessibility events), and on a freshly launched app it can
        // still name the launcher or SystemUI. Ask the active window directly, and
        // never report a shell process as "the app that opened".
        val service = PulseAccessibilityService.instance.value
        val activePkg = try {
            service?.rootInActiveWindow?.packageName?.toString()
        } catch (e: Exception) {
            null
        }
        val foreground = (activePkg ?: PulseAccessibilityService.foregroundPackage.value)
            ?.takeIf { it !in SHELL_PACKAGES }

        if (targetApp.lowercase() in WEB_SEARCH_TARGETS && foreground in BROWSER_PACKAGES) {
            return "No flight app installed — opened a web search for the request instead"
        }

        if (foreground == null) {
            return "Launched $targetApp (the window it opened could not be confirmed)"
        }

        val targetIsBrowser = targetApp.contains("chrome", ignoreCase = true) ||
            targetApp.contains("browser", ignoreCase = true)

        return if (foreground in BROWSER_PACKAGES && !targetIsBrowser) {
            "${FAILURE_PREFIX}the app \"$targetApp\" is not installed — a web page opened in its place"
        } else {
            "Foreground is $foreground (requested $targetApp)"
        }
    }

    /** Sets media volume and reports the level the platform actually accepted. */
    private fun setVolume(context: Context, stepTitle: String, payload: String?): String {
        return try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE)
                    as? android.media.AudioManager
                ?: return "${FAILURE_PREFIX}this device exposed no audio service"
            val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            val current = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            val text = "$stepTitle ${payload ?: ""}".lowercase()

            val asked = Regex("""(\d{1,3})\s*(?:%|percent)?""")
                .find(text)?.groupValues?.get(1)?.toIntOrNull()
            val level = when {
                asked != null && asked in 0..100 -> (asked * max + 99) / 100
                text.contains("mute") -> 0
                text.contains("up") || text.contains("increase") ||
                    text.contains("raise") || text.contains("louder") -> current + max.coerceAtLeast(1)
                text.contains("down") || text.contains("decrease") ||
                    text.contains("lower") || text.contains("quieter") -> current - max.coerceAtLeast(1)
                else -> return "${FAILURE_PREFIX}no volume level was given — say a level, e.g. \"set volume to 40%\""
            }.coerceIn(0, max)

            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, level, 0)
            val actual = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            "Media volume is now $actual of $max"
        } catch (e: Exception) {
            "${FAILURE_PREFIX}the volume could not be changed (${e.message})"
        }
    }

    private fun extractSeconds(text: String): Int {
        val num = Regex("""\d+""").find(text)?.value?.toIntOrNull() ?: 10
        return if (text.contains("hour", ignoreCase = true)) {
            num * 3600
        } else if (text.contains("min", ignoreCase = true)) {
            num * 60
        } else {
            num
        }
    }

    private fun launchAppOrIntent(context: Context, appName: String, query: String?): Boolean {
        return try {
            val lower = appName.lowercase()
            val q = query?.trim()?.takeIf { it.isNotBlank() }
            val intent = when {
                lower.contains("youtube") -> youtubeIntent(context, q)
                lower.contains("whatsapp") -> context.packageManager.getLaunchIntentForPackage(WHATSAPP_PKG)
                    ?: newTask(Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/")))
                lower.contains("map") || lower.contains("navigation") ->
                    newTask(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(q ?: "nearby")}")))
                lower.contains("spotify") || lower.contains("music") -> spotifyIntent(context, q)
                lower.contains("calendar") ->
                    newTask(Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.calendar/time/")))
                lower.contains("setting") -> newTask(Intent(Settings.ACTION_SETTINGS))
                else -> findLaunchIntentByLabel(context, lower)
            }

            if (intent != null) {
                context.startActivity(intent)
                true
            } else {
                // No app for this target, but the task is explicitly a web search
                // ("compare flights"). Searching the web is what the request asked
                // for; failing because no airline app is installed would be pedantic.
                if (lower in WEB_SEARCH_TARGETS && !q.isNullOrBlank()) {
                    context.startActivity(
                        newTask(Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", q))
                    )
                    true
                } else {
                    false
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch app $appName: ${e.message}")
            false
        }
    }

    private fun youtubeIntent(context: Context, query: String?): Intent? {
        if (query.isNullOrBlank()) {
            return context.packageManager.getLaunchIntentForPackage(YOUTUBE_PKG)
                ?: newTask(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com")))
        }
        val encoded = Uri.encode(query)
        // Prefer the app's own deep link when YouTube is installed, so playback stays
        // in the app rather than opening a browser.
        val installed = context.packageManager.getLaunchIntentForPackage(YOUTUBE_PKG) != null
        return if (installed) {
            newTask(Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube://results?search_query=$encoded")))
        } else {
            newTask(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")))
        }
    }

    private fun spotifyIntent(context: Context, query: String?): Intent? {
        return if (query.isNullOrBlank()) {
            context.packageManager.getLaunchIntentForPackage("com.spotify.music")
        } else {
            newTask(Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:${Uri.encode(query)}")))
        }
    }

    private fun newTask(intent: Intent): Intent =
        intent.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    /**
     * Resolves a spoken app name to something launchable, by alias first and then by
     * the app's own display label. Matching the label is what makes "open Firefox"
     * work; the previous implementation only compared against package names.
     */
    private fun findLaunchIntentByLabel(context: Context, name: String): Intent? {
        val pm = context.packageManager

        APP_ALIASES[name]?.forEach { pkg ->
            pm.getLaunchIntentForPackage(pkg)?.let { return it }
        }

        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = try {
            pm.queryIntentActivities(mainIntent, 0)
        } catch (e: Exception) {
            emptyList()
        }

        val best = activities
            .mapNotNull { info ->
                val label = try {
                    info.loadLabel(pm).toString()
                } catch (e: Exception) {
                    ""
                }
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val l = label.lowercase()
                val score = when {
                    l == name -> 3
                    l.startsWith(name) -> 2
                    l.contains(name) -> 1
                    pkg.lowercase().contains(name) -> 1
                    else -> 0
                }
                if (score > 0) Triple(score, label, pkg) else null
            }
            .sortedByDescending { it.first }
            .firstOrNull()

        return best?.let { pm.getLaunchIntentForPackage(it.third) }
    }
}
