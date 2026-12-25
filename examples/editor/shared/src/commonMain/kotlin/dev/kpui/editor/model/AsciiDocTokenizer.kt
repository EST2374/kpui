package dev.kpui.editor.model

/**
 * Splits a line of AsciiDoc into [Tokens]: titles, attributes, what stands in brackets over a
 * block, lists, links and marks. A piece of code is read by the tokenizer of the language that
 * `[source,kotlin]` over it names.
 *
 * The state is 0 in text, [IN_COMMENT] in a comment block, a small number behind a line that
 * names a language, and in a block that is taken as it stands its language's number with that
 * language's own state in the low bits, and which delimiter closes it.
 */
object AsciiDocTokenizer : Tokenizer {
    override val hasSections: Boolean get() = true

    override fun headingLevel(line: CharSequence): Int = MarkdownTokenizer.level(line, 0, '=').takeIf { it > 0 && line.length > it } ?: 0

    private const val IN_COMMENT = 1

    // Behind `[source,…]`: this and the language's number.
    private const val NAMED = 1

    // The bits: 25 of the inner state with its sign, 5 of the language, 2 of the delimiter's place in [FENCES].
    private const val INNER_BITS = 25
    private const val INNER = (1 shl INNER_BITS) - 1
    private const val LANGUAGE = 31
    private const val FENCE_SHIFT = 30
    private const val FENCES = "-.`+"

