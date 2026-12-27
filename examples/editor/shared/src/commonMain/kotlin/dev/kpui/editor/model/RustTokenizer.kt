package dev.kpui.editor.model

/**
 * Splits a line of Rust into [Tokens], as [KotlinTokenizer] does for Kotlin. What carries over
 * from line to line is how many block comments are open in each other, or the string that goes on:
 * a plain one, or a raw one (`r#"`) with the number of its `#`. Lifetimes and labels (`'a`) have
 * the colour of annotations, and so has the name of an attribute.
 */
object RustTokenizer : Tokenizer {
    // The kind of what goes on in the lowest two bits, how deep or how many `#` in the others.
    private const val IN_COMMENT = 1
    private const val IN_STRING = 2
    private const val IN_RAW = 3
    private const val WHAT = 3
    private const val MOST = 255

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = 0
        when (state and WHAT) {
            IN_COMMENT -> {
                val left = comment(line, 0, state shr 2, out)
                if (left > 0) return IN_COMMENT or (left shl 2)
                i = out.end(out.count - 1)
            }
            IN_STRING -> i = Scan.string(line, 0, "\"", out)
            IN_RAW -> i = Scan.string(line, 0, "\"" + "#".repeat(state shr 2), out, escapes = false)
        }
        if (i < 0) return state
        // Whether the next name is the one that `fn`, `struct` and the like give.
        var names: TokenKind? = null
        while (i < n) {
            val c = line[i]
            val start = i
            val quote = quoteAt(line, i)
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                line.startsWith("//", i) -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                line.startsWith("/*", i) -> {
                    val left = comment(line, i, 0, out)
                    if (left > 0) return IN_COMMENT or (left shl 2)
                    i = out.end(out.count - 1)
                }
                quote >= 0 -> {
                    var hashes = quote
                    while (hashes > start && line[hashes - 1] == '#') hashes--
                    val isRaw = hashes > start && line[hashes - 1] == 'r'
                    val count = quote - hashes
                    i = if (isRaw) Scan.string(line, quote + 1, "\"" + "#".repeat(count), out, start, escapes = false) else Scan.string(line, quote + 1, "\"", out, start)
                    if (i < 0) return if (isRaw) IN_RAW or (minOf(count, MOST) shl 2) else IN_STRING
                }
                c == '\'' || c == 'b' && i + 1 < n && line[i + 1] == '\'' -> {
                    val open = if (c == 'b') i + 1 else i
                    val end = characterEnd(line, open)
                    if (end >= 0) {
                        i = Scan.string(line, open + 1, "'", out, start)
                        if (i < 0) i = n
                    } else {
                        i = Scan.word(line, open + 1)
                        out.add(start, i, TokenKind.Annotation)
                    }
                }
                Scan.isNumber(line, i) && c != '.' -> {
                    i = Scan.number(line, i)
                    out.add(start, i, TokenKind.Number)
                }
                c == '#' && isAttribute(line, i) -> {
                    i = line.indexOf('[', i) + 1
                    out.add(start, i - 1, TokenKind.Annotation)
                    out.add(i - 1, i, TokenKind.Punctuation)
                    val from = Scan.blanks(line, i)
                    out.add(i, from, TokenKind.Whitespace)
                    i = Scan.word(line, from, ":")
                    out.add(from, i, TokenKind.Annotation)
                }
                Scan.isWordStart(c) -> {
                    // `r#type` is a name that is a word of the language otherwise.
                    val isRaw = line.startsWith("r#", i) && i + 2 < n && Scan.isWordStart(line[i + 2])
                    i = Scan.word(line, if (isRaw) i + 2 else i)
                    val word = line.subSequence(start, i).toString()
                    val kind = names ?: if (isRaw) TokenKind.Identifier else kindOf(line, start, i, word)
                    if (names == null && !isRaw && kind == TokenKind.Function && i < n && line[i] == '!') i++
                    out.add(start, i, kind)
                    names = if (kind != TokenKind.Keyword) null else if (word == "fn") TokenKind.Function else if (word in NAMING) TokenKind.Type else null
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

    // Writes the comment from [from] on, with [open] of them open already; how many are at its end.
    private fun comment(line: CharSequence, from: Int, open: Int, out: Tokens): Int {
        var depth = open
        var i = from
        while (i < line.length) {
            if (line.startsWith("/*", i)) {
                if (depth < MOST) depth++
                i += 2
            } else if (line.startsWith("*/", i)) {
                i += 2
                if (--depth == 0) {
                    out.add(from, i, TokenKind.Comment)
                    return 0
                }
            } else {
                i++
            }
        }
        out.add(from, line.length, TokenKind.Comment)
        return depth
    }

    // Where the quote of the string that starts at [at] is, behind `b`, `c`, `r`, `br` or `cr` and its `#`; -1 where none starts.
    private fun quoteAt(line: CharSequence, at: Int): Int {
        var i = at
        if (i < line.length && line[i] in "bc") i++
        val isRaw = i < line.length && line[i] == 'r'
        if (isRaw) {
            i++
            while (i < line.length && line[i] == '#') i++
        }
        return if (i < line.length && line[i] == '"') i else -1
    }

    // Past the closing quote of the character whose opening one is at [open], or -1 where a lifetime starts there.
    private fun characterEnd(line: CharSequence, open: Int): Int {
        val next = if (open + 1 < line.length) line[open + 1] else return open + 1
        if (next == '\\') return Scan.closes(line, open + 1, '\'').let { if (it < 0) line.length else it + 1 }
        val end = open + if (next.isHighSurrogate()) 3 else 2
        if (end < line.length && line[end] == '\'') return end + 1
        return if (Scan.isWordStart(next)) -1 else open + 1
    }

    private fun isAttribute(line: CharSequence, at: Int): Boolean {
        val next = if (at + 1 < line.length && line[at + 1] == '!') at + 2 else at + 1
        return next < line.length && line[next] == '['
    }

    private fun kindOf(line: CharSequence, start: Int, end: Int, word: String): TokenKind {
        val isMember = start > 0 && line[start - 1] == '.' && !(start > 1 && line[start - 2] == '.')
        // `x.await` is one of the language all the same.
        if (word in RESERVED && (!isMember || word == "await")) return TokenKind.Keyword
        val after = if (end < line.length) line[end] else ' '
        if (!isMember && word in PRIMITIVES && after != '(') return TokenKind.Keyword
        // `union` is a word of the language only where it declares one.
        if (word == "union" && Scan.blanks(line, end).let { it > end && it < line.length && Scan.isWordStart(line[it]) }) return TokenKind.Keyword
        val isMacro = after == '!' && !(end + 1 < line.length && line[end + 1] == '=')
        // `parse::<i32>()`
        if (after == '(' || isMacro || line.startsWith("::<", end)) {
            return if (after == ':' && line[start].isUpperCase()) TokenKind.Type else TokenKind.Function
        }
        return if (line[start].isUpperCase()) TokenKind.Type else TokenKind.Identifier
    }

    private val NAMING = hashSetOf("struct", "enum", "trait", "type", "union")

    private val RESERVED: Set<String> = hashSetOf(
        "as", "async", "await", "break", "const", "continue", "crate", "dyn", "else", "enum", "extern", "false", "fn", "for", "if", "impl",
        "in", "let", "loop", "match", "mod", "move", "mut", "pub", "ref", "return", "self", "Self", "static", "struct", "super", "trait",
        "true", "type", "unsafe", "use", "where", "while",
    )

    private val PRIMITIVES = hashSetOf(
        "bool", "char", "str", "i8", "i16", "i32", "i64", "i128", "isize", "u8", "u16", "u32", "u64", "u128", "usize", "f32", "f64",
    )

    override val keywords: Set<String> = RESERVED + PRIMITIVES

    override val lineComment: String get() = "//"

    override val blockComment: Pair<String, String> get() = "/*" to "*/"

    override val indentation: String get() = "    "
}
