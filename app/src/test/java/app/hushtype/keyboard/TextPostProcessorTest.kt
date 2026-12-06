package app.hushtype.keyboard

import app.hushtype.keyboard.text.TextContext
import app.hushtype.keyboard.text.TextPostProcessor
import app.hushtype.keyboard.text.VoiceAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextPostProcessorTest {

    private fun run(
        raw: String,
        before: String = "",
        hint: Boolean = false,
        auto: Boolean = true,
        commands: Boolean = true,
        plain: Boolean = false,
        allowsCaps: Boolean = true,
    ) = TextPostProcessor.process(
        raw,
        TextContext(textBefore = before, capitalizeHint = hint, autoCapitalize = auto, fieldAllowsCaps = allowsCaps),
        voiceCommands = commands,
        plainOutput = plain,
    )

    @Test
    fun capitalizesAtStartOfEmptyField() {
        assertEquals("Hello world", run("hello world").text)
    }

    @Test
    fun keepsModelCapitalizationAndPunctuation() {
        assertEquals("Hello, how are you?", run("Hello, how are you?").text)
    }

    @Test
    fun addsLeadingSpaceAfterWord() {
        assertEquals(" world", run("world", before = "Hello").text)
    }

    @Test
    fun noLeadingSpaceAfterSpace() {
        assertEquals("world", run("world", before = "Hello ").text)
    }

    @Test
    fun noLeadingSpaceAfterNewline() {
        assertEquals("Hello", run("hello", before = "Line one.\n").text)
    }

    @Test
    fun capitalizesAfterSentenceEnd() {
        assertEquals(" Next sentence", run("next sentence", before = "First sentence.").text)
    }

    @Test
    fun doesNotCapitalizeMidSentenceForPlainText() {
        assertEquals(" and then", run("and then", before = "I went home").text)
    }

    @Test
    fun androidCapsHintForcesCapital() {
        assertEquals("Hello", run("hello", before = "x", hint = true).text.trim())
    }

    @Test
    fun autoCapitalizeCanBeDisabled() {
        assertEquals("hello world", run("hello world", auto = false).text)
    }

    @Test
    fun fieldsThatForbidCapsAreLeftAlone() {
        assertEquals("hello world", run("hello world", allowsCaps = false).text)
    }

    @Test
    fun allCapsModelOutputIsFixed() {
        assertEquals("Hello world I am here", run("HELLO WORLD I AM HERE").text)
    }

    @Test
    fun plainOutputSingleWordIsLowercasedThenCapitalized() {
        assertEquals("Hello", run("HELLO", plain = true).text)
    }

    @Test
    fun acronymAloneIsLeftAlone() {
        assertEquals("NASA", run("NASA").text)
    }

    @Test
    fun pronounIIsFixedForLowercaseOutput() {
        assertEquals("Yes I think I'm", run("yes i think i'm").text)
    }

    @Test
    fun lowercaseOutputGetsSentenceCapitals() {
        assertEquals("It works. Does it? Yes", run("it works. does it? yes").text)
    }

    @Test
    fun spokenPunctuation() {
        assertEquals("Hello, how are you?", run("hello comma how are you question mark").text)
    }

    @Test
    fun spokenPunctuationWithModelPunctuationAround() {
        assertEquals("Hello, how are you?", run("Hello, comma, how are you? Question mark.").text)
    }

    @Test
    fun spokenNewLine() {
        assertEquals("First line\nSecond line", run("first line new line second line").text)
    }

    @Test
    fun spokenNewLineAloneInsertsNewline() {
        assertEquals("\n", run("new line", before = "Hello").text)
    }

    @Test
    fun newParagraph() {
        assertEquals("One.\n\nTwo", run("one period new paragraph two").text)
    }

    @Test
    fun periodAsNounIsNotACommand() {
        assertEquals("The grace period ends soon", run("the grace period ends soon").text)
        assertEquals("It was a period of calm", run("it was a period of calm").text)
    }

    @Test
    fun commandsCanBeDisabled() {
        assertEquals("Hello comma world", run("hello comma world", commands = false).text)
    }

    @Test
    fun scratchThatIsAnUndoAction() {
        val r = run("Scratch that.")
        assertEquals(VoiceAction.UNDO_LAST, r.action)
        assertEquals("", r.text)
        assertEquals(VoiceAction.UNDO_LAST, run("delete that").action)
    }

    @Test
    fun scratchThatIsTextWhenCommandsAreOff() {
        val r = run("scratch that", commands = false)
        assertEquals(VoiceAction.NONE, r.action)
        assertEquals("Scratch that", r.text)
    }

    @Test
    fun trailingSpaceIsRemovedBeforePunctuation() {
        val r = run(", but", before = "Hello ")
        assertEquals(1, r.deleteBefore)
        assertEquals(", but", r.text)
    }

    @Test
    fun emptyInputGivesEmptyResult() {
        assertTrue(run("   ").isEmpty)
        assertFalse(run("a").isEmpty)
    }

    @Test
    fun sentenceStartDetection() {
        assertTrue(TextPostProcessor.atSentenceStart(""))
        assertTrue(TextPostProcessor.atSentenceStart("Done. "))
        assertTrue(TextPostProcessor.atSentenceStart("Done?"))
        assertTrue(TextPostProcessor.atSentenceStart("a\n"))
        assertTrue(TextPostProcessor.atSentenceStart("He said \"no.\""))
        assertFalse(TextPostProcessor.atSentenceStart("Hello"))
        assertFalse(TextPostProcessor.atSentenceStart("Hello, "))
    }
}
