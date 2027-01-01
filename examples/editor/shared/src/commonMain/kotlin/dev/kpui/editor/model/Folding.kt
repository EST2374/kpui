package dev.kpui.editor.model

/**
 * A stretch of text folded away, as IntelliJ's code folding hides a block: from [start], right
 * after the bracket or comment opener, to [end], right before what closes it. The editor shows
 * the line it starts on up to [start], a placeholder ([Folding.PLACEHOLDER]) and the rest of the
 * line it ends on from [end]: `fun add() {...}`.
 */
data class Fold(val start: Int, val end: Int)

/**
 * What can be folded: a block in brackets that opens on one line and closes on a later one, a
 * block comment over several lines and a run of imports. It reads the tokens of a [Highlighter],
 * so brackets in strings and comments do not count, and works for every language the editor
 * colours.
 */
object Folding {
    /** What stands for the folded text. */
    const val PLACEHOLDER = "..."

    // How far a fold's end is looked for, in characters for brackets and in lines for comments.
    private const val BRACKET_LIMIT = 1_000_000
    private const val COMMENT_LINES = 20_000
    private const val IMPORT = "import "

    /**
     * Where a fold that starts on [line] would begin (right after its opener), or -1 if none
     * does. Cheap enough for every line in view, since it reads only the line's tokens: whether
     * the fold really closes on a later line is left to [regionAt].
     */
    fun opensAt(rope: Rope, highlighter: Highlighter, line: Int, tokens: Tokens = Tokens()): Int {
        val content = highlighter.tokens(line, tokens)
        return opensAt(rope, highlighter, line, content, tokens)
    }

    /** [opensAt] for a line whose [content] and [tokens] the caller has already. */
    fun opensAt(rope: Rope, highlighter: Highlighter, line: Int, content: String, tokens: Tokens): Int {
        val lineStart = rope.lineStart(line)
        if (content.startsWith(IMPORT) && !isImport(rope, line - 1) && nextImport(rope, line) > line) return lineStart + IMPORT.length
        // A block comment that goes on past the line.
        for (i in 0 until tokens.count) {
            val kind = tokens.kind(i)
            if (kind == TokenKind.Whitespace) continue
            if (kind == TokenKind.Comment && content.startsWith("/*", tokens.start(i)) && line + 1 < rope.lineCount &&
                highlighter.stateAt(line + 1) != highlighter.stateAt(line)
            ) {
                return lineStart + commentOpenerEnd(content, tokens.start(i))
            }
            break
        }
        // The last bracket of the line that it does not close itself.
        var open = IntArray(4)
        var depth = 0
        for (i in 0 until tokens.count) {
            val kind = tokens.kind(i)
            if (kind == TokenKind.String || kind == TokenKind.Comment || kind == TokenKind.Template) continue
            for (at in tokens.start(i) until tokens.end(i)) {
                when (content[at]) {
                    '(', '[', '{' -> {
                        if (depth == open.size) open = open.copyOf(depth * 2)
                        open[depth++] = at
                    }
                    ')', ']', '}' -> if (depth > 0) depth--
                }
            }
        }
        return if (depth == 0) -1 else lineStart + open[depth - 1] + 1
    }

    /** The fold that starts on [line], or null if none does. */
    fun regionAt(rope: Rope, highlighter: Highlighter, line: Int): Fold? {
        val tokens = Tokens()
        val content = highlighter.tokens(line, tokens)
        val start = opensAt(rope, highlighter, line, content, tokens)
        if (start < 0) return null
        val lineStart = rope.lineStart(line)
        if (start == lineStart + IMPORT.length && content.startsWith(IMPORT)) {
            val last = lastImport(rope, line)
            return if (last > line) Fold(start, rope.lineEnd(last)) else null
        }
        // A comment's opener ends in "*", a block's in its bracket.
        if (rope[start - 1] == '*') return commentRegion(rope, highlighter, line, start)
        val (_, partner) = Brackets.match(rope, start, highlighter, BRACKET_LIMIT) ?: return null
        if (partner < start || rope.lineOf(partner) == line) return null
        return Fold(start, partner)
    }

