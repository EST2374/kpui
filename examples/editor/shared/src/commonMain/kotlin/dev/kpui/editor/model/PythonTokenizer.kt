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
                    val flags = flagsOf(line, i, quote)
                    val close = closeOf(line, quote)
                    i = string(line, quote + close.length, start, close, flags, out)
                    if (i < 0) {
                        if (close.length == 3) return flags or if (close == TRIPLE_DOUBLE) DOUBLE else SINGLE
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

    // What the prefix from [from] to [quote] makes of the string.
    private fun flagsOf(line: CharSequence, from: Int, quote: Int): Int {
        var flags = 0
        for (at in from until quote) {
            if (line[at] in "rR") flags = flags or RAW
            if (line[at] in "fFtT") flags = flags or FORMAT
        }
        return flags
    }

    // What ends the string that the quote at [quote] opens.
    private fun closeOf(line: CharSequence, quote: Int): String = when {
        line[quote] == '"' -> if (line.startsWith(TRIPLE_DOUBLE, quote)) TRIPLE_DOUBLE else "\""
        else -> if (line.startsWith(TRIPLE_SINGLE, quote)) TRIPLE_SINGLE else "'"
    }

    // The inside of a string from [from] on, its token from [opened]; past its [close], or -1 if not on this line.
    private fun string(line: CharSequence, from: Int, opened: Int, close: String, flags: Int, out: Tokens): Int {
        if (flags and (FORMAT or RAW) == 0) return Scan.string(line, from, close, out, opened, escapes = true)
        val hasValues = flags and FORMAT != 0
        var i = from
        var start = opened
        // A value did not end on this line: no other one is looked for.
        var noEnd = false
        while (i < line.length) {
            val c = line[i]
            // A backslash does not keep a brace from being one: `rf"\{x}"` has a value.
            if (c == '\\' && hasValues && i + 1 < line.length && line[i + 1] in "{}") {
                i++
                continue
            }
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
                // Whether there is a `}` at all is quickly told, also on a line of any length.
                hasValues && c == '{' && !noEnd -> if (line.indexOf('}', i) < 0) 0 else valueEnd(line, i + 1, close, 0)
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

    // Past the `}` of the value in a string that starts at [from], behind its `{`, or -1 if it is not on
    // this line. The value is code: since Python 3.12 its strings may have the quotes of the one around them
    // ([close]) and values of their own. [level] is how many values are around it.
    private fun valueEnd(line: CharSequence, from: Int, close: String, level: Int): Int {
        if (level == MOST_LEVELS) return -1
        var i = from
        // The open brackets of the code, and how many of them are braces.
        var open = 0
        var braces = 0
        // Behind the `:` comes how to write the value: text again, but with values, `{x:>{width}}`.
        var isFormat = false
        while (i < line.length) {
            val c = line[i]
            val quote = if (isFormat) -1 else if (c == '"' || c == '\'') i else quoteAfterPrefix(line, i)
            when {
                quote >= 0 -> i = stringEnd(line, quote, flagsOf(line, i, quote), level)
                c == '}' && braces == 0 -> return i + 1
                isFormat && line.startsWith(close, i) -> return -1
                isFormat -> i = if (c == '{') valueEnd(line, i + 1, close, level + 1) else i + 1
                // The rest of the line is a comment.
                c == '#' -> return -1
                c == ':' && open == 0 -> {
                    isFormat = true
                    i++
                }
                Scan.isWord(c) -> i = Scan.word(line, i)
                else -> {
                    if (c in "([{") open++ else if (c in ")]}" && open > 0) open--
                    if (c == '{') braces++ else if (c == '}') braces--
                    i++
                }
            }
            if (i < 0) return -1
        }
        return -1
    }

    // Past the end of the string that the quote at [quote] opens in a value, or -1 if it is not on this line.
    private fun stringEnd(line: CharSequence, quote: Int, flags: Int, level: Int): Int {
        val close = closeOf(line, quote)
        val hasValues = flags and FORMAT != 0
        var i = quote + close.length
        while (i < line.length) {
            val c = line[i]
            val next = if (i + 1 < line.length) line[i + 1] else ' '
            i = when {
                line.startsWith(close, i) -> return i + close.length
                c == '\\' -> if (hasValues && next in "{}") i + 1 else i + 2
                hasValues && c == '{' -> if (next == '{') i + 2 else valueEnd(line, i + 1, close, level + 1)
                else -> i + 1
            }
            if (i < 0) return -1
        }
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

    // As many as Python itself reads.
    private const val MOST_LEVELS = 150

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
