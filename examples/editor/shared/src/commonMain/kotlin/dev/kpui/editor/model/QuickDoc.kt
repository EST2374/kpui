package dev.kpui.editor.model

/**
 * What a declaration says about itself, read from its file without a language server: the
 * line it is declared on (and the following ones while its parentheses are open), and the
 * comment directly above it. For IntelliJ's Quick Documentation (Ctrl+Q) where no server
 * runs. It reads lines, not a syntax tree: KDoc and `/* */` comments, `//` and C#'s `///`
 * lines with their XML tags taken out, annotations between the comment and the declaration.
 */
object QuickDoc {
    /** The declaration whose name starts at [offset] in [rope]: its signature, then its comment after an empty line. */
    fun of(rope: Rope, offset: Int): String {
        val line = rope.lineOf(offset.coerceIn(0, rope.length))
        val signature = signature(rope, line)
        val comment = comment(rope, line)
        return if (comment.isEmpty()) signature else signature + "\n\n" + comment.joinToString("\n")
    }

    private fun signature(rope: Rope, line: Int): String {
        val out = StringBuilder()
        var open = 0
        var at = line
        while (at < rope.lineCount && at < line + MAX_SIGNATURE_LINES) {
            val text = rope.line(at).trim()
            if (out.isNotEmpty() && text.isNotEmpty()) out.append(' ')
            out.append(text)
            for (c in text) if (c == '(') open++ else if (c == ')') open--
            at++
            if (open <= 0) break
        }
        var text = out.toString()
        // The body is not part of what it is, an empty one included.
        if (text.endsWith("}") && text.dropLast(1).trimEnd().endsWith("{")) text = text.dropLast(1).trimEnd()
        if (text.endsWith("{")) text = text.dropLast(1).trimEnd()
        return if (text.length > MAX_SIGNATURE) text.take(MAX_SIGNATURE - 1) + "…" else text
    }

    private fun comment(rope: Rope, line: Int): List<String> {
        var at = line - 1
        // Annotations and attributes stand between a comment and its declaration.
        while (at >= 0 && rope.line(at).trim().let { it.startsWith("@") || it.startsWith("[") && it.endsWith("]") }) at--
        if (at < 0) return emptyList()
        val last = rope.line(at).trim()
        val lines = ArrayList<String>()
        when {
            last.endsWith("*/") -> {
                var start = at
                while (start > 0 && !rope.line(start).trim().startsWith("/*") && at - start < MAX_COMMENT_LINES) start--
                if (!rope.line(start).trim().startsWith("/*")) return emptyList()
                for (k in start..at) {
                    var text = rope.line(k).trim()
                    if (k == start) text = text.removePrefix("/**").removePrefix("/*")
                    if (k == at) text = text.removeSuffix("*/")
                    text = text.trim()
                    if (k != start || !text.startsWith("*")) text = text.removePrefix("*")
                    lines += text.removePrefix(" ").trimEnd()
                }
            }
            last.startsWith("//") -> {
                var start = at
                while (start > 0 && rope.line(start - 1).trim().startsWith("//") && at - start < MAX_COMMENT_LINES) start--
                for (k in start..at) {
                    val text = rope.line(k).trim().removePrefix("///").removePrefix("//").removePrefix(" ")
                    lines += XML_TAG.replace(text, "").trimEnd()
                }
            }
        }
        while (lines.isNotEmpty() && lines.first().isBlank()) lines.removeAt(0)
        while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeAt(lines.lastIndex)
        return lines
    }

    private val XML_TAG = Regex("</?[A-Za-z][^>]*>")
    private const val MAX_SIGNATURE_LINES = 8
    private const val MAX_SIGNATURE = 320
    private const val MAX_COMMENT_LINES = 60
}
