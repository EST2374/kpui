package dev.kpui.editor.model.language

import dev.kpui.editor.model.Scan
import dev.kpui.editor.model.ShellTokenizer
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens

/**
 * Splits a line of a Makefile into [Tokens]: what is built and what it takes, variables, and
 * behind a tab the commands, which are a shell's. A state says whether the line above ended in
 * a backslash and so goes on: in a command, or in a value.
 */
object MakeTokenizer : Tokenizer {
    private const val IN_COMMAND = 1
    private const val IN_VALUE = 2
    private const val IN_COMMENT = 3
    private const val PLACE = 3
    private const val SHELL_AT = 2

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        val goesOn = n > 0 && line[n - 1] == '\\'
        val place = state and PLACE
        if (place == IN_COMMENT) {
            out.add(0, n, TokenKind.Comment)
            return if (goesOn) IN_COMMENT else 0
        }
        if (place == IN_COMMAND || place == 0 && n > 0 && line[0] == '\t') {
            val blanks = Scan.blanks(line, 0)
            var from = blanks
            // `@` says nothing, `-` minds no failure.
            if (place == 0) while (from < n && line[from] in "@-+") from++
            val inner = Tokens()
            val left = ShellTokenizer.Posix.tokenize(line.subSequence(from, n), state shr SHELL_AT, inner)
            out.add(0, blanks, TokenKind.Whitespace)
            out.add(blanks, from, TokenKind.Annotation)
            Scan.copy(inner, from, out)
            return if (goesOn) (left shl SHELL_AT) or IN_COMMAND else 0
        }
        var i = 0
        var isFirst = place == 0
        // The place of the first `:` or `=` outside of brackets: what is in front of it is named by the line.
        val sign = if (place == 0) sign(line) else -1
        val isRule = sign >= 0 && line[sign] == ':' && !(sign + 1 < n && line[sign + 1] in ":=")
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '#' -> {
                    out.add(i, n, TokenKind.Comment)
                    return if (goesOn) IN_COMMENT else 0
                }
                c == '$' && i + 1 < n -> {
                    i = variableEnd(line, i)
                    out.add(start, i, TokenKind.Template)
                }
                c == '"' || c == '\'' -> {
                    val end = Scan.closes(line, i + 1, c)
                    i = if (end < 0) i + 1 else end + 1
                    out.add(start, i, if (end < 0) TokenKind.Operator else TokenKind.String)
                }
                i in 0 until sign && isPart(c) -> {
                    while (i < sign && isPart(line[i])) i++
                    val word = line.subSequence(start, i).toString()
                    val kind = if (isFirst && word in KEYWORDS) TokenKind.Keyword else if (word.startsWith(".") && isRule) TokenKind.Annotation else if (isRule) TokenKind.Function else TokenKind.Property
                    out.add(start, i, kind)
                }
                isPart(c) -> {
                    while (i < n && isPart(line[i])) i++
                    val isKeyword = isFirst && line.subSequence(start, i).toString() in KEYWORDS
                    out.add(start, i, if (isKeyword) TokenKind.Keyword else TokenKind.Identifier)
                }
                else -> {
                    i++
                    out.add(start, i, if (c in "(),{};") TokenKind.Punctuation else TokenKind.Operator)
                }
            }
            if (!Scan.isBlank(c)) isFirst = false
        }
        return if (goesOn) IN_VALUE else 0
    }

    private fun isPart(c: Char) = Scan.isWord(c) || c in "-./%*+~@\\"

    // `$(CC)` with all that is in it, `$@`, `$$`.
    private fun variableEnd(line: CharSequence, at: Int): Int {
        val open = line[at + 1]
        if (open != '(' && open != '{') return at + 2
        val close = if (open == '(') ')' else '}'
        var depth = 0
        for (i in at + 1 until minOf(line.length, at + LONGEST)) {
            if (line[i] == open) depth++ else if (line[i] == close && --depth == 0) return i + 1
        }
        return at + 2
    }

    private fun sign(line: CharSequence): Int {
        var depth = 0
        for (i in line.indices) {
            when (line[i]) {
                '(', '{' -> depth++
                ')', '}' -> depth--
                '#' -> return -1
                ':', '=' -> if (depth == 0) return i
            }
        }
        return -1
    }

    private const val LONGEST = 1_000

    private val KEYWORDS = hashSetOf(
        "define", "else", "endef", "endif", "export", "ifdef", "ifeq", "ifndef", "ifneq", "include", "-include", "override", "private", "sinclude", "undefine", "unexport", "vpath",
    )

    override fun isInside(state: Int): Boolean = state and PLACE == IN_COMMENT

    override val keywords: Set<String> = KEYWORDS + setOf("PHONY", "abspath", "addprefix", "addsuffix", "basename", "call", "dir", "eval", "filter", "foreach", "notdir", "patsubst", "shell", "sort", "strip", "subst", "wildcard")

    override val lineComment: String get() = "#"

    override val isIndentedByBrackets: Boolean get() = false

    /** Make takes nothing else. */
    override val indentation: String get() = "\t"

    /** What a target is made with stands below it. */
    override val isFoldedByIndentation: Boolean get() = true

    override fun opensBlock(before: CharSequence): Boolean {
        val at = sign(before)
        return at > 0 && before[at] == ':' && before[0] != '\t' && !(at + 1 < before.length && before[at + 1] in ":=")
    }
}
