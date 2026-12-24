package dev.kpui.editor.model

/**
 * Splits a line of Java into [Tokens], like [KotlinTokenizer] does for Kotlin. What carries
 * over from one line to the next is whether it ends inside a block comment ([BLOCK_COMMENT])
 * or a text block `"""` ([TEXT_BLOCK]).
 */
object JavaTokenizer : Tokenizer {
    /** The state of a line that starts in plain code. */
    const val NORMAL = 0

    /** The state of a line that starts inside a block comment (Java's do not nest). */
    const val BLOCK_COMMENT = 1

    /** The state of a line that starts inside a text block. */
    const val TEXT_BLOCK = -1

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = 0
        if (state == BLOCK_COMMENT) {
            i = commentEnd(line, 0)
            out.add(0, if (i < 0) n else i, TokenKind.Comment)
            if (i < 0) return BLOCK_COMMENT
        } else if (state == TEXT_BLOCK) {
            i = textBlock(line, 0, out)
            if (i < 0) return TEXT_BLOCK
        }
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                c == ' ' || c == '\t' -> {
                    while (i < n && (line[i] == ' ' || line[i] == '\t')) i++
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '/' && i + 1 < n && line[i + 1] == '/' -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                c == '/' && i + 1 < n && line[i + 1] == '*' -> {
                    i = commentEnd(line, i + 2)
                    out.add(start, if (i < 0) n else i, TokenKind.Comment)
                    if (i < 0) return BLOCK_COMMENT
                }
                c == '"' && i + 2 < n && line[i + 1] == '"' && line[i + 2] == '"' -> {
                    out.add(i, i + 3, TokenKind.String)
                    i = textBlock(line, i + 3, out)
                    if (i < 0) return TEXT_BLOCK
                }
                c == '"' || c == '\'' -> i = quoted(line, i, c, out)
                // `@interface` declares an annotation; any other `@Name` is one.
                c == '@' && i + 1 < n && isIdentifierStart(line[i + 1]) -> {
                    i++
                    while (i < n && (isIdentifierPart(line[i]) || line[i] == '.')) i++
                    out.add(start, i, if (line.subSequence(start, i).toString() == "@interface") TokenKind.Keyword else TokenKind.Annotation)
                }
                c.isDigit() || c == '.' && i + 1 < n && line[i + 1].isDigit() -> {
                    i = number(line, i)
                    out.add(start, i, TokenKind.Number)
                }
                isIdentifierStart(c) -> {
                    while (i < n && isIdentifierPart(line[i])) i++
                    // `non-sealed` is one word.
                    if (i - start == 3 && line.startsWith("non-sealed", start) && (start + 10 == n || !isIdentifierPart(line[start + 10]))) i = start + 10
                    out.add(start, i, wordKind(line, start, i))
                }
                c in PUNCTUATION -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                }
                else -> {
                    while (i < n && line[i] in OPERATORS && !startsComment(line, i)) i++
                    if (i == start) i++
                    out.add(start, i, TokenKind.Operator)
                }
            }
        }
        return NORMAL
    }

    private fun startsComment(line: CharSequence, at: Int): Boolean =
        line[at] == '/' && at + 1 < line.length && (line[at + 1] == '/' || line[at + 1] == '*')

    // Where the block comment around [from] ends, or -1 if not on this line.
    private fun commentEnd(line: CharSequence, from: Int): Int = line.indexOf("*/", from).let { if (it < 0) -1 else it + 2 }

    // The inside of a text block from [from]; where it ends, or -1 if not on this line.
    private fun textBlock(line: CharSequence, from: Int, out: Tokens): Int {
        var i = from
        var start = from
        while (i < line.length) {
            if (line[i] == '\\') {
                val end = minOf(line.length, i + 2)
                out.add(start, i, TokenKind.String)
                out.add(i, end, TokenKind.Template)
                i = end
                start = end
            } else if (line[i] == '"' && line.startsWith("\"\"\"", i)) {
                out.add(start, i + 3, TokenKind.String)
                return i + 3
            } else {
                i++
            }
        }
        out.add(start, line.length, TokenKind.String)
        return -1
    }

    // A string or a character from its [quote] at [from]; where it ends, the end of the line if nothing closes it.
    private fun quoted(line: CharSequence, from: Int, quote: Char, out: Tokens): Int {
        var i = from + 1
        var start = from
        while (i < line.length) {
            if (line[i] == '\\') {
                val end = minOf(line.length, if (i + 1 < line.length && line[i + 1] == 'u') i + 6 else i + 2)
                out.add(start, i, TokenKind.String)
                out.add(i, end, TokenKind.Template)
                i = end
                start = end
            } else if (line[i++] == quote) {
                break
            }
        }
        out.add(start, i, TokenKind.String)
        return i
    }

    private fun number(line: CharSequence, from: Int): Int {
        var i = from
        val n = line.length
        val hex = line[i] == '0' && i + 1 < n && line[i + 1] in "xX"
        while (i < n) {
            val c = line[i]
            val sign = (c == '+' || c == '-') && line[i - 1] in (if (hex) "pP" else "eE") && i > from
            if (!c.isLetterOrDigit() && c != '_' && !sign && !(c == '.' && (i + 1 == n || !isIdentifierStart(line[i + 1]) || line[i + 1] in "fFdD"))) break
            i++
        }
        return i
    }

    private fun wordKind(line: CharSequence, start: Int, end: Int): TokenKind {
        val word = line.subSequence(start, end).toString()
        if (word in RESERVED) return TokenKind.Keyword
        var next = end
        while (next < line.length && line[next] == ' ') next++
        // `record Point(...)`, `var x = 1`: words of the language only before a name.
        if (word in CONTEXTUAL && next > end && next < line.length && isIdentifierStart(line[next])) return TokenKind.Keyword
        if (word == "non-sealed") return TokenKind.Keyword
        if (end < line.length && line[end] == '(') return TokenKind.Function
        return if (line[start].isUpperCase()) TokenKind.Type else TokenKind.Identifier
    }

    private fun isIdentifierStart(c: Char): Boolean = c == '_' || c == '$' || c.isLetter()
    private fun isIdentifierPart(c: Char): Boolean = c == '_' || c == '$' || c.isLetterOrDigit()

    private const val PUNCTUATION = "(){}[],;"
    private const val OPERATORS = "+-*/%=<>!&|^~?:.@#\\"

    /** Java's reserved words and its literals `true`, `false` and `null`: no variable can be called so. */
    internal val RESERVED: Set<String> = hashSetOf(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue", "default", "do",
        "double", "else", "enum", "extends", "false", "final", "finally", "float", "for", "goto", "if", "implements", "import",
        "instanceof", "int", "interface", "long", "native", "new", "null", "package", "private", "protected", "public", "return",
        "short", "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "true", "try",
        "void", "volatile", "while",
    )

    private val CONTEXTUAL = hashSetOf("record", "var", "yield", "sealed", "permits", "when")

    override val keywords: Set<String> = RESERVED + CONTEXTUAL

    override val lineComment: String get() = "//"

    override val blockComment: Pair<String, String> get() = "/*" to "*/"
}
