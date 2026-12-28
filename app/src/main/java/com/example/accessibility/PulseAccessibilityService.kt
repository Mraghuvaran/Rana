package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class UiElementInfo(
    val text: String?,
    val contentDescription: String?,
    val viewId: String?,
    val isClickable: Boolean,
    val bounds: Rect,
    val className: String,
    val isChecked: Boolean = false,
    val isCheckable: Boolean = false,
    val isSelected: Boolean = false,
    val isEditable: Boolean = false,
    val isEnabled: Boolean = true,
    val isFocused: Boolean = false
) {
    val effectiveLabel: String
        get() = (text?.takeIf { it.isNotBlank() }
            ?: contentDescription?.takeIf { it.isNotBlank() }
            ?: viewId?.substringAfterLast('/')?.replace('_', ' ')?.takeIf { it.isNotBlank() }
            ?: "").trim()
}

@Suppress("DEPRECATION")
class PulseAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "PulseAccessibility"

        private val _instance = MutableStateFlow<PulseAccessibilityService?>(null)
        val instance: StateFlow<PulseAccessibilityService?> = _instance.asStateFlow()

        private val _foregroundPackage = MutableStateFlow<String?>(null)
        val foregroundPackage: StateFlow<String?> = _foregroundPackage.asStateFlow()

        fun isRunning(): Boolean = _instance.value != null

        fun isAccessibilityEnabled(context: Context): Boolean {
            val expectedServiceName = "${context.packageName}/${PulseAccessibilityService::class.java.name}"
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            return enabledServices.split(":").any {
                it.equals(expectedServiceName, ignoreCase = true) ||
                        it.contains(context.packageName) && it.contains("PulseAccessibilityService")
            }
        }

        fun openAccessibilitySettings(context: Context) {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "PulseAccessibilityService connected and active")
        _instance.value = this
        try {
            com.example.ui.floating.FloatingOrbManager.attach(this)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to attach FloatingOrbManager: ${e.message}")
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        if (!pkg.isNullOrBlank() && pkg != packageName) {
            _foregroundPackage.value = pkg
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "PulseAccessibilityService interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.i(TAG, "PulseAccessibilityService destroyed")
        try {
            com.example.ui.floating.FloatingOrbManager.detach()
        } catch (_: Exception) { }
        if (_instance.value == this) {
            _instance.value = null
        }
    }

    // ==========================================
    // UI INSPECTION CAPABILITIES
    // ==========================================

    fun getVisibleElements(): List<UiElementInfo> {
        val root = rootInActiveWindow ?: return emptyList()
        val elements = mutableListOf<UiElementInfo>()
        traverseHierarchy(root, elements, depth = 0)
        return elements
    }

    private fun traverseHierarchy(node: AccessibilityNodeInfo?, list: MutableList<UiElementInfo>, depth: Int) {
        if (node == null || depth > 30) return
        try {
            val rect = Rect()
            node.getBoundsInScreen(rect)

            var text = node.text?.toString()
            val contentDesc = node.contentDescription?.toString()
            val viewId = try { node.viewIdResourceName } catch (_: Exception) { null }

            // Inherit text from child views for compound buttons/clickable containers
            if (node.isClickable && text.isNullOrBlank() && contentDesc.isNullOrBlank()) {
                val childText = findFirstChildText(node, maxDepth = 2)
                if (!childText.isNullOrBlank()) {
                    text = childText
                }
            }

            val isChecked = try { node.isChecked } catch (_: Exception) { false }
            val isCheckable = try { node.isCheckable } catch (_: Exception) { false }
            val isSelected = try { node.isSelected } catch (_: Exception) { false }
            val isEditable = try { node.isEditable } catch (_: Exception) { false }
            val isEnabled = try { node.isEnabled } catch (_: Exception) { true }
            val isFocused = try { node.isFocused } catch (_: Exception) { false }

            if (!text.isNullOrBlank() || !contentDesc.isNullOrBlank() || node.isClickable || isCheckable || isEditable) {
                list.add(
                    UiElementInfo(
                        text = text,
                        contentDescription = contentDesc,
                        viewId = viewId,
                        isClickable = node.isClickable,
                        bounds = rect,
                        className = node.className?.toString() ?: "",
                        isChecked = isChecked,
                        isCheckable = isCheckable,
                        isSelected = isSelected,
                        isEditable = isEditable,
                        isEnabled = isEnabled,
                        isFocused = isFocused
                    )
                )
            }

            for (i in 0 until node.childCount) {
                var child: AccessibilityNodeInfo? = null
                try {
                    child = node.getChild(i)
                    traverseHierarchy(child, list, depth + 1)
                } catch (_: Exception) {
                } finally {
                    try { child?.recycle() } catch (_: Exception) { }
                }
            }
        } catch (_: Exception) { }
    }

    private fun findFirstChildText(node: AccessibilityNodeInfo, maxDepth: Int): String? {
        if (maxDepth <= 0) return null
        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            try {
                val t = child.text?.toString()?.trim()
                if (!t.isNullOrBlank()) return t
                val cd = child.contentDescription?.toString()?.trim()
                if (!cd.isNullOrBlank()) return cd
                val recurse = findFirstChildText(child, maxDepth - 1)
                if (!recurse.isNullOrBlank()) return recurse
            } finally {
                try { child.recycle() } catch (_: Exception) { }
            }
        }
        return null
    }

    data class ScreenState(
        val appLabel: String,
        val packageName: String,
        val activeWindowType: String,
        val focusedLabel: String?,
        val selectedTab: String?,
        val interactiveElements: List<UiElementInfo>,
        val summary: String
    )

    fun getScreenState(): ScreenState {
        val root = rootInActiveWindow
        val pkg = foregroundPackage.value ?: root?.packageName?.toString().orEmpty()
        val appLabel = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrNull() ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }

        val elements = getVisibleElements()
        val focused = elements.firstOrNull { it.isFocused }?.effectiveLabel
        val selectedTab = elements.firstOrNull { it.isSelected }?.effectiveLabel

        val summary = buildString {
            append("Foreground: ").append(appLabel)
            if (!selectedTab.isNullOrBlank()) append(" (Tab: $selectedTab)")
            if (!focused.isNullOrBlank()) append(", Focused: \"$focused\"")
            val toggles = elements.filter { it.isCheckable }
            if (toggles.isNotEmpty()) {
                val toggleDesc = toggles.take(4).joinToString(", ") {
                    "\"${it.effectiveLabel}\": ${if (it.isChecked) "ON" else "OFF"}"
                }
                append(". Toggles: [").append(toggleDesc).append("]")
            }
            val keyActions = elements.filter { it.isClickable && !it.isCheckable && it.effectiveLabel.isNotBlank() }
            if (keyActions.isNotEmpty()) {
                append(". Key controls: [").append(keyActions.take(8).joinToString(", ") { it.effectiveLabel }).append("]")
            }
        }

        return ScreenState(
            appLabel = appLabel,
            packageName = pkg,
            activeWindowType = if (root?.className?.contains("Dialog", true) == true) "Dialog" else "Application",
            focusedLabel = focused,
            selectedTab = selectedTab,
            interactiveElements = elements,
            summary = summary
        )
    }

    /**
     * Finds nodes whose visible text or content description contains [text].
     *
     * The framework's [AccessibilityNodeInfo.findAccessibilityNodeInfosByText]
     * is deliberately *not* the primary source: it matches View-based apps
     * (Settings, Calendar) but returns nothing at all for Compose text, while
     * the manual walk sees both. Matching must agree with what [getVisibleElements]
     * reports, otherwise a label that is visibly on screen answers "not on screen"
     * — which is exactly how `Tap <label>` silently degraded inside Compose apps.
     * The framework pass is kept only as a fallback for nodes the walk skips.
     */
    fun findNodesByText(text: String): List<AccessibilityNodeInfo> {
        val root = rootInActiveWindow ?: return emptyList()
        if (text.isBlank()) return emptyList()
        val matches = mutableListOf<AccessibilityNodeInfo>()
        collectByText(root, text, matches, depth = 0)
        if (matches.isNotEmpty()) {
            // Prefer visible, clickable matches first so "Tap Send" hits the button,
            // not a hidden template node carrying the same string.
            return matches.sortedWith(
                compareByDescending<AccessibilityNodeInfo> {
                    try { it.isVisibleToUser } catch (_: Exception) { false }
                }.thenByDescending {
                    try { it.isClickable } catch (_: Exception) { false }
                }
            )
        }
        return try { root.findAccessibilityNodeInfosByText(text) } catch (_: Exception) { emptyList() }
    }

    private fun collectByText(
        node: AccessibilityNodeInfo?,
        needle: String,
        out: MutableList<AccessibilityNodeInfo>,
        depth: Int,
    ) {
        if (node == null || depth > 30) return
        try {
            val haystack = buildString {
                node.text?.toString()?.let { append(it).append('\n') }
                node.contentDescription?.toString()?.let { append(it).append('\n') }
            }
            if (haystack.contains(needle, ignoreCase = true)) {
                // Ownership transfers to `out`; do NOT recycle here.
                out.add(AccessibilityNodeInfo.obtain(node))
            }
            for (i in 0 until node.childCount) {
                var child: AccessibilityNodeInfo? = null
                try {
                    child = node.getChild(i)
                    collectByText(child, needle, out, depth + 1)
                } catch (_: Exception) {
                } finally {
                    try { child?.recycle() } catch (_: Exception) { }
                }
            }
        } catch (_: Exception) { }
    }

    /** Visible text on screen, top-to-bottom, de-duplicated. For "read screen". */
    fun getScreenTexts(maxChars: Int = 800): String {
        val root = rootInActiveWindow ?: return ""
        val seen = LinkedHashSet<String>()
        collectTexts(root, seen, depth = 0)
        val joined = seen.joinToString(". ").take(maxChars)
        return joined.ifBlank { "" }
    }

    private fun collectTexts(node: AccessibilityNodeInfo?, out: LinkedHashSet<String>, depth: Int) {
        if (node == null || depth > 30 || out.size > 60) return
        try {
            val t = node.text?.toString()?.trim()
            if (!t.isNullOrBlank() && t.length in 2..140) out.add(t)
            val cd = node.contentDescription?.toString()?.trim()
            if (!cd.isNullOrBlank() && cd.length in 2..140 && cd != t) out.add(cd)
            for (i in 0 until node.childCount) {
                var child: AccessibilityNodeInfo? = null
                try {
                    child = node.getChild(i)
                    collectTexts(child, out, depth + 1)
                } catch (_: Exception) {
                } finally {
                    try { child?.recycle() } catch (_: Exception) { }
                }
            }
        } catch (_: Exception) { }
    }

    fun findNodesByViewId(viewId: String): List<AccessibilityNodeInfo> {
        val root = rootInActiveWindow ?: return emptyList()
        return root.findAccessibilityNodeInfosByViewId(viewId)
    }

    // ==========================================
    // ACTIONS & GESTURES DISPATCH
    // ==========================================

    suspend fun tap(x: Float, y: Float): Boolean = suspendCancellableCoroutine { continuation ->
        val path = Path().apply {
            moveTo(x, y)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.d(TAG, "Gesture completed successfully at ($x, $y)")
                if (continuation.isActive) continuation.resume(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "Gesture cancelled at ($x, $y)")
                if (continuation.isActive) continuation.resume(false)
            }
        }, null)

        if (!dispatched && continuation.isActive) {
            Log.e(TAG, "dispatchGesture returned false")
            continuation.resume(false)
        }
    }

    suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 300L
    ): Boolean = suspendCancellableCoroutine { continuation ->
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(100L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.d(TAG, "Swipe completed ($startX, $startY) -> ($endX, $endY)")
                if (continuation.isActive) continuation.resume(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "Swipe cancelled")
                if (continuation.isActive) continuation.resume(false)
            }
        }, null)

        if (!dispatched && continuation.isActive) {
            continuation.resume(false)
        }
    }

    fun clickNode(node: AccessibilityNodeInfo): Boolean {
        // Try clicking target node
        try {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        } catch (_: Exception) { }

        // Try climbing parent tree for clickable container
        try {
            var parent = node.parent
            var hops = 0
            while (parent != null && hops < 6) {
                try {
                    if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true
                    }
                } catch (_: Exception) { }
                val next = try { parent.parent } catch (_: Exception) { null }
                parent = next
                hops++
            }
        } catch (_: Exception) { }

        // No blind gesture fallback: dispatchGesture(true) only means "dispatched",
        // not "tapped the right control", and callers reported it as success.
        // A miss must stay a miss so the engine can fail honestly.
        return false
    }

    fun longClickNode(node: AccessibilityNodeInfo): Boolean {
        return try {
            if (node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true
            var parent = try { node.parent } catch (_: Exception) { null }
            var hops = 0
            while (parent != null && hops < 4) {
                try {
                    if (parent.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true
                } catch (_: Exception) { }
                parent = try { parent.parent } catch (_: Exception) { null }
                hops++
            }
            false
        } catch (_: Exception) { false }
    }

    fun longClickByText(text: String): Boolean {
        val matches = findNodesByText(text)
        try {
            val target = matches.firstOrNull() ?: return false
            return longClickNode(target)
        } finally {
            matches.forEach { try { it.recycle() } catch (_: Exception) { } }
        }
    }

    /** Scrolls the nearest scrollable container. forward=true = scroll down. */
    fun scrollOnce(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val scroller = findScrollable(root, depth = 0)
        return try {
            scroller?.performAction(
                if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            ) == true
        } catch (_: Exception) { false }
    }

    private fun findScrollable(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 25) return null
        try {
            if (node.isScrollable && node.isVisibleToUser && node.isEnabled) {
                return AccessibilityNodeInfo.obtain(node)
            }
            for (i in 0 until node.childCount) {
                var child: AccessibilityNodeInfo? = null
                try {
                    child = node.getChild(i)
                    val hit = findScrollable(child, depth + 1)
                    if (hit != null) return hit
                } catch (_: Exception) {
                } finally {
                    try { child?.recycle() } catch (_: Exception) { }
                }
            }
        } catch (_: Exception) { }
        return null
    }

    fun inputText(node: AccessibilityNodeInfo, text: String): Boolean {
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    /**
     * Finds the text field the user would expect us to type into.
     *
     * Looking the field up by the literal strings "Search"/"Type"/"Message" does not
     * work: an empty search box has no text and no content description, so it never
     * appeared in [getVisibleElements] and could not be matched. This walks the tree
     * for an actual editable node instead, preferring one that already has focus.
     */
    fun findEditableNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        collectEditable(root, candidates, depth = 0)
        val hit = candidates.firstOrNull {
            try { it.isFocused } catch (_: Exception) { false }
        } ?: candidates.firstOrNull()
        // Recycle the losers; ownership of `hit` transfers to the caller.
        candidates.forEach { if (it != hit) try { it.recycle() } catch (_: Exception) { } }
        return hit
    }

    private fun collectEditable(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (node == null || depth > 30) return
        try {
            val isEditable = try { node.isEditable } catch (_: Exception) { false } ||
                node.className?.toString()?.contains("EditText", ignoreCase = true) == true
            val usable = try { node.isEnabled && node.isVisibleToUser } catch (_: Exception) { false }
            if (isEditable && usable) {
                out.add(AccessibilityNodeInfo.obtain(node))
            }
            for (i in 0 until node.childCount) {
                var child: AccessibilityNodeInfo? = null
                try {
                    child = node.getChild(i)
                    collectEditable(child, out, depth + 1)
                } catch (_: Exception) {
                } finally {
                    try { child?.recycle() } catch (_: Exception) { }
                }
            }
        } catch (_: Exception) { }
    }

    /**
     * Waits briefly for a text field to appear.
     *
     * Revealing a collapsed search bar is not just a tap: the tap often *navigates*
     * (Settings' bar opens a whole `SearchActivity`), so the EditText lands a beat
     * later. A single fixed sleep either wastes time or gives up too early — this
     * polls. Must be called off the main thread (blocking); use
     * [awaitEditableNodeSuspend] from coroutines.
     */
    fun awaitEditableNode(timeoutMs: Long = 1_500L): AccessibilityNodeInfo? {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            // Never block the UI thread: do one immediate lookup only.
            return findEditableNode()
        }
        findEditableNode()?.let { return it }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            try { Thread.sleep(150) } catch (_: InterruptedException) { return null }
            findEditableNode()?.let { return it }
        }
        return null
    }

    /** Coroutine-friendly variant: polls with delay instead of Thread.sleep. */
    suspend fun awaitEditableNodeSuspend(timeoutMs: Long = 1_500L): AccessibilityNodeInfo? {
        findEditableNode()?.let { return it }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(150)
            findEditableNode()?.let { return it }
        }
        return null
    }

    /** Focuses the field before writing, otherwise ACTION_SET_TEXT is a no-op. */
    fun focusAndInputText(node: AccessibilityNodeInfo, text: String): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return inputText(node, text)
    }

    /** Submits the field (the keyboard's "search"/"go" key). API 30+ only. */
    fun submitText(node: AccessibilityNodeInfo): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return false
        return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    fun clickByText(text: String): Boolean {
        val matches = findNodesByText(text)
        if (matches.isEmpty()) return false
        return try {
            clickNode(matches.first())
        } finally {
            matches.forEach { try { it.recycle() } catch (_: Exception) { } }
        }
    }

    fun globalHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun globalBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun globalRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun openQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
    fun openPowerDialog(): Boolean = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
    fun lockScreen(): Boolean {
        return try {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            } else false
        } catch (_: Exception) { false }
    }
    fun takeScreenshot(): Boolean {
        return try {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            } else false
        } catch (_: Exception) { false }
    }

    /**
     * Captures the current screen in memory via Android 11+ (API 30+) Accessibility API.
     * Does not trigger camera sounds, permission dialogs, or gallery writes.
     */
    suspend fun captureScreenBitmap(): Bitmap? = suspendCancellableCoroutine { continuation ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            continuation.resume(null)
            return@suspendCancellableCoroutine
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshotResult: ScreenshotResult) {
                        try {
                            val hardwareBuffer = screenshotResult.hardwareBuffer
                            val colorSpace = screenshotResult.colorSpace
                            val bmp = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                            val softwareCopy = bmp?.copy(Bitmap.Config.ARGB_8888, false)
                            hardwareBuffer.close()
                            executor.shutdown()
                            if (continuation.isActive) continuation.resume(softwareCopy)
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to copy screenshot bitmap", e)
                            executor.shutdown()
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.w(TAG, "takeScreenshot failed with code $errorCode")
                        executor.shutdown()
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "takeScreenshot invocation error", e)
            executor.shutdown()
            if (continuation.isActive) continuation.resume(null)
        }
    }

    /**
     * Compresses and downscales a bitmap to JPEG Base64 string for VLM inference.
     */
    fun compressBitmapToBase64(bitmap: Bitmap, maxDim: Int = 800, quality: Int = 75): String? {
        return try {
            val width = bitmap.width
            val height = bitmap.height
            val scale = if (width > maxDim || height > maxDim) {
                val maxSide = maxOf(width, height)
                maxDim.toFloat() / maxSide
            } else 1.0f

            val targetW = (width * scale).toInt().coerceAtLeast(1)
            val targetH = (height * scale).toInt().coerceAtLeast(1)

            val scaled = if (scale < 1.0f) {
                Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
            } else bitmap

            val stream = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, stream)
            val bytes = stream.toByteArray()
            if (scaled != bitmap) scaled.recycle()
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (e: Exception) {
            Log.e(TAG, "compressBitmapToBase64 failed", e)
            null
        }
    }
}
