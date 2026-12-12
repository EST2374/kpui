package dev.kpui.editor.model

/**
 * Finds the bracket that belongs to the one next to a caret, for the editor to mark both. With
 * a [Highlighter], brackets inside strings and comments are not counted, so `"("` in a string
 * does not throw the count off; a bracket that is itself inside one has no partner.
 */
object Brackets {
    private const val OPEN = "([{"
    private const val CLOSE = ")]}"

    /**
     * The offsets of the bracket at [caret] or right before it (the one before wins, as the
     * caret has just passed it) and of its partner, or `null` when there is no bracket there or
     * no partner within [limit] characters.
     */
    fun match(rope: Rope, caret: Int, highlighter: Highlighter? = null, limit: Int = 100_000): Pair<Int, Int>? {
        val code = CodeChars(rope, highlighter)
        for (at in intArrayOf(caret - 1, caret)) {
            if (at !in 0 until rope.length) continue
            val c = rope[at]
            val open = OPEN.indexOf(c)
            val close = CLOSE.indexOf(c)
            if ((open < 0 && close < 0) || !code.isCode(at)) continue
            val partner = if (open >= 0) scan(rope, at, 1, OPEN[open], CLOSE[open], code, limit)
            else scan(rope, at, -1, CLOSE[close], OPEN[close], code, limit)
            return if (partner >= 0) at to partner else null
        }
        return null
    }

    /**
     * Where Ctrl+Shift+M takes the caret from [caret]: past the partner of the bracket there
     * when it lies ahead, before it when it lies behind, so that a second press comes back;
     * away from any bracket, before the bracket that opens the block around it. `null` when
     * there is none.
     */
    fun jump(rope: Rope, caret: Int, highlighter: Highlighter? = null, limit: Int = 100_000): Int? {
        val pair = match(rope, caret, highlighter, limit)
        if (pair != null) {
            val (at, partner) = pair
            return if (partner > at) partner + 1 else partner
        }
        return enclosing(rope, caret, highlighter, limit)
    }

    /** The offset of the bracket that opens the block around [caret], or `null` at the top. */
    fun enclosing(rope: Rope, caret: Int, highlighter: Highlighter? = null, limit: Int = 100_000): Int? {
        val code = CodeChars(rope, highlighter)
        var depth = 0
        var at = minOf(caret, rope.length) - 1
        var budget = limit
        while (at >= 0 && budget-- > 0) {
            val c = rope[at]
            if ((c in OPEN || c in CLOSE) && code.isCode(at)) {
                if (c in CLOSE) depth++ else if (depth == 0) return at else depth--
            }
            at--
        }
        return null
    }

    private fun scan(rope: Rope, from: Int, step: Int, same: Char, other: Char, code: CodeChars, limit: Int): Int {
        var depth = 0
        var at = from
        var budget = limit
        while (at in 0 until rope.length && budget-- > 0) {
            val c = rope[at]
            if ((c == same || c == other) && code.isCode(at)) {
                if (c == same) depth++ else depth--
                if (depth == 0) return at
            }
            at += step
        }
        return -1
    }

    // Whether a character counts as code, from the tokens of its line, which it keeps while the
    // scan stays on that line.
    private class CodeChars(private val rope: Rope, private val highlighter: Highlighter?) {
        private val tokens = Tokens()
        private var line = -1
        private var lineStart = 0

        fun isCode(offset: Int): Boolean {
            val lines = highlighter ?: return true
            if (line < 0 || offset < lineStart || rope.lineOf(offset) != line) {
                line = rope.lineOf(offset)
                lineStart = rope.lineStart(line)
                lines.tokens(line, tokens)
            }
            val column = offset - lineStart
            for (i in 0 until tokens.count) {
                if (column >= tokens.start(i) && column < tokens.end(i)) {
                    val kind = tokens.kind(i)
                    return kind != TokenKind.String && kind != TokenKind.Comment && kind != TokenKind.Template
                }
            }
            return true
        }
    }
}
