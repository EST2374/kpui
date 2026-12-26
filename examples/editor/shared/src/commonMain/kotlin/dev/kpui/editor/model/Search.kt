package dev.kpui.editor.model

/**
 * What find and replace look for: [text] literally, or as a regular expression with [regex];
 * [matchCase] tells upper and lower case apart, [wholeWord] matches only where a word starts
 * and ends.
 */
data class SearchQuery(
    val text: String,
    val matchCase: Boolean = false,
    val wholeWord: Boolean = false,
    val regex: Boolean = false,
) {
    /**
     * The pattern behind the query, or `null` for an empty query or a regular expression that
     * does not compile (the find bar shows that instead of matches).
     */
    val pattern: Regex? by lazy {
        if (text.isEmpty()) return@lazy null
        var source = if (regex) text else Regex.escape(text)
        if (wholeWord) source = "(?<![\\p{L}\\p{N}_])(?:$source)(?![\\p{L}\\p{N}_])"
        try {
            if (matchCase) Regex(source) else Regex(source, RegexOption.IGNORE_CASE)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    // What finds this query's matches instead of [pattern], which is for replacing them. A text
    // needs no regular expression, and whole words are not looked for with a lookbehind: that takes
    // Kotlin/Native a time that grows with the square of the text, minutes for a long one.
    private val scan: TextScan? by lazy { if (regex) null else TextScan(text, matchCase, wholeWord) }
    private val beforeWordEnd: Regex? by lazy {
        try {
            val source = "(?:$text)(?![\\p{L}\\p{N}_])"
            if (matchCase) Regex(source) else Regex(source, RegexOption.IGNORE_CASE)
        } catch (_: Exception) {
            null
        }
    }

    /** Every match in [text], at most [limit], as ranges of offsets; empty matches are skipped. */
    fun findAll(text: String, limit: Int): List<IntRange> {
        val out = ArrayList<IntRange>()
        val scan = scan
        if (scan != null) {
            var at = scan.next(text, 0)
            while (at >= 0) {
                out.add(at until at + this.text.length)
                if (out.size >= limit) break
                at = scan.next(text, at + this.text.length)
            }
            return out
        }
        val pattern = (if (wholeWord) beforeWordEnd else pattern) ?: return out
        var from = 0
        while (from <= text.length) {
            val match = (pattern.find(text, from) ?: break).range
            if (wholeWord && !TextScan.startsWord(text, match.first)) {
                from = match.first + 1
                continue
            }
            from = if (match.isEmpty()) match.first + 1 else match.last + 1
            if (match.isEmpty()) continue
            out.add(match)
            if (out.size >= limit) break
        }
        return out
    }

    /**
     * Every match in [rope], at most [limit], as ranges of offsets. A text is looked for piece by
     * piece, so that a long file is not copied into one string first and one with many matches is
     * read only as far as [limit] goes; a regular expression may match across any number of lines
     * and needs all of it.
     */
    fun findAll(rope: Rope, limit: Int): List<IntRange> {
        val scan = scan
        if (scan == null || rope.length <= PIECE) return findAll(rope.toString(), limit)
        val out = ArrayList<IntRange>()
        val length = text.length
        var at = 0
        while (at < rope.length) {
            // The character before the piece and the one after its last match tell whole words.
            val before = maxOf(0, at - 1)
            val border = minOf(rope.length, at + PIECE)
            val piece = rope.substring(before, minOf(rope.length, border + length))
            var found = scan.next(piece, at - before)
            at = border
            while (found >= 0 && before + found < border) {
                out.add(before + found until before + found + length)
                if (out.size >= limit) return out
                at = maxOf(border, before + found + length)
                found = scan.next(piece, found + length)
            }
        }
        return out
    }

    /**
     * The text that replaces a match of this query: [replacement] literally, or with `$1` and
     * the like for the groups of a regular expression.
     */
    fun replacementFor(match: MatchResult, replacement: String): String {
        if (!regex) return replacement
        val pattern = pattern ?: return replacement
        return pattern.replace(match.value, replacement)
    }

    private companion object {
        const val PIECE = 1 shl 18
    }
}

/** Finding and replacing in a [Document]: the operations of the find bar. */
object Search {
    /** Every match of [query] in [rope], at most [limit], as ranges of offsets; empty matches are skipped. */
    fun findAll(rope: Rope, query: SearchQuery, limit: Int = 10_000): List<IntRange> {
        if (query.pattern == null) return emptyList()
        return query.findAll(rope, limit)
    }

    /**
     * Selects the next match after the primary selection (before it with [forward] `false`),
     * wrapping around at the end; returns whether there was one.
     */
    fun findNext(document: Document, query: SearchQuery, forward: Boolean = true): Boolean {
        val matches = findAll(document.rope, query)
        if (matches.isEmpty()) return false
        val p = document.primary
        val next = if (forward) matches.firstOrNull { it.first >= p.end && !(it.first == p.start && it.last + 1 == p.end) } ?: matches.first()
        else matches.lastOrNull { it.last + 1 <= p.start } ?: matches.last()
        document.select(next.first, next.last + 1)
        return true
    }

    /**
     * Replaces the match that is selected, as the find bar's Replace does, and selects the
     * next one; when the selection is not a match it only finds the next. Returns whether
     * something was replaced.
     */
    fun replaceNext(document: Document, query: SearchQuery, replacement: String): Boolean {
        val pattern = query.pattern ?: return false
        val p = document.primary
        val selected = document.textOf(p)
        val match = if (p.isEmpty) null else pattern.matchEntire(selected)
        if (match == null) {
            findNext(document, query)
            return false
        }
        val text = query.replacementFor(match, replacement)
        document.replaceRanges(listOf(p.start until p.end), listOf(text))
        document.setCaret(p.start + text.length)
        findNext(document, query)
        return true
    }

    /** Replaces every match at once, as one step for undo; returns how many there were. */
    fun replaceAll(document: Document, query: SearchQuery, replacement: String): Int {
        val pattern = query.pattern ?: return 0
        val matches = findAll(document.rope, query, limit = Int.MAX_VALUE)
        if (matches.isEmpty()) return 0
        val rope = document.rope
        val texts = matches.map { range ->
            val text = rope.substring(range.first, range.last + 1)
            pattern.matchEntire(text)?.let { query.replacementFor(it, replacement) } ?: replacement
        }
        document.replaceRanges(matches, texts)
        return matches.size
    }

    /** Puts a selection on every match, to edit them all at once; returns how many. */
    fun selectAll(document: Document, query: SearchQuery): Int {
        val matches = findAll(document.rope, query)
        document.selectRanges(matches)
        return matches.size
    }
}
