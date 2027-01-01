package dev.kpui.editor.model.language

import dev.kpui.editor.model.MarkupTokenizer
import dev.kpui.editor.model.Scan
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens

/** A file of PHP: a page, with code between `<?php` or `<?=` and `?>`. The code itself is read by its [Languages.Php]. */
object PhpTokenizer : Tokenizer {
    private const val CODE = 1
    private const val OPEN = "<?"
    private const val CLOSE = "?>"
    private val code get() = Languages.of(Languages.Php)
    private val page get() = MarkupTokenizer.Html

    // Besides the bit that says which of the two it is, a state is that language's own.
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        var i = 0
        var now = state
        while (true) {
            if (now and CODE != 0) {
                val end = code.read(line, i, now shr 1, out, CLOSE)
                if (end < 0) return (end.inv() shl 1) or CODE
                out.add(end, end + CLOSE.length, TokenKind.Annotation)
                i = end + CLOSE.length
                now = 0
            } else {
                var open = line.indexOf(OPEN, i)
                while (open >= 0 && !isCode(line, open)) open = line.indexOf(OPEN, open + 1)
                if (open < 0 && i == 0) return page.tokenize(line, now shr 1, out) shl 1
                val part = Tokens()
                val left = page.tokenize(line.subSequence(i, if (open < 0) line.length else open), now shr 1, part)
                Scan.copy(part, i, out)
                if (open < 0) return left shl 1
                i = if (line.startsWith("<?=", open)) open + 3 else Scan.word(line, open + OPEN.length)
                out.add(open, i, TokenKind.Annotation)
                now = CODE
            }
        }
    }

    // `<?xml` begins a page of another kind.
    private fun isCode(line: CharSequence, at: Int): Boolean =
        line.startsWith("<?=", at) || line.startsWith("<?php", at, ignoreCase = true) || at + 2 >= line.length || Scan.isBlank(line[at + 2])

    /** A file of PHP begins as a page. */
    override fun languageAt(state: Int): Tokenizer = if (state and CODE != 0) code else page.languageAt(state shr 1).let { if (it === page) this else it }

    override fun isInside(state: Int): Boolean = if (state and CODE != 0) code.isInside(state shr 1) else page.isInside(state shr 1)

    override val keywords: Set<String> get() = code.keywords

    override val lineComment: String? get() = code.lineComment

    override val blockComment: Pair<String, String>? get() = code.blockComment
}
