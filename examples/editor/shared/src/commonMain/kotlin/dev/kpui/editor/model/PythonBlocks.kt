package dev.kpui.editor.model

/** The statements of a Python file, whose blocks are made by how far their lines stand in. */
internal class PythonBlocks(private val rope: Rope) {
    /**
     * One from line [line] up to [lastLine], [indent] far in, whose code ends at [end]. [word] is what it begins with, for
     * `async for` the second one; [opens] says whether a block on lines of its own follows.
     */
    class Statement(val line: Int, val lastLine: Int, val end: Int, val indent: Int, val word: String, val opens: Boolean) {
        /** Whether it goes on with the statement before it, as an `else` does. */
        val isClause: Boolean get() = word in CLAUSES
    }

    /** All of them. */
    val all: List<Statement> = read()

    private fun read(): List<Statement> {
        val out = ArrayList<Statement>()
        val tokens = Tokens()
        var state = 0
        var depth = 0
        var goesOn = false
        var line = -1
        var indent = 0
        var word = ""
        var opens = false
        var end = 0
        for (at in 0 until rope.lineCount) {
            val isNew = state == 0 && depth == 0 && !goesOn
            val text = rope.line(at)
            state = PythonTokenizer.tokenize(text, state, tokens)
            goesOn = text.endsWith('\\')
            var isFirst = isNew
            var hasCode = false
            for (i in 0 until tokens.count) {
                val kind = tokens.kind(i)
                if (kind == TokenKind.Whitespace || kind == TokenKind.Comment) continue
                hasCode = true
                if (isFirst) {
                    line = at
                    indent = tokens.start(i)
                    word = text.substring(tokens.start(i), tokens.end(i))
                    if (word == "async") word = text.substring(tokens.end(i)).trimStart().takeWhile { it.isLetter() }
                    isFirst = false
                }
                if (kind == TokenKind.Punctuation) for (c in tokens.start(i) until tokens.end(i)) {
                    if (text[c] in "([{") depth++ else if (text[c] in ")]}" && depth > 0) depth--
                }
                end = rope.lineStart(at) + tokens.end(i)
                opens = depth == 0 && text[tokens.end(i) - 1] == ':'
            }
            if (line < 0 || isNew && !hasCode) continue
            val statement = Statement(line, at, end, indent, word, opens)
            if (isNew) out += statement else out[out.lastIndex] = statement
        }
        return out
    }

    /** The last statement in the block of the one at [at], or [at] itself. */
    fun lastIn(at: Int): Int {
        var last = at
        while (last + 1 < all.size && all[last + 1].indent > all[at].indent) last++
        return last
    }

    /** The one that begins on [line] or is the last before it, or -1. */
    fun at(line: Int): Int = all.indexOfLast { it.line <= line }

    /** What the statement at [at] is a part of: the one whose block it is in, or -1. */
    fun parent(at: Int): Int {
        var i = at - 1
        while (i >= 0 && all[i].indent >= all[at].indent) i--
        return i
    }

    /** The `if`, the loop or the `try` that the clause at [at] belongs to, or -1. */
    fun owner(at: Int): Int {
        var i = at
        while (i >= 0 && all[i].isClause) {
            val indent = all[i].indent
            do i-- while (i >= 0 && all[i].indent > indent)
            if (i >= 0 && all[i].indent < indent) return -1
        }
        return i
    }

