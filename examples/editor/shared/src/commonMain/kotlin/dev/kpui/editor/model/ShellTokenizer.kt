package dev.kpui.editor.model

/**
 * Splits a line of a shell script into [Tokens]: of sh, bash and zsh or, with [isFish], of fish.
 * The first word of a command is a [TokenKind.Function].
 *
 * A string may go on over lines, and so does a here-document (`<<END`), whose end is a line with
 * nothing but its word: the state keeps the word's hash, for the word itself does not fit.
 */
class ShellTokenizer private constructor(private val isFish: Boolean) : Tokenizer {
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        val n = line.length
        var i = 0
        when (state and PLACE) {
            HERE -> {
                var from = 0
                if (state and TABS != 0) while (from < n && line[from] == '\t') from++
                if (hash(line, from, n) == state ushr HASH_AT) {
                    out.add(0, from, TokenKind.Whitespace)
                    out.add(from, n, TokenKind.Keyword)
                    return 0
                }
                if (state and PLAIN != 0) out.add(0, n, TokenKind.String) else string(line, 0, 0, NOTHING, out)
                return state
            }
            DOUBLE, SINGLE -> {
                i = if (state == DOUBLE) string(line, 0, 0, '"', out) else single(line, 0, 0, out)
                if (i < 0) return state
            }
        }
        // Whether the next word is a command.
        var first = i == 0
        var after = 0
        // Inside `$((1 << 2))` nothing begins a here-document.
        var inMath = false
        while (i < n) {
            val c = line[i]
            val start = i
            when {
                Scan.isBlank(c) -> {
                    i = Scan.blanks(line, i)
                    out.add(start, i, TokenKind.Whitespace)
                }
                c == '#' && (i == 0 || line[i - 1] in " \t;(&|") -> {
                    out.add(i, n, TokenKind.Comment)
                    i = n
                }
                c == '\\' -> {
                    i = minOf(n, i + 2)
                    out.add(start, i, TokenKind.Template)
                }
                c == '"' -> {
                    i = string(line, i + 1, i, '"', out)
                    if (i < 0) return DOUBLE
                    first = false
                }
                c == '\'' -> {
                    i = single(line, i + 1, i, out)
                    if (i < 0) return SINGLE
                    first = false
                }
                c == '$' && variableEnd(line, i) > i + 1 -> {
                    i = variableEnd(line, i)
                    out.add(start, i, TokenKind.Property)
                    first = false
                }
                // `$(command)` and `` `command` ``
                c == '$' && i + 1 < n && line[i + 1] == '(' || c == '`' -> {
                    i += if (c == '$') 2 else 1
                    out.add(start, i, TokenKind.Punctuation)
                    first = true
                }
                !isFish && line.startsWith("<<<", i) -> {
                    i += 3
                    out.add(start, i, TokenKind.Operator)
                }
                !isFish && line.startsWith("<<", i) && after == 0 && !inMath -> {
                    i += 2
                    var flags = HERE
                    if (i < n && line[i] == '-') {
                        flags = flags or TABS
                        i++
                    }
                    out.add(start, i, TokenKind.Operator)
                    val gap = Scan.blanks(line, i)
                    out.add(i, gap, TokenKind.Whitespace)
                    val quoted = gap < n && line[gap] in "'\"\\"
                    val from = if (quoted) gap + 1 else gap
                    val end = Scan.word(line, from, "-.")
                    if (end > from) {
                        i = if (quoted && end < n && line[end] in "'\"") end + 1 else end
                        out.add(gap, i, TokenKind.Keyword)
                        after = flags or (if (quoted) PLAIN else 0) or (hash(line, from, end) shl HASH_AT)
                    } else {
                        // No word yet.
                        i = gap
                    }
                }
                c in "|&;" -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                    first = true
                }
                c in "(){}[]" -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                    first = c in "({"
                    if (start > 0 && line[start - 1] == c) inMath = c == '(' || inMath && c != ')'
                }
                c in "<>=!*?~" -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                }
                else -> {
                    while (i < n && line[i] !in ENDS) i++
                    if (i == start) i++
                    val word = line.subSequence(start, i).toString()
                    val isKeyword = word in (if (isFish) FISH else POSIX)
                    when {
                        first && i < n && line[i] == '=' && Scan.isWordStart(c) && !isFish -> {
                            out.add(start, i, TokenKind.Property)
                            out.add(i, i + 1, TokenKind.Operator)
                            i++
                            // The value is no command, what comes behind it is.
                            if (i < n && line[i] !in ENDS) {
                                val value = i
                                while (i < n && line[i] !in ENDS) i++
                                out.add(value, i, TokenKind.Identifier)
                            }
                        }
                        isKeyword && (first || word in LATER) -> {
                            out.add(start, i, TokenKind.Keyword)
                            first = word in BEFORE_COMMANDS
                        }
                        first -> {
                            out.add(start, i, TokenKind.Function)
                            first = false
                        }
                        word.all { it.isDigit() } -> out.add(start, i, TokenKind.Number)
                        // An option: `-l`, `--all`.
                        c == '-' && word.length > 1 -> out.add(start, i, TokenKind.Parameter)
                        else -> out.add(start, i, TokenKind.Identifier)
                    }
                }
            }
        }
        return after
    }

    private fun single(line: CharSequence, from: Int, opened: Int, out: Tokens): Int = Scan.string(line, from, "'", out, opened, escapes = isFish)

    // The inside of a string whose variables count, from [from] on, its token from [opened]; past its [quote], or -1.
    private fun string(line: CharSequence, from: Int, opened: Int, quote: Char, out: Tokens): Int {
        var i = from
        var start = opened
        while (i < line.length) {
            val c = line[i]
            if (c == quote) {
                out.add(start, i + 1, TokenKind.String)
                return i + 1
            }
            val end = if (c == '\\') minOf(line.length, i + 2) else if (c == '$') variableEnd(line, i) else i
            if (end > i + 1) {
                out.add(start, i, TokenKind.String)
                out.add(i, end, TokenKind.Template)
                i = end
                start = end
            } else {
                i++
            }
        }
        out.add(start, line.length, TokenKind.String)
        return -1
    }

    // Where the variable at [at] ends: `$name`, `$1`, `$?`, `${name:-else}`; right behind the `$` if it is none.
    private fun variableEnd(line: CharSequence, at: Int): Int {
        val next = if (at + 1 < line.length) line[at + 1] else return at + 1
        return when {
            Scan.isWordStart(next) -> Scan.word(line, at + 1)
            next.isDigit() || next in "?#@*!$-" -> at + 2
            next == '{' -> {
                // Not looked for further than a name with its default may be long, or a line full of them costs its square.
                var i = at + 2
                while (i < line.length && i - at < LONGEST) if (line[i++] == '}') return i
                at + 1
            }
            else -> at + 1
        }
    }

    private fun hash(line: CharSequence, from: Int, to: Int): Int {
        var h = 7
        for (i in from until to) h = h * 31 + line[i].code
        return h and HASH
    }

    // Behind `then`, `do` or, in fish, on the line of an `if`.
    override fun opensBlock(before: CharSequence): Boolean {
        val text = before.toString().trim()
        if (isFish) return text.substringBefore(' ') in FISH_BLOCKS && !text.endsWith("end")
        return text.substringAfterLast(' ').substringAfterLast(';') in BLOCKS || text.startsWith("case ") && text.endsWith(" in")
    }

    override val keywords: Set<String> get() = if (isFish) FISH else POSIX

    override val lineComment: String get() = "#"

    override val isFoldedByIndentation: Boolean get() = true

    override val isIndentedByBrackets: Boolean get() = false

    companion object {
        /** sh, bash and zsh. */
        val Posix: ShellTokenizer by lazy { ShellTokenizer(isFish = false) }

        /** fish. */
        val Fish: ShellTokenizer by lazy { ShellTokenizer(isFish = true) }

        private const val PLACE = 3
        private const val DOUBLE = 1
        private const val SINGLE = 2
        private const val HERE = 3
        private const val TABS = 4
        private const val PLAIN = 8
        private const val HASH_AT = 4
        private const val HASH = (1 shl 18) - 1
        private const val NOTHING = '\u0000'
        private const val LONGEST = 200
        private const val ENDS = " \t\"'$`|&;(){}[]<>=\\"

        private val POSIX = hashSetOf(
            "break", "case", "continue", "declare", "do", "done", "elif", "else", "esac", "eval", "exec", "exit", "export", "fi", "for",
            "function", "if", "in", "local", "readonly", "return", "select", "set", "shift", "source", "then", "time", "trap", "typeset",
            "unset", "until", "while",
        )

        private val FISH = hashSetOf(
            "and", "begin", "break", "builtin", "case", "command", "continue", "else", "end", "eval", "exec", "exit", "for", "function",
            "if", "in", "not", "or", "return", "set", "source", "status", "switch", "test", "time", "while",
        )

        // The words that also count further on in a command: `for x in ...`.
        private val LATER = hashSetOf("in")

        private val BEFORE_COMMANDS = hashSetOf(
            "and", "begin", "builtin", "command", "do", "elif", "else", "eval", "exec", "if", "not", "or", "then", "time", "until", "while",
        )

        private val BLOCKS = hashSetOf("do", "else", "then")

        private val FISH_BLOCKS = hashSetOf("begin", "case", "else", "for", "function", "if", "switch", "while")
    }
}
