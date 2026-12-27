package dev.kpui.editor.model.debug

import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.Outline
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.SymbolKind
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens

/** What is written behind the lines of a function while the program is held in it, as IntelliJ does. */
object InlineValues {
    /**
     * For the lines [from] to [to] of [rope] what the variables they name are now, by [values]:
     * `total = 3   i = 1`. A name behind a dot is another thing's, and is left out.
     */
    fun beside(rope: Rope, lines: Highlighter, from: Int, to: Int, values: Map<String, String>): Map<Int, String> {
        val out = HashMap<Int, String>()
        if (values.isEmpty()) return out
        val tokens = Tokens()
        for (line in maxOf(from, to - MOST_LINES, 0)..minOf(to, rope.lineCount - 1)) {
            val text = lines.tokens(line, tokens)
            val named = LinkedHashSet<String>()
            for (i in 0 until tokens.count) {
                if (tokens.kind(i) !in NAMES) continue
                val start = tokens.start(i)
                if (start > 0 && text[start - 1] == '.' || text.getOrNull(tokens.end(i)) == '(') continue
                val name = text.substring(start, tokens.end(i))
                if (name in values) named += name
            }
            if (named.isNotEmpty()) out[line] = named.joinToString("   ") { "$it = ${shortened(values.getValue(it))}" }
        }
        return out
    }

    /**
     * Where the code that is held at [line], in a function called [function], begins: at its head,
     * or, for code outside of functions, where the function above it ends.
     */
    fun firstLine(rope: Rope, tokenizer: Tokenizer, function: String, line: Int): Int {
        // `Item.total` in Python, `shop::total(int)` in C++.
        val name = function.substringBefore('(').substringAfterLast(':').substringAfterLast('.')
        val head = Outline.of(rope, tokenizer).filter { it.name == name && it.kind == SymbolKind.Function }.map { rope.lineOf(it.offset) }.lastOrNull { it <= line }
        if (head != null) return head
        var first = line
        var indent = Int.MAX_VALUE
        while (first > 0) {
            val text = rope.line(first)
            if (text.isNotBlank()) {
                val here = text.indexOfFirst { !it.isWhitespace() }
                if (here > indent) return first + 1
                indent = here
            }
            first--
        }
        return 0
    }

    private fun shortened(text: String) = if (text.length <= LONGEST) text else text.substring(0, LONGEST) + "…"

    private val NAMES = setOf(TokenKind.Identifier, TokenKind.Parameter, TokenKind.Property)
    private const val MOST_LINES = 500
    private const val LONGEST = 60
}