    /**
     * The fold Ctrl+Minus takes at [offset]: the one that starts on its line, else the block
     * comment it is in, else the innermost block in brackets around it that spans lines.
     */
    fun around(rope: Rope, highlighter: Highlighter, offset: Int): Fold? {
        val line = rope.lineOf(offset)
        regionAt(rope, highlighter, line)?.let { return it }
        if (inComment(rope, highlighter, offset)) {
            var l = line
            while (l >= 0 && l > line - COMMENT_LINES) {
                val region = regionAt(rope, highlighter, l)
                if (region != null && region.start <= offset && offset <= region.end + 2 && rope[region.start - 1] == '*') return region
                l--
            }
        }
        var at = offset
        repeat(64) {
            val open = Brackets.enclosing(rope, at, highlighter) ?: return null
            val (_, partner) = Brackets.match(rope, open + 1, highlighter, BRACKET_LIMIT) ?: return null
            if (rope.lineOf(partner) > rope.lineOf(open)) return Fold(open + 1, partner)
            at = open
        }
        return null
    }

    /**
     * Every fold of the text, nested ones too, for Ctrl+Shift+Minus.
     *
     * The brackets are paired in one pass over the text. Asking [regionAt] line by line reads
     * on from every bracket that nothing closes to the end of the text, which took five
     * seconds for 1,500 such lines and a quarter of an hour for 20,000.
     */
    fun all(rope: Rope, highlighter: Highlighter): List<Fold> {
        val lines = rope.lineCount
        val tokens = Tokens()
        // For each line whose fold is one of brackets, where the bracket is that opens it and,
        // once it is found, the one that closes it.
        val openers = IntArray(lines) { -1 }
        val closers = IntArray(lines) { -1 }
        val others = HashMap<Int, Fold>()
        // The brackets that are open, of each kind on its own as [Brackets] counts them: the
        // line of each and where it stands.
        val open = Array(BRACKETS.length / 2) { IntArray(16) }
        val depth = IntArray(open.size)
        for (line in 0 until lines) {
            val content = highlighter.tokens(line, tokens)
            val lineStart = rope.lineStart(line)
            val start = opensAt(rope, highlighter, line, content, tokens)
            if (start >= 0) {
                val brackets = !(start == lineStart + IMPORT.length && content.startsWith(IMPORT)) && rope[start - 1] != '*'
                if (brackets) openers[line] = start - 1 else regionAt(rope, highlighter, line)?.let { others[line] = it }
            }
            var token = 0
            for (column in content.indices) {
                val kind = BRACKETS.indexOf(content[column])
                if (kind < 0) continue
                while (token < tokens.count && tokens.end(token) <= column) token++
                if (token < tokens.count && column >= tokens.start(token)) {
                    val of = tokens.kind(token)
                    if (of == TokenKind.String || of == TokenKind.Comment || of == TokenKind.Template) continue
                }
                val stack = kind / 2
                if (kind % 2 == 0) {
                    if (depth[stack] + 2 > open[stack].size) open[stack] = open[stack].copyOf(open[stack].size * 2)
                    open[stack][depth[stack]++] = line
                    open[stack][depth[stack]++] = lineStart + column
                } else if (depth[stack] > 0) {
                    val opener = open[stack][--depth[stack]]
                    val openedOn = open[stack][--depth[stack]]
                    if (openers[openedOn] == opener) closers[openedOn] = lineStart + column
                }
            }
        }
        val out = ArrayList<Fold>()
        for (line in 0 until lines) {
            val other = others[line]
            if (other != null) out.add(other)
            val closer = closers[line]
            if (closer >= 0 && rope.lineOf(closer) != line) out.add(Fold(openers[line] + 1, closer))
        }
        return out
    }

    // The brackets, each kind's opening one and then its closing one.
    private const val BRACKETS = "()[]{}"

    // Past "/*", and the second "*" of a documentation comment, so that it shows "/**...*/".
    private fun commentOpenerEnd(content: String, at: Int): Int =
        if (at + 2 < content.length && content[at + 2] == '*') at + 3 else at + 2

    private fun commentRegion(rope: Rope, highlighter: Highlighter, line: Int, start: Int): Fold? {
        val state = highlighter.stateAt(line)
        var last = line + 1
        val limit = minOf(rope.lineCount - 1, line + COMMENT_LINES)
        while (last < limit && highlighter.stateAt(last + 1) != state) last++
        val tokens = Tokens()
        val content = highlighter.tokens(last, tokens)
        if (tokens.count == 0 || tokens.kind(0) != TokenKind.Comment) return null
        val end = tokens.end(0)
        if (end < 2 || !content.startsWith("*/", end - 2)) return null
        return Fold(start, rope.lineStart(last) + end - 2)
    }

    private fun inComment(rope: Rope, highlighter: Highlighter, offset: Int): Boolean {
        val line = rope.lineOf(offset)
        val tokens = Tokens()
        highlighter.tokens(line, tokens)
        val column = offset - rope.lineStart(line)
        for (i in 0 until tokens.count) {
            if (column >= tokens.start(i) && column <= tokens.end(i)) return tokens.kind(i) == TokenKind.Comment
        }
        return false
    }

