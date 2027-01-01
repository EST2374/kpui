package dev.kpui.editor.model

/**
 * Splits a line of Go into [Tokens], as [KotlinTokenizer] does for Kotlin. What carries over
 * from line to line is whether it ends in a block comment or in a raw string (`` ` ``).
 */
object GoTokenizer : Tokenizer {
    private const val IN_COMMENT = 1
    private const val IN_RAW = 2

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = when (state) {
            IN_COMMENT -> Scan.comment(line, 0, "*/", out)
            IN_RAW -> Scan.string(line, 0, "`", out, escapes = false)
            else -> 0
        }
        if (i < 0) return state
        // What the next name is: the one that `func` or `type` gives.
        var names: TokenKind? = null
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                line.startsWith("//", i) -> {
                    // `//go:embed` tells the compiler something.
                    out.add(i, n, if (i == 0 && line.startsWith("//go:")) TokenKind.Annotation else TokenKind.Comment)
                    i = n
                }
                line.startsWith("/*", i) -> {
                    i = Scan.comment(line, i + 2, "*/", out, i)
                    if (i < 0) return IN_COMMENT
                }
                c == '`' -> {
                    i = Scan.string(line, i + 1, "`", out, i, escapes = false)
                    if (i < 0) return IN_RAW
                }
                c == '"' || c == '\'' -> {
                    i = Scan.string(line, i + 1, c.toString(), out, i)
                    if (i < 0) i = n
                }
                Scan.isNumber(line, i) -> {
                    i = Scan.number(line, i)
                    out.add(start, i, TokenKind.Number)
                }
                Scan.isWordStart(c) -> {
                    i = Scan.word(line, i)
                    val word = line.subSequence(start, i).toString()
                    val kind = names ?: kindOf(line, start, i, word)
                    out.add(start, i, kind)
                    names = if (kind != TokenKind.Keyword) null else if (word == "func") TokenKind.Function else if (word == "type") TokenKind.Type else null
                }
                c in "(){}[],;" -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                    names = null
                }
                else -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                    names = null
                }
            }
        }
        return 0
    }

    private fun kindOf(line: CharSequence, start: Int, end: Int, word: String): TokenKind {
        val isMember = start > 0 && line[start - 1] == '.' && !(start > 1 && line[start - 2] == '.')
        val after = if (end < line.length) line[end] else ' '
        if (!isMember) {
            if (word in RESERVED || word in CONSTANTS) return TokenKind.Keyword
            // `string(bytes)` turns one into the other, and is written like a call.
            if (word in TYPES && after != '(') return TokenKind.Keyword
        }
        if (after == '(') return TokenKind.Function
        return if (line[start].isUpperCase()) TokenKind.Type else TokenKind.Identifier
    }

    private val RESERVED: Set<String> = hashSetOf(
        "break", "case", "chan", "const", "continue", "default", "defer", "else", "fallthrough", "for", "func", "go", "goto", "if", "import",
        "interface", "map", "package", "range", "return", "select", "struct", "switch", "type", "var",
    )

    private val CONSTANTS = hashSetOf("true", "false", "nil", "iota")

    private val TYPES = hashSetOf(
        "any", "bool", "byte", "comparable", "complex64", "complex128", "error", "float32", "float64", "int", "int8", "int16", "int32", "int64",
        "rune", "string", "uint", "uint8", "uint16", "uint32", "uint64", "uintptr",
    )

    private val BUILT_IN = setOf("append", "cap", "clear", "close", "copy", "delete", "len", "make", "max", "min", "new", "panic", "print", "println", "recover")

    override val keywords: Set<String> = RESERVED + CONSTANTS + TYPES + BUILT_IN

    override val lineComment: String get() = "//"

    override val blockComment: Pair<String, String> get() = "/*" to "*/"

    /** gofmt puts a `case` as far in as its `switch`, which brackets do not tell. */
    override val isIndentedByBrackets: Boolean get() = false

    /** gofmt writes tabs, whatever anybody else would like. */
    override val indentation: String get() = "\t"
}
