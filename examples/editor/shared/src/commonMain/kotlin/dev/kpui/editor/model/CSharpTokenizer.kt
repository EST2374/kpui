package dev.kpui.editor.model

/**
 * Splits a line of C# into [Tokens], like [KotlinTokenizer] does for Kotlin. What carries over
 * from one line to the next is an int: inside a block comment ([BLOCK_COMMENT]), inside a
 * verbatim string `@"..."` ([VERBATIM], or [VERBATIM_INTERPOLATED] for `$@"..."`), or inside a
 * raw string `"""..."""` (`RAW_STRING_BASE` minus the number of its quotes).
 *
 * A scanner, not a parser: an interpolation hole `{...}` is coloured as a whole, and a raw
 * string's holes are not marked; a language server's semantic tokens may colour on top later.
 */
object CSharpTokenizer : Tokenizer {
    /** The state of a line that starts in plain code. */
    const val NORMAL = 0

    /** The state of a line that starts inside a block comment (C#'s do not nest). */
    const val BLOCK_COMMENT = 1

    /** The state of a line that starts inside a verbatim string `@"..."`. */
    const val VERBATIM = -1

    /** The same for an interpolated verbatim string `$@"..."` or `@$"..."`. */
    const val VERBATIM_INTERPOLATED = -2

    // Inside a raw string of n quotes, the state is RAW_STRING_BASE - n.
    private const val RAW_STRING_BASE = -100

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = 0
        when {
            state == BLOCK_COMMENT -> {
                val end = commentEnd(line, 0)
                out.add(0, if (end < 0) n else end, TokenKind.Comment)
                if (end < 0) return BLOCK_COMMENT
                i = end
            }
            state == VERBATIM || state == VERBATIM_INTERPOLATED -> {
                val end = verbatim(line, 0, 0, state == VERBATIM_INTERPOLATED, out)
                if (end < 0) return state
                i = end
            }
            state <= RAW_STRING_BASE - 3 -> {
                val quotes = RAW_STRING_BASE - state
                val end = rawEnd(line, 0, quotes)
                out.add(0, if (end < 0) n else end, TokenKind.String)
                if (end < 0) return state
                i = end
            }
        }
        // A preprocessor line (#region, #if DEBUG) is one token.
        var first = i
        while (first < n && (line[first] == ' ' || line[first] == '\t')) first++
        if (state == NORMAL && first < n && line[first] == '#') {
            if (first > 0) out.add(0, first, TokenKind.Whitespace)
            out.add(first, n, TokenKind.Annotation)
            return NORMAL
        }
        // Where the run of $ and @ ends that was found to start no string: asked once for the run
        // and not for each of its signs, which is long in a line of nothing else.
        var plain = 0
        while (i < n) {
            val c = line[i]
            val prefix = (c == '$' || c == '@') && i >= plain
            if (prefix && !startsString(line, i)) {
                plain = i
                while (plain < n && (line[plain] == '$' || line[plain] == '@')) plain++
            }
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
                    val end = commentEnd(line, i + 2)
                    out.add(i, if (end < 0) n else end, TokenKind.Comment)
                    if (end < 0) return BLOCK_COMMENT
                    i = end
                }
                c == '"' || (prefix && i >= plain) -> {
                    // The prefix: any of $ and @, then the quotes.
                    var j = i
                    var interpolated = false
                    var verbatimString = false
                    while (j < n && (line[j] == '$' || line[j] == '@')) {
                        if (line[j] == '$') interpolated = true else verbatimString = true
                        j++
                    }
                    var quotes = 0
                    while (j + quotes < n && line[j + quotes] == '"') quotes++
                    when {
                        quotes >= 3 -> {
                            val end = rawEnd(line, j + quotes, quotes)
                            out.add(i, if (end < 0) n else end, TokenKind.String)
                            if (end < 0) return RAW_STRING_BASE - quotes
                            i = end
                        }
                        verbatimString -> {
                            out.add(i, j + 1, TokenKind.String)
                            val end = verbatim(line, j + 1, j + 1, interpolated, out)
                            if (end < 0) return if (interpolated) VERBATIM_INTERPOLATED else VERBATIM
                            i = end
                        }
                        else -> i = string(line, i, j + 1, interpolated, out)
                    }
                }
                c == '\'' -> i = charLiteral(line, i, out)
                c == '@' && i + 1 < n && line[i + 1].isIdentifierStart() -> {
                    // @class: a keyword used as a name.
                    val start = i
                    i++
                    while (i < n && line[i].isIdentifierPart()) i++
                    out.add(start, i, TokenKind.Identifier)
                }
                c.isDigit() || (c == '.' && i + 1 < n && line[i + 1].isDigit() && !(i > 0 && line[i - 1].isIdentifierPart())) -> {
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
        return NORMAL
    }

