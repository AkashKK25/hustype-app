package app.hushtype.keyboard.ime

import android.text.InputType
import android.view.inputmethod.InputConnection
import app.hushtype.keyboard.settings.TextSettings
import app.hushtype.keyboard.text.TextContext
import app.hushtype.keyboard.text.TextPostProcessor
import app.hushtype.keyboard.text.VoiceAction

/**
 * Puts dictated text into the focused field: live text as "composing" text that the next update
 * replaces, finished phrases as normal text, and an undo stack for "scratch that".
 */
class TextCommitter(
    private val prefs: TextSettings,
    private val connection: () -> InputConnection?,
    /** The focused field's `EditorInfo.inputType`, or null when there is none. */
    private val inputType: () -> Int?,
) {
    private class Undo(val inserted: String, val deleted: String)

    private val undo = ArrayList<Undo>()

    /** Text currently shown as composing text (live text of the phrase being spoken). */
    private var composing = ""
    private var phraseBefore: String? = null
    private var phraseHint = false

    val canUndo: Boolean get() = undo.isNotEmpty()

    /** A new text field got focus. */
    fun reset() {
        undo.clear()
        composing = ""
        phraseBefore = null
    }

    /** Live text. Replaces the previous live text; ignored when the field should not get it. */
    fun showPartial(text: String, plainOutput: Boolean) {
        val conn = connection() ?: return
        if (text.isEmpty()) return clearPartial()
        if (!liveTextAllowed()) return
        if (phraseBefore == null) captureContext(conn)
        val result = TextPostProcessor.process(text, context(phraseBefore ?: "", phraseHint), prefs.voiceCommands, plainOutput)
        if (result.action != VoiceAction.NONE || result.text.isEmpty()) {
            return clearPartial()
        }
        conn.setComposingText(result.text, 1)
        composing = result.text
    }

    /** Removes live text that was never finished. */
    fun clearPartial() {
        val conn = connection()
        if (conn != null && composing.isNotEmpty()) conn.setComposingText("", 1)
        composing = ""
        phraseBefore = null
    }

    /** Inserts a finished phrase (replacing live text) and applies spoken commands. */
    fun commitPhrase(raw: String, plainOutput: Boolean) {
        val conn = connection() ?: return
        conn.beginBatchEdit()
        try {
            if (composing.isNotEmpty()) conn.setComposingText("", 1)
            composing = ""
            phraseBefore = null

            val before = conn.getTextBeforeCursor(CONTEXT_CHARS, 0)?.toString() ?: ""
            val result = TextPostProcessor.process(raw, context(before, capsHint(conn)), prefs.voiceCommands, plainOutput)
            if (result.action == VoiceAction.UNDO_LAST) {
                undoLast(conn)
                return
            }
            if (result.isEmpty) return
            if (result.deleteBefore > 0) conn.deleteSurroundingText(result.deleteBefore, 0)
            conn.commitText(result.text, 1)
            undo.add(Undo(result.text, before.takeLast(result.deleteBefore)))
            if (undo.size > MAX_UNDO) undo.removeAt(0)
        } finally {
            conn.endBatchEdit()
        }
    }

    /** Removes the last dictated phrase if it is still right before the cursor. */
    fun undoLast(): Boolean {
        val conn = connection() ?: return false
        conn.beginBatchEdit()
        try {
            return undoLast(conn)
        } finally {
            conn.endBatchEdit()
        }
    }

    private fun undoLast(conn: InputConnection): Boolean {
        val last = undo.lastOrNull() ?: return false
        val before = conn.getTextBeforeCursor(last.inserted.length, 0)?.toString()
        if (before != last.inserted) {
            // The person edited the text since; undoing would delete the wrong thing.
            undo.clear()
            return false
        }
        conn.deleteSurroundingText(last.inserted.length, 0)
        if (last.deleted.isNotEmpty()) conn.commitText(last.deleted, 1)
        undo.removeAt(undo.size - 1)
        return true
    }

    private fun captureContext(conn: InputConnection) {
        phraseBefore = conn.getTextBeforeCursor(CONTEXT_CHARS, 0)?.toString() ?: ""
        phraseHint = capsHint(conn)
    }

    private fun capsHint(conn: InputConnection): Boolean {
        val type = inputType() ?: return false
        return conn.getCursorCapsMode(type) != 0
    }

    private fun context(before: String, hint: Boolean) = TextContext(
        textBefore = before,
        capitalizeHint = hint,
        autoCapitalize = prefs.autoCapitalize && !isPassword(),
        fieldAllowsCaps = fieldAllowsCaps(),
    )

    private fun liveTextAllowed(): Boolean = prefs.liveText && !isPassword()

    private fun fieldAllowsCaps(): Boolean {
        val type = inputType() ?: return true
        if ((type and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
        return when (type and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_FILTER,
            -> false
            else -> true
        }
    }

    private fun isPassword(): Boolean {
        val type = inputType() ?: return false
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    private companion object {
        const val CONTEXT_CHARS = 40
        const val MAX_UNDO = 20
    }
}
