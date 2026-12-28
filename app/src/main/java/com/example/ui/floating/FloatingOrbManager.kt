package com.example.ui.floating

import android.animation.ValueAnimator
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.example.agent.AgentOrchestrator
import com.example.agent.PulsePreferences
import com.example.agent.PulseState
import com.example.mcp.AgentRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

object FloatingOrbManager {
    private const val TAG = "FloatingOrbManager"

    private var windowManager: WindowManager? = null
    private var orbView: FloatingOrbView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isAttached = false
    private var observerJob: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun attach(service: AccessibilityService) {
        mainHandler.post {
            try {
                if (isAttached && orbView != null) return@post

                val wm = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
                windowManager = wm

                val dm = service.resources.displayMetrics
                val size = (62 * dm.density).toInt()

                val overlayType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY

                val params = WindowManager.LayoutParams(
                    size,
                    size,
                    overlayType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = (14 * dm.density).toInt()
                    y = (dm.heightPixels * 0.40f).toInt()
                }
                layoutParams = params

                val view = FloatingOrbView(service)
                view.onPositionChanged = { dx, dy ->
                    params.x += dx
                    params.y += dy
                    try {
                        windowManager?.updateViewLayout(view, params)
                    } catch (e: Exception) {
                        Log.w(TAG, "updateViewLayout failed: ${e.message}")
                    }
                }
                view.onSnapToEdge = { targetX ->
                    val startX = params.x
                    val animator = ValueAnimator.ofInt(startX, targetX).apply {
                        duration = 250L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener {
                            params.x = it.animatedValue as Int
                            try {
                                windowManager?.updateViewLayout(view, params)
                            } catch (_: Exception) { }
                        }
                    }
                    animator.start()
                }
                view.onOrbClicked = {
                    val orchestrator = AgentRuntime.getOrCreate(service)
                    when (orchestrator.state.value) {
                        PulseState.EXECUTING -> orchestrator.stopCurrentTask()
                        PulseState.LISTENING -> orchestrator.speechEngine.stopListening()
                        PulseState.CONFIRMATION_REQUIRED -> orchestrator.confirmAction()
                        else -> orchestrator.startListening()
                    }
                }
                orbView = view

                wm.addView(view, params)
                isAttached = true
                Log.i(TAG, "Floating Aurora Orb attached via TYPE_ACCESSIBILITY_OVERLAY")

                startObserving(service, view)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to attach Floating Orb overlay: ${e.message}", e)
            }
        }
    }

    private fun startObserving(context: Context, view: FloatingOrbView) {
        observerJob?.cancel()
        val orchestrator = AgentRuntime.getOrCreate(context)

        observerJob = CoroutineScope(Dispatchers.Main).launch {
            launch {
                orchestrator.state.collectLatest { state ->
                    view.state = state
                    updateVisibilityForState(context, state)
                }
            }
            launch {
                orchestrator.speechEngine.audioLevel.collectLatest { level ->
                    if (view.state == PulseState.LISTENING) {
                        view.audioLevel = level
                    }
                }
            }
        }
    }

    private fun updateVisibilityForState(context: Context, state: PulseState) {
        val isEnabled = PulsePreferences.isFloatingOrbEnabled(context)
        val shouldShow = when {
            !isEnabled -> state != PulseState.IDLE // Auto-show during active execution/listening
            else -> true
        }

        orbView?.let { view ->
            val visibility = if (shouldShow) android.view.View.VISIBLE else android.view.View.GONE
            if (view.visibility != visibility) {
                view.visibility = visibility
            }
        }
    }

    fun detach() {
        mainHandler.post {
            observerJob?.cancel()
            observerJob = null
            orbView?.let { view ->
                try {
                    windowManager?.removeViewImmediate(view)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to remove orb view: ${e.message}")
                }
            }
            orbView = null
            windowManager = null
            layoutParams = null
            isAttached = false
            Log.i(TAG, "Floating Aurora Orb detached")
        }
    }
}
