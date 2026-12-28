package dev.kpui.editor.model.language

import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens

/** Splits a line of a patch into [Tokens]: a line is new, gone or as it was, or says where the next ones belong. */
object DiffTokenizer : Tokenizer {
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val kind = when {
            line.startsWith("+++ ") || line.startsWith("--- ") || line.startsWith("*** ") || line.startsWith("diff ") || line.startsWith("Index: ") -> TokenKind.Type
            line.startsWith("@@") -> {
                val end = line.indexOf("@@", 2)
                val hunk = if (end < 0) line.length else end + 2
                out.add(0, hunk, TokenKind.Annotation)
                out.add(hunk, line.length, TokenKind.Function)
                return 0
            }
            line.startsWith("+") || line.startsWith(">") -> TokenKind.Keyword
            line.startsWith("-") || line.startsWith("<") -> TokenKind.Template
            HEADS.any { line.startsWith(it) } -> TokenKind.Comment
            else -> TokenKind.Identifier
        }
        out.add(0, line.length, kind)
        return 0
    }

    private val HEADS = listOf("index ", "new file ", "deleted file ", "old mode ", "new mode ", "similarity ", "rename ", "copy ", "Binary files ", "\\ ")

    override val readsLinesAlone: Boolean get() = true

    override val isIndentedByBrackets: Boolean get() = false

    override val completes: Boolean get() = false
}
