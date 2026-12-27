package dev.kpui.editor.model

/**
 * Reformat Code without a language server (IntelliJ's Ctrl+Alt+L where no server formats): each
 * line is indented by the brackets it is in, as the code style of Kotlin, Java, C# and the
 * like has it, and loses the spaces at its end; blank lines become empty. A line that starts
 * with a closing bracket goes back to its opener's level, a line that goes on with `.`, `?:`,
 * `&&` or `||` gets one level more, and the lines of a block comment line up their `*` under
 * the opener's. Text in strings over several lines is left as it is.
 */
object Reformat {
    /**
     * The edits that reformat lines [fromLine] to [toLine] of [rope]: the ranges to replace and
     * their texts, sorted, for [Document.replaceRanges]. [indentUnit] is one level.
     */
    fun edits(
        rope: Rope,
        highlighter: Highlighter,
        indentUnit: String,
        fromLine: Int = 0,
        toLine: Int = rope.lineCount - 1,
    ): Pair<List<IntRange>, List<String>> {
        val ranges = ArrayList<IntRange>()
        val texts = ArrayList<String>()
        val tokens = Tokens()
        // The level the code inside each open bracket is at.
        var levels = IntArray(16)
        var depth = 0
        // The level of the line a block comment or a string began on, for its other lines.
        var openedAt = 0
        val last = minOf(toLine, rope.lineCount - 1)
        for (line in 0..last) {
            val content = highlighter.tokens(line, tokens)
            val inside = highlighter.startsInside(line)
            val endsInside = line + 1 < rope.lineCount && highlighter.startsInside(line + 1)
            val lead = content.indexOfFirst { it != ' ' && it != '\t' }.let { if (it < 0) content.length else it }
            val top = if (depth == 0) 0 else levels[depth - 1]
            var level = top
            if (!inside && lead < content.length) {
                val first = content[lead]
                if ((first == ')' || first == ']' || first == '}') && isCode(tokens, lead)) {
                    level = maxOf(0, top - 1)
                } else if (first == '.' || content.startsWith("?:", lead) || content.startsWith("&&", lead) || content.startsWith("||", lead)) {
                    level = top + 1
                }
            }
            val wanted: String? = when {
                // In a block comment: its `*` lines one space in from the opener's level.
                inside && lead < content.length && content[lead] == '*' && tokens.kind(0) == TokenKind.Comment -> indent(openedAt, indentUnit) + " " + content.substring(lead).trimEndUnless(endsInside)
                // In a string over several lines, or a comment line without a star: as it is.
                inside -> null
                lead == content.length -> ""
                else -> indent(level, indentUnit) + content.substring(lead).trimEndUnless(endsInside)
            }
            if (!inside && endsInside) openedAt = level
            // The brackets of the line's code, in order.
            for (i in 0 until tokens.count) {
                val kind = tokens.kind(i)
                if (kind == TokenKind.String || kind == TokenKind.Comment || kind == TokenKind.Template) continue
                for (at in tokens.start(i) until tokens.end(i)) {
                    when (content[at]) {
                        '(', '[', '{' -> {
                            if (depth == levels.size) levels = levels.copyOf(depth * 2)
                            levels[depth++] = level + 1
                        }
                        ')', ']', '}' -> if (depth > 0) depth--
                    }
                }
            }
            if (line < fromLine || wanted == null || wanted == content) continue
            val start = rope.lineStart(line)
            ranges += start until start + content.length
            texts += wanted
        }
        return ranges to texts
    }

    private fun indent(level: Int, unit: String): String = if (level <= 0) "" else unit.repeat(minOf(level, DEEPEST))

    // No code is in more brackets than this. A file of brackets that only open, one a line, has
    // every line one level deeper than the one before: twenty thousand such lines were as many
    // million blanks, more than the editor has memory for.
    private const val DEEPEST = 100

    private fun String.trimEndUnless(keep: Boolean): String = if (keep) this else trimEnd(' ', '\t')

    private fun isCode(tokens: Tokens, at: Int): Boolean {
        for (i in 0 until tokens.count) {
            if (at >= tokens.start(i) && at < tokens.end(i)) {
                val kind = tokens.kind(i)
                return kind != TokenKind.String && kind != TokenKind.Comment && kind != TokenKind.Template
            }
        }
        return true
    }
}
