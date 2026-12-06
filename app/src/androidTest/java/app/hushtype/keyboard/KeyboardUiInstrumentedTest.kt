package app.hushtype.keyboard

import android.view.ContextThemeWrapper
import android.view.View
import android.view.View.MeasureSpec
import androidx.test.platform.app.InstrumentationRegistry
import app.hushtype.keyboard.dictation.DictationState
import app.hushtype.keyboard.dictation.Problem
import app.hushtype.keyboard.ime.KeyboardUi
import app.hushtype.keyboard.ui.Palette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Builds the real keyboard views on a device and checks they lay out and report panel changes. */
class KeyboardUiInstrumentedTest {

    private class Recorder : KeyboardUi.Callbacks {
        val panels = ArrayList<KeyboardUi.Panel>()
        override fun typeText(text: String) {}
        override fun backspace() {}
        override fun space() {}
        override fun enter() {}
        override fun toggleDictation() {}
        override fun nextKeyboard() {}
        override fun pickKeyboard() {}
        override fun openApp() {}
        override fun undoPhrase() {}
        override fun problemAction() {}
        override fun panelChanged(panel: KeyboardUi.Panel) { panels.add(panel) }
        override fun keyDown() {}
        override fun actionDown() {}
    }

    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)

    @Test
    fun everyPanelLaysOutWithTheSameHeight() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val rec = Recorder()
        val heights = ArrayList<Int>()
        onMain {
            val context = ContextThemeWrapper(target, R.style.Theme_Hushtype)
            val ui = KeyboardUi(context, Palette.resolve(context), rec)
            for (p in KeyboardUi.Panel.values()) {
                ui.showPanel(p)
                ui.root.measure(
                    MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                )
                ui.root.layout(0, 0, ui.root.measuredWidth, ui.root.measuredHeight)
                heights.add(ui.root.measuredHeight)
            }
        }
        assertTrue(heights.all { it > 0 })
        assertEquals("the keyboard must not change height when switching panels", 1, heights.toSet().size)
        assertEquals(listOf(KeyboardUi.Panel.LETTERS, KeyboardUi.Panel.SYMBOLS1, KeyboardUi.Panel.SYMBOLS2), rec.panels)
    }

    @Test
    fun dictationStatesAndShiftCanBeRendered() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        onMain {
            val context = ContextThemeWrapper(target, R.style.Theme_Hushtype)
            val ui = KeyboardUi(context, Palette.resolve(context), Recorder())
            ui.setDictation(DictationState.Loading("Parakeet"), Problem.NONE)
            ui.setDictation(DictationState.Listening, Problem.NONE)
            ui.setLevel(0.7f)
            ui.setPartial("hello wor")
            ui.setDictation(DictationState.Finishing, Problem.NONE)
            ui.setDictation(DictationState.Error("x"), Problem.NO_MODEL)
            ui.setDictation(DictationState.Idle, Problem.NONE)

            ui.showPanel(KeyboardUi.Panel.LETTERS)
            ui.setShift(KeyboardUi.Shift.ON)
            assertEquals(KeyboardUi.Shift.ON, ui.shift)
            ui.setShift(KeyboardUi.Shift.CAPS)
            ui.setAutoShift(false) // caps lock is never overridden by auto-capitalization
            assertEquals(KeyboardUi.Shift.CAPS, ui.shift)
            ui.setEnterKind(KeyboardUi.EnterKind.SEND)
            ui.setCanUndo(true)
            assertTrue(ui.root.visibility == View.VISIBLE)
        }
    }
}
