package dev.kpui.editor.model

/** Splits a line of JSON into [Tokens], its keys as [TokenKind.Property]; comments count, as many programs allow them in their settings. */
object JsonTokenizer : Tokenizer {
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = if (state == 0) 0 else Scan.comment(line, 0, "*/", out)
        if (i < 0) return state
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '"' -> {
                    val end = Scan.closes(line, i + 1, c)
                    val next = if (end < 0) n else Scan.blanks(line, end + 1)
                    val isKey = next < n && line[next] == ':'
                    i = Scan.string(line, i + 1, "\"", out, i, kind = if (isKey) TokenKind.Property else TokenKind.String)
                    if (i < 0) i = n
                }
                c == '/' && i + 1 < n && line[i + 1] == '/' -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                c == '/' && i + 1 < n && line[i + 1] == '*' -> {
                    i = Scan.comment(line, i + 2, "*/", out, i)
                    if (i < 0) return 1
                }
                Scan.isNumber(line, i) || c == '-' && i + 1 < n && Scan.isNumber(line, i + 1) -> {
                    i = Scan.number(line, if (c == '-') i + 1 else i)
                    out.add(start, i, TokenKind.Number)
                }
                Scan.isWordStart(c) -> {
                    i = Scan.word(line, i)
                    val word = line.subSequence(start, i)
                    out.add(start, i, if (word == "true" || word == "false" || word == "null") TokenKind.Keyword else TokenKind.Identifier)
                }
                else -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                }
            }
        }
        return 0
    }

    override val lineComment: String get() = "//"

    override val blockComment: Pair<String, String> get() = "/*" to "*/"

    override val completes: Boolean get() = false
}

/**
 * Splits a line of YAML into [Tokens], its keys as [TokenKind.Property]. A string goes on over
 * lines, and so does a text behind `|` or `>`: all lines that are indented more than the key it
 * belongs to, whose column the state keeps.
 */
object YamlTokenizer : Tokenizer {
    private const val PLACE = 3
    private const val DOUBLE = 1
    private const val SINGLE = 2
    private const val TEXT = 3
    private const val DEEPEST = 255

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = 0
        when (state and PLACE) {
            DOUBLE, SINGLE -> {
                i = string(line, 0, 0, if (state == DOUBLE) '"' else '\'', out)
                if (i < 0) return state
            }
            TEXT -> {
                val indent = Scan.blanks(line, 0)
                // One less than the column, so that a text at the top may start at the first.
                if (indent == n || indent >= state shr 2) {
                    out.add(0, indent, TokenKind.Whitespace)
                    out.add(indent, n, TokenKind.String)
                    return state
                }
            }
        }
        if (i == 0 && (line.startsWith("---") || line.startsWith("...")) && (n == 3 || Scan.isBlank(line[3]))) {
            i = 3
            out.add(0, 3, TokenKind.Keyword)
        }
        // How deep the text behind a `|` has to be indented.
        var least = 0
        // The `[` and `{` that are open on this line.
        var flow = 0
        while (i < n) {
            val c = line[i]
            val start = i
            val endsWord = i + 1 == n || Scan.isBlank(line[i + 1])
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '#' && (i == 0 || Scan.isBlank(line[i - 1])) -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                (c == '-' || c == '?') && endsWord && flow == 0 -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                    least = start + 1
                }
                c == ':' && (endsWord || flow > 0) -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                }
                (c == '|' || c == '>') && flow == 0 -> {
                    i++
                    while (i < n && line[i] in "+-0123456789") i++
                    out.add(start, i, TokenKind.Operator)
                    val rest = Scan.blanks(line, i)
                    if (rest == n || line[rest] == '#') {
                        out.add(i, rest, TokenKind.Whitespace)
                        out.add(rest, n, TokenKind.Comment)
                        return TEXT or (minOf(least, DEEPEST) shl 2)
                    }
                }
                c == '"' || c == '\'' -> {
                    val end = if (c == '"') Scan.closes(line, i + 1, c) else line.indexOf('\'', i + 1)
                    if (end >= 0 && isKeyEnd(line, Scan.blanks(line, end + 1), flow)) {
                        i = end + 1
                        out.add(start, i, TokenKind.Property)
                        least = start + 1
                    } else {
                        i = string(line, i + 1, i, c, out)
                        if (i < 0) return if (c == '"') DOUBLE else SINGLE
                    }
                }
                c in "[]{}," -> {
                    i++
                    if (c == '[' || c == '{') flow++ else if (c != ',' && flow > 0) flow--
                    out.add(start, i, TokenKind.Punctuation)
                }
                (c == '&' || c == '*' || c == '!') && !endsWord -> {
                    while (i < n && !Scan.isBlank(line[i]) && line[i] !in ",]}") i++
                    out.add(start, i, TokenKind.Annotation)
                }
                else -> {
                    var end = i
                    i++
                    while (i < n && !isKeyEnd(line, i, flow) && !(line[i] == '#' && Scan.isBlank(line[i - 1])) && !(flow > 0 && line[i] in ",[]{}")) {
                        if (!Scan.isBlank(line[i])) end = i
                        i++
                    }
                    i = end + 1
                    if (isKeyEnd(line, Scan.blanks(line, i), flow)) {
                        out.add(start, i, TokenKind.Property)
                        if (flow == 0) least = start + 1
                    } else {
                        out.add(start, i, kindOf(line.subSequence(start, i).toString()))
                    }
                }
            }
        }
        return 0
    }

    private fun isKeyEnd(line: CharSequence, at: Int, flow: Int): Boolean =
        at < line.length && line[at] == ':' && (at + 1 == line.length || Scan.isBlank(line[at + 1]) || flow > 0 && line[at + 1] in ",[]{}")

    private fun string(line: CharSequence, from: Int, opened: Int, quote: Char, out: Tokens): Int =
        Scan.string(line, from, quote.toString(), out, opened, escapes = quote == '"')

    private fun kindOf(value: String): TokenKind = when {
        value.lowercase() in WORDS -> TokenKind.Keyword
        value.toDoubleOrNull() != null || value.startsWith("0x") -> TokenKind.Number
        else -> TokenKind.Identifier
    }

    // Behind `key:` and `text: |`.
    override fun opensBlock(before: CharSequence): Boolean {
        val tokens = Tokens()
        val state = tokenize(before, 0, tokens)
        if (state and PLACE == TEXT) return true
        for (i in tokens.count - 1 downTo 0) {
            val kind = tokens.kind(i)
            if (kind == TokenKind.Whitespace || kind == TokenKind.Comment) continue
            return kind == TokenKind.Operator && before[tokens.end(i) - 1] == ':'
        }
        return false
    }

    // YAML has no tabs, and nearly everybody's lists stand two spaces in.
    override val indentation: String get() = "  "

    private val WORDS = hashSetOf("true", "false", "null", "~", "yes", "no", "on", "off")

    override val lineComment: String get() = "#"

    override val isFoldedByIndentation: Boolean get() = true

    override val hasDashedNames: Boolean get() = true

    override val isIndentedByBrackets: Boolean get() = false

    override val completes: Boolean get() = false
}

