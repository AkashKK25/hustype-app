package app.hushtype.keyboard

import android.text.InputType
import android.view.inputmethod.InputConnection
import app.hushtype.keyboard.ime.TextCommitter
import app.hushtype.keyboard.settings.TextSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** A tiny text field: text, cursor and one composing region, behind the real InputConnection interface. */
private class FakeEditor(initial: String = "") {
    val sb = StringBuilder(initial)
    var cursor = initial.length
    var compStart = -1
    var compEnd = -1

    val text: String get() = sb.toString()
    val composing: Boolean get() = compStart >= 0

    val connection: InputConnection = Proxy.newProxyInstance(
        InputConnection::class.java.classLoader,
        arrayOf(InputConnection::class.java),
    ) { _, method, args ->
        when (method.name) {
            "beginBatchEdit", "endBatchEdit" -> true
            "getTextBeforeCursor" -> sb.substring(maxOf(0, cursor - (args[0] as Int)), cursor)
            "getCursorCapsMode" -> {
                val req = args[0] as Int
                val before = sb.substring(0, cursor)
                val atStart = before.isEmpty() || Regex(".*[.!?]\\s+$", RegexOption.DOT_MATCHES_ALL).matches(before)
                if (req and 0x4000 != 0 && atStart) 0x4000 else 0
            }
            "setComposingText" -> {
                val t = args[0].toString()
                val start = if (composing) compStart else cursor
                if (composing) sb.replace(compStart, compEnd, t) else sb.insert(cursor, t)
                cursor = start + t.length
                if (t.isEmpty()) {
                    compStart = -1
                    compEnd = -1
                } else {
                    compStart = start
                    compEnd = cursor
                }
                true
            }
            "commitText" -> {
                val t = args[0].toString()
                val start = if (composing) compStart else cursor
                if (composing) sb.replace(compStart, compEnd, t) else sb.insert(cursor, t)
                cursor = start + t.length
                compStart = -1
                compEnd = -1
                true
            }
            "deleteSurroundingText" -> {
                val before = args[0] as Int
                val from = maxOf(0, cursor - before)
                sb.delete(from, cursor)
                cursor = from
                true
            }
            else -> when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                else -> null
            }
        }
    } as InputConnection
}

private class Settings(
    override var autoCapitalize: Boolean = true,
    override var voiceCommands: Boolean = true,
    override var liveText: Boolean = true,
) : TextSettings

class TextCommitterTest {

    private val plainText = InputType.TYPE_CLASS_TEXT
    private val sentences = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    private val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

    private fun committer(editor: FakeEditor, settings: Settings = Settings(), type: Int = sentences) =
        TextCommitter(settings, { editor.connection }, { type })

    @Test
    fun firstPhraseIsCapitalized() {
        val e = FakeEditor()
        committer(e).commitPhrase("hello world", false)
        assertEquals("Hello world", e.text)
    }

    @Test
    fun laterPhrasesAreSeparatedByASpace() {
        val e = FakeEditor()
        val c = committer(e)
        c.commitPhrase("hello", false)
        c.commitPhrase("how are you", false)
        assertEquals("Hello how are you", e.text)
    }

    @Test
    fun liveTextIsReplacedByTheFinalPhrase() {
        val e = FakeEditor()
        val c = committer(e)
        c.showPartial("hel", true)
        assertEquals("Hel", e.text)
        assertTrue(e.composing)
        c.showPartial("hello wor", true)
        assertEquals("Hello wor", e.text)
        c.commitPhrase("hello world", true)
        assertEquals("Hello world", e.text)
        assertFalse(e.composing)
    }

    @Test
    fun liveTextAfterExistingTextGetsSpaceAndCapital() {
        val e = FakeEditor("Hi.")
        val c = committer(e)
        c.showPartial("how are you", true)
        assertEquals("Hi. How are you", e.text)
        c.commitPhrase("how are you", true)
        assertEquals("Hi. How are you", e.text)
    }

    @Test
    fun clearPartialRemovesUnfinishedText() {
        val e = FakeEditor("Hi ")
        val c = committer(e)
        c.showPartial("unfinished", true)
        c.clearPartial()
        assertEquals("Hi ", e.text)
        assertFalse(e.composing)
    }

    @Test
    fun liveTextCanBeSwitchedOff() {
        val e = FakeEditor()
        val c = committer(e, Settings(liveText = false))
        c.showPartial("hello", true)
        assertEquals("", e.text)
        c.commitPhrase("hello", true)
        assertEquals("Hello", e.text)
    }

    @Test
    fun scratchThatRemovesTheLastPhrase() {
        val e = FakeEditor()
        val c = committer(e)
        c.commitPhrase("first phrase", false)
        c.commitPhrase("second phrase", false)
        assertEquals("First phrase second phrase", e.text)
        c.commitPhrase("scratch that", false)
        assertEquals("First phrase", e.text)
    }

    @Test
    fun undoRestoresADeletedSpace() {
        val e = FakeEditor("Hello ")
        val c = committer(e)
        c.commitPhrase(", but", false)
        assertEquals("Hello, but", e.text)
        assertTrue(c.undoLast())
        assertEquals("Hello ", e.text)
    }

    @Test
    fun undoDoesNothingAfterTheTextWasEdited() {
        val e = FakeEditor()
        val c = committer(e)
        c.commitPhrase("hello", false)
        e.sb.append("x")
        e.cursor++
        assertFalse(c.undoLast())
        assertEquals("Hellox", e.text)
        assertFalse(c.canUndo)
    }

    @Test
    fun passwordFieldsGetNoLiveTextAndNoCapitals() {
        val e = FakeEditor()
        val c = committer(e, type = password)
        c.showPartial("hello world", true)
        assertEquals("", e.text)
        c.commitPhrase("hello world", true)
        assertEquals("hello world", e.text)
    }

    @Test
    fun spokenCommandsWork() {
        val e = FakeEditor()
        committer(e).commitPhrase("first line new line second line", false)
        assertEquals("First line\nSecond line", e.text)
    }

    @Test
    fun capitalizationCanBeDisabled() {
        val e = FakeEditor()
        committer(e, Settings(autoCapitalize = false)).commitPhrase("hello", false)
        assertEquals("hello", e.text)
    }

    @Test
    fun noInputConnectionIsHandled() {
        val c = TextCommitter(Settings(), { null }, { null })
        c.showPartial("x", false)
        c.commitPhrase("x", false)
        c.clearPartial()
        assertFalse(c.undoLast())
    }

    @Test
    fun resetForgetsUndoHistory() {
        val e = FakeEditor()
        val c = committer(e)
        c.commitPhrase("hello", false)
        assertTrue(c.canUndo)
        c.reset()
        assertFalse(c.canUndo)
    }
}
