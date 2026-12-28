package dev.kpui.editor.model

/**
 * What a declaration says about itself, read from its file without a language server: the
 * line it is declared on (and the following ones while its parentheses are open), and the
 * comment directly above it. For IntelliJ's Quick Documentation (Ctrl+Q) where no server
 * runs. It reads lines, not a syntax tree: KDoc and `/* */` comments, `//` and C#'s `///`
 * lines with their XML tags taken out, annotations between the comment and the declaration.
 * In Python, `#` lines and the string that a function or class begins with.
 */
object QuickDoc {
    /** The declaration whose name starts at [offset] in [rope], [isPython] or not: its signature, then its comment after an empty line. */
    fun of(rope: Rope, offset: Int, isPython: Boolean = false): String {
        val line = rope.lineOf(offset.coerceIn(0, rope.length))
        var signature = signature(rope, line)
        var comment = comment(rope, line, if (isPython) "#" else "//")
        if (isPython && PYTHON_BLOCK.containsMatchIn(signature)) {
            signature = PYTHON_END.replace(signature, "")
            comment = pythonDoc(rope, line) ?: comment
        }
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

    // The string that the body of the declaration on [line] begins with, or `null`.
    private fun pythonDoc(rope: Rope, line: Int): List<String>? {
        var at = line
        var open = 0
        while (at < rope.lineCount) {
            for (c in rope.line(at)) if (c == '(') open++ else if (c == ')') open--
            if (open <= 0) break
            at++
        }
        // What stands behind the colon already is all there is.
        if (at + 1 >= rope.lineCount || !PYTHON_END.containsMatchIn(rope.line(at))) return null
        at++
        val first = rope.line(at).trim().trimStart('r', 'R', 'u', 'U')
        val quotes = listOf("\"\"\"", "'''").firstOrNull { first.startsWith(it) } ?: return null
        val lines = ArrayList<String>()
        var text = first.removePrefix(quotes)
        while (quotes !in text && lines.size < MAX_COMMENT_LINES && at + 1 < rope.lineCount) {
            lines += text.trim()
            text = rope.line(++at)
        }
        lines += text.substringBefore(quotes).trim()
        while (lines.isNotEmpty() && lines.first().isEmpty()) lines.removeAt(0)
        while (lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.lastIndex)
        return lines.ifEmpty { null }
    }

    private fun comment(rope: Rope, line: Int, mark: String): List<String> {
        var at = line - 1
        // Annotations and attributes stand between a comment and its declaration.
        while (at >= 0 && rope.line(at).trim().let { it.startsWith("@") || (it.startsWith("[") || it.startsWith("#[")) && it.endsWith("]") }) at--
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
            last.startsWith(mark) -> {
                var start = at
                while (start > 0 && rope.line(start - 1).trim().startsWith(mark) && at - start < MAX_COMMENT_LINES) start--
                for (k in start..at) {
                    val text = rope.line(k).trim().removePrefix("///").removePrefix(mark).removePrefix(" ")
                    lines += XML_TAG.replace(text, "").trimEnd()
                }
            }
        }
        while (lines.isNotEmpty() && lines.first().isBlank()) lines.removeAt(0)
        while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeAt(lines.lastIndex)
        return lines
    }

    // The tags of C#'s comments, and not the `<T>` that others write there.
    private val XML_TAG = Regex("</?(summary|remarks|param|paramref|typeparam|typeparamref|returns|value|exception|example|see|seealso|inheritdoc|include|c|code|para|list|item|term|description|permission)\\b[^>]*>")
    private val PYTHON_BLOCK = Regex("^(async +def|def|class)\\b")
    private val PYTHON_END = Regex(":\\s*(#.*)?$")
    private const val MAX_SIGNATURE_LINES = 8
    private const val MAX_SIGNATURE = 320
    private const val MAX_COMMENT_LINES = 60
}
