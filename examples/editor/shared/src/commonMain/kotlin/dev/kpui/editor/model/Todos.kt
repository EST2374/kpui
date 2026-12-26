package dev.kpui.editor.model

/** The marks that say what is still to be done, `TODO` and `FIXME`: in comments, and Kotlin's call `TODO()`. */
object Todos {
    private val MARKS = listOf("TODO", "FIXME")

    // The longest that is shown of what is to be done, in characters.
    private const val MOST = 300

    /** Where the first mark of [text] from [from] on starts, or -1; `TODOS` and `myTODO` are none. */
    fun markIn(text: CharSequence, from: Int = 0): Int = MARKS.minOf { mark ->
        var at = text.indexOf(mark, from)
        while (at >= 0 && (at > 0 && isPartOfWord(text[at - 1]) || at + mark.length < text.length && isPartOfWord(text[at + mark.length]))) {
            at = text.indexOf(mark, at + 1)
        }
        if (at < 0) Int.MAX_VALUE else at
    }.let { if (it == Int.MAX_VALUE) -1 else it }

    /** The mark that starts at [at] of [text]. */
    fun markAt(text: CharSequence, at: Int): String = MARKS.first { text.startsWith(it, at) }

    /** What is to be done in [text], the file called [name], at most one for each line and [limit] in all. */
    fun of(name: String, text: String, limit: Int = Int.MAX_VALUE): List<ProjectHit> {
        // Most files have none, and are not read as code for that.
        var at = markIn(text)
        if (at < 0) return emptyList()
        val language = Tokenizer.forFile(name)
        if (language == PlainTokenizer) return emptyList()
        val rope = Rope.of(text)
        val highlighter = Highlighter(rope, language)
        val tokens = Tokens()
        val found = ArrayList<ProjectHit>()
        while (at >= 0 && found.size < limit) {
            val line = rope.lineOf(at)
            val start = rope.lineStart(line)
            val shown = highlighter.tokens(line, tokens)
            val mark = markAt(text, at)
            val end = endOf(shown, at - start, tokens)
            if (end < 0) {
                at = markIn(text, at + mark.length)
                continue
            }
            var what = shown.substring(at - start, end).take(MOST).trimEnd()
            for (closing in ENDS) what = what.removeSuffix(closing).trimEnd()
            found += ProjectHit(line, at - start, at, mark.length, what, 0)
            at = markIn(text, rope.lineEnd(line))
        }
        return found
    }

    // Where the comment with a mark at [column] of [line] ends there, or -1 where the mark is in no comment.
    private fun endOf(line: String, column: Int, tokens: Tokens): Int {
        for (i in 0 until tokens.count) {
            if (column !in tokens.start(i) until tokens.end(i)) continue
            // Kotlin's `TODO("later")` throws until somebody writes what belongs there.
            return when {
                tokens.kind(i) == TokenKind.Comment -> tokens.end(i)
                tokens.kind(i) == TokenKind.Function && line.startsWith("TODO(", column) -> line.length
                else -> -1
            }
        }
        return -1
    }

    // What closes a comment in one language or another.
    private val ENDS = listOf("*/", "-->", "--%>")

    private fun isPartOfWord(c: Char): Boolean = c.isLetterOrDigit() || c == '_'
}