    private val macros = setOf("link", "xref", "image", "include", "video", "audio", "kbd", "btn", "menu", "footnote", "pass", "stem", "icon", "toc", "ifdef", "ifndef", "ifeval", "endif", "anchor", "mailto", "http", "https")
    private val notes = listOf("NOTE: ", "TIP: ", "IMPORTANT: ", "WARNING: ", "CAUTION: ")

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        if (state == IN_COMMENT) {
            out.add(0, n, TokenKind.Comment)
            return if (isFence(line, '/')) 0 else state
        }
        if (isInBlock(state)) {
            if (isFence(line, FENCES[state ushr FENCE_SHIFT])) {
                out.add(0, n, TokenKind.Punctuation)
                return 0
            }
            val inner = languageOf(state).tokenize(line, innerOf(state), out)
            return state and INNER.inv() or (inner and INNER)
        }
        return text(line, if (state == 0) 1 else state - NAMED, out)
    }

    private fun isInBlock(state: Int) = (state ushr INNER_BITS) and LANGUAGE != 0

    private fun languageOf(state: Int): Tokenizer = MarkdownTokenizer.numbered((state ushr INNER_BITS) and LANGUAGE)

    private fun innerOf(state: Int): Int = (state shl (32 - INNER_BITS)) shr (32 - INNER_BITS)

    // Whether the line is nothing but four of [c] or more, or three backticks and a language.
    private fun isFence(line: CharSequence, c: Char): Boolean {
        var i = 0
        while (i < line.length && line[i] == c) i++
        return i >= (if (c == '`') 3 else 4) && (c == '`' || Scan.blanks(line, i) == line.length)
    }

    // A line outside of every block; [language] is the one the line before it named.
    private fun text(line: CharSequence, language: Int, out: Tokens): Int {
        val n = line.length
        if (n == 0) return 0
        val c = line[0]
        if (isFence(line, '/')) {
            out.add(0, n, TokenKind.Comment)
            return IN_COMMENT
        }
        if (line.startsWith("//") && !line.startsWith("///")) {
            out.add(0, n, TokenKind.Comment)
            return if (language == 1) 0 else language + NAMED
        }
        val fence = FENCES.indexOf(c)
        if (fence >= 0 && isFence(line, c)) {
            // Behind three backticks the language may stand itself.
            val own = if (c == '`') MarkdownTokenizer.numberOf(line.trimStart('`').toString()) else language
            var end = 0
            while (end < n && line[end] == c) end++
            out.add(0, end, TokenKind.Punctuation)
            out.add(end, n, TokenKind.Annotation)
            return ((if (c == '`' && own == 1) language else own) shl INNER_BITS) or (fence shl FENCE_SHIFT)
        }
        if (c in "=*_-|" && isRule(line)) {
            out.add(0, n, TokenKind.Punctuation)
            return 0
        }
        if (c == '=' || c == '#') {
            var i = 0
            while (i < n && line[i] == c) i++
            if (i <= 6 && i < n && line[i] == ' ') {
                out.add(0, n, TokenKind.Keyword)
                return 0
            }
        }
        if (c == ':') {
            val end = line.indexOf(':', 1)
            if (end > 1 && (end + 1 == n || line[end + 1] == ' ') && (1 until end).all { Scan.isWord(line[it]) || line[it] in "-!" }) {
                out.add(0, end + 1, TokenKind.Annotation)
                val value = Scan.blanks(line, end + 1)
                out.add(end + 1, value, TokenKind.Whitespace)
                out.add(value, n, TokenKind.String)
                return 0
            }
        }
        if (c == '[' && line[n - 1] == ']' && !line.startsWith("[ ]")) {
            out.add(0, n, TokenKind.Annotation)
            val parts = line.substring(1, n - 1).split(',', limit = 3)
            val named = parts[0].trim().let { it == "source" || it.startsWith("source%") || it.startsWith("source#") || it.isEmpty() }
            val number = if (named && parts.size > 1) MarkdownTokenizer.numberOf(parts[1].trim()) else language
            return if (number == 1) 0 else number + NAMED
        }
        if (c == '.' && n > 1 && line[1] != '.' && line[1] != ' ') {
            out.add(0, n, TokenKind.Function)
            return if (language == 1) 0 else language + NAMED
        }
        var i = Scan.blanks(line, 0)
        out.add(0, i, TokenKind.Whitespace)
        val marker = markerEnd(line, i)
        out.add(i, marker, TokenKind.Operator)
        i = marker
        val note = if (i == 0) notes.firstOrNull { line.startsWith(it) } else null
        if (note != null) {
            i = note.length - 1
            out.add(0, i, TokenKind.Keyword)
        }
        inline(line, i, out)
        return 0
    }

    private fun isRule(line: CharSequence): Boolean {
        val c = line[0]
        if (c == '|') return line.length == 4 && line.endsWith("===")
        if (c == '-' && line.length == 2) return line[1] == '-'
        return line.length >= 4 && line.all { it == c }
    }

    // Where the `**`, `..`, `-`, `1.` or `<1>` at [at] ends, or [at] if there is none.
    private fun markerEnd(line: CharSequence, at: Int): Int {
        val n = line.length
        if (at == n) return at
        var i = at
        when (line[at]) {
            '*', '.' -> while (i < n && line[i] == line[at]) i++
            '-' -> i++
            '<' -> { i++; while (i < n && line[i].isDigit()) i++; if (i < n && line[i] == '>') i++ else return at }
            else -> { while (i < n && i - at < 9 && line[i].isDigit()) i++; if (i > at && i < n && line[i] == '.') i++ else return at }
        }
        return if (i < n && line[i] == ' ') i else at
    }

    // The words of a line, with the code, links, attributes and marks between them.
    private fun inline(line: CharSequence, from: Int, out: Tokens) {
        val n = line.length
        var i = from
        // Which signs nothing closes any more on the rest of the line.
        var noTick = false
        var noBrace = false
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> { i = Scan.blanks(line, i); out.add(start, i, TokenKind.Whitespace) }
                c == '`' && !noTick -> {
                    val end = line.indexOf('`', i + 1)
                    if (end < 0) noTick = true else { i = end + 1; out.add(start, i, TokenKind.String) }
                }
                c == '{' && !noBrace -> {
                    val end = line.indexOf('}', i + 1)
                    if (end < 0) noBrace = true else { i = end + 1; out.add(start, i, TokenKind.Template) }
                }
                c == '\\' && i + 1 < n && !line[i + 1].isLetterOrDigit() && !Scan.isBlank(line[i + 1]) -> { i += 2; out.add(start, i, TokenKind.Template) }
                c in "*_#" -> { i++; out.add(start, i, if (c == '_' && start > 0 && i < n && Scan.isWord(line[start - 1]) && Scan.isWord(line[i])) TokenKind.Identifier else TokenKind.Operator) }
                c in "[]()|<>" -> { i++; out.add(start, i, TokenKind.Punctuation) }
                c.isLetter() -> {
                    while (i < n && line[i].isLetterOrDigit()) i++
                    if (i + 1 < n && line[i] == ':' && !Scan.isBlank(line[i + 1]) && line.subSequence(start, i).toString() in macros) {
                        out.add(start, i, TokenKind.Function)
                        val target = i
                        while (i < n && !Scan.isBlank(line[i]) && line[i] != '[' && line[i] != '<' && line[i] != '>') i++
                        out.add(target, i, TokenKind.String)
                    } else out.add(start, i, TokenKind.Identifier)
                }
            }
            if (i == start) { i++; out.add(start, i, TokenKind.Identifier) }
        }
    }

    override fun languageAt(state: Int): Tokenizer = if (isInBlock(state)) languageOf(state).languageAt(innerOf(state)) else this

    override fun isInside(state: Int): Boolean = state == IN_COMMENT || isInBlock(state)

    override val lineComment: String get() = "//"

    override val isIndentedByBrackets: Boolean get() = false

    override val completes: Boolean get() = false
}