    // Whether the $ or @ at [at] starts a string ($"", @"", $@"", @$"", $"""...).
    private fun startsString(line: CharSequence, at: Int): Boolean {
        var j = at
        while (j < line.length && (line[j] == '$' || line[j] == '@')) j++
        return j < line.length && line[j] == '"'
    }

    // Where a block comment ends (after its closing star and slash), from [from]; -1 if not on this line.
    private fun commentEnd(line: CharSequence, from: Int): Int {
        var i = from
        while (i + 1 < line.length) {
            if (line[i] == '*' && line[i + 1] == '/') return i + 2
            i++
        }
        return -1
    }

    /** Where a raw string of [quotes] quotes ends, from [from]; -1 if not on this line. */
    private fun rawEnd(line: CharSequence, from: Int, quotes: Int): Int {
        var i = from
        while (i < line.length) {
            if (line[i] == '"') {
                var run = 0
                while (i + run < line.length && line[i + run] == '"') run++
                if (run >= quotes) return i + run
                i += run
            } else {
                i++
            }
        }
        return -1
    }

    /**
     * Tokenizes a verbatim string's inside from [from] (the string token so far starts at
     * [start]), where `""` is a quote; returns where it ends, or -1 if it goes on.
     */
    private fun verbatim(line: CharSequence, from: Int, start: Int, interpolated: Boolean, out: Tokens): Int {
        var i = from
        var pieceStart = start
        val n = line.length
        while (i < n) {
            val c = line[i]
            when {
                c == '"' && i + 1 < n && line[i + 1] == '"' -> i += 2
                c == '"' -> {
                    out.add(pieceStart, i + 1, TokenKind.String)
                    return i + 1
                }
                interpolated && c == '{' && i + 1 < n && line[i + 1] == '{' -> i += 2
                interpolated && c == '{' -> {
                    val end = holeEnd(line, i)
                    out.add(pieceStart, i, TokenKind.String)
                    out.add(i, end, TokenKind.Template)
                    i = end
                    pieceStart = end
                }
                else -> i++
            }
        }
        out.add(pieceStart, n, TokenKind.String)
        return -1
    }

    /** Tokenizes a regular string whose prefix starts at [start] and whose inside starts at [from]; returns where it ends. */
    private fun string(line: CharSequence, start: Int, from: Int, interpolated: Boolean, out: Tokens): Int {
        var i = from
        var pieceStart = start
        val n = line.length
        while (i < n) {
            val c = line[i]
            when {
                c == '"' -> {
                    out.add(pieceStart, i + 1, TokenKind.String)
                    return i + 1
                }
                c == '\\' -> {
                    val end = minOf(n, escapeEnd(line, i))
                    out.add(pieceStart, i, TokenKind.String)
                    out.add(i, end, TokenKind.Template)
                    i = end
                    pieceStart = end
                }
                interpolated && c == '{' && i + 1 < n && line[i + 1] == '{' -> i += 2
                interpolated && c == '{' -> {
                    val end = holeEnd(line, i)
                    out.add(pieceStart, i, TokenKind.String)
                    out.add(i, end, TokenKind.Template)
                    i = end
                    pieceStart = end
                }
                else -> i++
            }
        }
        // Not closed on its line, which C# does not allow: the rest is the string.
        out.add(pieceStart, n, TokenKind.String)
        return n
    }

    // Where an interpolation hole that opens at [from] closes, counting braces.
    private fun holeEnd(line: CharSequence, from: Int): Int {
        var depth = 0
        var i = from
        while (i < line.length) {
            if (line[i] == '{') depth++
            if (line[i] == '}' && --depth == 0) return i + 1
            i++
        }
        return line.length
    }

