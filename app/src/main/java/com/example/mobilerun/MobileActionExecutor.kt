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

        // 2. Hardware Toggles (Flashlight). The requested direction wins over the
        //    cached toggle: "turn on" means on even if our last write said on already.
        //    CameraManager exposes no torch query, so the cache is only a fallback
        //    for bare "toggle/flashlight" requests.
        if ((lowerStep.contains("flashlight") || lowerStep.contains("torch")) && context != null) {
            try {
                val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                val cameraId = try {
                    cameraManager?.cameraIdList?.firstOrNull { id ->
                        try {
                            cameraManager.getCameraCharacteristics(id)
                                .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                        } catch (_: Exception) { false }
                    } ?: cameraManager?.cameraIdList?.firstOrNull()
                } catch (_: Exception) { null }
                if (cameraManager != null && cameraId != null) {
                    val wantOn = when {
                        lowerStep.contains("turn on") || lowerStep.contains("switch on") ||
                            lowerStep.contains("enable") || lowerStep.contains("open") ||
                            lowerStep.contains("start") -> true
                        lowerStep.contains("turn off") || lowerStep.contains("switch off") ||
                            lowerStep.contains("disable") || lowerStep.contains("close") ||
                            lowerStep.contains("stop") -> false
                        else -> !isTorchOn
                    }
                    cameraManager.setTorchMode(cameraId, wantOn)
                    isTorchOn = wantOn
                    return "Flashlight is now ${if (wantOn) "ON" else "OFF"}"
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

        // 3d. Alarms. SET_ALARM needs its normal permission (declared in manifest);
        //     without it the intent throws Permission Denial even though Clock handles it.
        if (lowerStep.contains("alarm") && context != null) {
            return try {
                val (hour, minute) = parseAlarmTime(stepTitle, payloadPreview)
                if (hour == null || minute == null) {
                    "${FAILURE_PREFIX}no alarm time was understood — say e.g. \"set an alarm for 7:30 AM\""
                } else {
                    val alarmIntent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        putExtra(AlarmClock.EXTRA_MESSAGE, "Pulse alarm")
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(alarmIntent)
                    "Opened the Clock app to set an alarm for %02d:%02d".format(hour, minute)
                }
            } catch (e: Exception) {
                "${FAILURE_PREFIX}the alarm could not be set (${e.message})"
            }
        }

        // 3e. SMS via the default messenger (no SEND_SMS needed: ACTION_SENDTO + user taps send).
        if ((lowerStep.contains("sms") || lowerStep.contains("text message") ||
                (lowerStep.contains("text ") && lowerStep.contains(":"))) && context != null
        ) {
            return sendSms(context, stepTitle, payloadPreview)
        }

        // 3f. Email compose via Gmail / any mail app.
        if ((lowerStep.contains("email") || lowerStep.contains("e-mail") ||
                lowerStep.contains("compose mail")) && context != null
        ) {
            return composeEmail(context, stepTitle, payloadPreview)
        }

        // 3g. Create contact.
        if ((lowerStep.contains("create contact") || lowerStep.contains("add contact") ||
                lowerStep.contains("save contact") || lowerStep.contains("new contact")) && context != null
        ) {
            return try {
                val name = stepTitle.substringAfter(':', "").trim()
                    .takeIf { it.isNotBlank() } ?: payloadPreview?.trim().orEmpty()
                val insert = Intent(Intent.ACTION_INSERT).apply {
                    type = ContactsContract.Contacts.CONTENT_TYPE
                    if (name.isNotBlank()) putExtra(ContactsContract.Intents.Insert.NAME, name)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(insert)
                if (name.isNotBlank()) "Opened Contacts to create \"$name\"" else "Opened Contacts to create a new contact"
            } catch (e: Exception) {
                "${FAILURE_PREFIX}the contact could not be created (${e.message})"
            }
        }

        // 3h. Calendar event insert (system picker — user confirms date/time there).
        if ((lowerStep.contains("calendar") || lowerStep.contains("calendar event") ||
                lowerStep.contains("schedule event") || lowerStep.contains("add event")) && context != null
        ) {
            return try {
                val title = stepTitle.substringAfter(':', "").trim()
                    .takeIf { it.isNotBlank() } ?: payloadPreview?.trim().orEmpty()
                    .takeIf { it.isNotBlank() } ?: "New event"
                val insert = Intent(Intent.ACTION_INSERT).apply {
                    data = android.provider.CalendarContract.Events.CONTENT_URI
                    putExtra(android.provider.CalendarContract.Events.TITLE, title.take(120))
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(insert)
                "Opened Calendar to create \"$title\""
            } catch (e: Exception) {
                "${FAILURE_PREFIX}the calendar event could not be opened (${e.message})"
            }
        }

        // 3i. URLs + web search.
        if ((lowerStep.contains("open url") || lowerStep.contains("open link") ||
                lowerStep.contains("go to ") || lowerStep.contains("browse to") ||
                lowerStep.contains("web search") || lowerStep.contains("search the web") ||
                lowerStep.contains("google for") || lowerStep.startsWith("search ") ||
                lowerStep.startsWith("google ")) && context != null
        ) {
            return openUrlOrWebSearch(context, stepTitle, payloadPreview)
        }

        // 3j. Brightness / Do-not-disturb: privileged APIs; try when permitted,
        //     otherwise open the right settings page and fail honestly.
        if ((lowerStep.contains("brightness") || lowerStep.contains("do not disturb") ||
                lowerStep.contains("dnd") || lowerStep.contains("silent mode")) && context != null
        ) {
            return applyDisplayOrDnd(context, stepTitle, payloadPreview)
        }

        // 3k. Media transport keys (play/pause/next/previous). Needs a live media
        //     session; without one there is nothing to command.
        if ((lowerStep.contains("pause music") || lowerStep.contains("resume music") ||
                lowerStep.contains("next song") || lowerStep.contains("previous song") ||
                lowerStep.contains("next track") || lowerStep.contains("previous track") ||
                lowerStep == "play" || lowerStep == "pause" || lowerStep.contains("media ")) && context != null
        ) {
            return mediaKey(context, lowerStep)
        }

        // 3l. App info / uninstall (system confirms uninstall itself).
        if ((lowerStep.contains("app info") || lowerStep.contains("app details") ||
                lowerStep.contains("uninstall")) && context != null
        ) {
            return appInfoOrUninstall(context, stepTitle, targetApp, payloadPreview)
        }

        // 3m. System Settings & Permission Requests
        if ((lowerStep.contains("permission") || lowerStep.contains("accessibility setting") ||
                lowerStep.contains("open settings:") || lowerStep.startsWith("open settings for") ||
                lowerStep.contains("enable screen control") || lowerStep.contains("grant permission")) && context != null
        ) {
            return handleSettingsOrPermission(context, stepTitle, lowerStep)
        }

        // 4. App Launching / Switching / Deep-link search
        if (isLaunchStep(lowerStep, targetApp)) {
            if (context != null) {
                val appToLaunch = targetApp?.takeIf { it.isNotBlank() && it != "Pulse Agent" && it != "Device" }
                    ?: stepTitle.removePrefix("Open ").removePrefix("open ")
                        .removePrefix("Launch ").removePrefix("launch ")
                        .removePrefix("Start ").removePrefix("start ").trim()
                if (appToLaunch.isNotBlank()) {
                    val launched = launchAppOrIntent(context, appToLaunch, payloadPreview)
                    if (!launched) {
                        return "${FAILURE_PREFIX}no installed app matched \"$appToLaunch\""
                    }
                    return pollForegroundReport(appToLaunch)
                }
            }
        }

        // 5. Direct On-Screen Accessibility Interaction
        if (service != null) {
            val visibleNodes = service.getVisibleElements()
            Log.d(TAG, "Screen inspection found ${visibleNodes.size} visible elements")

            // Global gestures
            if (lowerStep.contains("press home") || lowerStep.contains("go home") ||
                lowerStep == "home" || lowerStep.contains("go to home screen")
            ) {
                service.globalHome()
                return "Pressed Home"
            }
            if (lowerStep.contains("press back") || lowerStep.contains("go back") ||
                lowerStep == "back"
            ) {
                service.globalBack()
                return "Pressed Back"
            }
            if (lowerStep.contains("recent") || lowerStep.contains("overview") ||
                lowerStep.contains("app switcher")
            ) {
                service.globalRecents()
                return "Opened recent apps"
            }
            if (lowerStep.contains("notification") && (lowerStep.contains("open") || lowerStep.contains("show") || lowerStep.contains("pull"))) {
                service.openNotifications()
                return "Opened notifications"
            }
            if (lowerStep.contains("quick setting") || lowerStep.contains("quick panel") ||
                lowerStep.contains("control center") || lowerStep.contains("control centre")
            ) {
                service.openQuickSettings()
                return "Opened quick settings"
            }
            if (lowerStep.contains("screenshot") || lowerStep.contains("screen shot") ||
                lowerStep.contains("capture screen")
            ) {
                val ok = try { service.takeScreenshot() } catch (_: Exception) { false }
                return if (ok) "Took a screenshot"
                else "${FAILURE_PREFIX}the screenshot gesture was not accepted on this device"
            }
            if (lowerStep.contains("scroll") || lowerStep.contains("swipe up") ||
                lowerStep.contains("swipe down") || lowerStep.contains("scroll down") ||
                lowerStep.contains("scroll up")
            ) {
                val forward = !(lowerStep.contains("scroll up") || lowerStep.contains("swipe down") ||
                    lowerStep.contains("scroll to top"))
                repeat(if (lowerStep.contains("a lot") || lowerStep.contains("twice")) 2 else 1) {
                    service.scrollOnce(forward)
                    delay(350)
                }
                return if (forward) "Scrolled down" else "Scrolled up"
            }
            if (lowerStep.contains("long-press") || lowerStep.contains("long press") ||
                lowerStep.contains("longpress") || lowerStep.contains("hold down") ||
                lowerStep.contains("touch and hold")
            ) {
                val label = stepTitle.substringAfter(':', "").trim()
                    .takeIf { it.isNotBlank() }
                    ?: extractTapLabel(stepTitle, lowerStep)
                if (!label.isNullOrBlank() && service.longClickByText(label)) {
                    return "Long-pressed \"$label\""
                }
                return "${FAILURE_PREFIX}nothing labelled \"$label\" was on screen to hold"
            }
            if (lowerStep.contains("read screen") || lowerStep.contains("what's on screen") ||
                lowerStep.contains("whats on screen") || lowerStep.contains("describe screen") ||
                lowerStep.contains("read the screen")
            ) {
                val text = try { service.getScreenTexts() } catch (_: Exception) { "" }
                return if (text.isBlank()) {
                    "${FAILURE_PREFIX}the screen had no readable text"
                } else {
                    "On screen: ${text.take(400)}"
                }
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
            if (lowerStep.contains("click") || lowerStep.contains("tap") || lowerStep.contains("select") || lowerStep.contains("send") || lowerStep.contains("press") || lowerStep.contains("open chat")) {
                // The step names its own control first: "Tap Save" must try "Save",
                // not whatever the task payload happens to start with. The match is
                // case-insensitive — "Tap Create" has a capital T, and a case-sensitive
                // substringAfter silently kept the whole line, matched nothing, and
                // fell through to a guess that opened the wrong screen entirely.
                // Only the step label plus one payload-derived candidate are tried:
                // the old broad list ("Search", "Navigate", "Play", …) tapped
                // confident wrong buttons.
                val stepLabel = extractTapLabel(stepTitle, lowerStep)

                val payloadWord = payloadPreview?.split(" ")?.firstOrNull()
                    ?.trim()?.trim('.', ',', ':', '"')
                    ?.takeIf { it.length in 2..24 }

                val candidates = listOfNotNull(stepLabel, payloadWord).distinct()
                    .filter { it.length in 1..40 }

                for (word in candidates) {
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
        if (lowerStep.contains("notification") || lowerStep.contains("quick setting") ||
            lowerStep.contains("quick panel") || lowerStep.contains("control center") ||
            lowerStep.contains("recent app") || lowerStep.contains("recents") ||
            lowerStep.contains("home") || lowerStep.contains("back") ||
            lowerStep.contains("screenshot")
        ) return false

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
            // "Up" is one step, not a full-scale jump: the old code added `max`,
            // pinning every "volume up" straight to 100%.
            val step = (max / 7).coerceAtLeast(1)
            val level = when {
                asked != null && asked in 0..100 -> (asked * max + 99) / 100
                text.contains("mute") -> 0
                text.contains("unmute") -> (max / 2).coerceAtLeast(1)
                text.contains("up") || text.contains("increase") ||
                    text.contains("raise") || text.contains("louder") -> current + step
                text.contains("down") || text.contains("decrease") ||
                    text.contains("lower") || text.contains("quieter") -> current - step
                text.contains("max") -> max
                else -> return "${FAILURE_PREFIX}no volume level was given — say a level, e.g. \"set volume to 40%\""
            }.coerceIn(0, max)

            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, level, 0)
            val actual = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            "Media volume is now $actual of $max"
        } catch (e: Exception) {
            "${FAILURE_PREFIX}the volume could not be changed (${e.message})"
        }
    }

    /** Index-free tap label extraction (see click branch). Shared with long-press. */
    private fun extractTapLabel(stepTitle: String, lowerStep: String): String? {
        // Prefer explicit "…: <label>" first — "Tap: Save" must not parse as "Tap".
        val afterColon = stepTitle.substringAfter(':', "").trim()
            .trimEnd('.', ',', ':')
            .takeIf { it.isNotBlank() && it.length <= 40 }
        if (afterColon != null && !afterColon.equals(stepTitle, ignoreCase = true)) return afterColon
        val verbIdx = listOf("long-press", "long press", "tap", "click", "press", "select", "open chat")
            .firstNotNullOfOrNull { v ->
                val i = lowerStep.indexOf(v)
                if (i >= 0) i + v.length else null
            } ?: return null
        if (verbIdx !in 0 until stepTitle.length) return null
        return stepTitle.substring(verbIdx).trim().trimStart(' ', '.', ',', ':')
            .trimEnd('.', ',', ':')
            .removePrefix("on ").removePrefix("the ").trim()
            .takeIf { it.isNotBlank() && it.length <= 40 && !it.equals(stepTitle, ignoreCase = true) }
    }

    private fun parseAlarmTime(stepTitle: String, payload: String?): Pair<Int?, Int?> {
        val text = "$stepTitle ${payload ?: ""}"
        // "7:30 AM", "19:45", "7 am", "7 in the morning"
        Regex("""(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?""", RegexOption.IGNORE_CASE)
            .findAll(text).forEach { m ->
                var h = m.groupValues[1].toIntOrNull() ?: return@forEach
                val min = m.groupValues[2].toIntOrNull() ?: 0
                val ap = m.groupValues[3].lowercase()
                if (h in 0..23 && min in 0..59) {
                    if (ap.startsWith("p") && h < 12) h += 12
                    if (ap.startsWith("a") && h == 12) h = 0
                    // Skip durations ("5 minute timer") leaking in: alarm steps name a clock time.
                    if (h == 0 && min == 0) return@forEach
                    return h to min
                }
            }
        return null to null
    }

    private fun sendSms(context: Context, stepTitle: String, payload: String?): String {
        val afterColon = stepTitle.substringAfter(':', "").trim()
        val body: String?
        val who: String?
        if (afterColon.isNotBlank()) {
            // "Send SMS to Priya: I'll be late" — recipient is before the colon in the
            // step, body after it. Fall back to payload when the step has no colon.
            val stepHead = stepTitle.substringBefore(':')
            who = Regex("""(?i)(?:to|text|message|sms)\s+([A-Za-z][A-Za-z'.\- ]{1,30})""")
                .find(stepHead)?.groupValues?.getOrNull(1)?.trim()
                ?: payload?.substringBefore(':')?.trim()?.takeIf { it.isNotBlank() }
            body = afterColon
        } else {
            who = payload?.trim()?.takeIf { it.isNotBlank() }
            body = payload?.trim()
        }
        val name = who?.trim().orEmpty().ifBlank { null }
        if (name.isNullOrBlank()) return "${FAILURE_PREFIX}no contact name was given for the text"
        if (body.isNullOrBlank()) return "${FAILURE_PREFIX}no message text was given — say e.g. \"text Priya: I'll be late\""
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return "${FAILURE_PREFIX}contact access is not granted, so \"$name\" cannot be looked up"
        }
        val number = resolveContactNumber(context, name)
            ?: return "${FAILURE_PREFIX}no contact named \"$name\" was found on this device"
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}")).apply {
                putExtra("sms_body", body.take(500))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Opened messages to text $name — tap send to deliver"
        } catch (e: Exception) {
            "${FAILURE_PREFIX}the messaging app could not be opened (${e.message})"
        }
    }

    private fun composeEmail(context: Context, stepTitle: String, payload: String?): String {
        val raw = (stepTitle.substringAfter(':', "").trim().takeIf { it.isNotBlank() }
            ?: payload?.trim().orEmpty())
        val addr = Regex("""[\w.+-]+@[\w-]+\.[\w.]+""").find(raw)?.value
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${addr ?: ""}")).apply {
                if (raw.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, raw.take(120))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            if (addr != null) "Opened email to $addr" else "Opened email compose"
        } catch (e: Exception) {
            "${FAILURE_PREFIX}the email app could not be opened (${e.message})"
        }
    }

    private fun openUrlOrWebSearch(context: Context, stepTitle: String, payload: String?): String {
        val raw = (stepTitle.substringAfter(':', "").trim().takeIf { it.isNotBlank() }
            ?: stepTitle.removePrefix("Search for ").removePrefix("search for ")
                .removePrefix("Search ").removePrefix("search ")
                .removePrefix("Google for ").removePrefix("google for ")
                .removePrefix("Google ").removePrefix("google ").trim().takeIf { it.isNotBlank() }
            ?: payload?.trim().orEmpty()).trim()
        if (raw.isBlank()) return "${FAILURE_PREFIX}no link or search query was given"
        val url = when {
            raw.startsWith("http", ignoreCase = true) -> raw
            Regex("""^[\w-]+(\.[\w-]+)+\s*(/.*)?$""").matches(raw.split(" ").first()) ->
                "https://" + raw.split(" ").first()
            else -> null
        }
        return try {
            if (url != null) {
                context.startActivity(newTask(Intent(Intent.ACTION_VIEW, Uri.parse(url))))
                "Opened $url"
            } else {
                context.startActivity(newTask(Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", raw)))
                "Searched the web for \"$raw\""
            }
        } catch (e: Exception) {
            "${FAILURE_PREFIX}the browser could not be opened (${e.message})"
        }
    }

    private fun applyDisplayOrDnd(context: Context, stepTitle: String, payload: String?): String {
        val text = "$stepTitle ${payload ?: ""}".lowercase()
        if (text.contains("brightness")) {
            val asked = Regex("""(\d{1,3})\s*(?:%|percent)?""").find(text)
                ?.groupValues?.get(1)?.toIntOrNull()
            if (asked != null && asked in 5..100) {
                return try {
                    if (!android.provider.Settings.System.canWrite(context)) {
                        context.startActivity(newTask(Intent(Settings.ACTION_DISPLAY_SETTINGS)))
                        return "${FAILURE_PREFIX}changing brightness needs write-settings permission — display settings opened instead"
                    }
                    android.provider.Settings.System.putInt(
                        context.contentResolver,
                        android.provider.Settings.System.SCREEN_BRIGHTNESS,
                        (asked * 255 + 99) / 100
                    )
                    "Brightness set to about $asked%"
                } catch (e: Exception) {
                    "${FAILURE_PREFIX}brightness could not be changed (${e.message})"
                }
            }
            return try {
                context.startActivity(newTask(Intent(Settings.ACTION_DISPLAY_SETTINGS)))
                "${FAILURE_PREFIX}no brightness level was given — display settings opened instead"
            } catch (e: Exception) {
                "${FAILURE_PREFIX}brightness could not be changed (${e.message})"
            }
        }
        // DND
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
            val wantOn = !(text.contains("turn off") || text.contains("disable") || text.contains("allow"))
            if (nm != null && nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(
                    if (wantOn) android.app.NotificationManager.INTERRUPTION_FILTER_NONE
                    else android.app.NotificationManager.INTERRUPTION_FILTER_ALL
                )
                "Do-not-disturb is now ${if (wantOn) "ON" else "OFF"}"
            } else {
                context.startActivity(newTask(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)))
                "${FAILURE_PREFIX}do-not-disturb needs policy access — its settings page opened instead"
            }
        } catch (e: Exception) {
            "${FAILURE_PREFIX}do-not-disturb could not be changed (${e.message})"
        }
    }

    private fun mediaKey(context: Context, lowerStep: String): String {
        return try {
            if (android.os.Build.VERSION.SDK_INT < 33) {
                return "${FAILURE_PREFIX}media keys need a newer system on this device"
            }
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
                ?: return "${FAILURE_PREFIX}this device exposed no audio service"
            val code = when {
                lowerStep.contains("next") -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                lowerStep.contains("previous") -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                lowerStep.contains("pause") -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                else -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
            val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)
            val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)
            audio.dispatchMediaKeyEvent(down)
            audio.dispatchMediaKeyEvent(up)
            when (code) {
                android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> "Skipped to the next track"
                android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "Went back a track"
                android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> "Paused playback"
                else -> "Toggled playback"
            }
        } catch (e: Exception) {
            "${FAILURE_PREFIX}no active media session accepted the key (${e.message})"
        }
    }

    private fun appInfoOrUninstall(
        context: Context,
        stepTitle: String,
        targetApp: String?,
        payload: String?
    ): String {
        val lower = stepTitle.lowercase()
        val name = (stepTitle.substringAfter(':', "").trim().takeIf { it.isNotBlank() }
            ?: payload?.trim().orEmpty().substringBefore(':').trim()
            ?: targetApp?.trim().orEmpty()).trim()
        if (name.isBlank()) return "${FAILURE_PREFIX}no app name was given"
        val pm = context.packageManager
        val pkg = APP_ALIASES[name.lowercase()]?.firstOrNull { p ->
            try { pm.getLaunchIntentForPackage(p) != null } catch (_: Exception) { false }
        } ?: try {
            val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val acts = pm.queryIntentActivities(main, 0)
            acts.firstOrNull {
                try { it.loadLabel(pm).toString().equals(name, ignoreCase = true) } catch (_: Exception) { false }
            }?.activityInfo?.packageName
        } catch (_: Exception) { null }
        if (pkg.isNullOrBlank()) return "${FAILURE_PREFIX}no installed app matched \"$name\""
        return try {
            if (lower.contains("uninstall") || lower.contains("remove app") || lower.contains("delete app")) {
                context.startActivity(
                    newTask(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
                )
                "Opened the uninstall prompt for \"$name\" — confirm there to remove it"
            } else {
                context.startActivity(
                    newTask(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
                )
                "Opened app info for \"$name\""
            }
        } catch (e: Exception) {
            "${FAILURE_PREFIX}the app screen could not be opened (${e.message})"
        }
    }

    /**
     * Foreground poll instead of a fixed sleep: the window usually lands in
     * 200-600ms, so a flat 1200ms wasted nearly a second on every launch.
     */
    private suspend fun pollForegroundReport(targetApp: String, timeoutMs: Long = 2_500L): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last = foregroundReport(targetApp)
        while (System.currentTimeMillis() < deadline) {
            if (!last.contains("could not be confirmed")) return last
            delay(250)
            last = foregroundReport(targetApp)
        }
        return last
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

    private fun handleSettingsOrPermission(context: Context, stepTitle: String, lowerStep: String): String {
        return try {
            val (action, uri) = when {
                lowerStep.contains("accessibility") || lowerStep.contains("screen control") ->
                    Settings.ACTION_ACCESSIBILITY_SETTINGS to null
                lowerStep.contains("notification") || lowerStep.contains("dnd") ->
                    Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS to null
                lowerStep.contains("wifi") || lowerStep.contains("wi-fi") ->
                    Settings.ACTION_WIFI_SETTINGS to null
                lowerStep.contains("bluetooth") ->
                    Settings.ACTION_BLUETOOTH_SETTINGS to null
                lowerStep.contains("display") || lowerStep.contains("brightness") ->
                    Settings.ACTION_DISPLAY_SETTINGS to null
                lowerStep.contains("sound") || lowerStep.contains("volume") ->
                    Settings.ACTION_SOUND_SETTINGS to null
                lowerStep.contains("contact") || lowerStep.contains("permission") || lowerStep.contains("grant") ->
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS to Uri.parse("package:${context.packageName}")
                else ->
                    Settings.ACTION_SETTINGS to null
            }
            val intent = Intent(action).apply {
                if (uri != null) data = uri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Opened settings for ${stepTitle.substringAfter(':', stepTitle).trim()}"
        } catch (e: Exception) {
            "${FAILURE_PREFIX}could not open requested settings (${e.message})"
        }
    }
}