/**
 * Splits a line of a settings file into [Tokens]: `[sections]`, keys before a `=`, and values.
 * TOML's values are read as such; the others' (`.properties`, `.ini`, `.env`, `.desktop`, ...)
 * are text, with `${...}` in it. The state is the string of TOML in three quotes the line starts
 * in, or that the value of the line before goes on.
 */
class ConfigTokenizer private constructor(private val isToml: Boolean, private val isProperties: Boolean, override val lineComment: String) : Tokenizer {
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        if (state == GOES_ON) {
            val from = Scan.blanks(line, 0)
            out.add(0, from, TokenKind.Whitespace)
            return text(line, from, out)
        }
        if (state != 0) {
            val i = Scan.string(line, 0, if (state == DOUBLE) "\"\"\"" else "'''", out, escapes = state == DOUBLE)
            return if (i < 0) state else values(line, i, out)
        }
        val first = Scan.blanks(line, 0)
        out.add(0, first, TokenKind.Whitespace)
        if (first == n) return 0
        val c = line[first]
        if (c == '#' || !isToml && (c == ';' || isProperties && c == '!')) {
            out.add(first, n, TokenKind.Comment)
            return 0
        }
        val split = keyEnd(line, first)
        if (c == '[' && split < 0) {
            // In TOML a line of an array over several lines may start so too, and then has a comma or more in it.
            val close = line.lastIndexOf(']')
            val isSection = close > first && (!isToml || line.indexOf(',', first).let { it < 0 || it > close })
            if (!isSection) return values(line, first, out)
            out.add(first, close + 1, TokenKind.Keyword)
            return values(line, close + 1, out)
        }
        if (split < 0) {
            if (isToml) return values(line, first, out)
            out.add(first, n, TokenKind.Identifier)
            return 0
        }
        var end = split
        while (end > first && Scan.isBlank(line[end - 1])) end--
        out.add(first, end, TokenKind.Property)
        out.add(end, split, TokenKind.Whitespace)
        out.add(split, split + 1, TokenKind.Operator)
        return if (isToml) values(line, split + 1, out) else text(line, split + 1, out)
    }

    // Where the `=` (or `:`) behind the key that starts at [from] is, or -1.
    private fun keyEnd(line: CharSequence, from: Int): Int {
        var i = from
        while (i < line.length) {
            val c = line[i]
            when {
                c == '=' || c == ':' && !isToml -> return i
                c == '\\' && !isToml -> i++
                isToml && (c == '"' || c == '\'') -> {
                    val close = line.indexOf(c, i + 1)
                    if (close < 0) return -1
                    i = close
                }
                isToml && c in "#,{" -> return -1
                c == '[' && i == from && !isToml -> return -1
            }
            i++
        }
        return -1
    }

    // The value of a file without types from [from] on; the state behind it.
    private fun text(line: CharSequence, from: Int, out: Tokens): Int {
        var i = Scan.blanks(line, from)
        out.add(from, i, TokenKind.Whitespace)
        var start = i
        var noEnd = false
        while (i < line.length) {
            val c = line[i]
            val end = when {
                c == '\\' -> minOf(line.length, i + 2)
                c == '$' && !noEnd && i + 1 < line.length && line[i + 1] == '{' -> line.indexOf('}', i) + 1
                else -> 0
            }
            if (end > 0) {
                out.add(start, i, TokenKind.String)
                out.add(i, end, TokenKind.Template)
                if (isProperties && end == i + 1) return GOES_ON
                i = end
                start = end
            } else {
                if (c == '$' && i + 1 < line.length && line[i + 1] == '{') noEnd = true
                i++
            }
        }
        out.add(start, line.length, TokenKind.String)
        return 0
    }

    // TOML's values from [from] on.
    private fun values(line: CharSequence, from: Int, out: Tokens): Int {
        val n = line.length
        var i = from
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '#' -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                c == '"' || c == '\'' -> {
                    val triple = c.toString().repeat(3)
                    val isTriple = line.startsWith(triple, i)
                    i = Scan.string(line, i + if (isTriple) 3 else 1, if (isTriple) triple else c.toString(), out, i, escapes = c == '"')
                    if (i < 0) {
                        if (isTriple) return if (c == '"') DOUBLE else SINGLE
                        i = n
                    }
                }
                // A number, or a date with its time.
                Scan.isNumber(line, i) -> {
                    while (i < n && (Scan.isWord(line[i]) || line[i] in ".:+-")) i++
                    out.add(start, i, TokenKind.Number)
                }
                Scan.isWordStart(c) -> {
                    i = Scan.word(line, i, "-.")
                    val word = line.subSequence(start, i)
                    out.add(start, i, if (word == "true" || word == "false") TokenKind.Keyword else TokenKind.Property)
                }
                c in "[]{}," -> {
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

    override val isIndentedByBrackets: Boolean get() = false

    override val completes: Boolean get() = false

    companion object {
        /** TOML. */
        val Toml: ConfigTokenizer = ConfigTokenizer(isToml = true, isProperties = false, lineComment = "#")

        /** Java's `.properties`, whose values go on behind a `\` at the line's end. */
        val Properties: ConfigTokenizer = ConfigTokenizer(isToml = false, isProperties = true, lineComment = "#")

        /** `.ini` files as Windows writes them. */
        val Ini: ConfigTokenizer = ConfigTokenizer(isToml = false, isProperties = false, lineComment = ";")

        /** What else is made of lines with a key and a value, or of lines alone: `.env`, `.desktop`, `.editorconfig`, `.gitignore`. */
        val Lines: ConfigTokenizer = ConfigTokenizer(isToml = false, isProperties = false, lineComment = "#")

        private const val DOUBLE = 1
        private const val SINGLE = 2
        private const val GOES_ON = 3
    }
}

/** Splits a line of a Dockerfile into [Tokens]: its instructions, and what they run as [ShellTokenizer] reads it. */
object DockerTokenizer : Tokenizer {
    // The line goes on the one before, which ended in a `\`.
    private const val GOES_ON = 1

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        var i = Scan.blanks(line, 0)
        out.add(0, i, TokenKind.Whitespace)
        if (state == 0 && i < line.length && line[i].isLetter()) {
            val start = i
            i = Scan.word(line, i)
            out.add(start, i, if (line.subSequence(start, i).toString().uppercase() in INSTRUCTIONS) TokenKind.Keyword else TokenKind.Identifier)
        }
        val tokens = Tokens()
        ShellTokenizer.Posix.tokenize(line.subSequence(i, line.length), 0, tokens)
        Scan.copy(tokens, i, out)
        val comment = tokens.count > 0 && tokens.kind(tokens.count - 1) == TokenKind.Comment
        // A comment between the lines of an instruction does not end it.
        return if (comment) state else if (line.trimEnd().endsWith('\\')) GOES_ON else 0
    }

    private val INSTRUCTIONS = hashSetOf(
        "ADD", "ARG", "CMD", "COPY", "ENTRYPOINT", "ENV", "EXPOSE", "FROM", "HEALTHCHECK", "LABEL", "MAINTAINER", "ONBUILD", "RUN", "SHELL",
        "STOPSIGNAL", "USER", "VOLUME", "WORKDIR",
    )

    override val keywords: Set<String> get() = INSTRUCTIONS

    override val lineComment: String get() = "#"

    override val isIndentedByBrackets: Boolean get() = false
}
