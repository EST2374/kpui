package dev.kpui.editor.model

/**
 * The steps of IntelliJ's Ctrl+W, which selects ever larger pieces of code around a selection:
 * the word, the inside of a string and the string with its quotes, the inside of the brackets
 * around it (first without the spaces and line breaks at its ends) and the brackets with it,
 * the lines of what the brackets belong to, the selection's lines, and the whole text.
 *
 * It reads the code through brackets and the [Highlighter]'s tokens, not a syntax tree, so it
 * works for every language the editor colours; with a highlighter, brackets inside strings and
 * comments are not counted.
 */
object ExtendSelection {
    /**
     * The smallest of the steps that holds [start] up to [end] and more than that, as its start
     * and end offsets, or `null` when the whole text is selected.
     */
    fun grow(rope: Rope, start: Int, end: Int, highlighter: Highlighter? = null): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        fun offer(from: Int, to: Int) {
            if (from > start || to < end || (from == start && to == end) || from > to) return
            val current = best
            if (current == null || to - from < current.second - current.first) best = from to to
        }

        // The word at a caret, or around a selection inside one.
        val line = rope.lineOf(start)
        val lineStart = rope.lineStart(line)
        val lineEnd = rope.lineEnd(line)
        var wordStart = start
        while (wordStart > lineStart && isWordChar(rope[wordStart - 1])) wordStart--
        var wordEnd = maxOf(start, wordStart)
        while (wordEnd < lineEnd && isWordChar(rope[wordEnd])) wordEnd++
        if (wordEnd > wordStart) offer(wordStart, wordEnd)

        // A string or a comment token of the line, inside its quotes and with them.
        if (highlighter != null && rope.lineOf(end) == line) {
            val tokens = Tokens()
            highlighter.tokens(line, tokens)
            for (i in 0 until tokens.count) {
                val kind = tokens.kind(i)
                if (kind != TokenKind.String && kind != TokenKind.Comment) continue
                val from = lineStart + tokens.start(i)
                val to = lineStart + tokens.end(i)
                if (from > start || to < end) continue
                offer(from, to)
                if (kind == TokenKind.String && to - from >= 2 && rope[from] == rope[to - 1]) offer(from + 1, to - 1)
            }
        }

        // Each pair of brackets around the selection, from the inside out.
        var at = start
        var levels = 0
        while (levels++ < MAX_LEVELS) {
            val open = Brackets.enclosing(rope, at, highlighter) ?: break
            val pair = Brackets.match(rope, open + 1, highlighter)
            val close = pair?.second?.takeIf { pair.first == open } ?: break
            if (close < end - 1) {
                at = open
                continue
            }
            var innerStart = open + 1
            var innerEnd = close
            offer(innerStart, innerEnd)
            while (innerStart < innerEnd && rope[innerStart].isWhitespace()) innerStart++
            while (innerEnd > innerStart && rope[innerEnd - 1].isWhitespace()) innerEnd--
            offer(innerStart, innerEnd)
            offer(open, close + 1)
            // What the brackets belong to: from the first character of the opening one's line
            // to the end of the closing one's, as a function and its body.
            offer(textStart(rope, rope.lineOf(open)), rope.lineEnd(rope.lineOf(close)))
            at = open
        }

        // The selection's lines, without and with their indentation.
        val lastLine = rope.lineOf(end)
        offer(textStart(rope, line), rope.lineEnd(lastLine))
        offer(lineStart, rope.lineEnd(lastLine))
        offer(0, rope.length)
        return best
    }

    private const val MAX_LEVELS = 200

    // The first character of [line] that is not a space or a tab.
    private fun textStart(rope: Rope, line: Int): Int {
        val end = rope.lineEnd(line)
        var at = rope.lineStart(line)
        while (at < end && (rope[at] == ' ' || rope[at] == '\t')) at++
        return at
    }

    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'
}
