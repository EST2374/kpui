package dev.kpui.editor.model

/**
 * The tags of HTML, XML and JSX, read from the tokens of a [Highlighter], so that a `<` in a
 * string or a comment is none: what closes the element that was just opened, which one a `</`
 * closes, and which elements span lines. While somebody types it looks at the lines around the
 * caret only.
 */
object Tags {
    // How far to both sides, and the longest line worth reading.
    private const val LINES = 1_000
    private const val LONGEST_LINE = 5_000

    /** The tag from [start] to [end]; [name] is empty for JSX's `<>`. */
    private class Tag(val start: Int, var end: Int, val name: String, val closes: Boolean) {
        var isWhole = false

        /** Whether its first line ends in a value in braces. */
        var isCut = false
    }

    /**
     * What closes the element whose tag ends right before [offset], where its `>` was just typed
     * (`</div>`), or `null` where nothing is to be added: no tag ends there, it needs no end, or
     * it has one already.
     */
    fun endOf(rope: Rope, highlighter: Highlighter, offset: Int): Edit? {
        if (offset < 1 || rope[offset - 1] != '>') return null
        val line = rope.lineOf(offset - 1)
        val language = highlighter.languageAt(line)
        if (!language.hasTags) return null
        val tags = around(rope, highlighter, line)
        val at = tags.indexOfFirst { it.end == offset }
        val tag = tags.getOrNull(at) ?: return null
        val key = language.elementOf(tag.name)
        if (tag.closes || tag.isWhole || key == null) return null
        // How many elements of the name are open here, and how many ends come that are theirs.
        var open = 0
        for (i in 0..at) if (!tags[i].isWhole && language.elementOf(tags[i].name) == key) open = if (tags[i].closes) maxOf(0, open - 1) else open + 1
        var inside = 0
        var ends = 0
        for (i in at + 1 until tags.size) {
            if (tags[i].isWhole || language.elementOf(tags[i].name) != key) continue
            if (!tags[i].closes) inside++ else if (inside > 0) inside-- else ends++
        }
        return if (ends >= open) null else Edit(offset, offset, "</${tag.name}>")
    }

    /**
     * What is missing behind the `</` right before [offset] to close the element it is in
     * (`div>`), or `null` where it is in none, or a name is there already. Where the element's end
     * follows right here, as [endOf] added it, it takes that one's place: who types it all the
     * same has it once.
     */
    fun nameAt(rope: Rope, highlighter: Highlighter, offset: Int): Edit? {
        if (offset < 2 || rope[offset - 1] != '/' || rope[offset - 2] != '<') return null
        val next = if (offset < rope.length) rope[offset] else '\n'
        if (next.isLetterOrDigit() || next == '_') return null
        val line = rope.lineOf(offset)
        val language = highlighter.languageAt(line)
        if (!language.hasTags || isQuoted(rope, highlighter, line, offset - 2)) return null
        val tags = read(rope, highlighter, maxOf(0, line - LINES), line, offset - 2)
        // From here back: what is closed before is passed over with all that is in it.
        val closed = ArrayList<String>()
        for (tag in tags.asReversed()) {
            val key = language.elementOf(tag.name)
            if (tag.isWhole || key == null) continue
            when {
                tag.closes -> closed += key
                closed.isEmpty() -> {
                    val end = "</${tag.name}>"
                    val follows = offset + end.length <= rope.length && rope.substring(offset, offset + end.length) == end
                    return Edit(offset, if (follows) offset + end.length else offset, if (next == '>') tag.name else "${tag.name}>")
                }
                closed.last() == key -> closed.removeAt(closed.lastIndex)
            }
        }
        return null
    }

    private fun isQuoted(rope: Rope, highlighter: Highlighter, line: Int, offset: Int): Boolean {
        val tokens = Tokens()
        highlighter.tokens(line, tokens)
        val column = offset - rope.lineStart(line)
        val at = (0 until tokens.count).firstOrNull { column in tokens.start(it) until tokens.end(it) } ?: return false
        return tokens.kind(at) == TokenKind.String || tokens.kind(at) == TokenKind.Comment
    }

