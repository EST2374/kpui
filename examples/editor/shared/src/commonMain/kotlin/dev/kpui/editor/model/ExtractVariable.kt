package dev.kpui.editor.model

/** An expression that can become a variable: where it stands and what it says. */
class Extraction internal constructor(val from: Int, val until: Int, val text: String, internal val first: Int, internal val last: Int, internal val joins: Boolean)

/** What makes a variable of an expression: the [edits], and where its name stands once they are made, the declaration first. */
class Extracted internal constructor(internal val edits: List<Edit>, val names: List<IntRange>)

/**
 * Makes a variable of an expression, as IntelliJ's Extract Variable does, in every language that
 * has postfix templates. It reads the code in pieces, not as a syntax tree: it knows which operator binds
 * tighter and where a statement begins, but not what a name means.
 */
class ExtractVariable(private val highlighter: Highlighter) {
    private val rope = highlighter.rope
    private val language = highlighter.languageAt(0)
    internal val code = CodePieces(highlighter)

    // Whether a line can end a statement, or only a semicolon does.
    private val linesEnd = language == KotlinTokenizer || language is ScriptTokenizer || language == GoTokenizer || language == PythonTokenizer
    private val hasTernary = language != KotlinTokenizer && language != RustTokenizer && language != GoTokenizer && language != PythonTokenizer

    // `if a.b() {`: a header without parentheses.
    private val bareHeaders = language == GoTokenizer || language == RustTokenizer || language == PythonTokenizer

    private val block = if (language == PythonTokenizer) LINE else BLOCK

    // -----------------------------------------------------------------------------------------
    // Which expressions there are
    // -----------------------------------------------------------------------------------------

    /**
     * The expressions around [from] when that is a caret ([until] is the same), the smallest first and without
     * plain names, or the one that is selected exactly; empty where there is none.
     */
    fun expressions(from: Int, until: Int): List<Extraction> {
        val found = LinkedHashMap<IntRange, Extraction>()
        if (from == until) {
            var at = code.at(from)
            while (at >= 0) {
                if (code.closes(at)) at = code.partner(at)
                if (at < 0) break
                val segment = segment(at) ?: break
                addAround(segment, at, exact = false, found)
                at = code.around(at)
                if (at < 0 || code.text(at) == "{" || found.size >= MOST) break
            }
            return found.values.sortedBy { it.until - it.from }
        }
        var start = from
        var end = until
        while (start < end && rope[start].isWhitespace()) start++
        while (end > start && (rope[end - 1].isWhitespace() || rope[end - 1] == ';')) end--
        val at = (0 until code.size).firstOrNull { code.from(it) == start } ?: return emptyList()
        segment(at)?.let { addAround(it, at, exact = true, found) }
        return found.values.filter { it.from == start && it.until == end }
    }

    // The pieces [first] to [last] that belong together: an argument, one side of an assignment, a statement.
    private class Segment(val first: Int, val last: Int)

    private fun segment(at: Int): Segment? {
        if (code.kind(at) == PieceKind.Word && endsSegment(at)) return null
        // On the brace of a block, not of a lambda or an object.
        if (code.text(at) == "{" && language != KotlinTokenizer && !isLiteral(at)) return null
        val open = code.around(at)
        val lines = open < 0 || code.text(open) == "{" && !isLiteral(open)
        var first = at
        while (first > 0) {
            val before = first - 1
            if (code.opens(before) || endsSegment(before) || lines && breaks(before, first)) break
            if (code.closes(before)) {
                val opening = code.partner(before)
                if (opening < 0) return null
                if (code.text(before) == ")" && code.text(opening - 1) in CONTROLS && !bareHeaders) break
                first = opening
            } else {
                first = before
            }
        }
        val word = code.text(first - 1)
        var last = if (code.opens(at)) code.partner(at) else at
        if (last < 0) return null
        while (last + 1 < code.size) {
            val next = last + 1
            if (code.closes(next) || endsSegment(next) || lines && breaks(last, next)) break
            if (code.opens(next)) {
                if (code.text(next) == "{" && bareHeaders && language != PythonTokenizer && isInHeader(next, open)) break
                last = code.partner(next)
                if (last < 0) return null
            } else {
                last = next
            }
        }
        // `for (user in users)`: only what is gone through is a value.
        if (word in LOOPS || word == "(" && code.text(first - 2) in LOOPS || word == "," && language == PythonTokenizer && isInLoop(first - 1, open)) {
            var i = first
            while (i <= last && !(code.kind(i) == PieceKind.Word && (code.text(i) == "in" || code.text(i) == "of"))) i = if (code.opens(i)) code.partner(i) + 1 else i + 1
            if (i <= last) {
                if (at <= i) return null
                first = i + 1
            }
        }
        return if (holdsValue(first, last, open)) Segment(first, last) else null
    }

