package app.hushtype.keyboard.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.util.TypedValue
import android.view.ViewConfiguration

/**
 * One key. Drawn by hand so that it is cheap, themeable without XML attributes, and has exactly the
 * touch behavior a keyboard needs: it reacts on finger-up (so a slide off the key cancels), repeats
 * while held when asked to, and still works with TalkBack through [performClick].
 */
class KeyView(context: Context, private var palette: Palette) : View(context) {

    enum class Style { LETTER, SPECIAL, ACCENT }

    var style: Style = Style.LETTER
        set(v) {
            field = v
            invalidate()
        }

    var label: String? = null
        set(v) {
            field = v
            invalidate()
        }

    var icon: Drawable? = null
        set(v) {
            field = v
            invalidate()
        }

    /** Highlights the key (shift on, caps lock). */
    var active: Boolean = false
        set(v) {
            field = v
            invalidate()
        }

    var repeatable: Boolean = false
    var textSizeSp: Float = 20f
        set(v) {
            field = v
            textPaint.textSize = sp(v)
            invalidate()
        }

    /** Called when the finger goes down; used for haptic feedback. */
    var onDown: (() -> Unit)? = null

    private val density = resources.displayMetrics.density

    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val handler = Handler(Looper.getMainLooper())
    private val rect = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = sp(20f)
    }
    private var longPressed = false
    private var downX = 0f
    private var downY = 0f

    private val repeatRunnable = object : Runnable {
        override fun run() {
            if (!isPressed) return
            performClick()
            handler.postDelayed(this, REPEAT_MS)
        }
    }
    private val longPressRunnable = Runnable {
        if (isPressed && isLongClickable) {
            longPressed = true
            performLongClick()
        }
    }

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setPalette(p: Palette) {
        palette = p
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val inset = 2.5f * density
        rect.set(inset, inset, width - inset, height - inset)
        val color = when {
            active -> palette.accentContainer
            style == Style.ACCENT -> if (isPressed) palette.accentContainer else palette.accent
            style == Style.SPECIAL -> if (isPressed) palette.specialPressed else palette.special
            else -> if (isPressed) palette.keyPressed else palette.key
        }
        fill.color = color
        val radius = 9f * density
        canvas.drawRoundRect(rect, radius, radius, fill)

        val foreground = when {
            style == Style.ACCENT && !active -> palette.onAccent
            active -> palette.accent
            else -> palette.keyText
        }
        val ic = icon
        if (ic != null) {
            val size = (22f * density).toInt()
            val l = (width - size) / 2
            val t = (height - size) / 2
            ic.setBounds(l, t, l + size, t + size)
            ic.setTint(foreground)
            ic.draw(canvas)
        } else {
            val text = label ?: return
            textPaint.color = foreground
            val y = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(text, width / 2f, y, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                downY = event.y
                longPressed = false
                isPressed = true
                onDown?.invoke()
                if (repeatable) {
                    performClick()
                    handler.postDelayed(repeatRunnable, REPEAT_DELAY_MS)
                } else if (isLongClickable) {
                    handler.postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (isPressed && (event.x < -SLOP * density || event.x > width + SLOP * density ||
                        event.y < -SLOP * density || event.y > height + SLOP * density)
                ) {
                    release()
                }
            }
            MotionEvent.ACTION_UP -> {
                val fire = isPressed && !repeatable && !longPressed
                release()
                if (fire) performClick()
            }
            MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }

    private fun release() {
        handler.removeCallbacks(repeatRunnable)
        handler.removeCallbacks(longPressRunnable)
        isPressed = false
    }

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean = super.performClick()

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    private companion object {
        const val REPEAT_DELAY_MS = 380L
        const val REPEAT_MS = 48L
        const val SLOP = 12f
    }
}
