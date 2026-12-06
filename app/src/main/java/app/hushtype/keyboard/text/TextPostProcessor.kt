package app.hushtype.keyboard.text

/** What the text field looks like at the point where the dictated text will be inserted. */
data class TextContext(
    /** Up to a few dozen characters before the cursor (not including text still being composed). */
    val textBefore: String = "",
    /** True when Android says this position should start with a capital (cursor caps mode). */
    val capitalizeHint: Boolean = false,
    /** The user's "auto-capitalize" setting. */
    val autoCapitalize: Boolean = true,
    /** False for e-mail, URL, password, number... fields, where capitals must not be forced. */
    val fieldAllowsCaps: Boolean = true,
)

enum class VoiceAction { NONE, UNDO_LAST }

/**
 * @param text text to insert, already including a leading space when one is needed
 * @param deleteBefore characters to delete before the cursor first (a stray space before a comma)
 * @param action a spoken edit command such as "scratch that"
 */
data class ProcessedText(
    val text: String,
    val deleteBefore: Int = 0,
    val action: VoiceAction = VoiceAction.NONE,
) {
    val isEmpty: Boolean get() = text.isEmpty() && action == VoiceAction.NONE
}

/**
 * Turns raw recognizer output into text that fits the field: fixes casing for models that output
 * plain text, applies spoken commands ("comma", "new line", "scratch that"), capitalizes sentence
 * starts and adds or removes the space at the insertion point. Pure Kotlin so it can be unit tested.
 */
object TextPostProcessor {

    // Private-use characters that mark a replaced command while the text is being cleaned up.
    private const val OPEN_PUNCT = ''
    private const val OPEN_BREAK = ''
    private const val CLOSE = ''

    private val UNDO_PHRASES = setOf("delete that", "scratch that", "undo that")

    private class Command(phrase: String, val symbol: String, val ambiguous: Boolean) {
        val regex: Regex = Regex(
            "(?<![\\p{L}\\p{N}'])" + phrase.split(' ').joinToString("\\s+") { Regex.escape(it) } +
                "(?![\\p{L}\\p{N}'])",
            RegexOption.IGNORE_CASE,
        )
        val isNewline: Boolean get() = symbol.startsWith("\n")
    }

    // Longest phrases first so "new paragraph" wins over "new line", "full stop" over "stop".
    private val COMMANDS = listOf(
        Command("new paragraph", "\n\n", false),
        Command("new line", "\n", false),
        Command("newline", "\n", false),
        Command("question mark", "?", false),
        Command("exclamation mark", "!", false),
        Command("exclamation point", "!", false),
        Command("full stop", ".", false),
        Command("semi colon", ";", false),
        Command("semicolon", ";", false),
        Command("period", ".", true),
        Command("comma", ",", true),
        Command("colon", ":", true),
    )

    /** "a period of time", "the colon cancer": the word is a noun here, not a command. */
    private val AMBIGUOUS_PREVIOUS_WORDS = setOf(
        "a", "an", "the", "this", "that", "each", "every", "same", "last", "first",
        "second", "next", "grace", "trial", "time", "of", "in", "for", "during", "over",
    )

    // Punctuation replaces any punctuation the model already put around the spoken word...
    private val CLEANUP_PUNCT = Regex("[ \\t,;:.!?]*$OPEN_PUNCT([^$CLOSE]*)$CLOSE[,;:.!?]*[ \\t]*")
    // ...but a line break must not eat the full stop that ends the previous sentence.
    private val CLEANUP_BREAK = Regex("[ \\t,;:]*$OPEN_BREAK([^$CLOSE]*)$CLOSE[,;:.!?]*\\s*")
    private val SPACE_BEFORE_NEWLINE = Regex("[ \\t]+\\n")
    private val SENTENCE_START_INSIDE = Regex("([.!?]\\s+|\\n+)(\\p{Ll})")
    private val PRONOUN_I = Regex("\\bi\\b")

