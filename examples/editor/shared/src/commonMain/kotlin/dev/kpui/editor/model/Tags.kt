package dev.kpui.editor.model

/**
 * The tags of HTML, XML and JSX, read from the tokens of a [Highlighter], so that a `<` in a
 * string or a comment is none: what closes the element that was just opened, and which one a
 * `</` closes. It looks at the lines around the caret only, since it runs while somebody types.
 */
object Tags {
    // How far to both sides, and the longest line worth reading.
    private const val LINES = 1_000
    private const val LONGEST_LINE = 5_000

    /** The tag from [start] to [end]; [name] is empty for JSX's `<>`. */
    private class Tag(val start: Int, var end: Int, val name: String, val closes: Boolean) {
        var isWhole = false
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

    private fun around(rope: Rope, highlighter: Highlighter, line: Int): List<Tag> =
        read(rope, highlighter, maxOf(0, line - LINES), minOf(rope.lineCount - 1, line + LINES), rope.length)

    // The tags from line [first] to line [last] that start before [until].
    private fun read(rope: Rope, highlighter: Highlighter, first: Int, last: Int, until: Int): List<Tag> {
        val found = ArrayList<Tag>()
        // The tags that have not ended yet, more than one where a value of JSX has tags in it, and
        // how many braces are open in each.
        val open = ArrayList<Tag>()
        val braces = ArrayList<Int>()
        val tokens = Tokens()
        for (line in first..last) {
            val lineStart = rope.lineStart(line)
            if (rope.lineEnd(line) - lineStart > LONGEST_LINE) {
                open.clear()
                braces.clear()
                continue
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
                    if (lineStart + start >= until) return found.filter { it.end >= 0 }
                    if (char == '<' && kind == TokenKind.Punctuation && (at == end || text[at] !in "!?")) {
                        val closes = at < end && text[at] == '/'
                        if (closes) at++
                        val hasName = at == end && i < tokens.count && tokens.start(i) == at && tokens.kind(i).let { it == TokenKind.Keyword || it == TokenKind.Type }
                        val tag = Tag(lineStart + start, -1, if (hasName) text.substring(at, tokens.end(i++)) else "", closes)
                        before = '<'
                        // `<T,>(x: T)` and `<T extends X>` are types, and `<A<B>>` is one with its own.
                        if (hasName && isOfTypes(text, tokens, i)) continue
                        found += tag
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
                        }
                    }
                    before = char
                }
            }
        }
        return found.filter { it.end >= 0 }
    }

    private fun isOfTypes(text: String, tokens: Tokens, from: Int): Boolean {
        var i = from
        while (i < tokens.count && tokens.kind(i) == TokenKind.Whitespace) i++
        if (i >= tokens.count) return false
        return text[tokens.start(i)] in ",<" || text.startsWith("extends ", tokens.start(i))
    }
}
