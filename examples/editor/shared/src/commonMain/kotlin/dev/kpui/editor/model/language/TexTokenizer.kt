package dev.kpui.editor.model.language

import dev.kpui.editor.model.Scan
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens

/**
 * Splits a line of LaTeX or TeX into [Tokens]: commands, formulas between `$` and text. Parts,
 * chapters and sections fold as headings do. A state is what the line ends in: a formula, or
 * an environment whose text is taken as it is.
 */
object TexTokenizer : Tokenizer {
    private const val IN_FORMULA = 1
    private const val IN_LISTING = 2

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = 0
        if (state == IN_LISTING) {
            val end = LISTINGS.firstNotNullOfOrNull { name -> line.indexOf("\\end{$name}").takeIf { it >= 0 } } ?: -1
            out.add(0, if (end < 0) n else end, TokenKind.String)
            if (end < 0) return IN_LISTING
            i = end
        }
        // `$$` opens a formula over several lines, `$` one that ends with the line at the latest.
        var isLong = state == IN_FORMULA
        var inFormula = isLong
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '%' -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                c == '\\' && i + 1 < n && line[i + 1].isLetter() -> {
                    i++
                    while (i < n && (line[i].isLetter() || line[i] == '@')) i++
                    if (i < n && line[i] == '*') i++
                    val name = line.subSequence(start + 1, i).toString()
                    out.add(start, i, if (name in KEYWORDS || LEVELS.any { name.removeSuffix("*") == it }) TokenKind.Keyword else TokenKind.Function)
                    // The name of an environment, a label or a file.
                    if (name in NAMING && i < n && line[i] == '{') {
                        val end = line.indexOf('}', i)
                        if (end > 0) {
                            out.add(i, i + 1, TokenKind.Punctuation)
                            out.add(i + 1, end, TokenKind.Type)
                            out.add(end, end + 1, TokenKind.Punctuation)
                            val environment = line.subSequence(i + 1, end).toString()
                            i = end + 1
                            if (name == "begin" && environment in LISTINGS) {
                                out.add(i, n, TokenKind.String)
                                return IN_LISTING
                            }
                        }
                    }
                }
                c == '\\' -> {
                    i = minOf(n, i + 2)
                    // `\[` and `\(` hold a formula, too.
                    val sign = if (i - start == 2) line[start + 1] else ' '
                    if (sign == '[' || sign == '(') {
                        inFormula = true
                        isLong = sign == '['
                    } else if (sign == ']' || sign == ')') {
                        inFormula = false
                        isLong = false
                    }
                    out.add(start, i, TokenKind.Template)
                }
                c == '$' -> {
                    i++
                    val isDouble = i < n && line[i] == '$'
                    if (isDouble) i++
                    out.add(start, i, TokenKind.Template)
                    inFormula = !inFormula
                    isLong = inFormula && isDouble
                }
                c in "{}[]" -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                }
                inFormula && Scan.isNumber(line, i) -> {
                    i = Scan.number(line, i)
                    out.add(start, i, TokenKind.Number)
                }
                inFormula && Scan.isWordStart(c) && c != '_' -> {
                    while (i < n && line[i].isLetter()) i++
                    out.add(start, i, TokenKind.Property)
                }
                inFormula || c in "&~^_#" -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                }
                else -> {
                    while (i < n && line[i] !in ENDS) i++
                    out.add(start, i, TokenKind.Identifier)
                }
            }
        }
        return if (isLong) IN_FORMULA else 0
    }

    private const val ENDS = " \t%\\\${}[]&~^_#"

    private val LISTINGS = listOf("verbatim", "lstlisting", "minted", "Verbatim", "comment")

    private val NAMING = hashSetOf("begin", "end", "label", "ref", "eqref", "cref", "autoref", "pageref", "cite", "citep", "citet", "input", "include", "documentclass", "usepackage", "bibliography")

    private val LEVELS = listOf("part", "chapter", "section", "subsection", "subsubsection", "paragraph", "subparagraph")

    private val KEYWORDS = hashSetOf("begin", "end", "documentclass", "usepackage", "newcommand", "renewcommand", "newenvironment", "def", "input", "include", "bibliography", "title", "author", "date", "maketitle")

    override fun isInside(state: Int): Boolean = state == IN_LISTING

    override val hasSections: Boolean get() = true

    override fun headingLevel(line: CharSequence): Int {
        val at = Scan.blanks(line, 0)
        if (at >= line.length || line[at] != '\\') return 0
        var end = at + 1
        while (end < line.length && line[end].isLetter()) end++
        if (end >= line.length || line[end] != '{' && line[end] != '*' && line[end] != '[') return 0
        return LEVELS.indexOf(line.subSequence(at + 1, end).toString()) + 1
    }

    override val lineComment: String get() = "%"

    override val isIndentedByBrackets: Boolean get() = false

    override val completes: Boolean get() = false

    override fun opensBlock(before: CharSequence): Boolean {
        val text = before.toString().trim()
        return text.startsWith("\\begin{") && "\\end{" !in text && !text.startsWith("\\begin{document}")
    }

    override fun closesBlock(after: CharSequence): Boolean = after.startsWith("\\end{")
}
