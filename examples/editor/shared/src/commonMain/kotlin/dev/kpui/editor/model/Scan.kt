package dev.kpui.editor.model

/** What the tokenizers of several languages do alike, on one line of text. */
internal object Scan {
    fun isWordStart(c: Char): Boolean = c == '_' || c.isLetter()

    fun isWord(c: Char): Boolean = c == '_' || c.isLetterOrDigit()

    fun isBlank(c: Char): Boolean = c == ' ' || c == '\t'

    /** Where the spaces and tabs from [from] on end. */
    fun blanks(line: CharSequence, from: Int): Int {
        var i = from
        while (i < line.length && isBlank(line[i])) i++
        return i
    }

    /** Where the word from [from] on ends; the characters in [also] belong to it. */
    fun word(line: CharSequence, from: Int, also: String = ""): Int {
        var i = from
        while (i < line.length && (isWord(line[i]) || line[i] in also)) i++
        return i
    }

    /** Where the number that starts at [from] ends, with its exponent and what is written right behind it (`0xFFn`, `12px`). */
    fun number(line: CharSequence, from: Int): Int {
        var i = from
        val hex = line[from] == '0' && from + 1 < line.length && line[from + 1] in "xX"
        while (i < line.length) {
            val c = line[i]
            val sign = (c == '+' || c == '-') && i > from && line[i - 1] in "eE" && !hex && i + 1 < line.length && line[i + 1].isDigit()
            val point = c == '.' && i + 1 < line.length && line[i + 1].isDigit()
            if (!isWord(c) && !sign && !point) break
            i++
        }
        return i
    }

    /** Whether a number starts at [at]. */
    fun isNumber(line: CharSequence, at: Int): Boolean =
        line[at].isDigit() || line[at] == '.' && at + 1 < line.length && line[at + 1].isDigit()

    /**
     * The inside of a string from [from] on, up to and with the [close] that ends it, its
     * escapes as [TokenKind.Template]; [opened] is where its token starts. Returns where it ends,
     * or -1 where nothing closes it on this line: everything to the line's end is written then.
     */
    fun string(line: CharSequence, from: Int, close: String, out: Tokens, opened: Int = from, escapes: Boolean = true, kind: TokenKind = TokenKind.String): Int {
        var i = from
        var start = opened
        while (i < line.length) {
            if (escapes && line[i] == '\\') {
                val end = minOf(line.length, i + 2)
                out.add(start, i, kind)
                out.add(i, end, TokenKind.Template)
                i = end
                start = end
            } else if (line[i] == close[0] && line.startsWith(close, i)) {
                out.add(start, i + close.length, kind)
                return i + close.length
            } else {
                i++
            }
        }
        out.add(start, line.length, kind)
        return -1
    }

    /** Where a string from [from] on is closed by [quote], or -1 if not on this line. */
    fun closes(line: CharSequence, from: Int, quote: Char): Int {
        var i = from
        while (i < line.length) {
            if (line[i] == '\\') i++ else if (line[i] == quote) return i
            i++
        }
        return -1
    }

    /** Writes the comment from [opened] on, looked for its end [close] from [from] on; where it ends, or -1 if not on this line. */
    fun comment(line: CharSequence, from: Int, close: String, out: Tokens, opened: Int = from): Int {
        val end = line.indexOf(close, from)
        out.add(opened, if (end < 0) line.length else end + close.length, TokenKind.Comment)
        return if (end < 0) -1 else end + close.length
    }

    /** Writes the [inner] tokens of a piece of the line that starts at [at]. */
    fun copy(inner: Tokens, at: Int, out: Tokens) {
        for (i in 0 until inner.count) out.add(at + inner.start(i), at + inner.end(i), inner.kind(i))
    }
}