    /**
     * [lines] and as many more as it takes for each statement to be whole: with its block, with what
     * goes on with it, and with its decorators. `null` where there is no code, which a block needs.
     */
    fun whole(lines: IntRange): IntRange? {
        var first = at(lines.first).takeIf { it >= 0 && all[it].lastLine >= lines.first } ?: all.indexOfFirst { it.line in lines }
        var last = at(lines.last)
        if (first < 0 || last < first) return null
        val indent = (first..last).minOf { all[it].indent }
        while (first > 0 && all[first].indent > indent) first--
        if (all[first].isClause) first = owner(first).takeIf { it >= 0 } ?: first
        // A decorator belongs to what comes after it.
        while (first > 0 && all[first - 1].indent == indent && all[first - 1].word.startsWith("@")) first--
        while (last + 1 < all.size && (all[last + 1].indent > indent || all[last + 1].indent == indent && (all[last + 1].isClause || all[last].word.startsWith("@")))) last++
        return minOf(lines.first, all[first].line)..maxOf(lines.last, all[last].lastLine)
    }

    /** What can be taken away around the line [line], the innermost first, at most [levels] blocks out. */
    fun unwrappings(highlighter: Highlighter, line: Int, levels: Int): List<Unwrapping> {
        val out = ArrayList<Unwrapping>()
        var at = at(line)
        if (at >= 0 && !all[at].opens) at = parent(at)
        repeat(levels) {
            if (at < 0) return out
            addWays(highlighter, at, out)
            at = parent(at)
        }
        return out
    }

    private fun addWays(highlighter: Highlighter, at: Int, out: ArrayList<Unwrapping>) {
        val block = all[at]
        val first = owner(at)
        if (first < 0 || all[first].word !in OWNERS) return
        // The `if` and what goes on with it.
        val chain = arrayListOf(first)
        while (true) {
            val next = lastIn(chain.last()) + 1
            if (next >= all.size || all[next].indent != all[first].indent || !all[next].isClause) break
            chain += next
        }
        // One whose block is on its own line, as in `if a: b()`, stays.
        if (chain.any { !all[it].opens || lastIn(it) == it }) return
        val words = chain.map { all[it].word }
        if (at != first) {
            if (block.word == "else") out += Unwrapping("Unwrap else", edits(highlighter, listOf(at), setOf(at)))
            val left = words - block.word + List(words.count { it == block.word } - 1) { block.word }
            val isFine = "try" !in words || ("except" in left || "finally" in left && "else" !in left)
            if (isFine) out += Unwrapping("Remove ${name(block)}", edits(highlighter, listOf(at), emptySet()))
        }
        // What runs when nothing went wrong stays, as the `else` of a loop.
        val kept = chain.filter { it == first || all[it].word == "finally" || all[it].word == "else" && all[first].word != "if" }
        out += Unwrapping("Unwrap ${name(all[first])}", edits(highlighter, chain, kept.toSet()))
    }

    private fun name(header: Statement): String =
        Unwrap.shortened(rope.substring(rope.lineStart(header.line), header.end - 1))

    // Of [blocks], what is in those of [kept] comes as far out as they stand, and the rest goes.
    private fun edits(highlighter: Highlighter, blocks: List<Int>, kept: Set<Int>): List<Edit> {
        val out = ArrayList<Edit>()
        fun cut(from: Int, to: Int) {
            if (from == to) return
            val before = out.lastOrNull()
            if (before?.end == from) out[out.lastIndex] = Edit(before.start, to, "") else out += Edit(from, to, "")
        }
        for (at in blocks) {
            val header = all[at]
            val last = all[lastIn(at)].lastLine
            val end = if (last + 1 < rope.lineCount) rope.lineStart(last + 1) else rope.length
            if (at !in kept) {
                cut(rope.lineStart(header.line), end)
                continue
            }
            val body = header.lastLine + 1
            cut(rope.lineStart(header.line), rope.lineStart(body))
            val less = all[at + 1].indent - header.indent
            for (line in body..last) {
                if (highlighter.startsInside(line)) continue
                val start = rope.lineStart(line)
                cut(start, start + minOf(less, rope.line(line).takeWhile { it == ' ' || it == '\t' }.length))
            }
        }
        return out
    }

    private companion object {
        val CLAUSES = setOf("else", "elif", "except", "finally")
        val OWNERS = setOf("if", "for", "while", "with", "try")
    }
}
