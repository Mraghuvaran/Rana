package com.example

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.example.accessibility.UiElementInfo
import com.example.agent.visual.ActionVerificationResult
import com.example.agent.visual.ScreenSnapshot
import com.example.agent.visual.VisualVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VisualVerifierTest {

    @Test
    fun `identical bitmaps report zero visual difference`() {
        val b1 = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val b2 = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        b1.eraseColor(Color.WHITE)
        b2.eraseColor(Color.WHITE)

        val diff = VisualVerifier.computeVisualDifference(b1, b2)
        assertEquals(0f, diff, 0.001f)
    }

    @Test
    fun `completely different bitmaps report high visual difference`() {
        val b1 = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val b2 = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        b1.eraseColor(Color.BLACK)
        b2.eraseColor(Color.WHITE)

        val diff = VisualVerifier.computeVisualDifference(b1, b2)
        assertTrue("Difference should be near 100%", diff > 0.95f)
    }

    @Test
    fun `verifyTransition detects no change when state is identical`() {
        val before = ScreenSnapshot(
            foregroundPackage = "com.android.settings",
            screenText = "Settings"
        )
        val after = ScreenSnapshot(
            foregroundPackage = "com.android.settings",
            screenText = "Settings"
        )

        val result = VisualVerifier.verifyTransition("Tap Search", before, after)
        assertFalse(result.isConfidentSuccess)
        assertFalse(result.hasVisualChange)
        assertFalse(result.hasStructuralChange)
        assertEquals("No visible change detected", result.verificationNote)
    }

    @Test
    fun `verifyTransition detects package switch`() {
        val before = ScreenSnapshot(
            foregroundPackage = "com.example.app",
            screenText = "Home"
        )
        val after = ScreenSnapshot(
            foregroundPackage = "com.sec.android.app.clockpackage",
            screenText = "Alarm"
        )

        val result = VisualVerifier.verifyTransition("Open Clock", before, after)
        assertTrue(result.isConfidentSuccess)
        assertTrue(result.foregroundPackageChanged)
        assertEquals("com.sec.android.app.clockpackage", result.newForegroundPackage)
        assertTrue(result.verificationNote.contains("com.sec.android.app.clockpackage"))
    }

    @Test
    fun `verifyTransition detects newly appeared elements`() {
        val beforeElements = listOf(
            UiElementInfo(text = "Save", contentDescription = null, viewId = null, isClickable = true, bounds = Rect(), className = "Button")
        )
        val afterElements = listOf(
            UiElementInfo(text = "Save", contentDescription = null, viewId = null, isClickable = true, bounds = Rect(), className = "Button"),
            UiElementInfo(text = "Alarm set for 7:00 AM", contentDescription = null, viewId = null, isClickable = false, bounds = Rect(), className = "TextView")
        )

        val before = ScreenSnapshot(
            elements = beforeElements,
            foregroundPackage = "com.sec.android.app.clockpackage",
            screenText = "Save"
        )
        val after = ScreenSnapshot(
            elements = afterElements,
            foregroundPackage = "com.sec.android.app.clockpackage",
            screenText = "Save Alarm set for 7:00 AM"
        )

        val result = VisualVerifier.verifyTransition("Tap: Save", before, after)
        assertTrue(result.isConfidentSuccess)
        assertTrue(result.hasStructuralChange)
        assertTrue(result.verificationNote.contains("Alarm set for 7:00 AM"))
    }
}