    /**
     * @param plainOutput true for models known to output plain text without casing/punctuation
     *        (the streaming Zipformers). For other models casing is detected from the text.
     */
    fun process(
        raw: String,
        ctx: TextContext,
        voiceCommands: Boolean,
        plainOutput: Boolean = false,
    ): ProcessedText {
        var t = raw.trim()
        if (t.isEmpty()) return ProcessedText("")

        if (voiceCommands) {
            val normalized = t.lowercase().filter { it.isLetter() || it == ' ' }.trim()
            if (normalized in UNDO_PHRASES) return ProcessedText("", 0, VoiceAction.UNDO_LAST)
        }

        // 1. Detect models that output plain (all lower case or ALL CAPS) text.
        var lacksCasing = false
        val letters = t.filter { it.isLetter() }
        if (letters.isNotEmpty()) {
            if (plainOutput) {
                t = t.lowercase()
                lacksCasing = true
            } else if (letters.none { it.isLowerCase() } && t.contains(' ')) {
                t = t.lowercase() // ALL CAPS phrase
                lacksCasing = true
            } else if (letters.none { it.isUpperCase() }) {
                lacksCasing = true // all lower case
            }
        }

        // 2. Spoken punctuation and line breaks.
        if (voiceCommands) t = applyCommands(t)

        // 3. Casing repairs inside the text.
        if (lacksCasing) {
            t = PRONOUN_I.replace(t, "I")
            t = SENTENCE_START_INSIDE.replace(t) { m -> m.groupValues[1] + m.groupValues[2].uppercase() }
        }

        t = t.trimStart(' ', '\t').trimEnd(' ', '\t')
        if (t.isEmpty()) return ProcessedText("")

        // 4. Capitalize the first letter when the cursor is at the start of a sentence.
        if (ctx.autoCapitalize && ctx.fieldAllowsCaps &&
            (ctx.capitalizeHint || atSentenceStart(ctx.textBefore)) &&
            t.first().isLetter() && t.first().isLowerCase()
        ) {
            t = t.first().uppercaseChar() + t.substring(1)
        }

        // 5. Spacing at the insertion point.
        val before = ctx.textBefore
        var deleteBefore = 0
        if (t.first() in NO_SPACE_BEFORE && before.endsWith(" ")) deleteBefore = 1
        if (needsLeadingSpace(before, t)) t = " $t"

        return ProcessedText(t, deleteBefore)
    }

    private fun applyCommands(input: String): String {
        var t = input
        for (command in COMMANDS) {
            val source = t
            t = command.regex.replace(source) { m ->
                val previous = source.substring(0, m.range.first).trimEnd()
                    .substringAfterLast(' ').lowercase().trim { !it.isLetter() }
                if (command.ambiguous && previous in AMBIGUOUS_PREVIOUS_WORDS) {
                    m.value
                } else {
                    val open = if (command.isNewline) OPEN_BREAK else OPEN_PUNCT
                    "$open${command.symbol}$CLOSE"
                }
            }
        }
        if (t.indexOf(OPEN_PUNCT) < 0 && t.indexOf(OPEN_BREAK) < 0) return t
        t = CLEANUP_BREAK.replace(t) { m -> m.groupValues[1] }
        t = CLEANUP_PUNCT.replace(t) { m -> m.groupValues[1] + " " }
        return SPACE_BEFORE_NEWLINE.replace(t, "\n")
    }

    private const val NO_SPACE_BEFORE = ",.;:!?)]}%’”…"

    /** True when the next character typed/dictated here starts a new sentence. */
    fun atSentenceStart(before: String): Boolean {
        if (before.isEmpty()) return true
        val trimmed = before.trimEnd(' ', '\t')
        if (trimmed.isEmpty() || trimmed.endsWith("\n")) return true
        val last = trimmed.last()
        if (last in ".!?…") return true
        // A closing quote or bracket after the sentence end: He said "no." Then...
        if (last in "\"'”’)" && trimmed.length >= 2 && trimmed[trimmed.length - 2] in ".!?…") return true
        return false
    }

    fun needsLeadingSpace(before: String, text: String): Boolean {
        if (before.isEmpty() || text.isEmpty()) return false
        val first = text.first()
        if (first.isWhitespace() || first in NO_SPACE_BEFORE) return false
        val last = before.last()
        if (last.isWhitespace()) return false
        if (last in "([{“‘¿¡") return false
        return true
    }
}
