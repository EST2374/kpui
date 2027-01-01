package dev.kpui.editor.model

/**
 * Finds a text in another one without a regular expression: what a search in every file of a
 * project does with millions of characters. It compares the end of [wanted] first and jumps on
 * by as much as the character there allows (Horspool's way), so most of a text is never looked
 * at. Without [matchCase] two characters are the same when their upper case letters have the same
 * lower case one, as in Java's regular expressions.
 */
internal class TextScan(wanted: String, private val matchCase: Boolean, private val wholeWord: Boolean) {
    private val wanted = CharArray(wanted.length) { if (matchCase) wanted[it] else folded(wanted[it]) }

    // How far to go on when the text has a character with these last eight bits under the end of
    // [wanted]; characters that share them share the smaller step.
    private val steps = IntArray(256) { wanted.length }.also { steps ->
        for (i in 0 until wanted.length - 1) steps[this.wanted[i].code and 0xff] = wanted.length - 1 - i
    }

    /** Where the first match in [text] from [from] on starts, or -1. */
    fun next(text: String, from: Int): Int {
        val last = wanted.size - 1
        if (last < 0) return -1
        val end = wanted[last]
        var at = from + last
        while (at < text.length) {
            val c = if (matchCase) text[at] else folded(text[at])
            if (c == end && isAt(text, at - last) && (!wholeWord || isWord(text, at - last, at + 1))) return at - last
            at += steps[c.code and 0xff]
        }
        return -1
    }

    private fun isAt(text: String, start: Int): Boolean {
        for (i in 0 until wanted.size - 1) {
            val c = text[start + i]
            if (wanted[i] != (if (matchCase) c else folded(c))) return false
        }
        return true
    }

    companion object {
        /** Whether no word goes on before [start] or after [end] in [text]. */
        fun isWord(text: String, start: Int, end: Int): Boolean = startsWord(text, start) && (end >= text.length || !isPartOfWord(text[end]))

        /** Whether no word goes on before [start] in [text]. */
        fun startsWord(text: String, start: Int): Boolean = start == 0 || !isPartOfWord(text[start - 1])

        private fun isPartOfWord(c: Char): Boolean = when {
            c.code < 128 -> c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'
            c.isLetterOrDigit() -> true
            else -> c.category == CharCategory.LETTER_NUMBER || c.category == CharCategory.OTHER_NUMBER
        }

        private fun folded(c: Char): Char = when {
            c.code >= 128 -> c.uppercaseChar().lowercaseChar()
            c in 'A'..'Z' -> c + 32
            else -> c
        }
    }
}