    // -----------------------------------------------------------------------------------------
    // Elements over several lines, which fold
    // -----------------------------------------------------------------------------------------

    /** Whether an element starts on [line] that does not end there, as far as the line alone tells. */
    fun opensOn(rope: Rope, highlighter: Highlighter, line: Int): Boolean = openOn(rope, highlighter, line, Reader(rope, highlighter)) != null

    /** What is in the innermost element that starts on [line] and ends on a later one, at most [lines] further down. */
    fun blockOn(rope: Rope, highlighter: Highlighter, line: Int, lines: Int): Fold? {
        val reader = Reader(rope, highlighter)
        val tag = openOn(rope, highlighter, line, reader) ?: return null
        val language = highlighter.languageAt(line)
        val key = language.elementOf(tag.name)
        val seen = ArrayList<Tag>()
        reader.onTag = { seen += it }
        var open = 1
        for (next in line + 1..minOf(rope.lineCount - 1, line + lines)) {
            seen.clear()
            reader.read(next)
            for (other in seen) {
                if (other === tag) {
                    if (tag.isWhole || key == null) return fold(rope, tag, tag)
                } else if (!other.isWhole && key != null && language.elementOf(other.name) == key) {
                    if (other.closes) open-- else open++
                    if (open == 0) return fold(rope, tag, other)
                }
            }
        }
        return null
    }

    /** What is in the elements around [offset] that span lines, as far as the lines near it tell. */
    fun blocksAround(rope: Rope, highlighter: Highlighter, offset: Int): List<Fold> {
        val line = rope.lineOf(offset)
        return blocks(rope, highlighter, maxOf(0, line - LINES), minOf(rope.lineCount - 1, line + LINES)).filter { it.start <= offset && offset <= it.end }
    }

    /** What is in every element that spans lines, in one pass over the text. */
    fun blocks(rope: Rope, highlighter: Highlighter): List<Fold> = blocks(rope, highlighter, 0, rope.lineCount - 1)

    private fun blocks(rope: Rope, highlighter: Highlighter, first: Int, last: Int): List<Fold> {
        val out = ArrayList<Fold>()
        val open = ArrayList<Pair<String, Tag>>()
        // How many of each name are open, so that an end without a beginning costs nothing.
        val counts = HashMap<String, Int>()
        val language = highlighter.languageAt(first)
        for (tag in read(rope, highlighter, first, last, rope.length)) {
            val key = language.elementOf(tag.name)
            if (tag.isWhole || key == null) {
                if (!tag.closes) fold(rope, tag, tag)?.let { out += it }
            } else if (!tag.closes) {
                open += key to tag
                counts[key] = (counts[key] ?: 0) + 1
            } else if ((counts[key] ?: 0) > 0) {
                // What is open in it has no end of its own, as many a `<li>`.
                do {
                    val (name, start) = open.removeAt(open.lastIndex)
                    counts[name] = counts.getValue(name) - 1
                    if (name == key) fold(rope, start, tag)?.let { out += it }
                } while (name != key)
            }
        }
        return out
    }

    // From the end of the tag, or of its first line where it has several, to what closes the element.
    private fun fold(rope: Rope, start: Tag, end: Tag): Fold? {
        val line = rope.lineOf(start.start)
        val from = if (rope.lineOf(start.end - 1) == line) start.end else rope.lineEnd(line)
        val to = if (start !== end) end.start else if (end.isWhole) end.end - 2 else end.end - 1
        // In a value in braces, which fold on their own, the tag has only begun.
        return if (start.isCut || to < from || rope.lineOf(to) == line) null else Fold(from, to)
    }

    // The innermost tag of [line] whose element does not end on it.
    private fun openOn(rope: Rope, highlighter: Highlighter, line: Int, reader: Reader): Tag? {
        val language = highlighter.languageAt(line)
        val open = ArrayList<Pair<String, Tag>>()
        reader.onTag = { tag ->
            val key = language.elementOf(tag.name)
            if (!tag.isWhole && key != null) {
                if (!tag.closes) {
                    open += key to tag
                } else {
                    val at = open.indexOfLast { it.first == key }
                    if (at >= 0) while (open.size > at) open.removeAt(open.lastIndex)
                }
            }
        }
        reader.read(line)
        val begun = reader.open.lastOrNull()
        return if (begun != null) begun.takeIf { !it.closes && !it.isCut } else open.lastOrNull()?.second
    }