    // Whether the comma at [at] is one of `for i, name in names`.
    private fun isInLoop(at: Int, open: Int): Boolean {
        var i = at - 1
        while (i > open) {
            if (code.kind(i) == PieceKind.Word) return code.text(i) == "for"
            if (code.closes(i)) i = code.partner(i)
            if (i < 0) return false
            i--
        }
        return false
    }

    // Whether the `{` at [at] ends the header of an `if` or a loop, which has no parentheses in Go and Rust.
    private fun isInHeader(at: Int, open: Int): Boolean {
        var i = at - 1
        while (i > open) {
            if (code.closes(i)) {
                // A block before it ends what was there.
                if (code.text(i) == "}" && (language == RustTokenizer || breaks(i, i + 1))) return false
                i = code.partner(i)
                if (i < 0) return false
            } else if (code.kind(i) == PieceKind.Word && code.text(i) in HEADERS) {
                return true
            } else if (code.text(i) == ";" && language != GoTokenizer || code.text(i) == "=>") {
                return false
            }
            if (i - 1 > open && breaks(i - 1, i)) return false
            i--
        }
        return false
    }

    // Whether what stands around the pieces [first] to [last], in the bracket [open], says that they are a value.
    private fun holdsValue(first: Int, last: Int, open: Int): Boolean {
        val before = first - 1
        val after = code.text(last + 1)
        if (code.isSign(last + 1) && (after in CodeBefore.ASSIGNS || after == "->" || after == "=>")) return false
        if (code.kind(before) == PieceKind.Word && !(open < before && breaks(before, first)) && code.text(before) !in BEFORE_A_VALUE) return false
        if (code.text(before) in CONTROLS && code.text(first) == "(" && !bareHeaders) return false
        if (code.isSign(last + 1) && after == ":" && code.text(before) != "?" && code.text(before) !in BEFORE_A_COLON) return false
        if (code.isSign(before)) when (code.text(before)) {
            "@" -> return false
            ":" -> return language == PythonTokenizer && open >= 0 || isElse(before) || when (code.text(open)) {
                "{" -> language is ScriptTokenizer || language == RustTokenizer || language == GoTokenizer || language == CTokenizer
                "(" -> language == CSharpTokenizer || code.text(open - 1) == "for"
                else -> language == GoTokenizer
            }
        }
        return true
    }

    // Whether the colon at [at] is the one of `a ? b : c`, or of a `case`.
    private fun isElse(at: Int): Boolean {
        var i = at - 1
        while (i >= 0) {
            if (code.text(i) == "?" || code.text(i) == "case" || code.text(i) == "default") return true
            if (code.closes(i)) i = code.partner(i)
            else if (code.opens(i) || code.isSign(i) && (code.text(i) == ";" || code.text(i) == "=")) return false
            if (i < 0) return false
            i--
        }
        return false
    }

    private fun endsSegment(at: Int): Boolean {
        val text = code.text(at)
        return when (code.kind(at)) {
            PieceKind.Word -> text !in CodeBefore.VALUES || text == "with"
            PieceKind.Sign -> text == "," || text == ";" || text == ":" || text == "=>" || text == "->" && language != CTokenizer ||
                text in CodeBefore.ASSIGNS || text == "..." || text == "?" && hasTernary
            else -> false
        }
    }

    // One of the values that operators join: [first] with the signs before it, [core] without them, and
    // in [ends] each piece after which it is a value already: `a`, `a.b`, `a.b(c)` of `a.b(c)`.
    private class Operand(val first: Int, val core: Int, val ends: List<Int>, val isMade: Boolean) {
        val last: Int get() = ends.last()
    }

    private fun addAround(segment: Segment, at: Int, exact: Boolean, found: MutableMap<IntRange, Extraction>) {
        val operands = ArrayList<Operand>()
        // How tight the operator behind each operand binds.
        val levels = ArrayList<Int>()
        val understood = read(segment, operands, levels)
        fun add(first: Int, last: Int, joins: Boolean) {
            val range = code.from(first) until code.until(last)
            if (range !in found) found[range] = Extraction(range.first, range.last + 1, rope.substring(range.first, range.last + 1), first, last, joins)
        }
        var k = operands.indexOfFirst { at >= it.first && at <= it.last }
        if (k >= 0) {
            val operand = operands[k]
            if (at >= operand.core && !operand.isMade) for (end in operand.ends) {
                if (end < at) continue
                if (!exact && found.size >= MOST) break
                val alone = operand.core == end
                // A name is a variable already, and what is in parentheses comes by itself.
                if (alone && (!exact && code.kind(end) == PieceKind.Name || code.kind(end) == PieceKind.Word && code.text(end) != "true" && code.text(end) != "false")) continue
                if (code.opens(operand.core) && code.partner(operand.core) == end && code.text(operand.core) != "[") continue
                add(operand.core, end, joins = false)
            }
            if (operand.first < operand.core) add(operand.first, operand.last, joins = code.isSign(operand.first))
        }
        if (!understood) return
        // On an operator: what it joins.
        if (k < 0) k = operands.indexOfLast { it.last < at }.coerceAtLeast(0)
        for (level in levels.distinct().sortedDescending()) {
            var from = k
            var to = k
            while (from > 0 && levels[from - 1] >= level) from--
            while (to < operands.size - 1 && levels[to] >= level) to++
            if (from == to || at < operands[from].first || at > operands[to].last) continue
            add(operands[from].first, operands[to].last, joins = true)
            // `a + b` of `a + b + c`.
            if (exact) for (end in from + 1 until to) if (levels[end] == level) add(operands[from].first, operands[end].last, joins = true)
        }
    }

