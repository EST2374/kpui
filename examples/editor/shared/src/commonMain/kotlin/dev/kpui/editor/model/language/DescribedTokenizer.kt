package dev.kpui.editor.model.language

import dev.kpui.editor.model.Scan
import dev.kpui.editor.model.SymbolKind
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens

/**
 * Splits a line into [Tokens] by the [description] of its language.
 *
 * What carries over from line to line is the comment or the text the line ends in: which rule it
 * began by, and how many are open in one another. Of a text up to a word (`<<END`) the state
 * keeps the word's hash, for the word itself does not fit. Every state fits in the 18 bits that a
 * Markdown text has for these languages between its fences.
 */
class DescribedTokenizer(val description: LanguageDescription) : Tokenizer {
    // The rules by the first character of what they begin with, the longest first; those that begin with no ASCII character are not there.
    private val rules: Array<List<Rule>?> = arrayOfNulls(ASCII)

    private class Rule(val open: String, val kind: Int, val index: Int)

    private val calls: Set<String> = if (!description.callsWithoutBrackets) emptySet() else if (description.ignoresCase) description.functions.mapTo(HashSet()) { it.lowercase() } else description.functions
    private val patterns: Boolean = description.hasPatterns
    private val punctuation = "(){}[],;"
    private val hasBlockWords = description.run { blockWords.isNotEmpty() || blockTails.isNotEmpty() || blockWithin.isNotEmpty() }

