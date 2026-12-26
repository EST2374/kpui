package dev.kpui.editor.model

/**
 * The tokens of a whole text that mean something to who looks for declarations: without spaces
 * and comments, every bracket one of its own, each with its line and the bracket it goes with.
 */
internal class CodeTokens(rope: Rope, tokenizer: Tokenizer) {
    private val texts = ArrayList<String>()
    private val kinds = ArrayList<TokenKind>()
    private var places = IntArray(3 * 256)

    /** How many there are. */
    val size: Int get() = texts.size

    init {
        val tokens = Tokens()
        // The brackets that are open.
        var open = IntArray(64)
        var depth = 0
        var state = 0
        for (line in 0 until rope.lineCount) {
            val text = rope.line(line)
            state = tokenizer.tokenize(text, state, tokens)
            val start = rope.lineStart(line)
            for (i in 0 until tokens.count) {
                val kind = tokens.kind(i)
                if (kind == TokenKind.Whitespace || kind == TokenKind.Comment) continue
                if (kind != TokenKind.Punctuation) {
                    add(text.substring(tokens.start(i), tokens.end(i)), kind, start + tokens.start(i), line)
                    continue
                }
                for (at in tokens.start(i) until tokens.end(i)) {
                    val c = text[at]
                    add(MARKS[c] ?: c.toString(), kind, start + at, line)
                    if (c in "([{") {
                        if (depth == open.size) open = open.copyOf(depth * 2)
                        open[depth++] = size - 1
                    } else if (c in ")]}") {
                        // One that nothing opened, or that closes another than the last: the code is being typed.
                        val opens = if (c == ')') "(" else if (c == ']') "[" else "{"
                        var level = depth - 1
                        while (level >= 0 && texts[open[level]] != opens) level--
                        if (level < 0) continue
                        depth = level
                        places[3 * open[level] + 2] = size - 1
                    }
                }
            }
        }
    }

    private fun add(text: String, kind: TokenKind, offset: Int, line: Int) {
        if (3 * size + 3 > places.size) places = places.copyOf(places.size * 2)
        places[3 * size] = offset
        places[3 * size + 1] = line
        places[3 * size + 2] = -1
        texts += text
        kinds += kind
    }

    /** What token [at] says; nothing past the ends. */
    fun text(at: Int): String = if (at in texts.indices) texts[at] else ""

    /** Where token [at] starts in the text. */
    fun offset(at: Int): Int = places[3 * at]

    /** The line that token [at] is on, or -1 past the ends. */
    fun line(at: Int): Int = if (at in texts.indices) places[3 * at + 1] else -1

    /** The bracket that closes the one at [at], or the last token of all while it is not typed yet. */
    fun close(at: Int): Int = places[3 * at + 2].let { if (it < 0) size - 1 else it }

    /** Whether token [at] opens something. */
    fun opens(at: Int): Boolean = at in kinds.indices && kinds[at] == TokenKind.Punctuation && texts[at][0] in "([{"

    /** What comes after token [at], or after all that is in it where it is a bracket that opens. */
    fun after(at: Int): Int = if (opens(at)) close(at) + 1 else at + 1

    /** What token [at] is, or `null` past the ends. */
    fun kind(at: Int): TokenKind? = if (at in kinds.indices) kinds[at] else null

    /** Whether token [at] is a name. */
    fun isName(at: Int): Boolean = when (kind(at)) {
        TokenKind.Identifier, TokenKind.Type, TokenKind.Function, TokenKind.Property -> true
        else -> false
    }

    /** How many angle brackets token [at] opens, or closes where that is less than none; not the `>` of an arrow. */
    fun angles(at: Int): Int {
        if (kind(at) != TokenKind.Operator) return 0
        val text = texts[at]
        return if (text == "->" || text == "=>") 0 else text.count { it == '<' } - text.count { it == '>' }
    }

    private companion object {
        val MARKS = "()[]{},;<>".associateWith { it.toString() }
    }
}