    // Whether the pieces [first] to [last] are more than one value with what is called on it: in the middle of
    // others they need parentheses.
    internal fun isJoined(first: Int, last: Int): Boolean {
        val operands = ArrayList<Operand>()
        return !read(Segment(first, last), operands, ArrayList()) || operands.size != 1 || operands[0].first < operands[0].core && !operands[0].isMade
    }

    /** What operators join: the pieces of each of the [operands], where each begins without the signs before it ([cores]), and how tight the operators bind. */
    internal class Joined(val operands: List<IntRange>, val cores: List<Int>, val levels: List<Int>)

    /** What the operators in the pieces [first] to [last] join, or `null` where they are not understood. */
    internal fun joined(first: Int, last: Int): Joined? {
        val operands = ArrayList<Operand>()
        val levels = ArrayList<Int>()
        if (first > last || !read(Segment(first, last), operands, levels)) return null
        return Joined(operands.map { it.first..it.last }, operands.map { it.core }, levels)
    }

    // Reads the operands of [segment] and the operators between them; false where something is not understood,
    // with what was read until then.
    private fun read(segment: Segment, operands: MutableList<Operand>, levels: MutableList<Int>): Boolean {
        val last = segment.last
        var i = segment.first
        var isType = false
        while (i <= last) {
            val first = i
            var isMade = false
            while (i <= last && (code.isSign(i) && code.text(i) in PREFIXES || code.kind(i) == PieceKind.Word && code.text(i) in PREFIX_WORDS)) {
                if (code.text(i) == "new") isMade = true
                i++
            }
            // `(int) x`
            if (i <= last && code.text(i) == "(" && (language == JavaTokenizer || language == CSharpTokenizer || language == CTokenizer)) {
                val next = code.partner(i) + 1
                if (next in (i + 1)..last && (code.kind(next) == PieceKind.Name || code.kind(next) == PieceKind.Value)) i = next
            }
            if (i > last || code.kind(i) == PieceKind.Word && code.text(i) in WORD_LEVELS) return false
            val core = i
            val ends = ArrayList<Int>()
            if (code.opens(i)) i = code.partner(i) + 1 else if (code.isSign(i)) return false else i++
            if (i <= 0) return false
            // `"tea " "and milk"` is one string in Python and C.
            if (code.isString(core)) while (i <= last && code.isString(i)) i++
            while (i <= last) {
                val text = code.text(i)
                if (!code.isSign(i)) break
                if (text in CodeBefore.CHAINS || text == "->" && language == CTokenizer) {
                    if (text != "::") ends += i - 1
                    i++
                    // `a.` that is still to be written.
                    if (i > last) return false
                    if (code.isSign(i)) {
                        i = if (code.text(i) == "<") skipTypes(i, last) else if (code.opens(i)) code.partner(i) + 1 else return false
                        if (i <= 0) return false
                    } else {
                        i++
                    }
                } else if (text == "!!" || (text == "++" || text == "--") && language != GoTokenizer || text == "?" && (language == RustTokenizer || isType) || text == "!" && code.touchesNext(i - 1) && language is ScriptTokenizer) {
                    if (text != "?" || !isType) ends += i - 1
                    i++
                } else if ((text == "(" || text == "[") && code.touchesNext(i - 1)) {
                    // What is called is no value of its own.
                    if (text == "[") ends += i - 1
                    i = code.partner(i) + 1
                } else if (text == "!" && language == RustTokenizer && code.touchesNext(i - 1) && code.opens(i + 1)) {
                    i = code.partner(i + 1) + 1
                } else if (text == "{" && (isMade || language != JavaTokenizer && language != CSharpTokenizer) && code.line(i) == code.lastLine(i - 1)) {
                    i = code.partner(i) + 1
                } else if (text == "<") {
                    val after = skipTypes(i, last)
                    if (after < 0 || !isType && !isMade && code.text(after) != "(" && code.text(after) != "{") break
                    i = after
                } else {
                    break
                }
                if (i <= 0) return false
            }
            // `Pair<1` of `Pair<1, 2>(a, b)`: no comparison.
            if (isInTypes(i, segment)) return false
            ends += i - 1
            operands += Operand(first, core, ends, isMade)
            if (i > last) return true
            val text = code.text(i)
            val word = code.kind(i) == PieceKind.Word
            isType = word && (text == "as" || text == "is" || text == "instanceof")
            val level = when {
                word && text == "not" && code.text(i + 1) == "in" -> {
                    i++
                    WORD_LEVELS.getValue("in")
                }
                word -> WORD_LEVELS[text] ?: return false
                code.kind(i) == PieceKind.Name -> if (language == KotlinTokenizer) INFIX else return false
                // `!in`, `!is`
                text == "!" && code.kind(i + 1) == PieceKind.Word -> {
                    i++
                    isType = code.text(i) == "is"
                    WORD_LEVELS[code.text(i)] ?: return false
                }
                (text == "<" || text == ">") && code.text(i + 1) == text && code.touchesNext(i) -> {
                    i++
                    if (language == GoTokenizer) GO_TIMES else SHIFT
                }
                // Python, Go and Rust compare after they have put the bits together, the others before.
                (text == "&" || text == "^" || text == "|") && language == GoTokenizer -> if (text == "&") GO_TIMES else GO_TIMES - 1
                (text == "&" || text == "^" || text == "|") && (language == PythonTokenizer || language == RustTokenizer) -> if (text == "&") INFIX + 1 else INFIX
                else -> LEVELS[text] ?: return false
            }
            i++
            // `as?`
            if (isType && code.text(i) == "?") i++
            levels += level
        }
        return false
    }

