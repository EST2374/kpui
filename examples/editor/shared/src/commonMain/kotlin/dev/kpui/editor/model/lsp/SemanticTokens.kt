package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Edit
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokens

/**
 * A language server's colouring of a document (`semanticTokens/full`): what it knows that the
 * editor's own tokenizer cannot see, such as which name is a type, a property or a parameter.
 * It is laid over the tokenizer's tokens line by line ([overlay]); a name the server leaves
 * out keeps the tokenizer's colour.
 *
 * Kept as one int array of (line, start, end, kind) in the order of the text, with the index of
 * each line's first token, so that drawing a line looks its tokens up without allocating.
 * Edits made before the server's next answer move the tokens with the text ([shifted]).
 */
class SemanticTokens private constructor(private val spans: IntArray, val count: Int, known: IntArray? = null) {
    // lineFirst[l] is the index of the first token on line l or after it.
    private val lineFirst: IntArray = known ?: run {
        val lines = if (count == 0) 0 else spans[4 * (count - 1)] + 1
        val first = IntArray(lines + 1)
        var token = 0
        for (line in 0..lines) {
            while (token < count && spans[4 * token] < line) token++
            first[line] = token
        }
        first
    }

    /** The tokens on [line], as `kind@start..end`, for tests. */
    fun describe(line: Int): String {
        if (line < 0 || line + 1 >= lineFirst.size) return "[]"
        return (lineFirst[line] until lineFirst[line + 1]).joinToString(prefix = "[", postfix = "]") {
            "${KINDS[spans[4 * it + 3]]}@${spans[4 * it + 1]}..${spans[4 * it + 2]}"
        }
    }

    /**
     * Writes into [out] the tokens of [base], line [line]'s tokens from the tokenizer, with this
     * colouring laid over them: where the server says what a stretch is, its kind wins.
     */
    fun overlay(line: Int, base: Tokens, out: Tokens) {
        out.clear()
        var span = if (line >= 0 && line + 1 < lineFirst.size) lineFirst[line] else 0
        val spanEnd = if (line >= 0 && line + 1 < lineFirst.size) lineFirst[line + 1] else 0
        for (i in 0 until base.count) {
            val end = base.end(i)
            var at = base.start(i)
            val kind = base.kind(i)
            while (at < end) {
                while (span < spanEnd && spans[4 * span + 2] <= at) span++
                if (span >= spanEnd || spans[4 * span + 1] >= end) {
                    out.add(at, end, kind)
                    at = end
                } else if (spans[4 * span + 1] > at) {
                    out.add(at, spans[4 * span + 1], kind)
                    at = spans[4 * span + 1]
                } else {
                    val to = minOf(end, spans[4 * span + 2])
                    out.add(at, to, KINDS[spans[4 * span + 3]])
                    at = to
                }
            }
        }
    }

    /**
     * These tokens after [edits] (in the offsets of [before], in the order of the text): tokens
     * before an edit stay, those after it move with the text, and those an edit touches are
     * dropped until the server colours them again.
     */
    fun shifted(before: Rope, edits: List<Edit>): SemanticTokens {
        if (edits.size == 1) {
            val e = edits[0]
            val from = before.positionOf(e.start)
            val to = before.positionOf(e.end)
            if (from.line == to.line && '\n' !in e.text) return shiftedOnLine(from.line, from.character, to.character, e.text.length)
        }
        var current = spans
        var size = count
        // Last edit first: the earlier ones are still in the offsets of `before` then.
        for (e in edits.asReversed()) {
            val from = before.positionOf(e.start)
            val to = before.positionOf(e.end)
            val breaks = e.text.count { it == '\n' }
            val lastLength = if (breaks == 0) e.text.length else e.text.length - e.text.lastIndexOf('\n') - 1
            val next = IntArray(4 * size)
            var n = 0
            for (i in 0 until size) {
                val line = current[4 * i]
                val start = current[4 * i + 1]
                val end = current[4 * i + 2]
                var newLine = line
                var newStart = start
                when {
                    line < from.line || line == from.line && end <= from.character -> {}
                    line > to.line -> newLine = line + breaks - (to.line - from.line)
                    line == to.line && start >= to.character -> {
                        newLine = from.line + breaks
                        newStart = (if (breaks == 0) from.character + e.text.length else lastLength) + (start - to.character)
                    }
                    else -> continue
                }
                next[4 * n] = newLine
                next[4 * n + 1] = newStart
                next[4 * n + 2] = newStart + (end - start)
                next[4 * n + 3] = current[4 * i + 3]
                n++
            }
            current = next
            size = n
        }
        return SemanticTokens(current, size)
    }

