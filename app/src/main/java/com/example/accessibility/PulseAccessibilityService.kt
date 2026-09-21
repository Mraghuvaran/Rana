package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
    val className: String
)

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
        traverseHierarchy(root, elements)
        return elements
    }

    private fun traverseHierarchy(node: AccessibilityNodeInfo?, list: MutableList<UiElementInfo>) {
        if (node == null) return
        val rect = Rect()
        node.getBoundsInScreen(rect)

        val text = node.text?.toString()
        val contentDesc = node.contentDescription?.toString()
        val viewId = node.viewIdResourceName

        if (!text.isNullOrBlank() || !contentDesc.isNullOrBlank() || node.isClickable) {
            list.add(
                UiElementInfo(
                    text = text,
                    contentDescription = contentDesc,
                    viewId = viewId,
                    isClickable = node.isClickable,
                    bounds = rect,
                    className = node.className?.toString() ?: ""
                )
            )
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            traverseHierarchy(child, list)
        }
    }

    fun findNodesByText(text: String): List<AccessibilityNodeInfo> {
        val root = rootInActiveWindow ?: return emptyList()
        return root.findAccessibilityNodeInfosByText(text)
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
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }

        // Try climbing parent tree for clickable container
        var parent = node.parent
        while (parent != null) {
            if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            parent = parent.parent
        }

        // Fall back to tap at center coordinate
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val cx = rect.centerX().toFloat()
        val cy = rect.centerY().toFloat()
        val path = Path().apply { moveTo(cx, cy) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun inputText(node: AccessibilityNodeInfo, text: String): Boolean {
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    fun clickByText(text: String): Boolean {
        val matches = findNodesByText(text)
        val target = matches.firstOrNull() ?: return false
        return clickNode(target)
    }

    fun globalHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun globalBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun globalRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
}