    // Whether the angle bracket at [at] is one around types, a comma of which ended or began the segment.
    private fun isInTypes(at: Int, segment: Segment): Boolean = code.isSign(at) && code.touchesNext(at - 1) && code.touchesNext(at) &&
        (code.text(at) == "<" && code.text(segment.last + 1) == "," || code.text(at) == ">" && code.text(segment.first - 1) == ",")

    // Past the `<Int, String>` that begins at [at], or -1 where that is a comparison.
    private fun skipTypes(at: Int, last: Int): Int {
        var depth = 0
        var i = at
        while (i <= last) {
            val text = code.text(i)
            when {
                code.kind(i) == PieceKind.Value -> return -1
                text == "<" -> depth++
                text == ">" -> if (--depth == 0) return i + 1
                code.isSign(i) && text !in CodeBefore.TYPE_SIGNS -> return -1
            }
            i++
        }
        return -1
    }

    // -----------------------------------------------------------------------------------------
    // Where the variable goes
    // -----------------------------------------------------------------------------------------

    // The statement from piece [first] on, in the block that [open] opens (-1 for none).
    private class Statement(val first: Int, val open: Int)

    private class Refused(val why: String) : Exception(why)

    /** Why there is no place for a variable before the statement of [expression], or `null` where there is one. */
    fun refusal(expression: Extraction): String? = try {
        statement(expression)
        null
    } catch (refused: Refused) {
        refused.why
    }

    private fun statement(expression: Extraction): Statement {
        var i = expression.first
        while (true) {
            val open = code.around(i)
            if (open >= 0 && (code.text(open) != "{" || isLiteral(open))) {
                val before = code.text(open - 1)
                val behind = code.text(code.partner(open) + 1)
                if (behind == "=>" || behind == "->" && language != CTokenizer) throw Refused(block)
                if (code.kind(open - 1) == PieceKind.Word && before in DECLARES) throw Refused(PLACE)
                if (before == "@" || before == "#" || before == "!" && code.text(open - 2) == "#") throw Refused(PLACE)
                // What a comprehension goes through has a name only in it.
                if (language == PythonTokenizer && holds(open + 1, code.partner(open), "for")) throw Refused(block)
                if (code.text(open) == "(" && (before == "while" || before == "for" && holds(open + 1, code.partner(open), ";"))) throw Refused(LOOP)
                begin(i, open, inBlock = false)
                i = open
                continue
            }
            val first = begin(i, open, inBlock = true)
            check(first, i, open)
            return Statement(first, open)
        }
    }

    // Where what [at] is in begins, in the bracket [open].
    private fun begin(at: Int, open: Int, inBlock: Boolean): Int {
        var first = at
        while (first - 1 > open) {
            val before = first - 1
            val text = code.text(before)
            // `if (ready) user.save()`: before that it would not depend on the condition.
            if (inBlock && isBehindCondition(before) && code.text(first) != "{" && !(text == "else" && code.text(first) == "if")) throw Refused(block)
            if (inBlock && breaks(before, first)) break
            if (code.closes(before)) {
                val opening = code.partner(before)
                if (opening < 0) throw Refused(block)
                first = opening
                continue
            }
            if (inBlock && text == ";" && !(language == GoTokenizer && isInHeader(before, open))) break
            if (code.isSign(before) && (text == "=>" || text == "->" && language != CTokenizer)) {
                if (inBlock && isLambdaArrow(before, open)) break
                throw Refused(block)
            }
            if (language == RustTokenizer && text == "|" && isClosure(before, open)) throw Refused(block)
            if (code.kind(before) == PieceKind.Word) {
                if (text == "lambda") throw Refused(block)
            }
            first = before
        }
        return first
    }

