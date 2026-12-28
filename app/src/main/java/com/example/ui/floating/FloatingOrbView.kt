package com.example.ui.floating

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import com.example.agent.PulseState
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class FloatingOrbView(context: Context) : View(context) {

    var state: PulseState = PulseState.IDLE
        set(value) {
            field = value
            invalidate()
        }

    var audioLevel: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var onOrbClicked: (() -> Unit)? = null
    var onPositionChanged: ((newX: Int, newY: Int) -> Unit)? = null
    var onSnapToEdge: ((targetX: Int) -> Unit)? = null

    private var phase = 0f
    private var breath = 1f
    private var spin = 0f

    private val animator = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
        duration = 12000L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.RESTART
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            spin = (phase * (180f / Math.PI.toFloat()) * 1.5f) % 360f
            breath = 0.98f + 0.02f * sin(phase * 2f)
            invalidate()
        }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var isDragging = false

    init {
        animator.start()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator.cancel()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = event.rawX
                touchDownY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                isDragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - lastRawX).toInt()
                val dy = (event.rawY - lastRawY).toInt()
                if (abs(event.rawX - touchDownX) > 14 || abs(event.rawY - touchDownY) > 14) {
                    isDragging = true
                }
                if (isDragging) {
                    onPositionChanged?.invoke(dx, dy)
                }
                lastRawX = event.rawX
                lastRawY = event.rawY
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!isDragging) {
                    performClick()
                    onOrbClicked?.invoke()
                } else {
                    val dm = resources.displayMetrics
                    val targetX = if (event.rawX < dm.widthPixels / 2f) {
                        (12 * dm.density).toInt()
                    } else {
                        dm.widthPixels - width - (12 * dm.density).toInt()
                    }
                    onSnapToEdge?.invoke(targetX)
                }
                isDragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return

        val radius = minOf(w, h) / 2f
        val cx = w / 2f
        val cy = h / 2f

        val stops = getStops(state)
        val discR = radius * 0.78f * breath * (if (state == PulseState.LISTENING) 1f + audioLevel * 0.12f else 1f)

        // 1. Soft Outer Glow
        val glowR = radius
        val glowAlpha = when (state) {
            PulseState.IDLE -> 30
            PulseState.ERROR -> 50
            PulseState.EXECUTING -> 70
            PulseState.LISTENING -> 80
            else -> 60
        }
        val glowColor = Color.argb(glowAlpha, Color.red(stops[0]), Color.green(stops[0]), Color.blue(stops[0]))
        paint.shader = RadialGradient(cx, cy, glowR, glowColor, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy, glowR, paint)

        // 2. Base Aurora Disc with clipping
        val circlePath = Path().apply {
            addCircle(cx, cy, discR, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(circlePath)

        // Linear base gradient
        paint.shader = LinearGradient(
            cx - discR, cy - discR, cx + discR, cy + discR,
            stops, null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, discR, paint)

        // Drifting organic gradient blobs
        val blobCount = if (state == PulseState.LISTENING) 4 else 3
        val drift = 0.42f + audioLevel * 0.14f
        for (i in 0 until blobCount) {
            val angle = phase + i * (2f * Math.PI.toFloat() / blobCount)
            val bx = cx + cos(angle) * discR * drift
            val by = cy + sin(angle * 1.3f) * discR * drift
            val color = stops[(i + 1) % stops.size]
            val blobR = discR * (0.65f + 0.10f * sin(angle * 2f))
            val blobColor = Color.argb(190, Color.red(color), Color.green(color), Color.blue(color))
            paint.shader = RadialGradient(bx, by, blobR, blobColor, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            canvas.drawCircle(bx, by, blobR, paint)
        }

        // Inner rim light to sell the 3D sphere
        val rimColor = Color.argb(45, 255, 255, 255)
        paint.shader = RadialGradient(
            cx - discR * 0.30f, cy - discR * 0.34f, discR * 0.75f,
            rimColor, Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, discR, paint)
        canvas.restore()

        // 3. Execution progress / spin ring
        if (state == PulseState.EXECUTING) {
            val ringR = radius * 0.90f
            val segments = 12
            val sweep = 360f / segments
            val gap = 6f
            val rect = RectF(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
            strokePaint.strokeWidth = 3f * resources.displayMetrics.density
            for (i in 0 until segments) {
                val start = spin + i * sweep
                val lit = (i % 3) == 0 || (i % 4) == 0
                strokePaint.color = if (lit) Color.parseColor("#FFAE42") else Color.argb(35, 255, 255, 255)
                canvas.drawArc(rect, start + gap / 2f, sweep - gap, false, strokePaint)
            }
        }
    }

    private fun getStops(state: PulseState): IntArray = when (state) {
        PulseState.IDLE -> intArrayOf(
            Color.parseColor("#6D6F92"),
            Color.parseColor("#4A4A63"),
            Color.parseColor("#26263A")
        )
        PulseState.LISTENING -> intArrayOf(
            Color.parseColor("#FFAE42"),
            Color.parseColor("#FF7A3D"),
            Color.parseColor("#FF5E5E"),
            Color.parseColor("#6E2849")
        )
        PulseState.THINKING -> intArrayOf(
            Color.parseColor("#B89AFF"),
            Color.parseColor("#8A5EFF"),
            Color.parseColor("#4D388E"),
            Color.parseColor("#201A30")
        )
        PulseState.EXECUTING -> intArrayOf(
            Color.parseColor("#85E35D"),
            Color.parseColor("#FFAE42"),
            Color.parseColor("#A370F7"),
            Color.parseColor("#8A5EFF")
        )
        PulseState.CONFIRMATION_REQUIRED -> intArrayOf(
            Color.parseColor("#FF3D81"),
            Color.parseColor("#FFAE42"),
            Color.parseColor("#FF7A3D")
        )
        PulseState.SUCCESS -> intArrayOf(
            Color.parseColor("#34C759"),
            Color.parseColor("#4FA5FF"),
            Color.parseColor("#2F6F5E")
        )
        PulseState.ERROR -> intArrayOf(
            Color.parseColor("#FF3B30"),
            Color.parseColor("#9F5153"),
            Color.parseColor("#25100F")
        )
    }
}
