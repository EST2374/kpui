package dev.kpui.editor.model

import dev.kpui.editor.model.language.Languages
import dev.kpui.editor.model.language.PhpTokenizer

/**
 * Splits a line of Markdown into [Tokens]: headings, code, links, quotes and lists. The code
 * between two fences is read by the tokenizer of the language the first one names.
 *
 * The state is 0 in text, [IN_COMMENT] in a comment and in a fenced block its language's number
 * with that language's own state in the low bits, and which fence closes it.
 */
object MarkdownTokenizer : Tokenizer {
    override val hasSections: Boolean get() = true

    override fun headingLevel(line: CharSequence): Int {
        // Further in it is code.
        val start = line.indexOfFirst { it != ' ' }
        return if (start in 0..3) level(line, start, '#') else 0
    }

    /** How often [sign] stands at [start] of a heading, or 0 where it is none. */
    internal fun level(line: CharSequence, start: Int, sign: Char): Int {
        var end = start
        while (end < line.length && line[end] == sign) end++
        return if (end - start in 1..6 && (end == line.length || line[end].isWhitespace())) end - start else 0
    }

    private const val IN_COMMENT = 1

    // The bits above those of [FencedCode]: the fence's character, and whether it has more than three.
    private const val TILDES = 1 shl 30
    private const val LONG = 1 shl 31

