package dev.kpui.editor.model

/**
 * What folds in a file, whatever its language marks blocks with: brackets, comments and imports
 * ([Folding]), elements between tags ([Tags]), what is below a heading, or lines that stand further in than the one above
 * them, as in Python and YAML.
 */
object Blocks {
    // How far the end of a block is looked for, and how far up the one a line is in.
    private const val LINES = 20_000
    private const val BRACKETS_OUT = 64
    private const val COLUMNS_OF_TAB = 8

    /** Whether a block starts on [line], whose [content] and [tokens] the caller has: a guess that reads little more than the line itself. */
    fun opens(rope: Rope, highlighter: Highlighter, line: Int, content: String, tokens: Tokens): Boolean {
        val language = highlighter.languageAt(line)
        if (hasBrackets(language) && Folding.opensAt(rope, highlighter, line, content, tokens) >= 0) return true
        if (language.hasTags && ('<' in content) && (Tags.opensOn(rope, highlighter, line) || opensComment(rope, highlighter, line, content, tokens))) return true
        if (language.hasSections && opensSection(rope, highlighter, line)) return true
        return language.isFoldedByIndentation && opensDeeper(rope, Lines(rope, highlighter), line)
    }

    /** The block that starts on [line], the innermost where several do, or `null`. */
    fun at(rope: Rope, highlighter: Highlighter, line: Int): Fold? {
        val language = highlighter.languageAt(line)
        val found = ArrayList<Fold>()
        if (hasBrackets(language)) Folding.regionAt(rope, highlighter, line)?.let { found += it }
        if (language.hasTags) {
            Tags.blockOn(rope, highlighter, line, LINES)?.let { found += it }
            comment(rope, highlighter, line)?.let { found += it }
        }
        if (language.hasSections) section(rope, highlighter, line)?.let { found += it }
        if (language.isFoldedByIndentation && found.isEmpty()) deeperLines(rope, Lines(rope, highlighter), line)?.let { found += it }
        return found.maxByOrNull { it.start }
    }

    /**
     * The block Ctrl+Minus takes at [offset]: the one that starts on its line, else the innermost
     * one around it. Those in [folded] are folded already, so it goes on to what is around them.
     */
    fun around(rope: Rope, highlighter: Highlighter, offset: Int, folded: List<Fold> = emptyList()): Fold? {
        val line = rope.lineOf(offset)
        at(rope, highlighter, line)?.let { if (it !in folded) return it }
        val language = highlighter.languageAt(line)
        val found = ArrayList<Fold>()
        if (hasBrackets(language)) {
            // A comment's own way, or the brackets from here outwards.
            Folding.around(rope, highlighter, offset)?.let { found += it }
            var place = offset
            for (i in 0 until BRACKETS_OUT) {
                val open = Brackets.enclosing(rope, place, highlighter) ?: break
                val (_, partner) = Brackets.match(rope, open + 1, highlighter, BRACKET_LIMIT) ?: break
                if (rope.lineOf(partner) > rope.lineOf(open)) found += Fold(open + 1, partner)
                place = open
            }
        }
        if (language.hasTags) found += Tags.blocksAround(rope, highlighter, offset)
        // Within a block of code the line is in that one's language.
        if (highlighter.languageAt(0).hasSections) addSections(rope, highlighter, line, found)
        else if (language.isFoldedByIndentation) addIndented(rope, Lines(rope, highlighter), line, found)
        return found.filter { it !in folded && offset >= rope.lineStart(rope.lineOf(it.start)) && offset <= rope.lineEnd(rope.lineOf(it.end)) }.maxByOrNull { it.start }
    }

    /** Every block of the text, those in others too, in the order of the text; at most one starts on a line. */
    fun all(rope: Rope, highlighter: Highlighter): List<Fold> {
        val language = highlighter.languageAt(0)
        if (!language.hasTags && !language.isFoldedByIndentation && !language.hasSections) return Folding.all(rope, highlighter)
        val found = HashMap<Int, Fold>()
        fun add(fold: Fold) {
            val line = rope.lineOf(fold.start)
            val other = found[line]
            if (other == null || other.start < fold.start) found[line] = fold
        }
        for (fold in Folding.all(rope, highlighter)) if (hasBrackets(highlighter.languageAt(rope.lineOf(fold.start)))) add(fold)
        if (language.hasTags) {
            for (fold in Tags.blocks(rope, highlighter)) add(fold)
            var line = 0
            while (line < rope.lineCount) {
                val fold = comment(rope, highlighter, line)
                if (fold != null) add(fold)
                line = if (fold != null) rope.lineOf(fold.end) else line + 1
            }
        }
        if (language.isFoldedByIndentation) {
            val lines = Lines(rope, highlighter)
            for (line in 0 until rope.lineCount) if (line !in found) deeperLines(rope, lines, line)?.let { add(it) }
        }
        if (language.hasSections) for (fold in sections(rope, highlighter)) add(fold)
        // One that begins in another and ends behind it is a guess gone wrong.
        val out = ArrayList<Fold>()
        val open = ArrayList<Fold>()
        for (fold in found.values.sortedBy { it.start }) {
            while (open.isNotEmpty() && open.last().end <= fold.start) open.removeAt(open.lastIndex)
            if (open.isNotEmpty() && open.last().end < fold.end) continue
            open += fold
            out += fold
        }
        return out
    }

