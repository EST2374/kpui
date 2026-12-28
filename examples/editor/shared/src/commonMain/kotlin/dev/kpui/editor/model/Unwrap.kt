package dev.kpui.editor.model

/** One way to take away what surrounds some code: its [name] in the list, and the [edits] that do it, in the order of the text. */
class Unwrapping(val name: String, val edits: List<Edit>)

/**
 * Unwrap/Remove (Ctrl+Shift+Delete): takes an `if`, a loop, a `try` or another block away from
 * around the code it holds, or an `else`, `catch` or `finally` with what is in it. The other way round
 * of [SurroundWith].
 */
object Unwrap {
    // How many blocks around the caret are offered.
    private const val LEVELS = 8
    private const val LONGEST_NAME = 48
    private const val LONGEST_COMMENT = 4000
    private const val LONGEST_LINE = 5000

    private val WITH_CONDITION = setOf("if", "for", "while", "foreach", "synchronized", "using", "lock", "fixed", "with")
    private val WITHOUT = setOf("do", "try", "unsafe", "checked", "unchecked")
    private val FOLLOWING = setOf("else", "catch", "finally")

    // What a name with a block behind it is in Kotlin where it is no call.
    private val KOTLIN_WORDS = setOf("init", "get", "set", "object", "constructor", "when", "return", "throw", "else", "class", "interface", "fun")

    /** Whether the language that [tokenizer] reads is known here. */
    fun knows(tokenizer: Tokenizer): Boolean = when (tokenizer) {
        KotlinTokenizer, JavaTokenizer, CSharpTokenizer, CTokenizer, RustTokenizer, GoTokenizer, PythonTokenizer, is ScriptTokenizer -> true
        else -> false
    }

    /** What can be taken away around [offset] of the text that [highlighter] reads, the innermost first. */
    fun at(highlighter: Highlighter, offset: Int): List<Unwrapping> {
        val rope = highlighter.rope
        if (highlighter.languageAt(0) == PythonTokenizer) return PythonBlocks(rope).unwrappings(highlighter, rope.lineOf(offset), LEVELS)
        val reader = Reader(rope, highlighter)
        val out = ArrayList<Unwrapping>()
        var place = offset
        // On the line that opens a block, the caret means this one.
        val line = rope.lineOf(offset)
        // A file made for a browser has all of its blocks on one line, and each is looked for along it.
        if (rope.lineEnd(line) - rope.lineStart(line) > LONGEST_LINE) return out
        val opening = reader.lastOpening(line)
        if (opening >= offset) place = opening + 1
        repeat(LEVELS) {
            var open = Brackets.enclosing(rope, place, highlighter) ?: return out
            while (rope[open] != '{') open = Brackets.enclosing(rope, open, highlighter) ?: return out
            reader.blockAt(open)?.let { reader.addWays(it, out) }
            place = open
        }
        return out
    }

    /** What [header] says, on one line and not too long for a list. */
    internal fun shortened(header: String): String {
        val text = header.trim().replace(SPACES, " ")
        return if (text.length > LONGEST_NAME) text.take(LONGEST_NAME - 1) + "…" else text
    }

    // A block from its `{` to its `}`; [word] is the keyword before it or null, and [start] where that begins.
    private class Block(val word: String?, val start: Int, val open: Int, val close: Int, val name: String)

    private class Reader(val rope: Rope, val highlighter: Highlighter) {
        val isKotlin = highlighter.languageAt(0) == KotlinTokenizer
        val tokens = Tokens()

        // Where a condition has no parentheses around it.
        val headers = highlighter.languageAt(0).let { if (it == RustTokenizer || it == GoTokenizer) BlockHeaders(rope, it) else null }

        // The last `{` on [line] whose block goes on past it, or -1.
        fun lastOpening(line: Int): Int {
            val text = highlighter.tokens(line, tokens)
            for (i in text.length - 1 downTo 0) {
                if (text[i] != '{') continue
                val (at, partner) = Brackets.match(rope, rope.lineStart(line) + i + 1, highlighter) ?: continue
                if (at == rope.lineStart(line) + i && rope.lineOf(partner) > line) return at
            }
            return -1
        }

        private fun spaceBefore(offset: Int): Int {
            var at = offset
            while (at > 0 && rope[at - 1].isWhitespace()) at--
            return at
        }

        private fun spaceBehind(offset: Int): Int {
            var at = offset
            while (at < rope.length && rope[at].isWhitespace()) at++
            return at
        }

