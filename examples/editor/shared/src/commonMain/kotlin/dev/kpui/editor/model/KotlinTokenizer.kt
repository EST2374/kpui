package dev.kpui.editor.model

/**
 * Splits a line of Kotlin into [Tokens], one line at a time. What carries over from one line
 * to the next (being inside a block comment, and how deeply nested, or inside a `"""` string)
 * is an int: [tokenize] takes the state the line starts in and returns the one it ends in, so
 * a [Highlighter] can tokenize any line after it knows the states of the lines before.
 *
 * It is a scanner, not a parser: good enough to colour code, and wrong in ways a reader
 * forgives (a `${` with a string inside that contains `}` ends early, for one). E3 decides
 * whether highlighting moves to a language server or tree-sitter.
 */
object KotlinTokenizer : Tokenizer {
    /** The state of a line that starts in plain code. */
    const val NORMAL = 0

    /** The state of a line that starts inside a `"""` string. */
    const val RAW_STRING = -1

    // A state above 0 is the nesting depth of the block comment the line starts in.

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        var i = 0
        var current = state
        val n = line.length
        if (current > 0) {
            val (end, depth) = blockComment(line, 0, current)
            out.add(0, end, TokenKind.Comment)
            i = end
            current = depth
        } else if (current == RAW_STRING) {
            val end = rawString(line, 0, out)
            if (end < 0) return RAW_STRING
            i = end
            current = NORMAL
        }
        while (i < n) {
            val c = line[i]
            when {
                c == ' ' || c == '\t' -> {
                    val start = i
                    while (i < n && (line[i] == ' ' || line[i] == '\t')) i++
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '/' && i + 1 < n && line[i + 1] == '/' -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                c == '/' && i + 1 < n && line[i + 1] == '*' -> {
                    val (end, depth) = blockComment(line, i + 2, 1)
                    out.add(i, end, TokenKind.Comment)
                    i = end
                    current = depth
                }
                c == '"' && i + 2 < n && line[i + 1] == '"' && line[i + 2] == '"' -> {
                    out.add(i, i + 3, TokenKind.String)
                    val end = rawString(line, i + 3, out)
                    if (end < 0) return RAW_STRING
                    i = end
                }
                c == '"' -> i = string(line, i, out)
                c == '\'' -> i = charLiteral(line, i, out)
                c == '@' && i + 1 < n && line[i + 1].isIdentifierStart() -> {
                    val start = i
                    i++
                    while (i < n && (line[i].isIdentifierPart() || line[i] == '.')) i++
                    out.add(start, i, TokenKind.Annotation)
                }
                c == '`' -> {
                    val start = i
                    i++
                    while (i < n && line[i] != '`') i++
                    if (i < n) i++
                    out.add(start, i, TokenKind.Identifier)
                }
                c.isDigit() || (c == '.' && i + 1 < n && line[i + 1].isDigit() && !previousIsPart(line, i)) -> {
                    val start = i
                    i = number(line, i)
                    out.add(start, i, TokenKind.Number)
                }
                c.isIdentifierStart() -> {
                    val start = i
                    while (i < n && line[i].isIdentifierPart()) i++
                    out.add(start, i, wordKind(line, start, i))
                }
                c in PUNCTUATION -> {
                    out.add(i, i + 1, TokenKind.Punctuation)
                    i++
                }
                else -> {
                    val start = i
                    while (i < n && line[i] in OPERATORS) i++
                    if (i == start) i++
                    out.add(start, i, TokenKind.Operator)
                }
            }
        }
        return current
    }

    /** Where a block comment that is [depth] deep at [from] ends, and the depth there. */
    private fun blockComment(line: CharSequence, from: Int, depth: Int): Pair<Int, Int> {
        var i = from
        var d = depth
        val n = line.length
        while (i < n) {
            if (line[i] == '*' && i + 1 < n && line[i + 1] == '/') {
                i += 2
                if (--d == 0) return i to 0
            } else if (line[i] == '/' && i + 1 < n && line[i + 1] == '*') {
                i += 2
                d++
            } else {
                i++
            }
        }
        return n to d
    }

    /** Tokenizes the inside of a `"""` string from [from]; returns where it ends, or -1 if not on this line. */
    private fun rawString(line: CharSequence, from: Int, out: Tokens): Int {
        var i = from
        var start = from
        val n = line.length
        while (i < n) {
            val c = line[i]
            if (c == '"' && i + 2 < n && line[i + 1] == '"' && line[i + 2] == '"') {
                // More quotes than three: the last three close the string.
                var end = i + 3
                while (end < n && line[end] == '"') end++
                out.add(start, end, TokenKind.String)
                return end
            }
            if (c == '$') {
                val end = template(line, i)
                if (end > i) {
                    out.add(start, i, TokenKind.String)
                    out.add(i, end, TokenKind.Template)
                    i = end
                    start = end
                    continue
                }
            }
            i++
        }
        out.add(start, n, TokenKind.String)
        return -1
    }

