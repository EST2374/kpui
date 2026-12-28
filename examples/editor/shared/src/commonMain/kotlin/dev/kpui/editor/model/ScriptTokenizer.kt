package dev.kpui.editor.model

/**
 * Splits a line of JavaScript or, with [types], TypeScript into [Tokens], as [KotlinTokenizer]
 * does for Kotlin. With [tags], the tags of JSX are told from comparisons by what stands before
 * them, and a `/` starts a regular expression where no value stands before it: guesses, as in
 * every scanner without a parser.
 *
 * What carries over from line to line is packed into the state: whether the line starts in a
 * block comment ([IN_COMMENT]), in the text of a template ([IN_TEXT]), and for each `${` that is
 * open around it how many braces are open in it, up to four in each other. It takes the lowest
 * 22 bits, so that a page can keep it beside its own state ([MarkupTokenizer]).
 */
class ScriptTokenizer private constructor(private val types: Boolean, private val tags: Boolean) : Tokenizer {
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var now = state
        var i = 0
        if (now and IN_COMMENT != 0) {
            i = Scan.comment(line, 0, "*/", out)
            if (i < 0) return now
            now = now and IN_COMMENT.inv()
        }
        // Whether a value may start here: then `/` opens a regular expression and `<` a tag.
        var starts = true
        var inTag = false
        // How many braces of this line are open, and of each, as a bit, whether it is one of a tag: `<a b={c} d>`.
        var open = 0
        var ofTags = 0L
        // Nothing closes one on the rest of the line: not looked for again.
        var noRegex = false
        while (i < n) {
            if (now and IN_TEXT != 0) {
                i = text(line, i, out)
                if (i < 0) return now
                now = now and IN_TEXT.inv()
                // At the `${` that ended it, or past the closing quote.
                if (line[i - 1] == '{') now = push(now)
                starts = line[i - 1] == '{'
                continue
            }
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '/' && i + 1 < n && line[i + 1] == '/' -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                c == '/' && i + 1 < n && line[i + 1] == '*' -> {
                    i = Scan.comment(line, i + 2, "*/", out, i)
                    if (i < 0) return now or IN_COMMENT
                }
                c == '`' -> {
                    i++
                    out.add(start, i, TokenKind.String)
                    now = now or IN_TEXT
                }
                // The apostrophe in the text between two tags is none of a string.
                c == '\'' && tags && i > 0 && line[i - 1].isLetter() && Scan.closes(line, i + 1, c) < 0 -> {
                    i++
                    out.add(start, i, TokenKind.Identifier)
                }
                c == '"' || c == '\'' -> {
                    i = Scan.string(line, i + 1, c.toString(), out, i)
                    if (i < 0) i = n
                    starts = false
                }
                Scan.isNumber(line, i) -> {
                    i = Scan.number(line, i)
                    out.add(start, i, TokenKind.Number)
                    starts = false
                }
                c == '@' && i + 1 < n && isNameStart(line[i + 1]) -> {
                    i = Scan.word(line, i + 1, "$.")
                    out.add(start, i, TokenKind.Annotation)
                }
                isNameStart(c) || c == '#' && i + 1 < n && isNameStart(line[i + 1]) -> {
                    // A name of a tag or an attribute may have dashes: `data-id`.
                    i = Scan.word(line, i + 1, if (inTag) "$-" else "$")
                    val kind = if (inTag) TokenKind.Property else kindOf(line, start, i)
                    out.add(start, i, kind)
                    starts = kind == TokenKind.Keyword && line.subSequence(start, i).toString() !in VALUES
                }
                c == '/' && starts && !noRegex && !inTag -> {
                    val end = regexEnd(line, i)
                    if (end < 0) {
                        noRegex = true
                    } else {
                        i = end
                        out.add(start, i, TokenKind.String)
                        starts = false
                    }
                }
                tags && c == '<' && isTag(line, i, starts) -> {
                    if (line[i + 1] == '/') i++
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                    val end = Scan.word(line, i, "$-.:")
                    out.add(i, end, if (i < n && line[i].isUpperCase()) TokenKind.Type else TokenKind.Keyword)
                    i = end
                    inTag = true
                }
                c == '>' && inTag -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                    inTag = false
                    starts = true
                }
                c in "(){}[],;" -> {
                    i++
                    if (c == '{') now = braces(now, 1) else if (c == '}') now = braces(now, -1)
                    out.add(start, i, if (now and IN_TEXT != 0) TokenKind.Template else TokenKind.Punctuation)
                    starts = c !in ")]}"
                    if (c == '{') {
                        if (open < 64) ofTags = if (inTag) ofTags or (1L shl open) else ofTags and (1L shl open).inv()
                        open++
                        inTag = false
                    } else if (c == '}' && open > 0) {
                        open--
                        inTag = open < 64 && ofTags and (1L shl open) != 0L
                    } else if (c == '}') {
                        inTag = tags && goesOnAsTag(line, i)
                    }
                }
                else -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                    starts = c != '.'
                }
            }
            // The regular expression that is none.
            if (i == start) {
                i++
                out.add(start, i, TokenKind.Operator)
                starts = true
            }
        }
        return now
    }

    // The text of a template from [from] on: past its end, past the `${` in it, or -1.
    private fun text(line: CharSequence, from: Int, out: Tokens): Int {
        var i = from
        var start = from
        while (i < line.length) {
            when {
                line[i] == '\\' -> {
                    val end = minOf(line.length, i + 2)
                    out.add(start, i, TokenKind.String)
                    out.add(i, end, TokenKind.Template)
                    i = end
                    start = end
                }
                line[i] == '`' -> {
                    out.add(start, i + 1, TokenKind.String)
                    return i + 1
                }
                line[i] == '$' && i + 1 < line.length && line[i + 1] == '{' -> {
                    out.add(start, i, TokenKind.String)
                    out.add(i, i + 2, TokenKind.Template)
                    return i + 2
                }
                else -> i++
            }
        }
        out.add(start, line.length, TokenKind.String)
        return -1
    }

    // The number of `${` that are open.
    private fun levels(state: Int): Int {
        var k = 0
        while (k < MOST && (state shr shift(k)) and LEVEL != 0) k++
        return k
    }

    private fun shift(level: Int): Int = 2 + 5 * level

    // One more `${`; the fifth in each other takes the place of the fourth, so that its `}` still ends it.
    private fun push(state: Int): Int {
        val at = shift(minOf(levels(state), MOST - 1))
        return state and (LEVEL shl at).inv() or (1 shl at)
    }

    // A brace of the code: the one that ends the innermost `${` leads back into the template's text.
    private fun braces(state: Int, change: Int): Int {
        val k = levels(state) - 1
        if (k < 0) return state
        val open = ((state shr shift(k)) and LEVEL) + change
        val rest = state and (LEVEL shl shift(k)).inv()
        return if (open <= 0) rest or IN_TEXT else rest or (minOf(open, LEVEL) shl shift(k))
    }

    // Where the regular expression that starts at [at] ends, with its flags, or -1 where it is none.
    private fun regexEnd(line: CharSequence, at: Int): Int {
        var i = at + 1
        var inClass = false
        while (i < line.length) {
            when (line[i]) {
                '\\' -> i++
                '[' -> inClass = true
                ']' -> inClass = false
                '/' -> if (!inClass) return Scan.word(line, i + 1)
            }
            i++
        }
        return -1
    }

    private fun isTag(line: CharSequence, at: Int, starts: Boolean): Boolean {
        val next = if (at + 1 < line.length) line[at + 1] else return false
        if (next == '/') return at + 2 < line.length && (line[at + 2].isLetter() || line[at + 2] == '>')
        // `a < b` has a space behind it, `List<T>` none before it.
        return (next.isLetter() || next == '>') && (starts || Scan.isBlank(line[at - 1]))
    }

    // Whether the `}` before [from], of a brace on an earlier line, was one of a tag.
    private fun goesOnAsTag(line: CharSequence, from: Int): Boolean {
        val i = Scan.blanks(line, from)
        if (i >= line.length) return false
        if (line[i] == '>') return true
        if (line[i] == '/') return i + 1 < line.length && line[i + 1] == '>'
        if (i == from || !line[i].isLetter()) return false
        val end = Scan.word(line, i, "-")
        return end + 1 < line.length && line[end] == '=' && line[end + 1] in "\"'{"
    }

    private fun kindOf(line: CharSequence, start: Int, end: Int): TokenKind {
        val word = line.subSequence(start, end).toString()
        val next = Scan.blanks(line, end)
        val after = if (next < line.length) line[next] else ' '
        // `import.meta` is one, `promise.catch()` none.
        val isMember = start > 0 && line[start - 1] == '.' && !(start > 1 && line[start - 2] == '.')
        if (!isMember) {
            if (word in RESERVED && !(after == ':' && word !in VALUES && word != "default")) return TokenKind.Keyword
            if (types && word in PRIMITIVES && after != '(') return TokenKind.Keyword
            // Words of the language only before a name: `type Id = ...`, but `type = 1`.
            if (word in CONTEXTUAL && next > end && (isNameStart(after) || after in "{[*#\"'")) return TokenKind.Keyword
            if (types && word in OF_TYPES && next > end && (isNameStart(after) || after in "{[\"'")) return TokenKind.Keyword
        }
        if (end < line.length && line[end] == '(') return TokenKind.Function
        return if (line[start].isUpperCase()) TokenKind.Type else TokenKind.Identifier
    }

    private fun isNameStart(c: Char): Boolean = c == '$' || Scan.isWordStart(c)

    override val keywords: Set<String> = RESERVED + CONTEXTUAL + if (types) OF_TYPES + PRIMITIVES else emptySet()

    override val hasTags: Boolean get() = tags

    override val lineComment: String get() = "//"

    override val blockComment: Pair<String, String> get() = "/*" to "*/"

    companion object {
        /** JavaScript, which may have tags in it. */
        val JavaScript: ScriptTokenizer by lazy { ScriptTokenizer(types = false, tags = true) }

        /** TypeScript, where `<` belongs to a type's parameters. */
        val TypeScript: ScriptTokenizer by lazy { ScriptTokenizer(types = true, tags = false) }

        /** TypeScript with tags, as `.tsx` files have them. */
        val TypeScriptTags: ScriptTokenizer by lazy { ScriptTokenizer(types = true, tags = true) }

        private const val IN_COMMENT = 1
        private const val IN_TEXT = 2
        private const val MOST = 4
        private const val LEVEL = 31

        private val VALUES = hashSetOf("this", "super", "null", "undefined", "true", "false", "NaN", "Infinity")

        private val RESERVED: Set<String> = VALUES + hashSetOf(
            "async", "await", "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do", "else",
            "export", "extends", "finally", "for", "function", "if", "import", "in", "instanceof", "let", "new", "return", "static",
            "switch", "throw", "try", "typeof", "var", "void", "while", "with", "yield",
        )

        private val CONTEXTUAL = hashSetOf("as", "from", "get", "of", "set")

        private val OF_TYPES = hashSetOf(
            "abstract", "asserts", "declare", "enum", "implements", "infer", "interface", "is", "keyof", "module", "namespace",
            "override", "private", "protected", "public", "readonly", "satisfies", "type", "unique",
        )

        private val PRIMITIVES = hashSetOf("any", "bigint", "boolean", "never", "number", "object", "string", "symbol", "unknown")
    }
}
