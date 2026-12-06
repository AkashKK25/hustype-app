package app.hushtype.keyboard.ime

import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import app.hushtype.keyboard.asr.EngineHost
import app.hushtype.keyboard.dictation.DictationController
import app.hushtype.keyboard.dictation.DictationState
import app.hushtype.keyboard.dictation.Problem
import app.hushtype.keyboard.model.ModelCatalog
import app.hushtype.keyboard.settings.Prefs
import app.hushtype.keyboard.ui.MainActivity
import app.hushtype.keyboard.ui.Palette
import app.hushtype.keyboard.util.Haptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** The keyboard. Glue between the keys, the dictation controller and the text field. */
class HushtypeInputMethodService : InputMethodService(), DictationController.Listener, KeyboardUi.Callbacks {

    private lateinit var prefs: Prefs
    private lateinit var haptics: Haptics
    private lateinit var controller: DictationController
    private lateinit var committer: TextCommitter

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ui: KeyboardUi? = null
    private var applyingPanel = false

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.THEME) ui?.setPalette(Palette.resolve(this, prefs))
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs.get(this)
        haptics = Haptics(this)
        committer = TextCommitter(prefs, { currentInputConnection }, { currentInputEditorInfo?.inputType })
        controller = DictationController(this, scope, this)
        prefs.raw.registerOnSharedPreferenceChangeListener(prefListener)
    }

    override fun onDestroy() {
        controller.cancel()
        prefs.raw.unregisterOnSharedPreferenceChangeListener(prefListener)
        scope.cancel()
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View = buildUi().root

    private fun buildUi(): KeyboardUi {
        val u = KeyboardUi(this, Palette.resolve(this, prefs), this)
        ui = u
        u.setDictation(controller.state, controller.problem)
        u.setEnterKind(enterKindFor(currentInputEditorInfo))
        return u
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Key sizes depend on orientation and colors on dark mode: build the keyboard again.
        if (ui != null) setInputView(buildUi().root)
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) {
            controller.cancel()
            committer.reset()
        }
    }

    @Suppress("DEPRECATION")
    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val u = ui ?: return
        if (Build.VERSION.SDK_INT < 35) {
            window.window?.navigationBarColor = Palette.resolve(this, prefs).background
        }
        u.setEnterKind(enterKindFor(info))
        if (!restarting) {
            applyingPanel = true
            try {
                u.showPanel(panelFor(info))
            } finally {
                applyingPanel = false
            }
        }
        u.setCanUndo(committer.canUndo)
        refreshShift()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        // Finish what was said; the text still goes into the field that is still connected.
        controller.stop()
    }

    override fun onFinishInput() {
        controller.cancel()
        committer.clearPartial()
        super.onFinishInput()
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (!controller.isActive) refreshShift()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val low = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        if (low && !controller.isActive) EngineHost.get(this).release()
    }

    // ------------------------------------------------------------------ dictation callbacks

    override fun onState(state: DictationState) {
        ui?.setDictation(state, controller.problem)
        when (state) {
            is DictationState.Listening -> haptics.action()
            is DictationState.Idle, is DictationState.Error -> committer.clearPartial()
            else -> Unit
        }
    }

    override fun onLevel(level: Float) {
        ui?.setLevel(level)
    }

    override fun onPartial(text: String) {
        ui?.setPartial(text)
        committer.showPartial(text, plainOutput())
    }

    override fun onFinal(text: String) {
        ui?.setPartial("")
        committer.commitPhrase(text, plainOutput())
        ui?.setCanUndo(committer.canUndo)
        refreshShift()
    }

    override fun onWorking(working: Boolean) {
        ui?.setWorking(working)
    }

    private fun plainOutput(): Boolean = ModelCatalog.get(prefs.modelId).plainOutput

    // ------------------------------------------------------------------ keyboard callbacks

    override fun typeText(text: String) {
        currentInputConnection?.commitText(text, 1)
        refreshShift()
    }

    override fun backspace() {
        val ic = currentInputConnection ?: return
        if (ic.getSelectedText(0).isNullOrEmpty()) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        } else {
            ic.commitText("", 1)
        }
        refreshShift()
    }

    override fun space() {
        currentInputConnection?.commitText(" ", 1)
        refreshShift()
    }

    override fun enter() {
        val ic = currentInputConnection ?: return
        val options = currentInputEditorInfo?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val actionAllowed = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 &&
            action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
        if (actionAllowed) ic.performEditorAction(action) else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        refreshShift()
    }

    override fun toggleDictation() {
        if (controller.isActive) {
            controller.stop()
        } else {
            controller.dismissError()
            controller.start()
        }
    }

    override fun nextKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val switched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            switchToNextInputMethod(false)
        } else {
            @Suppress("DEPRECATION")
            imm.switchToNextInputMethod(window.window?.attributes?.token, false)
        }
        if (!switched) imm.showInputMethodPicker()
    }

    override fun pickKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
    }

    override fun openApp() = launchApp(null, false)

    override fun undoPhrase() {
        committer.undoLast()
        ui?.setCanUndo(committer.canUndo)
        refreshShift()
    }

    override fun problemAction() {
        when (controller.problem) {
            Problem.NO_PERMISSION -> launchApp(null, true)
            Problem.NO_MODEL, Problem.MODEL_CRASHED -> launchApp(MainActivity.TAB_MODELS, false)
            else -> {
                controller.dismissError()
                controller.start()
            }
        }
    }

    override fun panelChanged(panel: KeyboardUi.Panel) {
        if (panel != KeyboardUi.Panel.DICTATION) controller.stop()
        if (!applyingPanel) {
            prefs.startPanel = if (panel == KeyboardUi.Panel.DICTATION) "dictation" else "qwerty"
        }
    }

    override fun keyDown() = haptics.key()

    override fun actionDown() = haptics.action()

    // ------------------------------------------------------------------ helpers

    private fun launchApp(tab: String?, requestMic: Boolean) {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (tab != null) intent.putExtra(MainActivity.EXTRA_TAB, tab)
        if (requestMic) intent.putExtra(MainActivity.EXTRA_REQUEST_MIC, true)
        try {
            startActivity(intent)
            requestHideSelf(0)
        } catch (_: Exception) {
            // Nothing to do: the keyboard stays usable.
        }
    }

    private fun refreshShift() {
        val u = ui ?: return
        val ic = currentInputConnection
        val info = currentInputEditorInfo
        val on = prefs.autoCapitalize && ic != null && info != null && info.inputType != 0 &&
            !isPasswordField(info) && ic.getCursorCapsMode(info.inputType) != 0
        u.setAutoShift(on)
    }

    /** Where the keyboard starts for this kind of field. */
    private fun panelFor(info: EditorInfo): KeyboardUi.Panel {
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME) {
            return KeyboardUi.Panel.SYMBOLS1
        }
        if (cls == InputType.TYPE_CLASS_TEXT) {
            val v = info.inputType and InputType.TYPE_MASK_VARIATION
            if (v == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || v == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                v == InputType.TYPE_TEXT_VARIATION_URI || isPasswordField(info)
            ) {
                return KeyboardUi.Panel.LETTERS
            }
        }
        return if (prefs.startPanel == "qwerty") KeyboardUi.Panel.LETTERS else KeyboardUi.Panel.DICTATION
    }

    private fun isPasswordField(info: EditorInfo): Boolean {
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val v = info.inputType and InputType.TYPE_MASK_VARIATION
        return (cls == InputType.TYPE_CLASS_TEXT &&
            (v == InputType.TYPE_TEXT_VARIATION_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls == InputType.TYPE_CLASS_NUMBER && v == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    private fun enterKindFor(info: EditorInfo?): KeyboardUi.EnterKind {
        if (info == null) return KeyboardUi.EnterKind.NEWLINE
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return KeyboardUi.EnterKind.NEWLINE
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_GO -> KeyboardUi.EnterKind.GO
            EditorInfo.IME_ACTION_SEARCH -> KeyboardUi.EnterKind.SEARCH
            EditorInfo.IME_ACTION_SEND -> KeyboardUi.EnterKind.SEND
            EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_PREVIOUS -> KeyboardUi.EnterKind.NEXT
            EditorInfo.IME_ACTION_DONE -> KeyboardUi.EnterKind.DONE
            else -> KeyboardUi.EnterKind.NEWLINE
        }
    }
}