    private fun escapeEnd(line: CharSequence, from: Int): Int = when (if (from + 1 < line.length) line[from + 1] else ' ') {
        'u' -> from + 6
        'U' -> from + 10
        'x' -> {
            var i = from + 2
            while (i < line.length && i < from + 6 && line[i].isHexDigit()) i++
            i
        }
        else -> from + 2
    }

    private fun charLiteral(line: CharSequence, from: Int, out: Tokens): Int {
        var i = from + 1
        val n = line.length
        while (i < n && line[i] != '\'') i = if (line[i] == '\\') i + 2 else i + 1
        val end = minOf(n, i + 1)
        out.add(from, end, TokenKind.String)
        return end
    }

    private fun number(line: CharSequence, from: Int): Int {
        var i = from
        val n = line.length
        if (line[i] == '0' && i + 1 < n && line[i + 1] in "xXbB") {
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
        while (i < n && line[i] in "fFdDmMuUlL") i++
        return i
    }

    private fun wordKind(line: CharSequence, start: Int, end: Int): TokenKind {
        val word = line.subSequence(start, end).toString()
        // C# has no methods named like its keywords (short of @), so a keyword stays one before "(".
        if (word in KEYWORDS) return TokenKind.Keyword
        var after = end
        // A generic call: Max<int>( is a call too.
        if (after < line.length && line[after] == '<') {
            var depth = 0
            var j = after
            // As far as the types of a call go: to the line's end for every name before a "<" is
            // long in a line of nothing else.
            val until = minOf(line.length, after + GENERIC_ARGUMENTS)
            while (j < until) {
                val c = line[j]
                if (c == '<') depth++ else if (c == '>') {
                    if (--depth == 0) break
                } else if (!(c.isLetterOrDigit() || c == '_' || c == ',' || c == ' ' || c == '.' || c == '[' || c == ']' || c == '?')) {
                    break
                }
                j++
            }
            if (j < until && line[j] == '>' && depth == 0) after = j + 1
        }
        if (after < line.length && line[after] == '(') return TokenKind.Function
        // C#'s convention: types, methods and properties all start with a capital; types read best.
        if (line[start].isUpperCase()) return TokenKind.Type
        return TokenKind.Identifier
    }

    private fun Char.isIdentifierStart(): Boolean = this == '_' || isLetter()
    private fun Char.isIdentifierPart(): Boolean = this == '_' || isLetterOrDigit()
    private fun Char.isHexDigit(): Boolean = isDigit() || this in 'a'..'f' || this in 'A'..'F'

    private const val GENERIC_ARGUMENTS = 512
    private const val PUNCTUATION = "(){}[],;"
    private const val OPERATORS = "+-*/%=<>!&|^~?:."

    override val keywords: Set<String> get() = KEYWORDS

    override val lineComment: String get() = "//"

    override val blockComment: Pair<String, String> get() = "/*" to "*/"

    // C#'s keywords, the built-in types among them, and the contextual keywords that read as
    // keywords where they are used. `value` and `nameof`-like words that are common names stay out.
    private val KEYWORDS = hashSetOf(
        "abstract", "as", "base", "bool", "break", "byte", "case", "catch", "char", "checked",
        "class", "const", "continue", "decimal", "default", "delegate", "do", "double", "else",
        "enum", "event", "explicit", "extern", "false", "finally", "fixed", "float", "for",
        "foreach", "goto", "if", "implicit", "in", "int", "interface", "internal", "is", "lock",
        "long", "namespace", "new", "null", "object", "operator", "out", "override", "params",
        "private", "protected", "public", "readonly", "ref", "return", "sbyte", "sealed", "short",
        "sizeof", "stackalloc", "static", "string", "struct", "switch", "this", "throw", "true",
        "try", "typeof", "uint", "ulong", "unchecked", "unsafe", "ushort", "using", "virtual",
        "void", "volatile", "while",
        "add", "and", "async", "await", "dynamic", "get", "global", "init", "nameof", "nint",
        "not", "notnull", "nuint", "or", "partial", "record", "remove", "required", "set",
        "unmanaged", "var", "when", "where", "with", "yield",
    )
}