    /** Tokenizes a `"..."` string that starts at [from]; returns where it ends. */
    private fun string(line: CharSequence, from: Int, out: Tokens): Int {
        var i = from + 1
        var start = from
        val n = line.length
        while (i < n) {
            val c = line[i]
            when {
                c == '"' -> {
                    out.add(start, i + 1, TokenKind.String)
                    return i + 1
                }
                c == '\\' -> {
                    val end = minOf(n, escapeEnd(line, i))
                    out.add(start, i, TokenKind.String)
                    out.add(i, end, TokenKind.Template)
                    i = end
                    start = end
                }
                c == '$' && template(line, i) > i -> {
                    val end = template(line, i)
                    out.add(start, i, TokenKind.String)
                    out.add(i, end, TokenKind.Template)
                    i = end
                    start = end
                }
                else -> i++
            }
        }
        // Not closed on its line: Kotlin does not allow that, so the rest is the string.
        out.add(start, n, TokenKind.String)
        return n
    }

    private fun charLiteral(line: CharSequence, from: Int, out: Tokens): Int {
        var i = from + 1
        val n = line.length
        while (i < n && line[i] != '\'') i = if (line[i] == '\\') i + 2 else i + 1
        val end = minOf(n, i + 1)
        out.add(from, end, TokenKind.String)
        return end
    }

    /** Where `$name` or `${...}` at [from] ends; [from] itself if `$` starts neither. */
    private fun template(line: CharSequence, from: Int): Int {
        val n = line.length
        if (from + 1 >= n) return from
        val next = line[from + 1]
        if (next == '{') {
            var depth = 0
            var i = from + 1
            while (i < n) {
                if (line[i] == '{') depth++
                if (line[i] == '}' && --depth == 0) return i + 1
                i++
            }
            return n
        }
        if (!next.isIdentifierStart()) return from
        var i = from + 1
        while (i < n && line[i].isIdentifierPart()) i++
        return i
    }

    private fun escapeEnd(line: CharSequence, from: Int): Int =
        if (from + 1 < line.length && line[from + 1] == 'u') from + 6 else from + 2

    private fun number(line: CharSequence, from: Int): Int {
        var i = from
        val n = line.length
        if (line[i] == '0' && i + 1 < n && (line[i + 1] == 'x' || line[i + 1] == 'X' || line[i + 1] == 'b' || line[i + 1] == 'B')) {
            i += 2
            while (i < n && (line[i].isLetterOrDigit() || line[i] == '_')) i++
            return i
        }
        while (i < n && (line[i].isDigit() || line[i] == '_')) i++
        if (i + 1 < n && line[i] == '.' && line[i + 1].isDigit()) {
            i++
            while (i < n && (line[i].isDigit() || line[i] == '_')) i++
        }
        if (i < n && (line[i] == 'e' || line[i] == 'E')) {
            var j = i + 1
            if (j < n && (line[j] == '+' || line[j] == '-')) j++
            if (j < n && line[j].isDigit()) {
                i = j
                while (i < n && line[i].isDigit()) i++
            }
        }
        while (i < n && line[i] in "fFLuU") i++
        return i
    }

    private fun previousIsPart(line: CharSequence, at: Int): Boolean = at > 0 && line[at - 1].isIdentifierPart()

    private fun wordKind(line: CharSequence, start: Int, end: Int): TokenKind {
        val word = line.subSequence(start, end).toString()
        // A call or a declaration, unless it is `if (`, `catch (` and the like: a modifier
        // followed by "(" is a function's name, as in `fun open(`.
        val call = end < line.length && line[end] == '('
        if (word in KEYWORDS && (!call || word in BEFORE_PARENTHESES)) return TokenKind.Keyword
        if (call) return TokenKind.Function
        if (line[start].isUpperCase()) return TokenKind.Type
        return TokenKind.Identifier
    }

    private fun Char.isIdentifierStart(): Boolean = this == '_' || isLetter()
    private fun Char.isIdentifierPart(): Boolean = this == '_' || isLetterOrDigit()

    private const val PUNCTUATION = "(){}[],;"
    private const val OPERATORS = "+-*/%=<>!&|^~?:.#\\"

    // Keywords that stay keywords before a "(".
    private val BEFORE_PARENTHESES = hashSetOf(
        "if", "when", "for", "while", "catch", "constructor", "super", "this", "return", "throw",
        "in", "is", "as", "do", "else", "try", "fun", "init", "by", "where",
    )

    override val keywords: Set<String> get() = KEYWORDS

    override val lineComment: String get() = "//"

    override val blockComment: Pair<String, String> get() = "/*" to "*/"

    // Kotlin's hard keywords, the soft ones that read as keywords and the modifiers. Soft
    // keywords that are also common names (value, field, get, set, file) stay identifiers.
    private val KEYWORDS = hashSetOf(
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in",
        "interface", "is", "null", "object", "package", "return", "super", "this", "throw",
        "true", "try", "typealias", "typeof", "val", "var", "when", "while",
        "by", "catch", "constructor", "finally", "import", "init", "where",
        "abstract", "actual", "annotation", "companion", "const", "crossinline", "data", "enum",
        "expect", "external", "final", "infix", "inline", "inner", "internal", "lateinit",
        "noinline", "open", "operator", "out", "override", "private", "protected", "public",
        "reified", "sealed", "suspend", "tailrec", "vararg",
    )
}