    // What a fence may call a language other than by the end of its files' names.
    private val NAMES = mapOf(
        "kotlin" to "kt", "csharp" to "cs", "c#" to "cs", "c++" to "cpp", "javascript" to "js", "typescript" to "ts", "python" to "py", "rust" to "rs", "golang" to "go",
        "python3" to "py", "shell" to "sh", "console" to "sh", "zsh" to "sh", "markup" to "html", "dotenv" to "env",
        "ruby" to "rb", "terraform" to "tf", "powershell" to "ps1", "pwsh" to "ps1", "perl" to "pl", "haskell" to "hs", "ocaml" to "ml", "fsharp" to "fs", "f#" to "fs", "elixir" to "ex", "erlang" to "erl",
        "julia" to "jl", "clojure" to "clj", "protobuf" to "proto", "solidity" to "sol", "pascal" to "pas", "fortran" to "f90", "crystal" to "cr", "batch" to "bat", "vbnet" to "vb",
        "gdscript" to "gd", "assembly" to "asm", "scheme" to "scm",
    )

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        if (state == 0) return text(line, 0, out)
        if (state == IN_COMMENT) {
            val i = Scan.comment(line, 0, "-->", out)
            return if (i < 0) state else text(line, i, out)
        }
        val fence = if (state and TILDES != 0) '~' else '`'
        val from = Scan.blanks(line, 0)
        val length = run(line, from, fence)
        if (length >= (if (state and LONG != 0) 4 else 3) && Scan.blanks(line, from + length) == line.length) {
            out.add(0, from, TokenKind.Whitespace)
            out.add(from, from + length, TokenKind.Punctuation)
            return 0
        }
        return FencedCode.with(state, FencedCode.languageOf(state).tokenize(line, FencedCode.innerOf(state), out))
    }

    /** The language that a fence names by [name], as `kotlin` or `kt`; [PlainTokenizer] for one that is not known. */
    fun languageNamed(name: String): Tokenizer = called(name)

    /** The number of the language called [name] in [FencedCode]; 1 for one that is not known. */
    internal fun numberOf(name: String): Int = FencedCode.numberOf(called(name))

    private fun run(line: CharSequence, from: Int, c: Char): Int {
        var i = from
        while (i < line.length && line[i] == c) i++
        return i - from
    }

    // A line of text from [from] on, 0 but behind a comment.
    private fun text(line: CharSequence, from: Int, out: Tokens): Int {
        val n = line.length
        var i = Scan.blanks(line, from)
        out.add(from, i, TokenKind.Whitespace)
        // Quotes and lists may be in each other, and a heading or a fence in them.
        while (i < n && from == 0) {
            val marker = markerEnd(line, i)
            if (marker == i) break
            out.add(i, marker, TokenKind.Operator)
            i = Scan.blanks(line, marker)
            out.add(marker, i, TokenKind.Whitespace)
        }
        if (i == n) return 0
        val c = line[i]
        val length = run(line, i, c)
        if ((c == '`' || c == '~') && length >= 3 && !(c == '`' && line.indexOf('`', i + length) >= 0)) {
            out.add(i, i + length, TokenKind.Punctuation)
            out.add(i + length, n, TokenKind.Annotation)
            return FencedCode.begin(numberOf(line.subSequence(i + length, n).toString())) or (if (c == '~') TILDES else 0) or (if (length > 3) LONG else 0)
        }
        if (c == '#' && length <= 6 && (i + length == n || Scan.isBlank(line[i + length]))) {
            out.add(i, n, TokenKind.Keyword)
            return 0
        }
        if (c in "-*_=" && length >= 3 && Scan.blanks(line, i + length) == n) {
            out.add(i, n, TokenKind.Punctuation)
            return 0
        }
        return inline(line, i, out)
    }

    // The language a fence names: the first word behind it.
    private fun called(info: String): Tokenizer {
        val name = info.trim().removePrefix("{").removePrefix(".").takeWhile { !it.isWhitespace() && it !in ",{}:" }.lowercase()
        if (name.isEmpty()) return PlainTokenizer
        val found = if (name == "dockerfile" || name == "docker") DockerTokenizer else Tokenizer.forFile("a." + (NAMES[name] ?: name))
        // Between fences PHP is written without the `<?php` that begins it in a file.
        if (found === PhpTokenizer) return Languages.of(Languages.Php)
        return if (found === this || found === AsciiDocTokenizer) PlainTokenizer else found
    }

    // Where the `>`, `-` or `1.` at [at] ends, or [at] if there is none.
    private fun markerEnd(line: CharSequence, at: Int): Int {
        if (line[at] == '>') return at + 1
        var i = at
        if (line[i] in "-*+") {
            i++
        } else {
            while (i < line.length && i - at < 9 && line[i].isDigit()) i++
            if (i == at || i == line.length || line[i] !in ".)") return at
            i++
        }
        return if (i < line.length && Scan.isBlank(line[i])) i else at
    }

    // The words of a line, with the code, links and marks between them.
    private fun inline(line: CharSequence, from: Int, out: Tokens): Int {
        val n = line.length
        var i = from
        // Nothing closes a piece of code with so many backticks on the rest of the line, as bits.
        var open = 0
        var noTag = false
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '\\' && i + 1 < n && !line[i + 1].isLetterOrDigit() -> {
                    i += 2
                    out.add(start, i, TokenKind.Template)
                }
                c == '`' -> {
                    val length = run(line, i, c)
                    val bit = 1 shl minOf(length, 31)
                    val close = if (open and bit != 0) -1 else codeEnd(line, i + length, length)
                    i += length
                    if (close < 0) {
                        open = open or bit
                        out.add(start, i, TokenKind.Identifier)
                    } else {
                        i = close
                        out.add(start, i, TokenKind.String)
                    }
                }
                c == '<' && line.startsWith("<!--", i) -> {
                    i = Scan.comment(line, i + 4, "-->", out, i)
                    if (i < 0) return IN_COMMENT
                }
                c == '<' && !noTag && i + 1 < n && (line[i + 1].isLetter() || line[i + 1] == '/') -> {
                    val end = line.indexOf('>', i)
                    if (end < 0) {
                        noTag = true
                    } else {
                        val isAddress = line.subSequence(i, end).let { it.contains("://") && !it.contains(' ') }
                        i = end + 1
                        out.add(start, i, if (isAddress) TokenKind.String else TokenKind.Keyword)
                    }
                }
                c == '[' -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                    // The text of a link reaches up to its bracket; one with others in it stays text.
                    var end = i
                    while (end < n && line[end] != '[' && line[end] != ']') end++
                    if (end + 1 < n && line[end] == ']' && line[end + 1] in "([:") {
                        out.add(i, end, TokenKind.Function)
                        i = end
                    }
                }
                c == ']' && i + 1 < n && line[i + 1] == '(' -> {
                    i += 2
                    out.add(start, i, TokenKind.Punctuation)
                    val address = i
                    while (i < n && line[i] != ')') i++
                    out.add(address, i, TokenKind.String)
                }
                c == '*' || c == '~' || c == '_' && (i == 0 || !Scan.isWord(line[i - 1]) || i + 1 == n || !Scan.isWord(line[i + 1])) -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                }
                c in "]()!|" -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                }
                else -> {
                    i++
                    while (i < n && (Scan.isWord(line[i]) && line[i] != '_' || line[i] in ".,;:'\"?-/")) i++
                    out.add(start, i, TokenKind.Identifier)
                }
            }
            if (i == start) {
                i++
                out.add(start, i, TokenKind.Identifier)
            }
        }
        return 0
    }

    // Past the [length] backticks that close a piece of code, looked for from [from] on, or -1.
    private fun codeEnd(line: CharSequence, from: Int, length: Int): Int {
        var i = from
        while (i < line.length) {
            if (line[i] != '`') {
                i++
                continue
            }
            val found = run(line, i, '`')
            i += found
            if (found == length) return i
        }
        return -1
    }

    override fun languageAt(state: Int): Tokenizer = if (state == 0 || state == IN_COMMENT) this else FencedCode.languageOf(state).languageAt(FencedCode.innerOf(state))

    override val blockComment: Pair<String, String> get() = "<!--" to "-->"

    override val isIndentedByBrackets: Boolean get() = false

    override val completes: Boolean get() = false
}