    private const val BRACKET_LIMIT = 1_000_000

    // The brackets of a page's text are prose.
    private fun hasBrackets(language: Tokenizer): Boolean = !language.hasTags || language.isIndentedByBrackets

    // -----------------------------------------------------------------------------------------
    // Comments between tags
    // -----------------------------------------------------------------------------------------

    private const val COMMENT = "<!--"

    private fun opensComment(rope: Rope, highlighter: Highlighter, line: Int, content: String, tokens: Tokens): Boolean =
        commentStart(rope, highlighter, line, content, tokens) >= 0

    // Where in the line a comment starts that goes on past it, or -1.
    private fun commentStart(rope: Rope, highlighter: Highlighter, line: Int, content: String, tokens: Tokens): Int {
        val last = tokens.count - 1
        if (last < 0 || line + 1 >= rope.lineCount || tokens.kind(last) != TokenKind.Comment) return -1
        val start = tokens.start(last)
        return if (content.startsWith(COMMENT, start) && content.indexOf("-->", start + COMMENT.length) < 0 && highlighter.startsInside(line + 1)) start else -1
    }

    private fun comment(rope: Rope, highlighter: Highlighter, line: Int): Fold? {
        val tokens = Tokens()
        val content = highlighter.tokens(line, tokens)
        val start = commentStart(rope, highlighter, line, content, tokens)
        if (start < 0) return null
        for (last in line + 1..minOf(rope.lineCount - 1, line + LINES)) {
            val end = rope.line(last).indexOf("-->")
            if (end >= 0) return Fold(rope.lineStart(line) + start + COMMENT.length, rope.lineStart(last) + end)
        }
        return null
    }

    // -----------------------------------------------------------------------------------------
    // Sections below headings, and blocks of code
    // -----------------------------------------------------------------------------------------

    // A `#` in a block of code is none.
    private fun level(rope: Rope, highlighter: Highlighter, line: Int): Int {
        val level = highlighter.languageAt(0).headingLevel(rope.line(line))
        return if (level > 0 && highlighter.startsInside(line)) 0 else level
    }

    private fun opensSection(rope: Rope, highlighter: Highlighter, line: Int): Boolean {
        if (beginsCode(rope, highlighter, line)) return true
        val level = level(rope, highlighter, line)
        if (level == 0) return false
        for (next in line + 1..minOf(rope.lineCount - 1, line + BLANK_LINES)) {
            if (rope.line(next).isNotBlank()) return level(rope, highlighter, next).let { it == 0 || it > level }
        }
        return false
    }

    // Whether a block of code, or a comment of several lines, begins on [line].
    private fun beginsCode(rope: Rope, highlighter: Highlighter, line: Int): Boolean =
        line + 1 < rope.lineCount && !highlighter.startsInside(line) && highlighter.startsInside(line + 1)

    // Such a block, with the line that ends it.
    private fun code(rope: Rope, highlighter: Highlighter, line: Int): Fold? {
        if (!beginsCode(rope, highlighter, line)) return null
        var last = line + 1
        while (last + 1 < rope.lineCount && last - line < LINES && highlighter.startsInside(last + 1)) last++
        return Fold(contentEnd(rope, line), contentEnd(rope, last))
    }

    // From the end of the heading on [line] to the last line in front of the next one that is not below it.
    private fun section(rope: Rope, highlighter: Highlighter, line: Int): Fold? {
        val level = level(rope, highlighter, line)
        if (level == 0) return code(rope, highlighter, line)
        var last = line
        for (next in line + 1..minOf(rope.lineCount - 1, line + LINES)) {
            if (level(rope, highlighter, next) in 1..level) break
            if (rope.line(next).isNotBlank()) last = next
        }
        return if (last == line) null else Fold(contentEnd(rope, line), contentEnd(rope, last))
    }

