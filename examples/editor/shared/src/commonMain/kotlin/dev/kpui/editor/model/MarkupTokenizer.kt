package dev.kpui.editor.model

/**
 * Splits a line of XML or, with [isPage], HTML into [Tokens]: tags, attributes, their values,
 * entities and comments. What is in a page's `<script>` and `<style>` is read by
 * [ScriptTokenizer] and [StyleTokenizer].
 *
 * The state is the place the line starts in (a tag, a value in one of the two quotes, a comment,
 * a `CDATA` section) and, while a tag is open that a script or a style follows, which one. Inside
 * those it is the inner language's state with a mark of its own.
 */
class MarkupTokenizer private constructor(private val isPage: Boolean) : Tokenizer {
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = 0
        var place = state and PLACE
        var follows = state and FOLLOWS
        var inner = state
        while (true) {
            if (inner and INNER != 0) {
                val language = if (inner and INNER == SCRIPT) ScriptTokenizer.JavaScript else StyleTokenizer.Css
                val close = line.indexOf(if (language === StyleTokenizer.Css) "</style" else "</script", i, ignoreCase = true)
                val mark = inner and INNER
                if (i == 0 && close < 0) return language.tokenize(line, inner and INNER.inv(), out) or mark
                val tokens = Tokens()
                val left = language.tokenize(line.subSequence(i, if (close < 0) n else close), inner and INNER.inv(), tokens)
                Scan.copy(tokens, i, out)
                if (close < 0) return left or mark
                i = close
                inner = 0
                place = TEXT
            }
            if (i >= n) return place or follows
            val c = line[i]
            val start = i
            when (place) {
                COMMENT -> {
                    i = Scan.comment(line, i, "-->", out)
                    if (i < 0) return COMMENT
                    place = TEXT
                }
                DATA -> {
                    val end = line.indexOf("]]>", i)
                    i = if (end < 0) n else end + 3
                    out.add(start, i, TokenKind.String)
                    if (end < 0) return DATA
                    place = TEXT
                }
                IN_DOUBLE, IN_SINGLE -> {
                    i = value(line, i, i, if (place == IN_DOUBLE) '"' else '\'', out)
                    if (i < 0) return place or follows
                    place = TAG
                }
                TAG -> when {
                    Scan.isBlank(c) -> {
                        i = Scan.blanks(line, i)
                        out.add(start, i, TokenKind.Whitespace)
                    }
                    c == '"' || c == '\'' -> {
                        place = if (c == '"') IN_DOUBLE else IN_SINGLE
                        i = value(line, i + 1, start, c, out)
                        if (i < 0) return place or follows
                        place = TAG
                    }
                    c == '>' -> {
                        i++
                        out.add(start, i, TokenKind.Punctuation)
                        place = TEXT
                        inner = follows shl MARK
                        follows = 0
                    }
                    c == '/' || c == '?' -> {
                        i++
                        out.add(start, i, TokenKind.Punctuation)
                        if (i < n && line[i] == '>') follows = 0
                    }
                    c == '=' -> {
                        i++
                        out.add(start, i, TokenKind.Operator)
                        // A value without quotes.
                        val end = bareEnd(line, i)
                        out.add(i, end, TokenKind.String)
                        i = end
                    }
                    isName(c) -> {
                        while (i < n && isName(line[i])) i++
                        out.add(start, i, TokenKind.Property)
                    }
                    else -> {
                        i++
                        out.add(start, i, TokenKind.Operator)
                    }
                }
                else -> when {
                    c == '<' && line.startsWith("<!--", i) -> {
                        i = Scan.comment(line, i + 4, "-->", out, i)
                        if (i < 0) return COMMENT
                    }
                    c == '<' && line.startsWith("<![CDATA[", i) -> place = DATA
                    c == '<' && i + 1 < n && (line[i + 1].isLetter() || line[i + 1] == '_' || line[i + 1] in "/!?") -> {
                        i++
                        val closes = line[i] == '/'
                        if (line[i] in "/!?") i++
                        out.add(start, i, TokenKind.Punctuation)
                        val name = i
                        while (i < n && isName(line[i])) i++
                        out.add(name, i, TokenKind.Keyword)
                        place = TAG
                        val tag = if (isPage && !closes) line.subSequence(name, i).toString().lowercase() else ""
                        follows = if (tag == "script") FOLLOWS_SCRIPT else if (tag == "style") FOLLOWS_STYLE else 0
                    }
                    c == '&' && entityEnd(line, i) > 0 -> {
                        i = entityEnd(line, i)
                        out.add(start, i, TokenKind.Template)
                    }
                    Scan.isBlank(c) -> {
                        i = Scan.blanks(line, i)
                        out.add(start, i, TokenKind.Whitespace)
                    }
                    else -> {
                        i++
                        while (i < n && line[i] != '<' && line[i] != '&' && !Scan.isBlank(line[i])) i++
                        out.add(start, i, TokenKind.Identifier)
                    }
                }
            }
        }
    }

    // The value of an attribute from [from] on, its token from [opened]; past its [quote], or -1 if not on this line.
    private fun value(line: CharSequence, from: Int, opened: Int, quote: Char, out: Tokens): Int {
        var i = from
        var start = opened
        while (i < line.length) {
            val entity = if (line[i] == '&') entityEnd(line, i) else -1
            if (entity > 0) {
                out.add(start, i, TokenKind.String)
                out.add(i, entity, TokenKind.Template)
                i = entity
                start = i
            } else if (line[i++] == quote) {
                out.add(start, i, TokenKind.String)
                return i
            }
        }
        out.add(start, line.length, TokenKind.String)
        return -1
    }

    private fun bareEnd(line: CharSequence, from: Int): Int {
        var i = from
        if (i < line.length && line[i] in "\"'") return i
        while (i < line.length && !Scan.isBlank(line[i]) && line[i] != '>') i++
        return i
    }

    // Where the entity at [at] (`&amp;`, `&#8211;`) ends, or -1 where it is a plain `&`.
    private fun entityEnd(line: CharSequence, at: Int): Int {
        var i = at + 1
        if (i < line.length && line[i] == '#') i++
        val from = i
        while (i < line.length && i - from < LONGEST_ENTITY && line[i].isLetterOrDigit()) i++
        return if (i > from && i < line.length && line[i] == ';') i + 1 else -1
    }

    private fun isName(c: Char): Boolean = Scan.isWord(c) || c in "-:.@#*()[]"

    override fun languageAt(state: Int): Tokenizer = when (state and INNER) {
        SCRIPT -> ScriptTokenizer.JavaScript
        STYLE -> StyleTokenizer.Css
        else -> this
    }

    override val blockComment: Pair<String, String> get() = "<!--" to "-->"

    override val hasDashedNames: Boolean get() = true

    override val hasTags: Boolean get() = true

    override fun elementOf(name: String): String? = if (isPage) name.lowercase().takeIf { it !in WITHOUT_END } else name

    override val isIndentedByBrackets: Boolean get() = false

    override val completes: Boolean get() = false

    override fun isInside(state: Int): Boolean = if (state and INNER != 0) languageAt(state).isInside(state and INNER.inv()) else state != 0

    // Behind `<div>`, but not behind `<br>`, `</div>` or `<img/>`.
    override fun opensBlock(before: CharSequence): Boolean {
        val end = before.length
        if (end < 3 || before[end - 1] != '>' || before[end - 2] in "/-?") return false
        val at = before.lastIndexOf('<')
        if (at < 0 || !before[at + 1].isLetter()) return false
        var to = at + 1
        while (to < end && isName(before[to])) to++
        return !isPage || before.subSequence(at + 1, to).toString().lowercase() !in WITHOUT_END
    }

    override fun closesBlock(after: CharSequence): Boolean = after.startsWith("</")

    companion object {
        /** XML and what is written in it: SVG, project files, XAML. */
        val Xml: MarkupTokenizer = MarkupTokenizer(isPage = false)

        /** Web pages. */
        val Html: MarkupTokenizer = MarkupTokenizer(isPage = true)

        private const val PLACE = 7
        private const val TEXT = 0
        private const val TAG = 1
        private const val IN_DOUBLE = 2
        private const val IN_SINGLE = 3
        private const val COMMENT = 4
        private const val DATA = 5

        private const val FOLLOWS = 3 shl 3
        private const val FOLLOWS_SCRIPT = 1 shl 3
        private const val FOLLOWS_STYLE = 2 shl 3

        // From what follows an open tag to the mark of being inside it, above the 22 bits of a script's state.
        private const val MARK = 19
        private const val INNER = FOLLOWS shl MARK
        private const val SCRIPT = FOLLOWS_SCRIPT shl MARK
        private const val STYLE = FOLLOWS_STYLE shl MARK
        private const val LONGEST_ENTITY = 32

        // The elements of a page that have no end tag.
        private val WITHOUT_END = hashSetOf(
            "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr",
        )
    }
}
