package app.hushtype.keyboard.ime

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.hushtype.keyboard.R
import app.hushtype.keyboard.dictation.DictationState
import app.hushtype.keyboard.dictation.Problem
import app.hushtype.keyboard.ui.KeyView
import app.hushtype.keyboard.ui.MicButton
import app.hushtype.keyboard.ui.Palette
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The keyboard's view hierarchy: a dictation panel (microphone button) and a typing panel with
 * letters, a number row and two symbol pages. Built in code, so that it does not depend on
 * theme attributes of the app the keyboard is shown in.
 */
class KeyboardUi(
    private val context: Context,
    private var palette: Palette,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun typeText(text: String)
        fun backspace()
        fun space()
        fun enter()
        fun toggleDictation()
        fun nextKeyboard()
        fun pickKeyboard()
        fun openApp()
        fun undoPhrase()
        fun problemAction()
        fun panelChanged(panel: Panel)
        fun keyDown()
        fun actionDown()
    }

    enum class Panel { DICTATION, LETTERS, SYMBOLS1, SYMBOLS2 }
    enum class Shift { OFF, ON, CAPS }
    enum class EnterKind { NEWLINE, GO, SEARCH, SEND, NEXT, DONE }

    private val density = context.resources.displayMetrics.density
    private val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val rowHeight = dp(if (landscape) 40 else 48)
    private val statusHeight = dp(if (landscape) 30 else 40)
    private val panelHeight = rowHeight * 5

    val root: FrameLayout = FrameLayout(context)
    private val dictationPanel = LinearLayout(context)
    private val typingPanel = LinearLayout(context)

    var panel: Panel = Panel.DICTATION
        private set
    var shift: Shift = Shift.OFF
        private set
    private var lastShiftTap = 0L
    private var enterKind = EnterKind.NEWLINE

    private val letterKeys = ArrayList<Pair<KeyView, String>>()
    private val shiftKeys = ArrayList<KeyView>()
    private val dictationEnterKeys = ArrayList<KeyView>()
    private val typingEnterKeys = ArrayList<KeyView>()
    private val undoKeys = ArrayList<KeyView>()

    private lateinit var statusView: TextView
    private lateinit var problemChip: TextView
    private lateinit var mic: MicButton

    private var state: DictationState = DictationState.Idle
    private var problem: Problem = Problem.NONE
    private var working = false
    private var partial = ""
    private var canUndo = false

    init {
        buildDictationPanel()
        // Exact heights: the input method frame gives the keyboard "wrap content" height.
        root.addView(dictationPanel, FrameLayout.LayoutParams(-1, panelHeight))
        root.addView(typingPanel, FrameLayout.LayoutParams(-1, panelHeight))
        typingPanel.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(4), dp(6), dp(4), dp(6))
        root.setBackgroundColor(palette.background)
        root.setOnApplyWindowInsetsListener { v, insets ->
            // Android 15+ draws the keyboard behind the navigation bar; keep the keys above it.
            val bottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                0
            }
            v.setPadding(dp(4), dp(6), dp(4), dp(6) + bottom)
            insets
        }
        showPanel(Panel.DICTATION)
        renderStatus()
    }

    // ------------------------------------------------------------------------------ public API

    fun showPanel(p: Panel) {
        val previous = panel
        panel = p
        dictationPanel.visibility = if (p == Panel.DICTATION) View.VISIBLE else View.GONE
        typingPanel.visibility = if (p == Panel.DICTATION) View.GONE else View.VISIBLE
        if (p != Panel.DICTATION) buildTypingPanel()
        if (previous != p) callbacks.panelChanged(p)
    }

    fun setShift(s: Shift) {
        shift = s
        refreshLetters()
    }

    /** Applies automatic capitalization unless caps lock is on. */
    fun setAutoShift(on: Boolean) {
        if (shift == Shift.CAPS) return
        val next = if (on) Shift.ON else Shift.OFF
        if (next != shift) setShift(next)
    }

    fun setEnterKind(kind: EnterKind) {
        enterKind = kind
        dictationEnterKeys.forEach { applyEnter(it) }
        typingEnterKeys.forEach { applyEnter(it) }
    }

    fun setCanUndo(value: Boolean) {
        canUndo = value
        undoKeys.forEach { it.alpha = if (value) 1f else 0.4f }
    }

    fun setLevel(level: Float) = mic.setLevel(level)

    fun setPartial(text: String) {
        partial = text
        renderStatus()
    }

    fun setWorking(value: Boolean) {
        working = value
        renderStatus()
    }

    fun setDictation(newState: DictationState, newProblem: Problem) {
        state = newState
        problem = newProblem
        renderStatus()
    }

    fun setPalette(p: Palette) {
        palette = p
        root.setBackgroundColor(p.background)
        buildDictationPanel()
        if (panel != Panel.DICTATION) buildTypingPanel()
        renderStatus()
    }

    // ------------------------------------------------------------------------------ dictation panel

    private fun buildDictationPanel() {
        dictationPanel.removeAllViews()
        undoKeys.clear()
        dictationPanel.orientation = LinearLayout.VERTICAL
        dictationEnterKeys.clear()

        // Status line + problem button
        val statusRow = FrameLayout(context)
        statusView = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.START
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(dp(12), 0, dp(12), 0)
        }
        problemChip = TextView(context).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(palette.accent)
            }
            setTextColor(palette.onAccent)
            visibility = View.GONE
            isClickable = true
            setOnClickListener { callbacks.problemAction() }
        }
        statusRow.addView(statusView, FrameLayout.LayoutParams(-1, -1))
        statusRow.addView(problemChip, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(6) })
        dictationPanel.addView(statusRow, LinearLayout.LayoutParams(-1, statusHeight))

        // Middle: side keys and the microphone
        val middle = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val undo = iconKey(R.drawable.ic_undo, R.string.key_undo, KeyView.Style.SPECIAL) { callbacks.undoPhrase() }
        undoKeys.add(undo)
        undo.alpha = if (canUndo) 1f else 0.4f
        left.addView(undo, LinearLayout.LayoutParams(-1, 0, 1f))
        left.addView(backspaceKey(), LinearLayout.LayoutParams(-1, 0, 1f))
        right.addView(textKey(".", KeyView.Style.SPECIAL), LinearLayout.LayoutParams(-1, 0, 1f))
        right.addView(enterKey(1f, dictationEnterKeys), LinearLayout.LayoutParams(-1, 0, 1f))

        mic = MicButton(context, palette).apply {
            icon = drawable(R.drawable.ic_mic)
            onDown = { callbacks.actionDown() }
            setOnClickListener { callbacks.toggleDictation() }
        }
        middle.addView(left, LinearLayout.LayoutParams(0, -1, 1f))
        middle.addView(mic, LinearLayout.LayoutParams(0, -1, 1.6f))
        middle.addView(right, LinearLayout.LayoutParams(0, -1, 1f))
        dictationPanel.addView(middle, LinearLayout.LayoutParams(-1, 0, 1f))

        // Bottom row
        val bottom = row(
            textKeyWeighted("ABC", 1.4f, KeyView.Style.SPECIAL, R.string.key_letters) { showPanel(Panel.LETTERS) },
            globeKey(),
            spaceKey(4f),
            iconKeyWeighted(R.drawable.ic_settings, R.string.key_settings, 1.2f) { callbacks.openApp() },
        )
        dictationPanel.addView(bottom, LinearLayout.LayoutParams(-1, rowHeight))
    }

    private fun renderStatus() {
        if (!::statusView.isInitialized) return
        var text: String
        var color = palette.hint
        var chip: String? = null
        var micMode = MicButton.Mode.IDLE
        when (val s = state) {
            is DictationState.Idle -> text = context.getString(R.string.status_idle)
            is DictationState.Loading -> {
                text = context.getString(R.string.status_loading, s.modelName)
                micMode = MicButton.Mode.BUSY
            }
            is DictationState.Listening -> {
                micMode = if (working) MicButton.Mode.BUSY else MicButton.Mode.LISTENING
                if (partial.isNotEmpty()) {
                    text = partial
                    color = palette.keyText
                } else {
                    text = context.getString(if (working) R.string.status_transcribing else R.string.status_listening)
                }
            }
            is DictationState.Finishing -> {
                text = context.getString(R.string.status_finishing)
                micMode = MicButton.Mode.BUSY
            }
            is DictationState.Error -> {
                text = s.message
                color = palette.error
                micMode = MicButton.Mode.ERROR
                chip = when (problem) {
                    Problem.NO_PERMISSION, Problem.NO_MODEL, Problem.MODEL_CRASHED -> context.getString(R.string.action_open_app)
                    else -> context.getString(R.string.action_retry)
                }
            }
        }
        statusView.text = text
        statusView.setTextColor(color)
        problemChip.visibility = if (chip == null) View.GONE else View.VISIBLE
        if (chip != null) problemChip.text = chip
        mic.setMode(micMode)
        val active = state is DictationState.Listening || state is DictationState.Loading
        mic.contentDescription = context.getString(if (active) R.string.key_mic_stop else R.string.key_mic_start)
    }

    // ------------------------------------------------------------------------------ typing panel

    private fun buildTypingPanel() {
        typingPanel.removeAllViews()
        letterKeys.clear()
        shiftKeys.clear()
        typingEnterKeys.clear()

        val numbers = "1234567890".map { textKey(it.toString()) }
        typingPanel.addView(row(*numbers.toTypedArray()), LinearLayout.LayoutParams(-1, rowHeight))

        when (panel) {
            Panel.LETTERS -> {
                typingPanel.addView(row(*letters("qwertyuiop")), rowParams())
                typingPanel.addView(row(spacer(0.5f), *letters("asdfghjkl"), spacer(0.5f)), rowParams())
                val shiftKey = shiftKey()
                typingPanel.addView(row(shiftKey, *letters("zxcvbnm"), backspaceKey(1.5f)), rowParams())
                refreshLetters()
            }
            Panel.SYMBOLS1 -> {
                typingPanel.addView(row(*symbols("@#\$_&-+()/")), rowParams())
                typingPanel.addView(
                    row(
                        textKeyWeighted("=\\<", 1.5f, KeyView.Style.SPECIAL, R.string.key_more_symbols) { showPanel(Panel.SYMBOLS2) },
                        *symbols("*\"':;!?"),
                        backspaceKey(1.5f),
                    ),
                    rowParams(),
                )
            }
            else -> {
                typingPanel.addView(row(*symbols("[]{}<>\\%|~")), rowParams())
                typingPanel.addView(
                    row(
                        textKeyWeighted("?123", 1.5f, KeyView.Style.SPECIAL, R.string.key_symbols) { showPanel(Panel.SYMBOLS1) },
                        *symbols("€£¥`^°="),
                        backspaceKey(1.5f),
                    ),
                    rowParams(),
                )
            }
        }

        val switchKey = if (panel == Panel.LETTERS) {
            textKeyWeighted("?123", 1.4f, KeyView.Style.SPECIAL, R.string.key_symbols) { showPanel(Panel.SYMBOLS1) }
        } else {
            textKeyWeighted("ABC", 1.4f, KeyView.Style.SPECIAL, R.string.key_letters) { showPanel(Panel.LETTERS) }
        }
        val micKey = iconKeyWeighted(R.drawable.ic_mic, R.string.key_mic_start, 1.2f, KeyView.Style.ACCENT) {
            showPanel(Panel.DICTATION)
            callbacks.toggleDictation()
        }
        typingPanel.addView(
            row(switchKey, micKey, globeKey(), textKey(","), spaceKey(3.6f), textKey("."), enterKey(1.4f, typingEnterKeys)),
            rowParams(),
        )
    }

    private fun rowParams() = LinearLayout.LayoutParams(-1, rowHeight)

    private fun letters(chars: String): Array<View> = chars.map { c ->
        val lower = c.toString()
        val key = KeyView(context, palette)
        key.label = lower
        key.contentDescription = lower
        key.onDown = { callbacks.keyDown() }
        key.setOnClickListener {
            val text = if (shift == Shift.OFF) lower else lower.uppercase(Locale.getDefault())
            if (shift == Shift.ON) setShift(Shift.OFF)
            callbacks.typeText(text)
        }
        letterKeys.add(key to lower)
        key as View
    }.toTypedArray()

    private fun symbols(chars: String): Array<View> = chars.map { textKey(it.toString()) as View }.toTypedArray()

    private fun refreshLetters() {
        for ((key, lower) in letterKeys) {
            key.label = if (shift == Shift.OFF) lower else lower.uppercase(Locale.getDefault())
        }
        for (key in shiftKeys) {
            key.active = shift != Shift.OFF
            key.icon = drawable(if (shift == Shift.CAPS) R.drawable.ic_shift_lock else R.drawable.ic_shift)
            key.contentDescription = context.getString(
                when (shift) {
                    Shift.OFF -> R.string.key_shift
                    Shift.ON -> R.string.key_shift_on
                    Shift.CAPS -> R.string.key_caps
                },
            )
        }
    }

    // ------------------------------------------------------------------------------ key factories

    private fun textKey(text: String, style: KeyView.Style = KeyView.Style.LETTER): KeyView {
        val key = KeyView(context, palette)
        key.style = style
        key.label = text
        key.contentDescription = describe(text)
        key.onDown = { callbacks.keyDown() }
        key.setOnClickListener { callbacks.typeText(text) }
        return key
    }

    private fun textKeyWeighted(text: String, weight: Float, style: KeyView.Style, desc: Int, onClick: () -> Unit): KeyView {
        val key = KeyView(context, palette)
        key.style = style
        key.label = text
        key.textSizeSp = 15f
        key.contentDescription = context.getString(desc)
        key.onDown = { callbacks.keyDown() }
        key.setOnClickListener { onClick() }
        key.layoutParams = LinearLayout.LayoutParams(0, -1, weight)
        return key
    }

    private fun iconKey(icon: Int, desc: Int, style: KeyView.Style = KeyView.Style.SPECIAL, onClick: () -> Unit): KeyView {
        val key = KeyView(context, palette)
        key.style = style
        key.icon = drawable(icon)
        key.contentDescription = context.getString(desc)
        key.onDown = { callbacks.keyDown() }
        key.setOnClickListener { onClick() }
        return key
    }

    private fun iconKeyWeighted(icon: Int, desc: Int, weight: Float, style: KeyView.Style = KeyView.Style.SPECIAL, onClick: () -> Unit): KeyView {
        val key = iconKey(icon, desc, style, onClick)
        key.layoutParams = LinearLayout.LayoutParams(0, -1, weight)
        return key
    }

    private fun backspaceKey(weight: Float = 1f): KeyView {
        val key = iconKey(R.drawable.ic_backspace, R.string.key_backspace) { callbacks.backspace() }
        key.repeatable = true
        key.layoutParams = LinearLayout.LayoutParams(0, -1, weight)
        return key
    }

    private fun shiftKey(): KeyView {
        val key = iconKey(R.drawable.ic_shift, R.string.key_shift) {
            val now = SystemClock.uptimeMillis()
            val doubleTap = now - lastShiftTap < 350
            lastShiftTap = now
            setShift(
                when {
                    shift == Shift.CAPS -> Shift.OFF
                    doubleTap -> Shift.CAPS
                    shift == Shift.ON -> Shift.OFF
                    else -> Shift.ON
                },
            )
        }
        key.layoutParams = LinearLayout.LayoutParams(0, -1, 1.5f)
        shiftKeys.add(key)
        return key
    }

    private fun spaceKey(weight: Float): KeyView {
        val key = KeyView(context, palette)
        key.label = " "
        key.contentDescription = context.getString(R.string.key_space)
        key.onDown = { callbacks.keyDown() }
        key.setOnClickListener { callbacks.space() }
        key.setOnLongClickListener {
            callbacks.pickKeyboard()
            true
        }
        key.layoutParams = LinearLayout.LayoutParams(0, -1, weight)
        return key
    }

    private fun globeKey(): KeyView {
        val key = iconKeyWeighted(R.drawable.ic_globe, R.string.key_globe, 1.1f) { callbacks.nextKeyboard() }
        key.setOnLongClickListener {
            callbacks.pickKeyboard()
            true
        }
        return key
    }

    private fun enterKey(weight: Float, into: MutableList<KeyView>): KeyView {
        val key = KeyView(context, palette)
        key.style = KeyView.Style.ACCENT
        key.onDown = { callbacks.keyDown() }
        key.setOnClickListener { callbacks.enter() }
        key.layoutParams = LinearLayout.LayoutParams(0, -1, weight)
        into.add(key)
        applyEnter(key)
        return key
    }

    private fun applyEnter(key: KeyView) {
        val (icon, desc) = when (enterKind) {
            EnterKind.NEWLINE -> R.drawable.ic_enter to R.string.enter_newline
            EnterKind.GO -> R.drawable.ic_arrow_forward to R.string.enter_go
            EnterKind.SEARCH -> R.drawable.ic_search to R.string.enter_search
            EnterKind.SEND -> R.drawable.ic_send to R.string.enter_send
            EnterKind.NEXT -> R.drawable.ic_arrow_forward to R.string.enter_next
            EnterKind.DONE -> R.drawable.ic_check to R.string.enter_done
        }
        key.icon = drawable(icon)
        key.contentDescription = context.getString(desc)
    }

    private fun row(vararg views: View): LinearLayout {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        for (v in views) {
            if (v.layoutParams == null) v.layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
            row.addView(v)
        }
        return row
    }

    private fun spacer(weight: Float): View =
        View(context).apply { layoutParams = LinearLayout.LayoutParams(0, -1, weight) }

    private fun describe(text: String): String = when (text) {
        "." -> context.getString(R.string.key_period)
        "," -> context.getString(R.string.key_comma)
        else -> text
    }

    private fun drawable(id: Int) = context.getDrawable(id)?.mutate()

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