        // Past the comments too.
        private fun codeBehind(offset: Int): Int {
            var at = spaceBehind(offset)
            while (at + 1 < rope.length && rope[at] == '/') {
                at = when (rope[at + 1]) {
                    '/' -> spaceBehind(rope.lineEnd(rope.lineOf(at)))
                    '*' -> {
                        val rest = rope.substring(at + 2, minOf(rope.length, at + LONGEST_COMMENT)).indexOf("*/")
                        if (rest < 0) return at else spaceBehind(at + 4 + rest)
                    }
                    else -> return at
                }
            }
            return at
        }

        private fun wordBefore(offset: Int): Int {
            var at = offset
            while (at > 0 && isPart(rope[at - 1])) at--
            return at
        }

        private fun wordAt(offset: Int): String {
            var end = offset
            while (end < rope.length && isPart(rope[end])) end++
            return rope.substring(offset, end)
        }

        private fun isPart(c: Char) = c.isLetterOrDigit() || c == '_'

        private fun name(start: Int, open: Int): String = shortened(rope.substring(start, open)).ifEmpty { "{ }" }

        // One of a list of values goes on with a comma.
        private fun isValue(close: Int): Boolean = spaceBehind(close + 1).let { it < rope.length && rope[it] == ',' }

        // The block that opens at [open]; null where it is none that can go, as a function's or a class's.
        fun blockAt(open: Int): Block? {
            val (_, close) = Brackets.match(rope, open + 1, highlighter)?.takeIf { it.first == open } ?: return null
            val end = spaceBefore(open)
            if (end == 0) return null
            fun block(word: String?, start: Int) = Block(word, start, open, close, name(start, open))
            if (headers != null) {
                val (word, start) = headers.before(open) ?: return null
                return if (word.isNotEmpty()) block(word, start) else if (startsLine(open) && !isValue(close)) block(null, open) else null
            }
            if (rope[end - 1] == ')') {
                val paren = Brackets.match(rope, end, highlighter)?.takeIf { it.first == end - 1 }?.second ?: return null
                val wordEnd = spaceBefore(paren)
                val start = wordBefore(wordEnd)
                val word = rope.substring(start, wordEnd)
                if (word == "catch") return block(word, start)
                if (word !in WITH_CONDITION) return if (isKotlin && rope.lineOf(end) == rope.lineOf(open)) call(start, open, close) else null
                val before = spaceBefore(start)
                if (word == "if" && before < start && wordAt(wordBefore(before)) == "else") return block("else if", wordBefore(before))
                return block(word, start)
            }
            val start = wordBefore(end)
            val word = rope.substring(start, end)
            if (word in WITHOUT || word in FOLLOWING && word != "catch") return block(word, start)
            // A block of its own. In Kotlin it is what a function without a body gets, and in others an
            // object may look the same behind anything but these.
            if (!isKotlin && word.isEmpty() && rope[end - 1] in "{};" && startsLine(open)) return if (isValue(close)) null else block(null, open)
            return if (isKotlin && word.isNotEmpty() && rope.lineOf(end) == rope.lineOf(open)) call(start, open, close) else null
        }

        // Kotlin's `run { }` or `items.use(it) { }` on a line of its own, without parameters: they would be missed.
        private fun call(nameStart: Int, open: Int, close: Int): Block? {
            var start = nameStart
            while (start > 1 && rope[start - 1] == '.' && isPart(rope[start - 2])) start = wordBefore(start - 1)
            if (!startsLine(start) || rope.substring(nameStart, open).takeWhile { isPart(it) }.let { it.isEmpty() || it in KOTLIN_WORDS }) return null
            if ("->" in rope.substring(open, rope.lineEnd(rope.lineOf(open)))) return null
            return Block("", start, open, close, name(start, open))
        }

        private fun startsLine(offset: Int): Boolean = rope.substring(rope.lineStart(rope.lineOf(offset)), offset).isBlank()

        // The block behind [block] that belongs to it: an `else` of an `if`.
        private fun next(block: Block): Block? {
            val at = spaceBehind(block.close + 1)
            val word = wordAt(at)
            if (word !in FOLLOWING || (word == "else") == (block.word == "try" || block.word == "catch")) return null
            // Its brace comes after the word, and what is in parentheses there.
            if (headers != null) return headers.braceOf(at).let { if (it < 0) null else blockAt(it) }
            var open = spaceBehind(at + word.length)
            if (word == "else" && wordAt(open) == "if") open = spaceBehind(open + 2)
            if (open < rope.length && rope[open] == '(') open = spaceBehind((Brackets.match(rope, open + 1, highlighter)?.second ?: return null) + 1)
            return if (open < rope.length && rope[open] == '{') blockAt(open) else null
        }