    // Whether a variable can stand before the statement from [first] on, which has the expression at [expression] in it.
    private fun check(first: Int, expression: Int, open: Int) {
        val word = code.text(first)
        if (word == "while" || word == "for" && language == GoTokenizer && expression > first && !holds(first, expression, "range")) throw Refused(LOOP)
        // In JavaScript `type` is a name nearly everywhere.
        if (word == "type" || word == "export" && code.text(first + 1) == "type") throw Refused(PLACE)
        if (word == "elif" || word == "else") throw Refused(block)
        if (language == PythonTokenizer && word in PYTHON_HEADERS && holds(first, expression, ":")) throw Refused(block)
        var i = first
        while (i < expression) {
            // In C `struct cup tea = pour();` declares no type, in Go `[]struct{ name string }` none that has a name.
            if (code.kind(i) == PieceKind.Word && code.text(i) in DECLARES && language != CTokenizer && !(language == GoTokenizer && code.text(i) in GO_TYPES)) {
                // `fun total() = price * count` can have a block instead.
                throw Refused(if (language == KotlinTokenizer && holds(i, expression, "=")) block else PLACE)
            }
            i = if (code.opens(i) && code.partner(i) in i until expression) code.partner(i) + 1 else i + 1
        }
        // `const { size = 1 } = cup`, `if let Some(cup) = next`: what is before the sign gets a value there.
        for (at in first until expression) if (code.kind(at) == PieceKind.Word && code.text(at) in NAMING && code.around(at) == open && !holds(at, expression, "=")) throw Refused(PLACE)
        // A property's own `get() = first + last`.
        if (language == KotlinTokenizer && (word == "get" || word == "set") && code.text(first + 1) == "(") throw Refused(block)
        if (word == "case" || word == "default") throw Refused(block)
        // `1, last + 1 -> `: what the branches of a `when` or a `match` are asked by.
        if (open >= 0 && isOfBranches(open)) throw Refused(PLACE)
        if (open < 0) {
            if (language != KotlinTokenizer && language != PythonTokenizer && language !is ScriptTokenizer) throw Refused(PLACE)
        } else if (isType(open) && language != KotlinTokenizer) {
            throw Refused(PLACE)
        }
        if (language == PythonTokenizer && !isFirstOnLine(first)) throw Refused(block)
    }

    internal fun isFirstOnLine(at: Int): Boolean = rope.substring(rope.lineStart(code.line(at)), code.from(at)).isBlank()

    // Whether [text] stands between the pieces [from] and [until], not in brackets.
    private fun holds(from: Int, until: Int, text: String): Boolean {
        var i = from
        while (i < until) {
            if (code.text(i) == text && code.kind(i) != PieceKind.Value) return true
            i = if (code.opens(i) && code.partner(i) >= 0) code.partner(i) + 1 else i + 1
        }
        return false
    }

    // Whether piece [at] ends a condition, or is an `else`, whose statement may stand there without braces.
    internal fun isBehindCondition(at: Int): Boolean {
        if (code.kind(at) == PieceKind.Word) return code.text(at) == "else" || code.text(at) == "do"
        if (code.text(at) != ")" || !code.isSign(at) || bareHeaders) return false
        val word = code.partner(at) - 1
        // The end of `do { } while (more)`.
        return code.text(word) in CONTROLS && code.kind(word) == PieceKind.Word && !(code.text(word) == "while" && code.text(word - 1) == "}")
    }

    // Whether the `{` at [open] begins the branches of Kotlin's `when` or Rust's `match`.
    internal fun isOfBranches(open: Int): Boolean = when (language) {
        KotlinTokenizer -> code.text(open - 1) == "when" || code.text(open - 1) == ")" && code.text(code.partner(open - 1) - 1) == "when"
        RustTokenizer -> {
            var i = open - 1
            while (i >= 0 && code.text(i) != ";" && code.text(i) != "{" && code.text(i) != "}" && code.text(i) != "=>" && code.text(i) != "match") i = if (code.closes(i)) code.partner(i) - 1 else i - 1
            i >= 0 && code.text(i) == "match" && code.kind(i) == PieceKind.Word
        }
        else -> false
    }

    // Whether the arrow at [at] ends the parameters of the Kotlin lambda that [open] begins.
    internal fun isLambdaArrow(at: Int, open: Int): Boolean {
        if (language != KotlinTokenizer || open < 0) return false
        if (isOfBranches(open)) return false
        for (i in open + 1 until at) if (code.isSign(i) && code.text(i) !in LAMBDA_PARAMETERS) return false
        return true
    }

    // Whether the `|` at [at] ends the parameters of a closure: another one begins them.
    private fun isClosure(at: Int, open: Int): Boolean {
        var i = at - 1
        while (i > open) {
            if (code.text(i) == "|" && (code.opens(i - 1) || code.text(i - 1) in CLOSURE_AFTER)) return true
            if (code.text(i) == ";") return false
            i--
        }
        return code.text(at - 1) == "|"
    }

