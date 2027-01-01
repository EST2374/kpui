package dev.kpui.editor.model

/** What a piece of code is, see [CodePieces]. */
internal enum class PieceKind { Name, Word, Value, Sign }

/**
 * The code of a whole text in pieces that say what an expression is made of: names, words the language keeps for
 * itself, values (a number, or a string with all that is in it) and signs, each bracket and each
 * operator one of its own. Spaces and comments are left out.
 */
internal class CodePieces(highlighter: Highlighter) {
    private val rope = highlighter.rope
    private val kinds = ArrayList<PieceKind>()
    private val texts = ArrayList<String>()
    private val froms = ArrayList<Int>()
    private val untils = ArrayList<Int>()
    private val lines = ArrayList<Int>()
    private val lastLines = ArrayList<Int>()
    private val partners = ArrayList<Int>()

    /** How many there are. */
    val size: Int get() = texts.size

    // How deep the line above ended in the `${ }` of a string that goes on: its code is of the string on the next line too.
    private var openAbove = 0

    init {
        val tokens = Tokens()
        for (line in 0 until rope.lineCount) read(highlighter, line, tokens)
        if (size > 0 && highlighter.languageAt(0) == KotlinTokenizer) for (i in 0 until size) if (isPlainName(i)) kinds[i] = PieceKind.Name
        val open = ArrayList<Int>()
        for (i in 0 until size) {
            if (kinds[i] != PieceKind.Sign) continue
            val opens = OPENED_BY[texts[i]]
            if (texts[i] in OPENING) open += i
            else if (opens != null) {
                // One that nothing opened, or that closes another than the last: the code is being typed.
                while (open.isNotEmpty() && texts[open.last()] != opens) open.removeAt(open.lastIndex)
                val at = open.removeLastOrNull() ?: continue
                partners[at] = i
                partners[i] = at
            }
        }
    }

    // `out` and `open` are words only in front of what they say something about: `val out = open.size`.
    private fun isPlainName(at: Int): Boolean {
        if (kinds[at] != PieceKind.Word || texts[at] !in KOTLIN_SOFT) return false
        val before = text(at - 1)
        if (before == "." || before == "?." || before == "::" || kind(at - 1) == PieceKind.Word && (before == "val" || before == "var" || before == "fun")) return true
        if (at + 1 >= size || lines[at + 1] != lines[at]) return true
        if (kinds[at + 1] == PieceKind.Word) return texts[at + 1] == "in" || texts[at + 1] == "is" || texts[at + 1] == "as" || texts[at + 1] == "else"
        return isSign(at + 1) && texts[at + 1] != "(" && texts[at + 1] != "@"
    }

    private fun read(highlighter: Highlighter, line: Int, tokens: Tokens) {
        val text = highlighter.tokens(line, tokens)
        val start = rope.lineStart(line)
        // A string that goes on from the line above, whose piece grows.
        var inString = highlighter.startsInside(line) && size > 0 && isString(size - 1)
        var goesOn = inString
        var stringFrom = 0
        // How deep in the `${ }` of a string: the code in it is of the string as well.
        var inner = 0
        // Python's values are one token each, and a `{` at the end of one is of an escaped `{{`.
        val opensCode = highlighter.languageAt(line) != PythonTokenizer
        fun endString(until: Int) {
            if (inString && goesOn) {
                untils[size - 1] = start + until
                lastLines[size - 1] = line
            } else if (inString) {
                add(PieceKind.Value, STRING, start + stringFrom, start + until, line)
            }
            inString = false
            goesOn = false
        }
        if (inString) inner = openAbove
        for (i in 0 until tokens.count) {
            val from = tokens.start(i)
            val until = tokens.end(i)
            val kind = tokens.kind(i)
            if (kind == TokenKind.Template && opensCode) {
                // More than one can be in a token: `}${`.
                if (text[from] == '}' && inner > 0) inner--
                if (text[until - 1] == '{' && !(until - from == 2 && text[from] == '\\')) inner++
            }
            if (kind == TokenKind.String || kind == TokenKind.Template || inner > 0) {
                if (!inString) {
                    inString = true
                    stringFrom = from
                }
                continue
            }
            endString(from)
            when (kind) {
                TokenKind.Whitespace, TokenKind.Comment -> {}
                TokenKind.Punctuation, TokenKind.Operator -> signs(text, from, until, start, line)
                TokenKind.Keyword -> add(PieceKind.Word, text.substring(from, until), start + from, start + until, line)
                TokenKind.Annotation -> add(PieceKind.Sign, "@", start + from, start + until, line)
                TokenKind.Number -> add(PieceKind.Value, text.substring(from, until), start + from, start + until, line)
                else -> add(PieceKind.Name, text.substring(from, until), start + from, start + until, line)
            }
        }
        endString(text.length)
        openAbove = inner
    }

