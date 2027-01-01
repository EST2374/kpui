package dev.kpui.editor.model

/**
 * Splits a line of CSS into [Tokens]; with [nested], of SCSS or Less, which have `//` comments
 * and variables as well. A word is the name of a property where a `:` follows and no `{` comes
 * before the declaration ends, else a part of a selector.
 *
 * The state is [IN_COMMENT], [IN_VALUE] (a value over several lines, or what stands behind an
 * `@media`) and, above them, how many braces are open.
 */
class StyleTokenizer private constructor(private val nested: Boolean) : Tokenizer {
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var depth = state shr 2
        var inValue = state and IN_VALUE != 0
        fun now(more: Int = 0) = (minOf(depth, DEEPEST) shl 2) or (if (inValue) IN_VALUE else 0) or more
        var i = 0
        if (state and IN_COMMENT != 0) {
            i = Scan.comment(line, 0, "*/", out)
            if (i < 0) return state
        }
        // Where the next `{` and the next end of a declaration are, looked for once each.
        var brace = -1
        var end = -1
        fun isProperty(from: Int): Boolean {
            if (brace < from) brace = line.indexOf('{', from).let { if (it < 0) n else it }
            if (end < from) end = line.indexOfAny(charArrayOf(';', '}'), from).let { if (it < 0) n else it }
            return end <= brace
        }
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '/' && i + 1 < n && line[i + 1] == '*' -> {
                    i = Scan.comment(line, i + 2, "*/", out, i)
                    if (i < 0) return now(IN_COMMENT)
                }
                // Not the one in `url(https://...)`.
                nested && c == '/' && i + 1 < n && line[i + 1] == '/' && (i == 0 || line[i - 1] != ':') -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                c == '"' || c == '\'' -> i = Scan.string(line, i + 1, c.toString(), out, i).let { if (it < 0) n else it }
                c == '@' -> {
                    i = Scan.word(line, i + 1, "-")
                    out.add(start, i, TokenKind.Keyword)
                    // A variable of Less is set as a property is.
                    if (!(nested && Scan.blanks(line, i).let { it < n && line[it] == ':' })) inValue = true
                }
                c == '{' -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                    depth++
                    inValue = false
                }
                c == '}' || c == ';' -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                    if (c == '}' && depth > 0) depth--
                    inValue = false
                }
                c in "()[]," -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                }
                c == '#' && inValue && i + 1 < n && Scan.isWord(line[i + 1]) -> {
                    i = Scan.word(line, i + 1)
                    out.add(start, i, TokenKind.Number)
                }
                Scan.isNumber(line, i) || (c == '-' || c == '+') && inValue && i + 1 < n && Scan.isNumber(line, i + 1) -> {
                    i = Scan.number(line, i + if (c == '-' || c == '+') 1 else 0)
                    if (i < n && line[i] == '%') i++
                    out.add(start, i, TokenKind.Number)
                }
                c == '!' && inValue && i + 1 < n && line[i + 1].isLetter() -> {
                    i = Scan.word(line, i + 1)
                    out.add(start, i, TokenKind.Keyword)
                }
                isNameStart(line, i) -> {
                    i = Scan.word(line, i + 1, "-")
                    val next = Scan.blanks(line, i)
                    val isSet = !inValue && next < n && line[next] == ':' && (depth > 0 || c == '$' || c == '-') && isProperty(next)
                    out.add(
                        start, i,
                        when {
                            isSet || c == '$' || line.startsWith("--", start) -> TokenKind.Property
                            i < n && line[i] == '(' -> TokenKind.Function
                            inValue -> TokenKind.Identifier
                            else -> TokenKind.Keyword
                        },
                    )
                    if (isSet) {
                        out.add(i, next, TokenKind.Whitespace)
                        i = next + 1
                        out.add(next, i, TokenKind.Punctuation)
                        inValue = true
                    }
                }
                // `.name`, `#name` and `:hover` of a selector.
                !inValue && (c == '.' || c == '#' || c == ':') && i + 1 < n -> {
                    while (i < n && line[i] == c) i++
                    i = Scan.word(line, i, "-")
                    out.add(start, i, if (c == ':') TokenKind.Function else TokenKind.Type)
                }
                else -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                }
            }
        }
        return now()
    }

    private fun isNameStart(line: CharSequence, at: Int): Boolean {
        val c = line[at]
        if (Scan.isWordStart(c)) return true
        val next = if (at + 1 < line.length) line[at + 1] else return false
        return (c == '-' && (next == '-' || Scan.isWordStart(next))) || (c == '$' && Scan.isWordStart(next))
    }

    // The braces that are open are no reason to leave a line as it is.
    override fun isInside(state: Int): Boolean = state and (IN_COMMENT or IN_VALUE) != 0

    override val lineComment: String? get() = if (nested) "//" else null

    override val blockComment: Pair<String, String> get() = "/*" to "*/"

    override val hasDashedNames: Boolean get() = true

    companion object {
        /** CSS as browsers read it. */
        val Css: StyleTokenizer = StyleTokenizer(nested = false)

        /** SCSS and Less. */
        val Scss: StyleTokenizer = StyleTokenizer(nested = true)

        private const val IN_COMMENT = 1
        private const val IN_VALUE = 2
        private const val DEEPEST = 255
    }
}