    private fun isImport(rope: Rope, line: Int): Boolean {
        if (line !in 0 until rope.lineCount) return false
        val start = rope.lineStart(line)
        if (rope.lineEnd(line) - start < IMPORT.length) return false
        for (i in IMPORT.indices) if (rope[start + i] != IMPORT[i]) return false
        return true
    }

    private fun isBlank(rope: Rope, line: Int): Boolean {
        for (i in rope.lineStart(line) until rope.lineEnd(line)) if (!rope[i].isWhitespace()) return false
        return true
    }

    // The next import after [line], over blank lines, or -1.
    private fun nextImport(rope: Rope, line: Int): Int {
        var l = line + 1
        while (l < rope.lineCount && isBlank(rope, l)) l++
        return if (l < rope.lineCount && isImport(rope, l)) l else -1
    }

    private fun lastImport(rope: Rope, line: Int): Int {
        var last = line
        while (true) {
            val next = nextImport(rope, last)
            if (next < 0) return last
            last = next
        }
    }
}

/**
 * How the lines of a text fall into the rows the editor shows when [folds] hide some of them:
 * a folded line's row goes on with the line its fold ends on, so the lines in between have no
 * row. Only the outermost folds count; one inside another is hidden with it.
 */
class FoldRows(private val rope: Rope, folds: List<Fold>) {
    /** The outermost folds, in the order of the text. */
    val outer: List<Fold>
    private val startLines: IntArray
    private val endLines: IntArray
    // hidden[i]: how many lines the folds before the i-th hide.
    private val hidden: IntArray

    init {
        val top = ArrayList<Fold>()
        for (f in folds.sortedWith(compareBy({ it.start }, { -it.end }))) {
            val last = top.lastOrNull()
            if (last != null && f.start < last.end) continue
            top.add(f)
        }
        outer = top
        startLines = IntArray(top.size) { rope.lineOf(top[it].start) }
        endLines = IntArray(top.size) { rope.lineOf(top[it].end) }
        hidden = IntArray(top.size + 1)
        for (i in top.indices) hidden[i + 1] = hidden[i] + endLines[i] - startLines[i]
    }

    /** How many rows there are. */
    val count: Int get() = rope.lineCount - hidden[outer.size]

    /** The row that shows [line]; a hidden line is shown in the row of its fold. */
    fun rowOf(line: Int): Int {
        // The folds that start before the line.
        val k = upperBound(startLines, line - 1)
        if (k == 0) return line
        val i = k - 1
        return if (line <= endLines[i]) startLines[i] - hidden[i] else line - hidden[k]
    }

    /** The first line of [row]. */
    fun lineAt(row: Int): Int {
        // The last fold whose row starts at or before [row].
        var lo = 0
        var hi = outer.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (startLines[mid] - hidden[mid] <= row) lo = mid + 1 else hi = mid
        }
        if (lo == 0) return row
        var i = lo - 1
        val start = startLines[i] - hidden[i]
        if (start < row) return row + hidden[i + 1]
        // A row of folds that follow each other begins with the first of them.
        while (i > 0 && startLines[i - 1] - hidden[i - 1] == start) i--
        return startLines[i]
    }

    /**
     * The pieces of text [row] shows, as start and end offsets, with a placeholder between two
     * of them; null when no fold is in the row, which then shows its line as it is.
     */
    fun segments(row: Int): IntArray? {
        val line = lineAt(row)
        var i = upperBound(startLines, line - 1)
        if (i >= outer.size || startLines[i] != line) return null
        var out = IntArray(4)
        var n = 0
        var from = rope.lineStart(line)
        while (i < outer.size && startLines[i] == rope.lineOf(from)) {
            if (n + 2 > out.size) out = out.copyOf(out.size * 2)
            out[n++] = from
            out[n++] = outer[i].start
            from = outer[i].end
            i++
        }
        if (n + 2 > out.size) out = out.copyOf(out.size + 2)
        out[n++] = from
        out[n++] = rope.lineEnd(rope.lineOf(from))
        return out.copyOf(n)
    }

    /** The outermost fold that [offset] lies strictly inside, or null. */
    fun around(offset: Int): Fold? {
        var lo = 0
        var hi = outer.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (outer[mid].start < offset) lo = mid + 1 else hi = mid
        }
        val f = outer.getOrNull(lo - 1) ?: return null
        return if (offset < f.end) f else null
    }

    // The number of entries of the sorted [values] that are at most [value].
    private fun upperBound(values: IntArray, value: Int): Int {
        var lo = 0
        var hi = values.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (values[mid] <= value) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
