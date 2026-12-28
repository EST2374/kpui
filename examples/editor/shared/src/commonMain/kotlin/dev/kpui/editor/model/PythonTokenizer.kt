package dev.kpui.editor.model

/**
 * Splits a line of Python into [Tokens], as [KotlinTokenizer] does for Kotlin. What carries over
 * from line to line is the string in three quotes it ends in: which quotes, and whether it is a
 * raw one (`r"""`) or has values in braces (`f"""`).
 */
object PythonTokenizer : Tokenizer {
    private const val DOUBLE = 1
    private const val SINGLE = 2
    private const val QUOTES = DOUBLE or SINGLE
    private const val RAW = 4
    private const val FORMAT = 8

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = 0
        if (state and QUOTES != 0) {
            i = string(line, 0, 0, if (state and QUOTES == DOUBLE) TRIPLE_DOUBLE else TRIPLE_SINGLE, state, out)
            if (i < 0) return state
        }
        // Whether the next name is the one that `def` or `class` gives.
        var names: TokenKind? = null
        while (i < n) {
            val c = line[i]
            val start = i
            val quote = if (c == '"' || c == '\'') i else quoteAfterPrefix(line, i)
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '#' -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                quote >= 0 -> {
                    var flags = 0
                    for (at in i until quote) {
                        if (line[at] in "rR") flags = flags or RAW
                        if (line[at] in "fFtT") flags = flags or FORMAT
                    }
                    val isDouble = line[quote] == '"'
                    val triple = if (isDouble) TRIPLE_DOUBLE else TRIPLE_SINGLE
                    val isTriple = line.startsWith(triple, quote)
                    i = string(line, quote + if (isTriple) 3 else 1, start, if (isTriple) triple else line[quote].toString(), flags, out)
                    if (i < 0) {
                        if (isTriple) return flags or if (isDouble) DOUBLE else SINGLE
                        i = n
                    }
                }
                Scan.isNumber(line, i) -> {
                    i = Scan.number(line, i)
                    out.add(start, i, TokenKind.Number)
                }
                // A decorator stands first on its line; elsewhere `@` multiplies matrices.
                c == '@' && Scan.blanks(line, 0) == i -> {
                    i = Scan.word(line, i + 1, ".")
                    out.add(start, i, TokenKind.Annotation)
                }
                Scan.isWordStart(c) -> {
                    i = Scan.word(line, i)
                    val word = line.subSequence(start, i).toString()
                    val kind = names ?: kindOf(line, start, i, word)
                    out.add(start, i, kind)
                    names = if (kind != TokenKind.Keyword) null else if (word == "def") TokenKind.Function else if (word == "class") TokenKind.Type else null
                }
                c in "(){}[],;" -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                }
                else -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                }
            }
        }
        return 0
    }

    // Where the quote behind a prefix such as `f` or `rb` at [at] is, or -1.
    private fun quoteAfterPrefix(line: CharSequence, at: Int): Int {
        var i = at
        while (i < line.length && i - at < 2 && line[i] in "rRbBfFuUtT") i++
        return if (i > at && i < line.length && line[i] in "\"'") i else -1
    }

    // The inside of a string from [from] on, its token from [opened]; past its [close], or -1 if not on this line.
    private fun string(line: CharSequence, from: Int, opened: Int, close: String, flags: Int, out: Tokens): Int {
        if (flags and (FORMAT or RAW) == 0) return Scan.string(line, from, close, out, opened, escapes = true)
        val hasValues = flags and FORMAT != 0
        var i = from
        var start = opened
        // No `}` on the rest of the line: not looked for again.
        var noEnd = false
        while (i < line.length) {
            val c = line[i]
            // In a raw string a backslash stands for itself, and still keeps the quote behind it from ending the string.
            if (c == '\\' && flags and RAW != 0) {
                i = minOf(line.length, i + 2)
                continue
            }
            val end = when {
                line.startsWith(close, i) -> {
                    out.add(start, i + close.length, TokenKind.String)
                    return i + close.length
                }
                c == '\\' -> minOf(line.length, i + 2)
                hasValues && (c == '{' || c == '}') && i + 1 < line.length && line[i + 1] == c -> i + 2
                hasValues && c == '{' && !noEnd -> line.indexOf('}', i) + 1
                else -> 0
            }
            if (end > 0) {
                out.add(start, i, TokenKind.String)
                out.add(i, end, TokenKind.Template)
                i = end
                start = end
            } else {
                if (c == '{') noEnd = true
                i++
            }
        }
        out.add(start, line.length, TokenKind.String)
        return -1
    }

    private fun kindOf(line: CharSequence, start: Int, end: Int, word: String): TokenKind {
        val isMember = start > 0 && line[start - 1] == '.'
        if (!isMember && word in RESERVED) return TokenKind.Keyword
        if (!isMember && (word == "self" || word == "cls")) return TokenKind.Parameter
        // `match` and the like are words of the language only first on a line and before something else.
        if (word in CONTEXTUAL && Scan.blanks(line, 0) == start) {
            val next = Scan.blanks(line, end)
            val isBlock = word != "type" && line.trimEnd().endsWith(':')
            if (next > end && next < line.length && line[next] !in "=.,)" && (isBlock || Scan.isWordStart(line[next]) && word == "type")) return TokenKind.Keyword
        }
        if (end < line.length && line[end] == '(') return TokenKind.Function
        return if (line[start].isUpperCase()) TokenKind.Type else TokenKind.Identifier
    }

    override fun opensBlock(before: CharSequence): Boolean {
        val tokens = Tokens()
        tokenize(before, 0, tokens)
        var open = 0
        var last = ' '
        for (i in 0 until tokens.count) {
            val kind = tokens.kind(i)
            if (kind == TokenKind.Whitespace || kind == TokenKind.Comment) continue
            last = before[tokens.end(i) - 1]
            if (kind == TokenKind.Punctuation) {
                for (at in tokens.start(i) until tokens.end(i)) if (before[at] in "([{") open++ else if (before[at] in ")]}") open--
            } else if (kind != TokenKind.Operator) {
                last = ' '
            }
        }
        return last == ':' && open <= 0
    }

    private const val TRIPLE_DOUBLE = "\"\"\""
    private const val TRIPLE_SINGLE = "'''"

    private val RESERVED: Set<String> = hashSetOf(
        "False", "None", "True", "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del", "elif", "else",
        "except", "finally", "for", "from", "global", "if", "import", "in", "is", "lambda", "nonlocal", "not", "or", "pass", "raise",
        "return", "try", "while", "with", "yield",
    )

    private val CONTEXTUAL = hashSetOf("match", "case", "type")

    override val keywords: Set<String> = RESERVED + CONTEXTUAL

    override val lineComment: String get() = "#"

    override val isFoldedByIndentation: Boolean get() = true

    override val isIndentedByBrackets: Boolean get() = false
}
