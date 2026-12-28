package com.example.agent.visual

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.example.accessibility.PulseAccessibilityService
import com.example.accessibility.UiElementInfo
import kotlinx.coroutines.delay
import kotlin.math.abs

data class ScreenSnapshot(
    val timestamp: Long = System.currentTimeMillis(),
    val bitmap: Bitmap? = null,
    val elements: List<UiElementInfo> = emptyList(),
    val foregroundPackage: String? = null,
    val screenText: String = ""
)

data class ActionVerificationResult(
    val hasVisualChange: Boolean,
    val visualDiffRatio: Float,
    val hasStructuralChange: Boolean,
    val elementDiffSummary: String,
    val foregroundPackageChanged: Boolean,
    val newForegroundPackage: String?,
    val isConfidentSuccess: Boolean,
    val verificationNote: String
)

object VisualVerifier {
    private const val TAG = "VisualVerifier"

    /**
     * Captures a complete snapshot of the screen (in-memory bitmap + accessibility node tree).
     */
    suspend fun captureSnapshot(service: PulseAccessibilityService?): ScreenSnapshot {
        if (service == null) return ScreenSnapshot()
        val elements = try { service.getVisibleElements() } catch (_: Exception) { emptyList() }
        val screenText = try { service.getScreenTexts(400) } catch (_: Exception) { "" }
        val pkg = PulseAccessibilityService.foregroundPackage.value
        val bitmap = try { service.captureScreenBitmap() } catch (_: Exception) { null }
        return ScreenSnapshot(
            bitmap = bitmap,
            elements = elements,
            foregroundPackage = pkg,
            screenText = screenText
        )
    }

    /**
     * Waits for the screen UI to settle after an action or transition.
     * Polls until the accessibility hierarchy stabilizes or timeout is reached.
     */
    suspend fun awaitSettledState(
        service: PulseAccessibilityService?,
        initialDelayMs: Long = 300L,
        maxWaitMs: Long = 1000L
    ): ScreenSnapshot {
        delay(initialDelayMs)
        if (service == null) return ScreenSnapshot()

        val deadline = System.currentTimeMillis() + (maxWaitMs - initialDelayMs).coerceAtLeast(100L)
        var lastCount = -1
        var snapshot = captureSnapshot(service)

        while (System.currentTimeMillis() < deadline) {
            val count = snapshot.elements.size
            if (count > 0 && count == lastCount) {
                return snapshot
            }
            lastCount = count
            delay(150L)
            val newSnap = captureSnapshot(service)
            snapshot.bitmap?.recycle()
            snapshot = newSnap
        }
        return snapshot
    }

    /**
     * Compares before and after snapshots to verify whether the action took effect on screen.
     */
    fun verifyTransition(
        actionTitle: String,
        before: ScreenSnapshot,
        after: ScreenSnapshot
    ): ActionVerificationResult {
        var visualDiffRatio = 0.0f
        var hasVisualChange = false

        if (before.bitmap != null && after.bitmap != null && !before.bitmap.isRecycled && !after.bitmap.isRecycled) {
            visualDiffRatio = computeVisualDifference(before.bitmap, after.bitmap)
            hasVisualChange = visualDiffRatio > 0.015f // > 1.5% pixels changed
        }

        val pkgChanged = before.foregroundPackage != null &&
                after.foregroundPackage != null &&
                before.foregroundPackage != after.foregroundPackage

        val beforeElementsCount = before.elements.size
        val afterElementsCount = after.elements.size
        val beforeTexts = before.elements.mapNotNull { it.text ?: it.contentDescription }.toSet()
        val afterTexts = after.elements.mapNotNull { it.text ?: it.contentDescription }.toSet()

        val newTexts = afterTexts - beforeTexts
        val removedTexts = beforeTexts - afterTexts
        val textChanged = before.screenText != after.screenText || newTexts.isNotEmpty() || removedTexts.isNotEmpty()
        val hasStructuralChange = pkgChanged || abs(beforeElementsCount - afterElementsCount) > 0 || textChanged

        // Generate concise, informative verification note
        val note = buildString {
            if (pkgChanged) {
                append("App switched to ${after.foregroundPackage}. ")
            }
            if (visualDiffRatio > 0f) {
                val pct = (visualDiffRatio * 100).toInt()
                append("Visual change: $pct%. ")
            }
            if (newTexts.isNotEmpty()) {
                val sampleNew = newTexts.take(3).joinToString(", ")
                append("New on screen: [$sampleNew]. ")
            }
        }.trim()

        val isSuccess = hasVisualChange || hasStructuralChange || pkgChanged

        return ActionVerificationResult(
            hasVisualChange = hasVisualChange,
            visualDiffRatio = visualDiffRatio,
            hasStructuralChange = hasStructuralChange,
            elementDiffSummary = "elements: $beforeElementsCount -> $afterElementsCount, new: ${newTexts.size}",
            foregroundPackageChanged = pkgChanged,
            newForegroundPackage = after.foregroundPackage,
            isConfidentSuccess = isSuccess,
            verificationNote = if (note.isBlank()) {
                if (isSuccess) "State updated" else "No visible change detected"
            } else note
        )
    }

    /**
     * Fast downsampled pixel diff computation across a sampled grid (3,200 points).
     * Runs in <2ms on modern mobile CPU.
     */
    fun computeVisualDifference(b1: Bitmap, b2: Bitmap): Float {
        if (b1.isRecycled || b2.isRecycled) return 0f
        return try {
            val width = minOf(b1.width, b2.width)
            val height = minOf(b1.height, b2.height)
            if (width <= 0 || height <= 0) return 0f

            val sampleCols = 40
            val sampleRows = 80
            val stepX = (width / sampleCols).coerceAtLeast(1)
            val stepY = (height / sampleRows).coerceAtLeast(1)

            var diffCount = 0
            var totalSampled = 0

            for (y in 0 until height step stepY) {
                for (x in 0 until width step stepX) {
                    val p1 = b1.getPixel(x, y)
                    val p2 = b2.getPixel(x, y)
                    if (pixelDiff(p1, p2) > 30) {
                        diffCount++
                    }
                    totalSampled++
                }
            }

            if (totalSampled == 0) 0f else (diffCount.toFloat() / totalSampled.toFloat())
        } catch (e: Exception) {
            Log.e(TAG, "computeVisualDifference error", e)
            0f
        }
    }

    private fun pixelDiff(c1: Int, c2: Int): Int {
        val r = abs(Color.red(c1) - Color.red(c2))
        val g = abs(Color.green(c1) - Color.green(c2))
        val b = abs(Color.blue(c1) - Color.blue(c2))
        return (r + g + b) / 3
    }
}