    // -----------------------------------------------------------------------------------------
    // Reading
    // -----------------------------------------------------------------------------------------

    private fun around(rope: Rope, highlighter: Highlighter, line: Int): List<Tag> =
        read(rope, highlighter, maxOf(0, line - LINES), minOf(rope.lineCount - 1, line + LINES), rope.length)

    // The tags that end from line [first] to line [last] and in front of [until].
    private fun read(rope: Rope, highlighter: Highlighter, first: Int, last: Int, until: Int): List<Tag> {
        val found = ArrayList<Tag>()
        val reader = Reader(rope, highlighter, until)
        reader.onTag = { found += it }
        for (line in first..last) if (!reader.read(line)) break
        return found
    }

    /** Reads lines one after the other and tells each tag once it has ended ([onTag]), up to [until]. */
    private class Reader(private val rope: Rope, private val highlighter: Highlighter, private val until: Int = rope.length) {
        var onTag: (Tag) -> Unit = {}

        // The tags that have not ended yet, more than one where a value of JSX has tags in it, and
        // how many braces are open in each.
        val open = ArrayList<Tag>()
        private val braces = ArrayList<Int>()
        private val tokens = Tokens()

        /** Reads [line]; whether there is more in front of [until]. */
        fun read(line: Int): Boolean {
            val lineStart = rope.lineStart(line)
            if (rope.lineEnd(line) - lineStart > LONGEST_LINE) {
                open.clear()
                braces.clear()
                return true
            }
            val text = highlighter.tokens(line, tokens)
            var i = 0
            var before = ' '
            while (i < tokens.count) {
                val end = tokens.end(i)
                val kind = tokens.kind(i)
                var at = tokens.start(i)
                i++
                if (kind == TokenKind.Whitespace || kind == TokenKind.Comment) continue
                if (kind != TokenKind.Punctuation && kind != TokenKind.Operator) {
                    before = text[end - 1]
                    continue
                }
                // Signs next to each other are one token: `></`.
                while (at < end) {
                    val start = at
                    val char = text[at++]
                    if (lineStart + start >= until) return false
                    if (char == '<' && kind == TokenKind.Punctuation && (at == end || text[at] !in "!?")) {
                        val closes = at < end && text[at] == '/'
                        if (closes) at++
                        val hasName = at == end && i < tokens.count && tokens.start(i) == at && tokens.kind(i).let { it == TokenKind.Keyword || it == TokenKind.Type }
                        val tag = Tag(lineStart + start, -1, if (hasName) text.substring(at, tokens.end(i++)) else "", closes)
                        before = '<'
                        // `<T,>(x: T)` and `<T extends X>` are types, and `<A<B>>` is one with its own.
                        if (hasName && isOfTypes(text, tokens, i)) continue
                        open += tag
                        braces += 0
                        continue
                    }
                    if (open.isNotEmpty()) when {
                        char == '{' -> braces[braces.lastIndex]++
                        char == '}' -> braces[braces.lastIndex]--
                        // The `>` of `=>` in a value is none that ends a tag.
                        char == '>' && braces.last() <= 0 -> {
                            val tag = open.removeAt(open.lastIndex)
                            braces.removeAt(braces.lastIndex)
                            tag.end = lineStart + at
                            tag.isWhole = before == '/'
                            onTag(tag)
                        }
                    }
                    before = char
                }
            }
            for (k in open.indices) if (braces[k] > 0 && open[k].start >= lineStart) open[k].isCut = true
            return true
        }
    }

    private fun isOfTypes(text: String, tokens: Tokens, from: Int): Boolean {
        var i = from
        while (i < tokens.count && tokens.kind(i) == TokenKind.Whitespace) i++
        if (i >= tokens.count) return false
        return text[tokens.start(i)] in ",<" || text.startsWith("extends ", tokens.start(i))
    }
}