    // Whether the `{` at [open] begins values, not statements.
    internal fun isLiteral(open: Int): Boolean {
        val before = code.text(open - 1)
        return when {
            language == KotlinTokenizer -> false
            language == PythonTokenizer -> true
            before == ":" && isCase(open - 1) -> false
            language is ScriptTokenizer -> code.isSign(open - 1) && before in LITERAL_AFTER || before == "return" || before in NAMING
            language == GoTokenizer -> code.isSign(open - 1) && before in LITERAL_AFTER || code.touchesNext(open - 1) && before != ")" && before != "struct" && before != "interface"
            language == RustTokenizer -> code.kind(open - 1) != PieceKind.Sign && before.isNotEmpty() && before[0].isUpperCase() && code.text(open + 2) in FIELD_BEHIND && !isType(open)
            before == "=" || before == "," || before == "{" && language == CTokenizer -> true
            else -> {
                // `new Cup { Size = 1 }`, `new int[] { 1 }`
                var i = open - 1
                while (i >= 0 && (code.closes(i) || !code.isSign(i) || code.text(i) in CodeBefore.TYPE_SIGNS || code.text(i) == "<" || code.text(i) == ">")) {
                    if (code.text(i) == "new") return language == CSharpTokenizer || code.text(open - 1) == "]"
                    if (code.closes(i)) i = code.partner(i)
                    i--
                }
                false
            }
        }
    }

    // Whether the colon at [at] ends a `case`.
    internal fun isCase(at: Int): Boolean {
        var i = at - 1
        while (i >= 0 && !(code.isSign(i) && (code.text(i) in "{};?"))) {
            if (code.text(i) == "case" || code.text(i) == "default") return true
            i = if (code.closes(i)) code.partner(i) - 1 else i - 1
        }
        return false
    }

    // Whether the `{` at [open] begins the members of a type.
    internal fun isType(open: Int): Boolean {
        var i = open - 1
        while (i >= 0) {
            val text = code.text(i)
            if (text == ";" || text == "{" || text == "}" || text == "=>" || i < open - 1 && breaks(i, i + 1)) return false
            if (code.kind(i) == PieceKind.Word && text in TYPES) return true
            if (code.closes(i)) i = code.partner(i)
            if (i < 0) return false
            i--
        }
        return false
    }

    // Whether a statement ends between the pieces [last] and [first], which follow each other, because a line does.
    internal fun breaks(last: Int, first: Int): Boolean {
        if (code.lastLine(last) >= code.line(first)) return false
        // `ready and \`
        if (language == PythonTokenizer) return !rope.line(code.lastLine(last)).endsWith('\\')
        val next = code.text(first)
        if (code.text(last) == "}" && code.kind(first) == PieceKind.Word && next in GOES_ON) return false
        if (!linesEnd) return code.text(last) == "}" && (!code.isSign(first) || next in STARTS)
        if (code.isSign(first)) {
            if (next in CodeBefore.CHAINS || next == ":") return false
            if (next in CodeBefore.JOINS && language is ScriptTokenizer) return false
            if (language == KotlinTokenizer && next in CodeBefore.KOTLIN_JOINS) return false
        }
        if (code.kind(first) == PieceKind.Word && next == "else" && language == KotlinTokenizer) return false
        val end = code.text(last)
        if (code.kind(last) == PieceKind.Word) return end !in CodeBefore.VALUES || end in CodeBefore.STANDS_ALONE
        return !(code.isSign(last) && (end in CodeBefore.CHAINS || end in CodeBefore.JOINS || code.opens(last) || end in CodeBefore.ASSIGNS || end == ","))
    }

    // -----------------------------------------------------------------------------------------
    // What is written
    // -----------------------------------------------------------------------------------------

    /**
     * Where the same as [expression] stands from its statement to the end of the block, itself among them. Whether
     * it still has the same value there only the reader knows.
     */
    fun occurrences(expression: Extraction): List<IntRange> = find(expression, statement(expression)).map { code.from(it) until code.until(it + expression.last - expression.first) }

    // Where the block ends that the statement of piece [at] is in, as a piece: Python's says it by how far its lines are in.
    internal fun end(at: Int, open: Int): Int {
        if (language != PythonTokenizer) return end(open)
        val indent = indentOf(at)
        for (i in at + 1 until code.size) if (code.line(i) != code.line(i - 1) && indentOf(i) < indent && code.around(i) < 0) return i
        return code.size
    }

    internal fun indentOf(at: Int): Int = rope.line(code.line(at)).let { it.length - it.trimStart().length }

    internal fun end(open: Int): Int = if (open < 0) code.size else code.partner(open).let { if (it < 0) code.size else it }

    private fun find(expression: Extraction, statement: Statement): List<Int> {
        val count = expression.last - expression.first + 1
        val end = end(statement.first, statement.open)
        val found = ArrayList<Int>()
        var i = statement.first
        while (i + count <= end) {
            if (i == expression.first || (0 until count).all { same(i + it, expression.first + it) } && standsAlone(i, i + count - 1, expression.joins)) {
                found += i
                i += count
            } else {
                i++
            }
        }
        return found
    }

