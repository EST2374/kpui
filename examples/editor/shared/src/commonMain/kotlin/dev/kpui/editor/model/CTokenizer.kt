package dev.kpui.editor.model

/**
 * Splits a line of C or C++ into [Tokens], like [CSharpTokenizer] does for C#. What carries over
 * from one line to the next is whether it starts inside a block comment ([BLOCK_COMMENT]) or
 * inside a raw string `R"(...)"` ([RAW_STRING]). A preprocessor line (`#include <vector>`) is
 * an annotation, with its header as a string.
 */
object CTokenizer : Tokenizer {
    /** The state of a line that starts in plain code. */
    const val NORMAL = 0

    /** The state of a line that starts inside a block comment. */
    const val BLOCK_COMMENT = 1

    /** The state of a line that starts inside a raw string whose delimiter is `)"`. */
    const val RAW_STRING = 2

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = 0
        if (state == BLOCK_COMMENT) {
            val end = commentEnd(line, 0)
            out.add(0, if (end < 0) n else end, TokenKind.Comment)
            if (end < 0) return BLOCK_COMMENT
            i = end
        } else if (state == RAW_STRING) {
            val end = rawEnd(line, 0)
            out.add(0, if (end < 0) n else end, TokenKind.String)
            if (end < 0) return RAW_STRING
            i = end
        }
        var first = i
        while (first < n && (line[first] == ' ' || line[first] == '\t')) first++
        if (state == NORMAL && first < n && line[first] == '#') return directive(line, first, out)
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
                    val end = commentEnd(line, i + 2)
                    out.add(i, if (end < 0) n else end, TokenKind.Comment)
                    if (end < 0) return BLOCK_COMMENT
                    i = end
                }
                c == 'R' && i + 2 < n && line[i + 1] == '"' && line[i + 2] == '(' -> {
                    val end = rawEnd(line, i + 3)
                    out.add(i, if (end < 0) n else end, TokenKind.String)
                    if (end < 0) return RAW_STRING
                    i = end
                }
                c == '"' -> i = quoted(line, i, '"', out)
                c == '\'' -> i = quoted(line, i, '\'', out)
                c.isDigit() || (c == '.' && i + 1 < n && line[i + 1].isDigit()) -> {
                    val start = i
                    i++
                    while (i < n && (line[i].isLetterOrDigit() || line[i] == '.' || line[i] == '\'')) i++
                    out.add(start, i, TokenKind.Number)
                }
                c == '_' || c.isLetter() -> {
                    val start = i
                    while (i < n && (line[i] == '_' || line[i].isLetterOrDigit())) i++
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

    // `#include <vector>`: the directive, and its header as a string; any other directive is
    // one annotation, up to a comment.
    private fun directive(line: CharSequence, from: Int, out: Tokens): Int {
        val n = line.length
        if (from > 0) out.add(0, from, TokenKind.Whitespace)
        var i = from + 1
        while (i < n && (line[i] == ' ' || line[i] == '\t')) i++
        while (i < n && line[i].isLetter()) i++
        out.add(from, i, TokenKind.Annotation)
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
                    return NORMAL
                }
                c == '/' && i + 1 < n && line[i + 1] == '*' -> {
                    val end = commentEnd(line, i + 2)
                    out.add(i, if (end < 0) n else end, TokenKind.Comment)
                    if (end < 0) return BLOCK_COMMENT
                    i = end
                }
                c == '"' -> i = quoted(line, i, '"', out)
                c == '<' && line.subSequence(from, i).contains("include") -> {
                    val close = line.indexOf('>', i)
                    val end = if (close < 0) n else close + 1
                    out.add(i, end, TokenKind.String)
                    i = end
                }
                else -> {
                    val start = i
                    while (i < n && line[i] != ' ' && line[i] != '\t' && line[i] != '"' && line[i] != '/') i++
                    if (i == start) i++
                    out.add(start, i, TokenKind.Annotation)
                }
            }
        }
        return NORMAL
    }

    private fun quoted(line: CharSequence, from: Int, quote: Char, out: Tokens): Int {
        var i = from + 1
        val n = line.length
        while (i < n && line[i] != quote) i = if (line[i] == '\\') i + 2 else i + 1
        val end = minOf(n, i + 1)
        out.add(from, end, TokenKind.String)
        return end
    }

    private fun commentEnd(line: CharSequence, from: Int): Int {
        var i = from
        while (i + 1 < line.length) {
            if (line[i] == '*' && line[i + 1] == '/') return i + 2
            i++
        }
        return -1
    }

    // Where a raw string ends, after `)"`; only the plain delimiter is known.
    private fun rawEnd(line: CharSequence, from: Int): Int {
        val at = line.indexOf(")\"", from)
        return if (at < 0) -1 else at + 2
    }

    private fun CharSequence.indexOf(text: String, from: Int): Int = toString().indexOf(text, from)

    private fun wordKind(line: CharSequence, start: Int, end: Int): TokenKind {
        val word = line.subSequence(start, end).toString()
        if (word in KEYWORDS) return TokenKind.Keyword
        var after = end
        while (after < line.length && line[after] == ' ') after++
        if (after < line.length && line[after] == '(') return TokenKind.Function
        if (line[start].isUpperCase() && word.any { it.isLowerCase() }) return TokenKind.Type
        return TokenKind.Identifier
    }

    private const val PUNCTUATION = "(){}[],;"
    private const val OPERATORS = "+-*/%=<>!&|^~?:."

    override val keywords: Set<String> get() = KEYWORDS

    override val lineComment: String get() = "//"

    override val blockComment: Pair<String, String> get() = "/*" to "*/"

    // The keywords of C and C++, the built-in types among them.
    private val KEYWORDS = hashSetOf(
        "auto", "break", "case", "char", "const", "continue", "default", "do", "double", "else",
        "enum", "extern", "float", "for", "goto", "if", "inline", "int", "long", "register",
        "restrict", "return", "short", "signed", "sizeof", "static", "struct", "switch",
        "typedef", "union", "unsigned", "void", "volatile", "while", "bool", "true", "false",
        "alignas", "alignof", "catch", "class", "constexpr", "consteval", "constinit",
        "const_cast", "decltype", "delete", "dynamic_cast", "explicit", "export", "friend",
        "mutable", "namespace", "new", "noexcept", "nullptr", "operator", "override", "final",
        "private", "protected", "public", "reinterpret_cast", "static_assert", "static_cast",
        "template", "this", "throw", "try", "typeid", "typename", "using", "virtual",
        "co_await", "co_return", "co_yield", "concept", "requires", "NULL",
    )
}