    init {
        val all = ArrayList<Rule>()
        for (sign in description.signs) all += Rule(sign, SIGN, 0)
        for (comment in description.lineComments) all += Rule(comment, TO_THE_END, 0)
        for (comment in description.firstComments) all += Rule(comment, TO_THE_END, 1)
        description.blockComments.forEachIndexed { i, it -> all += Rule(it.open, if (it.isLong) LONG_COMMENT else COMMENT, i) }
        description.strings.forEachIndexed { i, it -> all += Rule(it.open, if (it.isLong) LONG_STRING else STRING, i) }
        for (quote in description.quotes) all += Rule(quote, QUOTE, 0)
        for (quote in description.pairQuotes) all += Rule(quote, QUOTE, 1)
        description.hereDocument?.let { all += Rule(it, HERE, 0) }
        require(description.strings.size < QUOTED && description.blockComments.size <= COMMENTS) { "${description.name} has too many kinds of strings or comments" }
        for ((first, starting) in all.groupBy { it.open[0] }) {
            // A batch file's comment may be written in capitals.
            for (c in if (description.ignoresCase) setOf(first.lowercaseChar(), first.uppercaseChar()) else setOf(first)) if (c.code < ASCII) rules[c.code] = starting.sortedByDescending { it.open.length }
        }
    }

    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        return read(line, 0, state, out, null).inv()
    }

    /**
     * Reads [line] from [from] on, which starts in [state], up to [until]. Returns where that
     * starts, or [Int.inv] of the state that the line ends in.
     */
    internal fun read(line: CharSequence, from: Int, state: Int, out: Tokens, until: String?): Int {
        var i = from
        when (state and PLACE) {
            COMMENT -> {
                val index = (state shr INDEX_AT) and (COMMENTS - 1)
                val depth = state shr DEPTH_AT
                i = if (description.blockComments[index].isLong) long(line, from, from, depth - 1, state, TokenKind.Comment, out) else comment(line, from, from, index, depth, out)
            }
            STRING -> {
                val index = (state shr INDEX_AT) and QUOTED
                i = when {
                    index == QUOTED -> quoted(line, from, from, ((state shr CLOSE_AT) and CHARACTER).toChar(), state shr LEVEL_AT, out)
                    description.strings[index].isLong -> long(line, from, from, state shr CLOSE_AT, state, TokenKind.String, out)
                    else -> text(line, from, from, index, out, 0)
                }
            }
            HERE -> {
                val start = Scan.blanks(line, from)
                val end = Scan.word(line, start)
                if (end == start || hash(line, start, end) != state shr HASH_AT) {
                    holes(line, from, if (state and PLAIN != 0) emptyList() else description.hereHoles, out)
                    return state.inv()
                }
                out.add(from, start, TokenKind.Whitespace)
                out.add(start, end, TokenKind.Keyword)
                i = end
            }
        }
        return if (i < 0) i else code(line, i, out, until, 0)
    }

    // Code from [from] on; [until] closes the hole it is in. Past the end of the line it is the inverted state.
    private fun code(line: CharSequence, from: Int, out: Tokens, until: String?, level: Int): Int {
        val n = line.length
        val closes = if (until != null) until[0] else NONE
        val opens = if (closes == '}') '{' else if (closes == ')') '(' else NONE
        var i = from
        // How many brackets are open within the hole.
        var inside = 0
        var after = 0
        // Whether a value stands in front, so that a sign takes something from it rather than begins one.
        var isBehindValue = false
        // Whether nothing but spaces was in front.
        var isFirst = Scan.blanks(line, 0) >= from
        var names: TokenKind? = null
        var noPattern = false
        while (i < n) {
            val c = line[i]
            val start = i
            if (c == closes) {
                if (inside == 0 && line.startsWith(until!!, i)) return i
                if (opens != NONE) inside--
            } else if (c == opens) {
                inside++
            }
            if (Scan.isBlank(c)) {
                i = Scan.blanks(line, i)
                out.add(start, i, TokenKind.Whitespace)
                continue
            }
            val wasFirst = isFirst
            isFirst = false
            val rule = ruleAt(line, i, wasFirst, isBehindValue)
            if (rule != null) {
                when (rule.kind) {
                    SIGN -> {
                        i += rule.open.length
                        out.add(start, i, TokenKind.Operator)
                        isBehindValue = false
                        names = null
                        continue
                    }
                    TO_THE_END -> {
                        // A page's code ends in a comment, too.
                        val end = if (until == null || opens != NONE) -1 else line.indexOf(until, i)
                        i = if (end < 0) n else end
                        out.add(start, i, TokenKind.Comment)
                        continue
                    }
                    LONG_COMMENT, LONG_STRING -> {
                        val open = longOpen(line, i, rule.open)
                        val signs = open - i - rule.open.length
                        // How many signs there are is kept where other comments keep how deep they are; 0 there would be none.
                        val state = if (rule.kind == LONG_COMMENT) COMMENT or (rule.index shl INDEX_AT) or ((signs + 1) shl DEPTH_AT) else STRING or (rule.index shl INDEX_AT) or (signs shl CLOSE_AT)
                        i = long(line, open, i, signs, state, if (rule.kind == LONG_COMMENT) TokenKind.Comment else TokenKind.String, out)
                        if (i < 0) return i
                        if (rule.kind == LONG_STRING) {
                            isBehindValue = true
                            names = null
                        }
                        continue
                    }
                    COMMENT -> {
                        i = comment(line, i + rule.open.length, i, rule.index, 1, out)
                        if (i < 0) return i
                        continue
                    }
                    STRING -> {
                        i = text(line, i + rule.open.length, i, rule.index, out, level)
                        if (i < 0) return i
                        isBehindValue = true
                        names = null
                        continue
                    }
                    QUOTE -> {
                        val open = i + rule.open.length
                        i = quoted(line, open + 1, i, partner(line[open]), 1, out)
                        if (i > 0 && rule.index == 1) i = second(line, i, line[open], out)
                        if (i < 0) return i
                        val flags = Scan.word(line, i)
                        out.add(i, flags, TokenKind.String)
                        i = flags
                        isBehindValue = true
                        continue
                    }
                    HERE -> {
                        val mark = hereWord(line, i + rule.open.length)
                        if (mark >= 0 && after == 0 && opens == NONE) {
                            val end = Scan.word(line, mark)
                            val isQuoted = line[mark - 1] == '\'' || line[mark - 1] == '"'
                            i = if (isQuoted && end < n && line[end] == line[mark - 1]) end + 1 else end
                            out.add(start, if (isQuoted) mark - 1 else mark, TokenKind.Operator)
                            out.add(if (isQuoted) mark - 1 else mark, i, TokenKind.Keyword)
                            after = HERE or (if (line[mark - 1] == '\'') PLAIN else 0) or (hash(line, mark, end) shl HASH_AT)
                            isBehindValue = true
                            continue
                        }
                    }
                }
            }
            when {
                Scan.isNumber(line, i) && !(c == '.' && isBehindValue) -> {
                    i = Scan.number(line, i)
                    out.add(start, i, TokenKind.Number)
                    isBehindValue = true
                    names = null
                }
                Scan.isWordStart(c) -> {
                    i = nameEnd(line, i)
                    // `def self.name`: what is named comes behind the dot.
                    val goesOn = names != null && i + 1 < n && line[i] in ".:" && Scan.isWordStart(line[i + 1])
                    val word = wordOf(line, start, i)
                    val kind = kindOf(line, start, i, word, names, goesOn)
                    out.add(start, i, kind)
                    // What a function is called with stands behind it, brackets or not.
                    isBehindValue = if (kind == TokenKind.Keyword) word in description.constants else word !in calls
                    names = if (goesOn) names else if (kind == TokenKind.Keyword) description.declares[word]?.let { tokenOf(it) } else null
                    if (goesOn) {
                        out.add(i, i + 1, TokenKind.Operator)
                        i++
                    }
                }
                c in description.variableMarks && variableEnd(line, i, isBehindValue) > i -> {
                    i = variableEnd(line, i, isBehindValue)
                    out.add(start, i, TokenKind.Property)
                    isBehindValue = true
                    names = null
                }
                c in description.annotationMarks && i + 1 < n && Scan.isWordStart(line[i + 1]) -> {
                    i = Scan.word(line, i + 1, ".")
                    if (line[i - 1] == '.') i--
                    out.add(start, i, TokenKind.Annotation)
                    isBehindValue = false
                }
                c == ':' && description.hasSymbols && i + 1 < n && Scan.isWordStart(line[i + 1]) && (i == 0 || line[i - 1] != ':' && !Scan.isWord(line[i - 1])) -> {
                    i = nameEnd(line, i + 1)
                    out.add(start, i, TokenKind.Property)
                    isBehindValue = true
                }
                c == '/' && patterns && !noPattern && (!isBehindValue || i > 0 && Scan.isBlank(line[i - 1]) && i + 1 < n && !Scan.isBlank(line[i + 1]) && line[i + 1] != '=') -> {
                    val end = Scan.closes(line, i + 1, '/')
                    if (end < 0 && description.spansPatterns && !isBehindValue && level == 0) return quoted(line, i + 1, i, '/', 1, out)
                    if (end < 0) {
                        noPattern = true
                    } else {
                        Scan.string(line, i + 1, "/", out, i)
                        i = Scan.word(line, end + 1)
                        out.add(end + 1, i, TokenKind.String)
                        isBehindValue = true
                    }
                }
                c in punctuation -> {
                    i++
                    out.add(start, i, TokenKind.Punctuation)
                    isBehindValue = c in ")]}"
                    // `(defn name`, but not `def (a, b)`.
                    names = null
                }
                else -> {
                    i++
                    out.add(start, i, TokenKind.Operator)
                    isBehindValue = false
                    names = null
                }
            }
        }
        return after.inv()
    }

    private fun ruleAt(line: CharSequence, at: Int, isFirst: Boolean, isBehindValue: Boolean): Rule? {
        val c = line[at]
        val starting = (if (c.code < ASCII) rules[c.code] else null) ?: return null
        for (i in starting.indices) {
            val rule = starting[i]
            val open = rule.open
            if (rule.kind == LONG_COMMENT || rule.kind == LONG_STRING) {
                if (longOpen(line, at, open) >= 0) return rule
                continue
            }
            if (!line.startsWith(open, at, ignoreCase = description.ignoresCase)) continue
            val end = at + open.length
            val isWord = Scan.isWord(open.last())
            // `r"` is the start of a raw string, though not in `var"`, and `rem` one of a comment, though not in `remove`.
            if (Scan.isWordStart(c) && at > 0 && (Scan.isWord(line[at - 1]) || line[at - 1] in "$@%&>.")) continue
            val fits = when (rule.kind) {
                TO_THE_END -> (rule.index == 0 || isFirst) && !(isWord && end < line.length && Scan.isWord(line[end]))
                COMMENT -> !description.blockComments[rule.index].isOwnLines || at == 0
                STRING -> !description.strings[rule.index].isCharacter || isCharacter(line, end, description.strings[rule.index])
                // `%w[` begins a list wherever it stands behind a space, and never between a value and what divides it, as in `a%(b)`.
                // What ends the text is kept in the line's state, which has room for a character of ASCII.
                QUOTE -> end < line.length && line[end].code <= CHARACTER && (line[end] in DELIMITERS || c == '%' && !Scan.isWord(line[end]) && line[end] !in " \t=" || rule.index == 1 && !Scan.isWord(line[end]) && isMatched(line, at)) &&
                    (Scan.isWordStart(c) || c == '~' || !isBehindValue || at > 0 && Scan.isBlank(line[at - 1]))
                else -> true
            }
            if (fits) return rule
        }
        return null
    }

    // Whether `=~ ` stands in front of [at], behind which `s,a,b,` is no list.
    private fun isMatched(line: CharSequence, at: Int): Boolean = at > 2 && Scan.isBlank(line[at - 1]) && line[at - 2] == '~'

    // Whether one character, and what ends it, is at [at].
    private fun isCharacter(line: CharSequence, at: Int, rule: StringRule): Boolean {
        if (at >= line.length || line.startsWith(rule.close, at)) return false
        if (line[at] != rule.escape) {
            val end = if (line[at].isHighSurrogate()) at + 2 else at + 1
            return line.startsWith(rule.close, end)
        }
        for (i in at + 2..minOf(line.length - 1, at + LONGEST_ESCAPE)) if (line.startsWith(rule.close, i)) return true
        return false
    }

    // The rest of a comment from [from] on, its token from [opened], [depth] of them open in one another.
    private fun comment(line: CharSequence, from: Int, opened: Int, index: Int, depth: Int, out: Tokens): Int {
        val rule = description.blockComments[index]
        val state = COMMENT or (index shl INDEX_AT)
        if (rule.isOwnLines) {
            out.add(opened, line.length, TokenKind.Comment)
            return if (opened == from && line.startsWith(rule.close, opened)) INV_OF_NONE else (state or (1 shl DEPTH_AT)).inv()
        }
        var i = from
        var open = depth
        while (i < line.length) {
            if (line.startsWith(rule.close, i)) {
                i += rule.close.length
                if (--open == 0) {
                    out.add(opened, i, TokenKind.Comment)
                    return i
                }
            } else if (rule.nests && line.startsWith(rule.open, i)) {
                i += rule.open.length
                if (open < DEEPEST) open++
            } else {
                i++
            }
        }
        out.add(opened, line.length, TokenKind.Comment)
        return (state or (open shl DEPTH_AT)).inv()
    }

    // Where the inside of a long text or comment begins that [open] at [at] opens, with any number of `=` before its last bracket; or -1.
    private fun longOpen(line: CharSequence, at: Int, open: String): Int {
        for (i in 0 until open.length - 1) if (at + i >= line.length || line[at + i] != open[i]) return -1
        var i = at + open.length - 1
        while (i < line.length && line[i] == '=') i++
        return if (i < line.length && line[i] == open.last() && i - at < LONGEST_SIGNS) i + 1 else -1
    }

    // The inside of one that `]`, as many [signs] `=` and another `]` end, its token from [opened]; [state] is what the line ends in otherwise.
    private fun long(line: CharSequence, from: Int, opened: Int, signs: Int, state: Int, kind: TokenKind, out: Tokens): Int {
        var i = from
        while (i < line.length) {
            if (line[i++] != ']') continue
            var end = i
            while (end < line.length && line[end] == '=') end++
            if (end - i == signs && end < line.length && line[end] == ']') {
                out.add(opened, end + 1, kind)
                return end + 1
            }
            i = end
        }
        out.add(opened, line.length, kind)
        return state.inv()
    }

    // The inside of a string from [from] on, its token from [opened].
    private fun text(line: CharSequence, from: Int, opened: Int, index: Int, out: Tokens, level: Int): Int {
        val rule = description.strings[index]
        val n = line.length
        var i = from
        var start = opened
        if (rule.close.isEmpty()) {
            out.add(start, n, TokenKind.String)
            return INV_OF_NONE
        }
        while (i < n) {
            val c = line[i]
            val kept = keptAt(line, i, rule)
            if (kept > 0) {
                i += kept
                continue
            }
            if (c == rule.close[0] && line.startsWith(rule.close, i)) {
                // `""""` ends in the last three.
                var end = i + rule.close.length
                if (rule.close.length > 1 && rule.close.all { it == c }) while (end < n && line[end] == c) end++
                out.add(start, end, TokenKind.String)
                return end
            }
            val hole = holeAt(line, i, rule.holes)
            if (hole != null) {
                val end = hole(line, i, hole, start, out, level)
                if (end < 0) return if (rule.spans) (STRING or (index shl INDEX_AT)).inv() else INV_OF_NONE
                if (end > i) {
                    i = end
                    start = end
                    continue
                }
            }
            if (c == rule.escape) {
                val end = minOf(n, i + 2)
                out.add(start, i, TokenKind.String)
                out.add(i, end, TokenKind.Template)
                i = end
                start = end
                continue
            }
            i++
        }
        out.add(start, n, TokenKind.String)
        return if (rule.spans) (STRING or (index shl INDEX_AT)).inv() else INV_OF_NONE
    }

    private fun keptAt(line: CharSequence, at: Int, rule: StringRule): Int {
        for (i in rule.kept.indices) if (line.startsWith(rule.kept[i], at)) return rule.kept[i].length
        return 0
    }

    private fun holeAt(line: CharSequence, at: Int, holes: List<Hole>): Hole? {
        for (i in holes.indices) if (line.startsWith(holes[i].open, at)) return holes[i]
        return null
    }

    // The [hole] at [at] in a string whose token starts at [start]: where it ends, [at] if it is none, or less than 0 where the line ends in it.
    private fun hole(line: CharSequence, at: Int, hole: Hole, start: Int, out: Tokens, level: Int): Int {
        val from = at + hole.open.length - hole.shared
        if (hole.close.isEmpty()) {
            if (from >= line.length || !Scan.isWordStart(line[from])) return at
            val end = Scan.word(line, from)
            out.add(start, at, TokenKind.String)
            out.add(at, end, TokenKind.Template)
            return end
        }
        if (level >= DEEPEST_HOLE) return at
        out.add(start, at, TokenKind.String)
        out.add(at, from, TokenKind.Template)
        val end = code(line, from, out, hole.close, level + 1)
        if (end < 0) return end
        out.add(end, end + hole.close.length, TokenKind.Template)
        return end + hole.close.length
    }

    // A line of a text up to a word.
    private fun holes(line: CharSequence, from: Int, holes: List<Hole>, out: Tokens) {
        var i = from
        var start = from
        while (i < line.length) {
            if (line[i] == '\\' && holes.isNotEmpty()) {
                i += 2
                continue
            }
            val hole = holeAt(line, i, holes)
            val end = if (hole != null) hole(line, i, hole, start, out, 0) else i
            if (end < 0) return
            if (end > i) {
                i = end
                start = end
            } else {
                i++
            }
        }
        out.add(start, line.length, TokenKind.String)
    }

    // The inside of a text that [close] ends, with [open] of its brackets open.
    private fun quoted(line: CharSequence, from: Int, opened: Int, close: Char, open: Int, out: Tokens): Int {
        val opener = OPENERS.getOrElse(CLOSERS.indexOf(close)) { NONE }
        var i = from
        var depth = open
        while (i < line.length) {
            val c = line[i]
            i++
            if (c == '\\') {
                i = minOf(line.length, i + 1)
            } else if (c == close) {
                if (--depth == 0) {
                    out.add(opened, i, TokenKind.String)
                    return i
                }
            } else if (c == opener && depth < DEEPEST_QUOTE) {
                depth++
            }
        }
        out.add(opened, line.length, TokenKind.String)
        return (STRING or (QUOTED shl INDEX_AT) or (close.code shl CLOSE_AT) or (depth shl LEVEL_AT)).inv()
    }

    // The second text of `s/a/b/`, which has a bracket of its own in `s{a}{b}`.
    private fun second(line: CharSequence, from: Int, first: Char, out: Tokens): Int {
        if (first !in OPENERS) return quoted(line, from, from, first, 1, out)
        val at = Scan.blanks(line, from)
        if (at >= line.length || line[at] !in OPENERS) return from
        out.add(from, at, TokenKind.Whitespace)
        return quoted(line, at + 1, at, partner(line[at]), 1, out)
    }

    private fun partner(open: Char): Char = CLOSERS.getOrElse(OPENERS.indexOf(open)) { open }

    // Where the word of a text up to it starts, `<<` being in front of [at]: `<<~"END"`; or -1.
    private fun hereWord(line: CharSequence, at: Int): Int {
        var i = at
        val isMarked = i < line.length && line[i] in "~-"
        if (isMarked) i++
        val isQuoted = i < line.length && line[i] in "'\""
        if (isQuoted) i++
        if (i >= line.length || !Scan.isWordStart(line[i])) return -1
        // `a <<b` moves bits; the words of texts are written in capitals.
        return if (isMarked || isQuoted || line[i].isUpperCase()) i else -1
    }

    private fun nameEnd(line: CharSequence, from: Int): Int {
        var i = Scan.word(line, from, description.nameCharacters)
        // `a-- `and `a->b` take away and point; no name ends in a dash.
        while (i > from + 1 && line[i - 1] == '-') i--
        if (i < line.length && line[i] in description.nameEndings && !(i + 1 < line.length && line[i + 1] == '=')) i++
        return i
    }

    // Where the variable at [at] ends, or [at] if there is none.
    private fun variableEnd(line: CharSequence, at: Int, isBehindValue: Boolean): Int {
        var i = at + 1
        // `@@count`, `$$name`
        if (i + 1 < line.length && line[i] == line[at] && Scan.isWordStart(line[i + 1])) i++
        if (i >= line.length) return at
        // `%name` and `&name` are signs where a value stands in front.
        if (line[at] in "%&" && isBehindValue) return at
        if (Scan.isWordStart(line[i])) return Scan.word(line, i, if ('-' in description.nameCharacters && line[at] != '$') "-" else "")
        if (line[at] != '$') return at
        // Perl's `$#list` is the last place in it.
        if (line[i] == '#' && i + 1 < line.length && Scan.isWordStart(line[i + 1])) return Scan.word(line, i + 1)
        return if (line[i].isDigit()) Scan.word(line, i) else if (line[i] in description.variableSigns) i + 1 else at
    }

    private fun wordOf(line: CharSequence, start: Int, end: Int): String =
        line.subSequence(start, end).toString().let { if (description.ignoresCase) it.lowercase() else it }

    private fun kindOf(line: CharSequence, start: Int, end: Int, word: String, names: TokenKind?, goesOn: Boolean): TokenKind {
        val before = if (start > 0) line[start - 1] else ' '
        val isMember = before == '.' && !(start > 1 && line[start - 2] == '.') || before == '>' && start > 1 && line[start - 2] == '-'
        var next = end
        if (next < line.length && Scan.isBlank(line[next]) && description.ignoresCase) next = Scan.blanks(line, next)
        val isCall = next < line.length && line[next] == '('
        if (!isMember) {
            // A key is a name, even one such as `type:`.
            val isKey = end + 1 < line.length && line[end] == ':' && line[end + 1] == ' ' && word !in description.blockTails
            if (!isKey && (word in description.keywords || word in description.constants)) return TokenKind.Keyword
            if (!isKey && word in description.types && !isCall) return TokenKind.Keyword
        }
        val isType = description.hasCapitalTypes && line[start].isUpperCase()
        if (names != null) return if (goesOn) if (isType) TokenKind.Type else TokenKind.Identifier else names
        if (description.callsInBrackets) return if (before == '(') TokenKind.Function else TokenKind.Identifier
        return if (isCall || !isMember && word in calls) TokenKind.Function else if (isType) TokenKind.Type else TokenKind.Identifier
    }

    private fun hash(line: CharSequence, from: Int, to: Int): Int {
        var h = 7
        for (i in from until to) h = h * 31 + line[i].code
        return h and HASH
    }

    override val keywords: Set<String> = description.keywords + description.constants + description.types + description.functions

    override val lineComment: String? get() = description.lineComments.firstOrNull() ?: description.firstComments.firstOrNull()

    override val blockComment: Pair<String, String>? = description.blockComments.firstOrNull { !it.isOwnLines }?.let { it.open to it.close }

    override val isIndentedByBrackets: Boolean get() = description.isIndentedByBrackets

    override val isFoldedByIndentation: Boolean get() = description.isFoldedByIndentation

    override val hasDashedNames: Boolean get() = '-' in description.nameCharacters

    override val indentation: String? get() = description.indentation

    override fun opensBlock(before: CharSequence): Boolean {
        if (!hasBlockWords) return false
        // Only the code counts: `# what we do` opens nothing.
        val tokens = Tokens()
        tokenize(before, 0, tokens)
        var last = ""
        var first = ""
        for (i in 0 until tokens.count) {
            val kind = tokens.kind(i)
            if (kind == TokenKind.Whitespace || kind == TokenKind.Comment) continue
            val word = if (kind == TokenKind.String || kind == TokenKind.Template) "" else wordOf(before, tokens.start(i), tokens.end(i))
            // `if a then b end` is over already.
            if (kind == TokenKind.Keyword && word in description.blockEnds) return false
            if (kind == TokenKind.Keyword && word in description.blockWithin) return !endsIn(before, tokens, i)
            if (first.isEmpty()) first = word.ifEmpty { "\"" }
            last = word
        }
        return first in description.blockWords || last in description.blockTails || last.isNotEmpty() && !Scan.isWord(last.last()) && description.blockTails.any { !Scan.isWord(it[0]) && last.endsWith(it) }
    }

    // Whether a word behind token [from] ends its block on the same line.
    private fun endsIn(line: CharSequence, tokens: Tokens, from: Int): Boolean {
        for (i in from + 1 until tokens.count) if (tokens.kind(i) == TokenKind.Keyword && wordOf(line, tokens.start(i), tokens.end(i)) in description.blockEnds) return true
        return false
    }

    override fun closesBlock(after: CharSequence): Boolean {
        val end = Scan.word(after, 0)
        return end > 0 && wordOf(after, 0, end) in description.blockEnds
    }

    override fun toString(): String = description.name

    private companion object {
        const val ASCII = 128

        // What a line can end in.
        const val PLACE = 3
        const val COMMENT = 1
        const val STRING = 2
        const val HERE = 3

        // What else a rule can begin.
        const val TO_THE_END = 4
        const val SIGN = 5
        const val QUOTE = 6
        const val LONG_COMMENT = 7
        const val LONG_STRING = 8

        const val INDEX_AT = 2
        const val COMMENTS = 8
        const val DEPTH_AT = 5
        const val DEEPEST = 255

        // In place of a string's number: a text that a sign of its own ends.
        const val QUOTED = 31
        const val CLOSE_AT = 7
        const val CHARACTER = 127
        const val LEVEL_AT = 14
        const val DEEPEST_QUOTE = 15

        const val PLAIN = 4
        const val HASH_AT = 3
        const val HASH = (1 shl 15) - 1

        const val DEEPEST_HOLE = 8
        const val LONGEST_ESCAPE = 10

        /** So many `=` fit in a state. */
        const val LONGEST_SIGNS = 1_000

        /** The state 0, as the end of a line returns it. */
        const val INV_OF_NONE = -1

        const val NONE = '\u0000'
        const val OPENERS = "([{<"
        const val CLOSERS = ")]}>"
        const val DELIMITERS = "([{</|!#\"'^~"

        fun tokenOf(kind: SymbolKind): TokenKind = when (kind) {
            SymbolKind.Function -> TokenKind.Function
            SymbolKind.Property -> TokenKind.Identifier
            else -> TokenKind.Type
        }
    }
}
