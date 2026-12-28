package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.example.mobilerun.MobileActionExecutor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Executor intent assertions. The agent (LLM) understands intent and emits
 * structured colon-payload steps; these tests pin what the executor does with
 * them — real intents for navigation/camera/calls, and honest FAILURE_PREFIX
 * lines when the device genuinely cannot comply.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PulseAgentRobolectricTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun lastStartedActivity(): Intent {
        val intent = shadowOf(context as Application).nextStartedActivity
        assertNotNull("an intent should have been started", intent)
        return intent
    }

    @Test
    fun `navigate step fires the google navigation deep link`() = runTest {
        val result = MobileActionExecutor.executeStepAction(
            context = context, stepTitle = "Navigate to: Airport",
            targetApp = "Maps", payloadPreview = null
        )
        val intent = lastStartedActivity()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("google.navigation:q=Airport", intent.dataString)
        assertTrue(result.contains("Airport"))
    }

    @Test
    fun `bare navigate step opens the map without a destination`() = runTest {
        val result = MobileActionExecutor.executeStepAction(
            context = context, stepTitle = "Navigate",
            targetApp = "Maps", payloadPreview = null
        )
        assertEquals("Opened Maps", result)
        assertEquals("geo:0,0", lastStartedActivity().dataString)
    }

    @Test
    fun `selfie step opens image capture with front-camera extras`() = runTest {
        val result = MobileActionExecutor.executeStepAction(
            context = context, stepTitle = "Take a selfie",
            targetApp = "Camera", payloadPreview = null
        )
        val intent = lastStartedActivity()
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, intent.action)
        assertEquals(1, intent.getIntExtra("android.intent.extras.CAMERA_FACING", -1))
        assertTrue(intent.getBooleanExtra("android.intent.extra.USE_FRONT_CAMERA", false))
        assertTrue("never claim the photo was taken, was: $result", result.contains("tap the shutter"))
    }

    @Test
    fun `photo step opens image capture without front-camera extras`() = runTest {
        MobileActionExecutor.executeStepAction(
            context = context, stepTitle = "Take a photo",
            targetApp = "Camera", payloadPreview = null
        )
        val intent = lastStartedActivity()
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, intent.action)
        assertFalse(intent.hasExtra("android.intent.extras.CAMERA_FACING"))
    }

    @Test
    fun `dialable number dials directly without a contacts lookup`() = runTest {
        MobileActionExecutor.executeStepAction(
            context = context, stepTitle = "Call: 911",
            targetApp = "Phone", payloadPreview = null
        )
        val intent = lastStartedActivity()
        assertTrue(
            "expected a call intent, was ${intent.action}",
            intent.action == Intent.ACTION_CALL || intent.action == Intent.ACTION_DIAL
        )
        assertEquals("tel:911", intent.dataString)
    }

    @Test
    fun `unresolvable contact name fails honestly instead of dialing`() = runTest {
        val result = MobileActionExecutor.executeStepAction(
            context = context, stepTitle = "Call: Zzznotacontact",
            targetApp = "Phone", payloadPreview = null
        )
        assertTrue(
            "expected an honest failure, was: $result",
            result.startsWith(MobileActionExecutor.FAILURE_PREFIX)
        )
    }
}