    private fun signs(text: String, from: Int, until: Int, start: Int, line: Int) {
        var at = from
        while (at < until) {
            // Python's line that goes on in the next one.
            if (text[at] == '\\' && at + 1 == text.length) return
            val sign = SIGNS.firstOrNull { at + it.length <= until && text.startsWith(it, at) } ?: text.substring(at, at + 1)
            add(PieceKind.Sign, sign, start + at, start + at + sign.length, line)
            at += sign.length
        }
    }

    private fun add(kind: PieceKind, text: String, from: Int, until: Int, line: Int) {
        kinds += kind
        texts += text
        froms += from
        untils += until
        lines += line
        lastLines += line
        partners += -1
    }

    /** What piece [at] says, a string only that it is one; nothing past the ends. */
    fun text(at: Int): String = if (at in texts.indices) texts[at] else ""

    /** What piece [at] is, or `null` past the ends. */
    fun kind(at: Int): PieceKind? = if (at in kinds.indices) kinds[at] else null

    /** Where piece [at] starts in the text. */
    fun from(at: Int): Int = froms[at]

    /** Where piece [at] ends. */
    fun until(at: Int): Int = untils[at]

    /** The line that piece [at] starts on. */
    fun line(at: Int): Int = lines[at]

    /** The line that piece [at] ends on, which is another one for a string over several. */
    fun lastLine(at: Int): Int = lastLines[at]

    /** The other bracket of the one at [at], or -1. */
    fun partner(at: Int): Int = partners[at]

    fun isSign(at: Int): Boolean = kind(at) == PieceKind.Sign

    fun isString(at: Int): Boolean = kind(at) == PieceKind.Value && texts[at] == STRING

    fun opens(at: Int): Boolean = isSign(at) && texts[at] in OPENING

    fun closes(at: Int): Boolean = isSign(at) && texts[at] in OPENED_BY

    /** Whether nothing stands between piece [at] and the one after it. */
    fun touchesNext(at: Int): Boolean = at >= 0 && at + 1 < size && untils[at] == froms[at + 1]

    /** The piece at [offset] of the text, or the one that ends there; -1 for none. */
    fun at(offset: Int): Int {
        val found = froms.binarySearch(offset)
        if (found >= 0) {
            // At `(` of `total(` the caret is still at the name.
            return if (found > 0 && untils[found - 1] == offset && kinds[found] == PieceKind.Sign && kinds[found - 1] != PieceKind.Sign) found - 1 else found
        }
        val before = -found - 2
        return if (before >= 0 && offset <= untils[before]) before else -1
    }

    /** The bracket that opens what piece [at] is in, or -1. */
    fun around(at: Int): Int {
        var i = at - 1
        while (i >= 0) {
            if (closes(i)) {
                i = partner(i).also { if (it < 0) return -1 } - 1
                continue
            }
            if (opens(i)) return i
            i--
        }
        return -1
    }

    companion object {
        private const val STRING = "\""
        private val KOTLIN_SOFT = setOf(
            "out", "open", "by", "data", "inner", "sealed", "operator", "infix", "inline", "external", "annotation", "enum", "final", "expect", "actual",
            "companion", "abstract", "internal", "suspend", "import", "public", "private", "protected", "override", "const", "lateinit", "vararg", "reified",
        )
        private val OPENING = setOf("(", "[", "{")
        private val OPENED_BY = mapOf(")" to "(", "]" to "[", "}" to "{")

        // The long ones first. No `>>`, which can end two lists of types.
        private val SIGNS = listOf(
            "===", "!==", "...", "..<", "..=", "??=", "<<=", ">>=", "..", "?.", "?:", "??", "!!", "->", "=>", "::", ":=", "<-", "&&", "||",
            "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "++", "--", "**",
        )
    }
}
