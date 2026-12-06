package app.hushtype.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

/**
 * The big round dictation button. It shows the state of dictation by itself:
 * idle = filled circle, listening = a ring that grows with your voice, busy = a spinning arc.
 */
class MicButton(context: Context, private var palette: Palette) : View(context) {

    enum class Mode { IDLE, LISTENING, BUSY, ERROR }

    var icon: Drawable? = null
        set(v) {
            field = v
            invalidate()
        }

    var onDown: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arc = RectF()

    private var mode = Mode.IDLE
    private var targetLevel = 0f
    private var shownLevel = 0f

    init {
        isClickable = true
        isFocusable = true
    }

    fun setPalette(p: Palette) {
        palette = p
        invalidate()
    }

    fun setMode(m: Mode) {
        if (mode == m) return
        mode = m
        if (m != Mode.LISTENING) targetLevel = 0f
        invalidate()
    }

    fun setLevel(level: Float) {
        targetLevel = level.coerceIn(0f, 1f)
        if (mode == Mode.LISTENING) postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val base = minOf(width, height) / 2f
        val radius = base * 0.62f

        shownLevel += (targetLevel - shownLevel) * 0.35f

        if (mode == Mode.LISTENING) {
            // Soft halo that follows the voice level.
            val halo = radius + (base - radius) * shownLevel
            fill.color = palette.accentContainer
            canvas.drawCircle(cx, cy, halo, fill)
        }

        fill.color = when {
            mode == Mode.ERROR -> palette.error
            isPressed -> palette.accentContainer
            else -> palette.accent
        }
        canvas.drawCircle(cx, cy, radius, fill)

        if (mode == Mode.BUSY) {
            ring.color = palette.onAccent
            ring.strokeWidth = 3f * density
            val r = radius + 7f * density
            arc.set(cx - r, cy - r, cx + r, cy + r)
            ring.color = palette.accent
            val start = (SystemClock.uptimeMillis() % 1100L) / 1100f * 360f
            canvas.drawArc(arc, start, 100f, false, ring)
            postInvalidateOnAnimation()
        }

        icon?.let {
            val size = (radius * 0.9f).toInt()
            it.setBounds((cx - size / 2).toInt(), (cy - size / 2).toInt(), (cx + size / 2).toInt(), (cy + size / 2).toInt())
            it.setTint(if (isPressed) palette.accent else palette.onAccent)
            it.draw(canvas)
        }

        if (mode == Mode.LISTENING && kotlin.math.abs(targetLevel - shownLevel) > 0.01f) {
            postInvalidateOnAnimation()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                onDown?.invoke()
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val inside = event.x in 0f..width.toFloat() && event.y in 0f..height.toFloat()
                val fire = isPressed && inside
                isPressed = false
                invalidate()
                if (fire) performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                invalidate()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