    private fun same(a: Int, b: Int): Boolean = code.kind(a) == code.kind(b) && code.text(a) == code.text(b) &&
        (!code.isString(a) || rope.substring(code.from(a), code.until(a)) == rope.substring(code.from(b), code.until(b)))

    // Whether the pieces [first] to [last] are a value of their own there, not the end or the beginning of another.
    internal fun standsAlone(first: Int, last: Int, joins: Boolean): Boolean {
        val before = code.text(first - 1)
        val after = code.text(last + 1)
        // `fun boil(4)`, `Cup boil(4)`: declared there.
        if (first > 0 && !breaks(first - 1, first)) {
            if (code.kind(first - 1) == PieceKind.Word && before !in BEFORE_A_VALUE && before !in CodeBefore.VALUES) return false
            if (code.kind(first - 1) == PieceKind.Name && language != KotlinTokenizer) return false
        }
        if (code.isSign(first - 1) && (before in CodeBefore.CHAINS || before == "->" && language == CTokenizer || before == "@")) return false
        if (code.isSign(last + 1)) {
            if (after in CodeBefore.ASSIGNS || after == "++" || after == "--") return false
            if ((after == "(" || after == "{" && language == KotlinTokenizer && code.kind(last) == PieceKind.Name) && !breaks(last, last + 1)) return false
        }
        if (!joins) return true
        val open = code.around(first)
        val lines = open < 0 || code.text(open) == "{"
        return (first == 0 || code.opens(first - 1) || endsSegment(first - 1) || lines && breaks(first - 1, first)) &&
            (last + 1 >= code.size || code.closes(last + 1) || endsSegment(last + 1) || lines && breaks(last, last + 1) || after == "{")
    }

    /** Makes a variable of [expression], which takes its place, or with [all] that of each of its [occurrences]. */
    fun extract(expression: Extraction, all: Boolean): Extracted {
        val statement = statement(expression)
        val name = nameFor(expression, statement)
        // In parentheses it could go over lines that end it now.
        val declared = declaration(name, if (goesOverLines(expression)) "(${expression.text})" else expression.text)
        val at = declared.indexOf(name)
        val start = code.from(statement.first)
        val places = if (all) find(expression, statement) else listOf(expression.first)
        val count = expression.last - expression.first
        // `users.first()` alone on its line: it gets a name, and there is nothing else to do.
        val next = expression.last + 1
        val isWhole = expression.first == statement.first &&
            (next >= end(statement.open) || code.text(next) == ";" || breaks(expression.last, next))
        val edits = ArrayList<Edit>()
        val names = ArrayList<IntRange>()
        var shift = 0
        fun put(from: Int, until: Int, text: String, nameAt: List<Int>) {
            for (place in nameAt) names += (from + shift + place) until (from + shift + place + name.length)
            edits += Edit(from, until, text)
            shift += text.length - (until - from)
        }
        val gap = if (isFirstOnLine(statement.first)) "\n" + rope.substring(rope.lineStart(code.line(statement.first)), start) else if (declared.endsWith(";")) " " else "; "
        val before = declared + gap
        if (isWhole) {
            put(start, if (code.text(next) == ";" && declared.endsWith(";")) code.until(next) else expression.until, declared, listOf(at))
        } else if (places.first() == statement.first) {
            put(start, code.until(statement.first + count), before + name, listOf(at, before.length))
        } else {
            put(start, start, before, listOf(at))
        }
        for (place in places) if (place != statement.first) put(code.from(place), code.until(place + count), name, listOf(0))
        return Extracted(edits, names)
    }

    private fun goesOverLines(expression: Extraction): Boolean {
        if (!linesEnd) return false
        var i = expression.first
        while (i < expression.last) {
            if (code.opens(i)) i = code.partner(i)
            if (i < expression.first || i >= expression.last) return false
            if (breaks(i, i + 1)) return true
            i++
        }
        return false
    }

    private fun declaration(name: String, value: String): String = when (language) {
        KotlinTokenizer -> "val $name = $value"
        JavaTokenizer, CSharpTokenizer -> "var $name = $value;"
        CTokenizer -> "auto $name = $value;"
        is ScriptTokenizer -> "const $name = $value" + if (Postfixes.usesSemicolons(rope, language)) ";" else ""
        GoTokenizer -> "$name := $value"
        RustTokenizer -> "let $name = $value;"
        else -> "$name = $value"
    }