    // Typing within a line, the common case: only that line's tokens change, the rest of the
    // arrays is copied as blocks, which keeps a keystroke cheap in a file of many tokens.
    private fun shiftedOnLine(line: Int, from: Int, to: Int, inserted: Int): SemanticTokens {
        if (line + 1 >= lineFirst.size) return this
        val first = lineFirst[line]
        val end = lineFirst[line + 1]
        if (first == end) return this
        val next = IntArray(4 * count)
        spans.copyInto(next, 0, 0, 4 * first)
        var n = first
        for (i in first until end) {
            val start = spans[4 * i + 1]
            val stop = spans[4 * i + 2]
            val moved = when {
                stop <= from -> 0
                start >= to -> inserted - (to - from)
                else -> continue
            }
            next[4 * n] = line
            next[4 * n + 1] = start + moved
            next[4 * n + 2] = stop + moved
            next[4 * n + 3] = spans[4 * i + 3]
            n++
        }
        val dropped = end - n
        spans.copyInto(next, 4 * n, 4 * end, 4 * count)
        val firsts = if (dropped == 0) lineFirst else IntArray(lineFirst.size).also {
            lineFirst.copyInto(it, 0, 0, line + 1)
            for (l in line + 1 until lineFirst.size) it[l] = lineFirst[l] - dropped
        }
        return SemanticTokens(next, count - dropped, firsts)
    }

    companion object {
        private val KINDS = TokenKind.entries.toTypedArray()

        /** No colouring. */
        val Empty = SemanticTokens(IntArray(0), 0)

        /**
         * The kind the editor draws a token of the protocol's [type] as, or `null` to keep the
         * tokenizer's: a variable or a namespace looks as the tokenizer shows any name.
         */
        fun kindOf(type: String): TokenKind? = when (type) {
            "class", "interface", "enum", "struct", "type", "typeParameter" -> TokenKind.Type
            "function", "method" -> TokenKind.Function
            "property", "enumMember" -> TokenKind.Property
            "parameter" -> TokenKind.Parameter
            "variable" -> TokenKind.Identifier
            "keyword", "modifier" -> TokenKind.Keyword
            "string", "regexp" -> TokenKind.String
            "number" -> TokenKind.Number
            "comment" -> TokenKind.Comment
            "operator" -> TokenKind.Operator
            "decorator", "annotation" -> TokenKind.Annotation
            else -> null
        }

        /**
         * Reads the protocol's `data`: five numbers per token (line and start relative to the
         * token before, length, type, modifiers), the type an index into [types].
         */
        fun decode(data: List<Any?>, types: List<String>): SemanticTokens {
            val kinds = types.map { kindOf(it) }
            val spans = IntArray(4 * (data.size / 5))
            var n = 0
            // As Longs: a server's numbers may add up past what an Int holds.
            var line = 0L
            var start = 0L
            var i = 0
            while (i + 4 < data.size) {
                val deltaLine = data[i].asInt() ?: 0
                val deltaStart = data[i + 1].asInt() ?: 0
                val length = data[i + 2].asInt() ?: 0
                val type = data[i + 3].asInt() ?: -1
                i += 5
                line += deltaLine
                start = if (deltaLine == 0) start + deltaStart else deltaStart.toLong()
                val kind = kinds.getOrNull(type) ?: continue
                if (length <= 0 || length > MOST_COLUMNS) continue
                // The lines' index is as long as the last token's line number says, and counts on the tokens being in the text's
                // order: a token on line two thousand million took all the memory, one before line 0 ended the editor.
                if (line !in 0 until MOST_LINES || n > 0 && line < spans[4 * (n - 1)] || start !in 0..MOST_COLUMNS) continue
                spans[4 * n] = line.toInt()
                spans[4 * n + 1] = start.toInt()
                spans[4 * n + 2] = start.toInt() + length
                spans[4 * n + 3] = kind.ordinal
                n++
            }
            return SemanticTokens(spans, n)
        }

        /** Past these no token is taken: more lines than a file with a language server has, and a column whose end still is a number. */
        private const val MOST_LINES = 1_000_000L
        private const val MOST_COLUMNS = 1_000_000_000L

        /** The token types the editor asks servers for, in the protocol's names. */
        internal val TYPES = listOf(
            "namespace", "type", "class", "enum", "interface", "struct", "typeParameter", "parameter", "variable",
            "property", "enumMember", "event", "function", "method", "macro", "keyword", "modifier", "comment",
            "string", "number", "regexp", "operator", "decorator",
        )
    }
}