    // The sections [line] is in, from the inside out.
    private fun addSections(rope: Rope, highlighter: Highlighter, line: Int, out: MutableList<Fold>) {
        var below = Int.MAX_VALUE
        var at = line
        // The code the line is in begins above it.
        while (at > 0 && highlighter.startsInside(at)) at--
        code(rope, highlighter, at)?.let { out += it }
        while (at >= 0 && line - at <= LINES && below > 1) {
            val level = level(rope, highlighter, at)
            if (level in 1 until below) {
                section(rope, highlighter, at)?.let { out += it }
                below = level
            }
            at--
        }
    }

    // All of them in one pass.
    private fun sections(rope: Rope, highlighter: Highlighter): List<Fold> {
        val out = ArrayList<Fold>()
        val open = ArrayList<Pair<Int, Int>>()
        var last = -1
        fun close(level: Int) {
            while (open.isNotEmpty() && open.last().second >= level) {
                val (line, _) = open.removeAt(open.lastIndex)
                if (last > line) out += Fold(contentEnd(rope, line), contentEnd(rope, last))
            }
        }
        for (line in 0 until rope.lineCount) {
            val level = level(rope, highlighter, line)
            if (level > 0) {
                close(level)
                open += line to level
            }
            if (rope.line(line).isNotBlank()) last = line
            code(rope, highlighter, line)?.let { out += it }
        }
        close(0)
        return out
    }

    // -----------------------------------------------------------------------------------------
    // Blocks by indentation
    // -----------------------------------------------------------------------------------------

    // What the lines of a text say of how far in they are, each read once.
    private class Lines(private val rope: Rope, private val highlighter: Highlighter) {
        private val known = HashMap<Int, Int>()

        // How far in the line starts, IN_TEXT, or NOTHING for one that is empty or a comment.
        fun indent(line: Int): Int = known.getOrPut(line) {
            val text = rope.line(line)
            if (text.isNotEmpty() && highlighter.startsInside(line)) return@getOrPut IN_TEXT
            val comment = highlighter.languageAt(line).lineComment
            var columns = 0
            for (i in text.indices) {
                when (text[i]) {
                    ' ' -> columns++
                    '\t' -> columns += COLUMNS_OF_TAB - columns % COLUMNS_OF_TAB
                    '\r' -> return@getOrPut NOTHING
                    else -> return@getOrPut if (comment != null && text.startsWith(comment, i)) NOTHING else columns
                }
            }
            NOTHING
        }

        fun isItem(line: Int): Boolean {
            val text = rope.line(line).trimStart()
            return text.startsWith("- ") || text.trimEnd() == "-"
        }
    }

    private const val NOTHING = -1

    // In a text of several lines that began above, which is part of the block, as YAML's `run: |` has it.
    private const val IN_TEXT = -2

    // Whether the next line that says something stands further in; YAML's lists may stand right below their name.
    private fun opensDeeper(rope: Rope, lines: Lines, line: Int): Boolean {
        val indent = lines.indent(line)
        if (indent < 0) return false
        var next = line + 1
        while (next < rope.lineCount && next - line <= BLANK_LINES) {
            val other = lines.indent(next)
            if (other == IN_TEXT) return true
            if (other >= 0) return other > indent || other == indent && lines.isItem(next) && !lines.isItem(line)
            next++
        }
        return false
    }

    private const val BLANK_LINES = 100

    private fun deeperLines(rope: Rope, lines: Lines, line: Int): Fold? {
        if (!opensDeeper(rope, lines, line)) return null
        val indent = lines.indent(line)
        val takesItems = !lines.isItem(line)
        var last = line
        for (next in line + 1..minOf(rope.lineCount - 1, line + LINES)) {
            val other = lines.indent(next)
            if (other == IN_TEXT || other > indent || other == indent && takesItems && lines.isItem(next)) last = next else if (other >= 0) break
        }
        return if (last == line) null else Fold(contentEnd(rope, line), contentEnd(rope, last))
    }

    private fun contentEnd(rope: Rope, line: Int): Int {
        var end = rope.lineEnd(line)
        while (end > rope.lineStart(line) && rope[end - 1].isWhitespace()) end--
        return end
    }

    // The blocks [line] is in, from the inside out.
    private fun addIndented(rope: Rope, lines: Lines, line: Int, out: MutableList<Fold>) {
        var at = line
        var indent = Int.MAX_VALUE
        // An item may stand as far in as the name of its list.
        var inItem = false
        while (at >= 0 && line - at <= LINES && (indent > 0 || inItem)) {
            val here = lines.indent(at)
            if (here in 0 until indent || here == indent && inItem && !lines.isItem(at)) {
                deeperLines(rope, lines, at)?.let { if (rope.lineOf(it.end) >= line) out += it }
                indent = here
                inItem = lines.isItem(at)
            }
            at--
        }
    }
}