    // A name that says what the expression is, and that nothing in the function has yet.
    private fun nameFor(expression: Extraction, statement: Statement): String {
        val lone = expression.first == expression.last
        val said = when {
            expression.joins -> "value"
            lone && code.isString(expression.first) -> "text"
            lone && code.kind(expression.first) == PieceKind.Value -> "number"
            else -> Postfixes.nameFor(expression.text).let { if (it == "name" && !expression.text.endsWith("name") && !expression.text.contains("Name")) "value" else it }
        }
        val fits = if (said.length > 1 && said.drop(1).none { it.isLowerCase() } && said.any { it == '_' || it.isUpperCase() }) camelCase(said) else said
        val name = if (isKeyword(fits)) "value" else fits
        var from = statement.first
        var open = statement.open
        while (open >= 0 && !isType(open)) {
            from = open
            open = code.around(open)
        }
        // Up to the function's own name: its parameters are names as well.
        while (from > 0 && code.text(from - 1).let { it != ";" && it != "{" && it != "}" }) from = if (code.closes(from - 1)) code.partner(from - 1).coerceAtLeast(0) else from - 1
        val taken = HashSet<String>()
        for (i in from until end(statement.open)) if (code.kind(i) == PieceKind.Name && code.text(i - 1) !in CodeBefore.CHAINS && !(code.text(i - 1) == "->" && language == CTokenizer)) taken += code.text(i)
        if (name !in taken) return name
        var n = 1
        while ("$name$n" in taken) n++
        return "$name$n"
    }

    private fun isKeyword(name: String): Boolean = Tokens().let { language.tokenize(name, 0, it); it.kind(0) == TokenKind.Keyword }

    // `maxSize` of `mAX_SIZE`; Python and Rust write `max_size`.
    private fun camelCase(name: String): String {
        val lower = name.lowercase()
        if (language == PythonTokenizer || language == RustTokenizer) return lower
        return lower.split('_').filter { it.isNotEmpty() }.withIndex().joinToString("") { (i, part) -> if (i == 0) part else part.replaceFirstChar { it.uppercase() } }
    }

    companion object {
        /** Whether expressions of the language [tokenizer] reads can become variables. */
        fun knows(tokenizer: Tokenizer): Boolean = Postfixes.of(tokenizer).isNotEmpty()

        private const val BLOCK = "Put braces around this statement first"
        private const val LINE = "Give this statement lines of its own first"
        private const val LOOP = "The loop works this out again each time"
        private const val PLACE = "No variable can be declared here"
        // More of them around one caret are no help in a list.
        private const val MOST = 40

        private val CONTROLS = setOf("if", "while", "for", "foreach", "using", "lock", "switch", "when", "catch", "synchronized", "with")
        private val HEADERS = setOf("if", "while", "for", "match", "switch")
        private val LOOPS = setOf("for", "foreach")
        private val PYTHON_HEADERS = setOf("if", "for", "while", "with", "try", "except", "def", "class", "match", "case")
        private val GOES_ON = setOf("else", "catch", "finally", "while")

        // The words that a value can follow, and those of them after which it can end with a colon.
        private val BEFORE_A_VALUE = setOf(
            "return", "throw", "else", "do", "if", "elif", "while", "match", "switch", "case", "range", "raise", "assert", "yield", "with", "when", "in",
        )
        private val BEFORE_A_COLON = setOf("if", "elif", "while", "case", "in", "match", "with")

        // The signs that a statement can start with below a block.
        private val STARTS = setOf("(", "{", "*", "&", "!", "++", "--", "@")

        private val DECLARES = setOf(
            "fun", "function", "class", "interface", "enum", "record", "struct", "constructor", "fn", "func", "def", "trait", "impl",
            "import", "package", "namespace", "use", "typealias",
        )
        private val GO_TYPES = setOf("struct", "interface")
        private val TYPES = setOf("class", "interface", "enum", "record", "struct", "trait", "impl", "namespace", "mod", "object", "use", "import")
        private val NAMING = setOf("let", "const", "var", "val")
        private val FIELD_BEHIND = setOf(":", ",", "}")
        private val LAMBDA_PARAMETERS = setOf(",", ":", "(", ")", "<", ">", ".", "?", "->")
        private val CLOSURE_AFTER = setOf(",", "=", "move", "return", "=>")
        private val LITERAL_AFTER = setOf("(", ",", "{", "=", ":=", ":", "[", "?", "&&", "||", "??", "...")

        private val PREFIXES = setOf("!", "-", "+", "~", "&", "*", "++", "--")
        private val PREFIX_WORDS = setOf("new", "await", "typeof", "sizeof", "mut", "move", "not")

        // Which operators bind tighter: the larger number.
        internal const val SHIFT = 10
        private const val INFIX = 8
        private const val GO_TIMES = 12
        private val LEVELS = HashMap<String, Int>().apply {
            put("**", 13)
            for (sign in listOf("*", "/", "%")) put(sign, 12)
            for (sign in listOf("+", "-")) put(sign, 11)
            for (sign in listOf("..", "..<", "..=")) put(sign, 9)
            for (sign in listOf("?:", "??")) put(sign, 7)
            for (sign in listOf("<", ">", "<=", ">=")) put(sign, 6)
            for (sign in listOf("==", "!=", "===", "!==")) put(sign, 5)
            for (sign in listOf("&", "^", "|")) put(sign, 4)
            put("&&", 3)
            put("||", 2)
        }
        private val WORD_LEVELS = mapOf("as" to 14, "in" to 7, "is" to 7, "instanceof" to 6, "and" to 3, "or" to 2)
    }
}
