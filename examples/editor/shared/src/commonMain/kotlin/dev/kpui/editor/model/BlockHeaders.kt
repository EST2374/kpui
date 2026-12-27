package dev.kpui.editor.model

/**
 * Where the statement begins whose block a brace opens, in Rust and Go: what stands between the
 * `if` and the brace has no parentheses around it there, and may hold braces of its own.
 */
internal class BlockHeaders(rope: Rope, tokenizer: Tokenizer) {
    private val isGo = tokenizer == GoTokenizer
    private val tokens = CodeTokens(rope, tokenizer)

    // The bracket that each closing one goes with, or -1.
    private val partners = IntArray(tokens.size) { -1 }

    init {
        for (i in 0 until tokens.size) if (tokens.opens(i)) tokens.close(i).let { if (tokens.text(it) in CLOSING) partners[it] = i }
    }

    /**
     * The first word of the statement that the brace at [open] belongs to (`else if` as one), or an
     * empty one for a block on its own, with where the statement begins; `null` where the brace is
     * something else.
     */
    fun before(open: Int): Pair<String, Int>? {
        val brace = indexOf(open) ?: return null
        var first = brace
        var i = brace - 1
        while (i >= 0) {
            val text = tokens.text(i)
            if (isGo && endsLine(i)) break
            if (text == "(" || text == "[" || text == "{" || !isGo && (text == ";" || text == "," || text == "=>")) break
            if (text == "}" && !goesOn(i)) break
            if (text == ")" || text == "]" || text == "}") i = partners[i].also { if (it < 0) return null }
            first = i--
        }
        var word = first
        // `'outer: for`, in Go `outer:` stands on a line of its own.
        if (!isGo && tokens.text(first).startsWith('\'') && tokens.text(first + 1).startsWith(":")) word = first + 2
        val name = when (tokens.text(word)) {
            // Behind a comma it is a function's, whose `where` ends with one.
            "{" -> if (word == brace && (isGo || brace == 0 || tokens.text(brace - 1) in BEFORE_A_BLOCK)) "" else return null
            "if", "for" -> tokens.text(word)
            "while" -> if (isGo) return null else "while"
            "loop", "unsafe" -> if (isGo || word + 1 != brace) return null else tokens.text(word)
            "else" -> if (word + 1 == brace) "else" else if (tokens.text(word + 1) == "if") "else if" else return null
            else -> return null
        }
        return name to tokens.offset(first)
    }

    /** Where the brace is that belongs to the `else` at [offset], or -1. */
    fun braceOf(offset: Int): Int {
        var i = (indexOf(offset) ?: return -1) + 1
        while (i < tokens.size) {
            val text = tokens.text(i)
            if (text == ")" || text == "]" || text == "}" || text == ";" && !isGo) return -1
            if (text == "{" && !goesOn(tokens.close(i))) return tokens.offset(i)
            i = tokens.after(i)
        }
        return -1
    }

    // Whether a closed brace is in the middle of a header: `if let Cup { size } = cup {` in Rust, in
    // Go `for _, n := range []int{1, 2} {`.
    private fun goesOn(close: Int): Boolean {
        val next = tokens.text(close + 1)
        return if (isGo) next != "else" && next != "" && tokens.line(close) == tokens.line(close + 1) else next == "=" || next == "|"
    }

    // Go ends a statement with a line whose last word may end one.
    private fun endsLine(at: Int): Boolean {
        if (tokens.line(at) == tokens.line(at + 1)) return false
        val text = tokens.text(at)
        return when (tokens.kind(at)) {
            TokenKind.Punctuation -> text == ")" || text == "]" || text == "}"
            TokenKind.Operator -> text == "++" || text == "--"
            TokenKind.Keyword -> text != "else" && text != "range"
            else -> true
        }
    }

    private fun indexOf(offset: Int): Int? {
        var from = 0
        var to = tokens.size - 1
        while (from <= to) {
            val middle = (from + to) / 2
            val there = tokens.offset(middle)
            if (there == offset) return middle
            if (there < offset) from = middle + 1 else to = middle - 1
        }
        return null
    }

    private companion object {
        val CLOSING = setOf(")", "]", "}")
        val BEFORE_A_BLOCK = setOf("{", "}", ";")
    }
}