        // The block that [block], an `else` or the like, comes after.
        private fun previous(block: Block): Block? {
            val end = spaceBefore(block.start)
            if (end == 0 || rope[end - 1] != '}') return null
            return Brackets.match(rope, end, highlighter)?.takeIf { it.first == end - 1 }?.let { blockAt(it.second) }
        }

        fun addWays(block: Block, out: ArrayList<Unwrapping>) {
            var first = block
            while (first.word == "else if" || first.word in FOLLOWING) first = previous(first) ?: return
            if (first !== block) {
                // The next one up is the block this one follows on: its way is offered from here too.
                val after = previous(block)!!.close + 1
                if (block.word == "else") out += Unwrapping("Unwrap else", keep(after, listOf(block), block.close + 1, isFirst = false))
                if (block.word != "finally" && block.word != "catch" || first.let { next(it) }?.let { next(it) } != null) {
                    out += Unwrapping("Remove ${block.name}", listOf(Edit(after, block.close + 1, "")))
                }
            }
            // A value that is made of one cannot do without it.
            if (!startsLine(first.start)) return
            val rest = generateSequence(next(first)) { next(it) }.toList()
            val last = rest.lastOrNull() ?: first
            val kept = listOf(first) + rest.filter { it.word == "finally" }
            var end = last.close + 1
            // An `else` without braces or behind a comment is a part of it that is not read here.
            val behind = wordAt(codeBehind(end))
            if (first.word == "if" && behind == "else" || first.word == "try" && (behind == "catch" || behind == "finally")) return
            if (first.word == "do") {
                val at = spaceBehind(end)
                if (wordAt(at) != "while") return
                val paren = spaceBehind(at + 5)
                if (paren >= rope.length || rope[paren] != '(') return
                end = (Brackets.match(rope, paren + 1, highlighter)?.second ?: return) + 1
                if (end < rope.length && rope[end] == ';') end++
            }
            out += Unwrapping("Unwrap ${first.name}", keep(first.start, kept, end, isFirst = true))
        }

        // Leaves of what is from [from] to [to] only what is in [blocks], one after the other, as
        // far in as the whole stood.
        private fun keep(from: Int, blocks: List<Block>, to: Int, isFirst: Boolean): List<Edit> {
            val br = Generate.lineBreakOf(rope)
            val indent = rope.line(rope.lineOf(if (isFirst) from else spaceBefore(from))).takeWhile { it == ' ' || it == '\t' }
            val edits = ArrayList<Edit>()
            var at = from
            var isEmpty = true
            for (block in blocks) {
                val start = spaceBehind(block.open + 1)
                val end = spaceBefore(block.close)
                if (start >= end) continue
                edits += Edit(at, start, if (isEmpty && isFirst) "" else br + indent)
                // As much less far in as the first of the lines behind the brace's.
                val first = rope.lineOf(start)
                val reference = if (first > rope.lineOf(block.open)) first else first + 1
                val less = if (reference <= rope.lineOf(end)) rope.line(reference).takeWhile { it == ' ' || it == '\t' }.length - indent.length else 0
                for (line in first + 1..rope.lineOf(end)) {
                    val text = highlighter.tokens(line, tokens)
                    if (highlighter.startsInside(line) && tokens.count > 0 && (tokens.kind(0) == TokenKind.String || tokens.kind(0) == TokenKind.Template)) continue
                    val cut = minOf(less, text.takeWhile { it == ' ' || it == '\t' }.length)
                    if (cut > 0) edits += Edit(rope.lineStart(line), rope.lineStart(line) + cut, "")
                }
                at = end
                isEmpty = false
            }
            if (!isEmpty || !isFirst) {
                edits += Edit(at, to, "")
                return edits
            }
            // Nothing is left: its lines go too, where nothing else is on them.
            val line = rope.lineOf(to)
            val isAlone = rope.substring(to, rope.lineEnd(line)).isBlank()
            return listOf(if (isAlone && line + 1 < rope.lineCount) Edit(rope.lineStart(rope.lineOf(from)), rope.lineStart(line + 1), "") else Edit(from, to, ""))
        }
    }

    private val SPACES = Regex("\\s+")
}
