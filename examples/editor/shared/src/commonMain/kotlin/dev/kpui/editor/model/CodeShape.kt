package dev.kpui.editor.model

/**
 * Where the statements, the functions and the loops of a text begin and end, for a refactoring that moves more
 * than one expression. It reads [CodePieces] as [ExtractVariable] does, so it knows brackets, lines and words, but no types.
 */
internal class CodeShape(val highlighter: Highlighter) {
    val rope = highlighter.rope
    val language = highlighter.languageAt(0)
    val statements = ExtractVariable(highlighter)
    val code = statements.code

    private val isPython = language == PythonTokenizer

    // Whether a line can end a statement, or only a semicolon does.
    val linesEnd = language == KotlinTokenizer || language is ScriptTokenizer || language == GoTokenizer || isPython
    private val parents = IntArray(code.size)
    private val types = HashMap<Int, Boolean>()
    private val blocks = HashMap<Int, Boolean>()

    init {
        val open = ArrayList<Int>()
        for (i in 0 until code.size) {
            val opening = if (code.closes(i)) code.partner(i) else -1
            if (opening >= 0) while (open.isNotEmpty() && open.last() >= opening) open.removeAt(open.lastIndex)
            parents[i] = open.lastOrNull() ?: -1
            if (code.opens(i)) open += i
        }
    }

    /** The bracket that piece [at] is in, or -1. A closing bracket is in the same as the one it closes. */
    fun parent(at: Int): Int = if (at in parents.indices) parents[at] else -1

    fun isWord(at: Int, word: String): Boolean = code.kind(at) == PieceKind.Word && code.text(at) == word

    fun isSign(at: Int, sign: String): Boolean = code.isSign(at) && code.text(at) == sign

    fun isName(at: Int): Boolean = code.kind(at) == PieceKind.Name

    /** The piece behind [at], or behind the bracket that it opens. */
    fun after(at: Int): Int = if (code.opens(at) && code.partner(at) > at) code.partner(at) + 1 else at + 1

    /** The piece before [at], or the bracket that it ends with. */
    fun before(at: Int): Int = if (code.closes(at - 1) && code.partner(at - 1) >= 0) code.partner(at - 1) else at - 1

    /** Whether the `{` at [open] begins the members of a type. */
    fun isType(open: Int): Boolean = types.getOrPut(open) { open >= 0 && code.text(open) == "{" && statements.isType(open) && !isConstraint(open) }

    // `where T : class {` of a method in C#.
    private fun isConstraint(open: Int): Boolean {
        if (language != CSharpTokenizer) return false
        var i = open - 1
        while (i >= 0 && !(code.isSign(i) && code.text(i).let { it == ";" || it == "{" || it == "}" })) {
            if (code.kind(i) == PieceKind.Word && code.text(i) in TYPES && !isSign(i - 1, ":") && !isSign(i - 1, ",")) return false
            i = if (code.closes(i) && code.partner(i) >= 0) code.partner(i) - 1 else i - 1
        }
        return true
    }

    /** Whether statements stand in the bracket [open], -1 for the text itself. */
    fun isBlock(open: Int): Boolean = open < 0 || blocks.getOrPut(open) {
        code.text(open) == "{" && !isType(open) && !statements.isLiteral(open) && !statements.isOfBranches(open) && !isPython
    }

    /** Whether a statement ends between the pieces [last] and [first], because a line does. */
    fun breaks(last: Int, first: Int): Boolean {
        if (code.lastLine(last) >= code.line(first)) return false
        if (statements.isBehindCondition(last)) return false
        // A loop of its own, or the end of `do { } while (more)`.
        if (code.text(last) == "}" && isWord(first, "while")) return !isWord(code.partner(last) - 1, "do")
        // Words that say all there is to say, and types at the end of a declaration.
        if (linesEnd && code.kind(last) == PieceKind.Word && (code.text(last) in ENDS || language == GoTokenizer && !code.isSign(first))) return true
        // `cup ?: return@boil`: nothing of the next line is given back.
        if (language == KotlinTokenizer && isSign(last, "@") && code.touchesNext(last - 1) && (isWord(last - 1, "return") || isWord(last - 1, "break") || isWord(last - 1, "continue"))) return true
        // An attribute of the next member.
        if (language == CSharpTokenizer && code.text(last) == "}" && isSign(first, "[")) return true
        return statements.breaks(last, first)
    }

    /** Whether a statement begins with piece [at]; one behind an `if` without braces is a part of that one. */
    fun begins(at: Int): Boolean {
        val open = parent(at)
        if (at >= code.size || !isBlock(open) || code.closes(at)) return false
        if (at == open + 1) return true
        val before = at - 1
        // `if (cold) boil(); else pour();`
        if (statements.isBehindCondition(before) || !isPython && isWord(at, "else")) return false
        if (breaks(before, at)) return true
        if (!code.isSign(before)) return false
        return when (code.text(before)) {
            ";" -> !isInHeader(before)
            "}" -> !linesEnd && !code.isSign(at) && code.text(at) !in GOES_ON
            "->" -> language == KotlinTokenizer && statements.isLambdaArrow(before, open)
            ":" -> !isPython && statements.isCase(before)
            else -> false
        }
    }

    // Whether the semicolon at [at] parts what Go has between a `for`, an `if` or a `switch` and its block.
    private fun isInHeader(at: Int): Boolean {
        if (language != GoTokenizer) return false
        var i = at
        while (i - 1 > parent(at)) {
            val before = before(i)
            if (code.kind(before) == PieceKind.Word && code.text(before).let { it == "for" || it == "if" || it == "switch" }) return true
            if (isSign(before, "{") && controlOf(before) != null || breaks(i - 1, i)) return false
            i = before
        }
        return false
    }

    /** Where the statement begins that piece [at] is in, no further out than the bracket around it. */
    fun beginOf(at: Int): Int {
        var i = if (code.closes(at) && code.partner(at) >= 0) code.partner(at) else at
        while (i > 0 && !begins(i) && i - 1 > parent(at)) i = before(i)
        return i
    }

    /** The last piece of the statement that piece [at] is in, its semicolon among them. */
    fun endOf(at: Int): Int {
        if (isPython) return endOfLines(at)
        var i = at
        while (true) {
            if (code.opens(i)) i = code.partner(i).also { if (it < 0) return code.size - 1 }
            val next = i + 1
            if (next >= code.size || code.closes(next)) return i
            if (isSign(next, ";") && isWord(next + 1, "else")) {
                i = next + 1
                continue
            }
            if (isSign(next, ";")) {
                if (!isInHeader(next)) return next
                i = next + 1
                if (i >= code.size || code.closes(i)) return next
                continue
            }
            if (begins(next) || !isBlock(parent(next)) && (isSign(next, ",") || isType(parent(next)) && breaks(i, next))) return i
            i = next
        }
    }

    // Python's: with the lines that stand further in, and the `else` that belongs to them.
    private fun endOfLines(at: Int): Int {
        val first = beginOf(at)
        val indent = statements.indentOf(first)
        var last = at
        for (i in at + 1 until code.size) {
            if (begins(i) && (statements.isFirstOnLine(i) || isSign(i - 1, ";"))) {
                val own = statements.indentOf(i)
                if (own < indent || own == indent && code.text(i) !in PYTHON_GOES_ON) return last
            }
            last = i
        }
        return last
    }

    /** The first piece of a line, in Python: where a statement stands that others can hang from. */
    fun isLine(at: Int): Boolean = begins(at) && statements.isFirstOnLine(at)

    // -----------------------------------------------------------------------------------------
    // Functions and loops
    // -----------------------------------------------------------------------------------------

    /**
     * What `return` leaves around piece [at], as the first piece of its body's block: the `{` of a function, or in
     * Python the `def`; -1 where there is none. A lambda in Kotlin is none, since `return` goes through it.
     */
    fun functionAround(at: Int): Int {
        if (isPython) return headerAround(at) { code.text(it) == "def" }
        var open = parent(at)
        while (open >= 0) {
            if (isFunctionBody(open)) return open
            open = parent(open)
        }
        return -1
    }

    /** In Python the nearest line above piece [at] that it hangs from and whose word [fits], or -1. */
    fun headerAround(at: Int, fits: (Int) -> Boolean): Int {
        if (at >= code.size) return -1
        var line = at
        while (line > 0 && !isLine(line)) line--
        var indent = statements.indentOf(line)
        // In its own header: `def f(a=b):`.
        var i = line - 1
        while (i >= 0) {
            if (isLine(i) && statements.indentOf(i) < indent) {
                indent = statements.indentOf(i)
                val word = if (isWord(i, "async")) i + 1 else i
                if (fits(word)) return word
            }
            i--
        }
        return -1
    }

    /** Whether the `{` at [open] begins the body of a function that `return` leaves. */
    fun isFunctionBody(open: Int): Boolean {
        if (code.text(open) != "{" || isType(open)) return false
        val before = open - 1
        if (language == KotlinTokenizer) return headerWord(open) in KOTLIN_FUNCTIONS && !holdsAssignment(open)
        if (isType(parent(open)) || code.isSign(before) && (code.text(before) == "=>" || code.text(before) == "->")) return true
        return when (language) {
            GoTokenizer -> headerWord(open) == "func"
            else -> {
                if (headerWord(open) == "function" || language == CSharpTokenizer && code.kind(before) == PieceKind.Word && code.text(before) in ACCESSORS) return true
                // `boil(cups) {`, as a method in an object or a function in a function.
                val name = if (isSign(before, ")")) code.partner(before) - 1 else return false
                isName(name) && !isWord(name - 1, "new")
            }
        }
    }

    // `fun boil() = water.apply {`
    private fun holdsAssignment(open: Int): Boolean {
        var i = open
        val outer = parent(open)
        while (i - 1 > outer && !begins(i)) {
            i = before(i)
            if (isSign(i, "=")) return true
            if (code.text(i) in KOTLIN_FUNCTIONS) return false
        }
        return false
    }

    // The word that says what the block at [open] is: `fun`, `get`, `init`, the last one of its statement that is not in brackets.
    private fun headerWord(open: Int): String {
        var i = open
        val outer = parent(open)
        while (i - 1 > outer) {
            i = before(i)
            val text = code.text(i)
            if (code.kind(i) != PieceKind.Value && !code.isSign(i) && text in HEADS && !isSign(i - 1, ".")) return text
            if (isSign(i, ";") || isSign(i, "}") || isSign(i, "{") || isSign(i, ",") || isSign(i, "=>")) return ""
            if (begins(i) || isType(outer) && i - 1 > outer && breaks(i - 1, i)) return ""
        }
        return ""
    }

    /** The word that the control statement of the `{` at [open] begins with (`for`, `else`), or `null` for another block. */
    fun controlOf(open: Int): String? {
        val before = open - 1
        if (code.kind(before) == PieceKind.Word && code.text(before) in WITHOUT_CONDITION) return code.text(before)
        if (isSign(before, ")") && code.partner(before) > 0) {
            val word = code.partner(before) - 1
            if (code.kind(word) == PieceKind.Word && code.text(word) in CONTROLS) return code.text(word)
            // `for await (const cup of cups) {`
            if (isWord(word, "await") && isWord(word - 1, "for")) return "for"
        }
        if (language == GoTokenizer) {
            var i = open
            val outer = parent(open)
            while (i - 1 > outer) {
                i = before(i)
                if (code.kind(i) == PieceKind.Word && code.text(i) in CONTROLS) return code.text(i)
                if (isWord(i, "func") || i < open - 1 && isSign(i, "}")) return null
                if (begins(i)) return null
            }
        }
        return null
    }

    /** What the loop, the condition or the `switch` whose word is at [word] goes through, as the pieces of its body. */
    fun bodyOf(word: Int): IntRange {
        if (isPython) {
            var i = word
            while (i < code.size && !isSign(i, ":")) i = after(i)
            return i + 1..endOf(word)
        }
        if (code.text(word) == "do") return word + 1..after(word + 1)
        if (language == GoTokenizer) {
            var i = word + 1
            while (i < code.size && !(isSign(i, "{") && isBlock(i) && controlOf(i) != null)) i = after(i)
            return i..after(i)
        }
        var i = word + 1
        while (i < code.size && !isSign(i, "(")) i++
        val body = after(i)
        return body..if (isSign(body, "{")) maxOf(body, code.partner(body)) else endOf(minOf(body, code.size - 1))
    }

    // -----------------------------------------------------------------------------------------
    // Types
    // -----------------------------------------------------------------------------------------

    /** The piece behind the type that begins at [from]. */
    fun endOfType(from: Int): Int {
        var i = from
        // Whether something has to follow for it to be a type.
        var needs = true
        while (i < code.size) {
            val text = code.text(i)
            val isSign = code.isSign(i)
            if (i > from && (begins(i) || isType(parent(i)) && breaks(i - 1, i))) return i
            if (needs) {
                if (!isSign) {
                    needs = text in TYPE_PREFIXES
                    i++
                    if (language == GoTokenizer && text == "func" && isSign(i, "(")) {
                        i = after(i)
                        needs = code.line(i) == code.lastLine(i - 1) && (isName(i) || code.kind(i) == PieceKind.Word || isSign(i, "(") || isSign(i, "*") || isSign(i, "["))
                    }
                    continue
                }
                when {
                    text == "(" -> needs = false
                    text == "[" -> needs = language == GoTokenizer
                    text == "{" && language is ScriptTokenizer -> needs = false
                    text == "*" || text == "&" || text == "..." || text == "<-" || text == "@" || text == "|" -> {}
                    text == "<" -> {
                        i = endOfTypes(i).also { if (it < 0) return i }
                        continue
                    }
                    else -> return i
                }
                i = after(i)
                continue
            }
            if (!isSign) return i
            when {
                text == "." || (text == "|" || text == "&") && (language is ScriptTokenizer || isPython || language == KotlinTokenizer) -> {
                    needs = true
                    i++
                }
                text == "?." && language == KotlinTokenizer -> {
                    needs = true
                    i++
                }
                text == "<" -> i = endOfTypes(i).also { if (it < 0) return i }
                text == "[" && code.touchesNext(i - 1) -> i = after(i)
                text == "?" && language !is ScriptTokenizer -> i++
                (text == "->" && language == KotlinTokenizer || text == "=>" && language is ScriptTokenizer) && isSign(i - 1, ")") -> {
                    needs = true
                    i++
                }
                text == "{" && language == GoTokenizer && (isWord(i - 1, "struct") || isWord(i - 1, "interface")) -> i = after(i)
                else -> return i
            }
        }
        return i
    }

    /** The piece behind the `<Int, String>` that begins at [at], or -1 where that is a comparison. */
    fun endOfTypes(at: Int): Int {
        var depth = 0
        var i = at
        while (i < code.size) {
            val text = code.text(i)
            if (code.isSign(i)) when {
                text == "<" -> depth++
                text == ">" -> if (--depth == 0) return i + 1
                code.opens(i) && code.partner(i) > i -> i = code.partner(i)
                text !in IN_TYPES -> return -1
            }
            i++
        }
        return -1
    }

    /** Where the type begins that stands before the name at [at], as Java and C# declare, or -1 where none does. */
    fun typeBefore(at: Int): Int {
        var i = at - 1
        if (isSign(i, "...")) i--
        while (i >= 0) {
            when {
                isSign(i, "]") && code.partner(i) > 0 -> i = code.partner(i) - 1
                isSign(i, "?") && language == CSharpTokenizer -> i--
                isSign(i, ">") -> {
                    var depth = 0
                    while (i >= 0) {
                        if (isSign(i, ">")) depth++ else if (isSign(i, "<") && --depth == 0) break
                        if (code.isSign(i) && code.text(i) !in IN_TYPES && code.text(i) != "<" && code.text(i) != ">" && !code.closes(i) && !code.opens(i)) return -1
                        i--
                    }
                    i--
                    if (!isName(i)) return -1
                }
                // `(int size, string name) cup = `
                isSign(i, ")") -> return if (language == CSharpTokenizer && begins(code.partner(i))) code.partner(i) else -1
                isName(i) || code.kind(i) == PieceKind.Word && code.text(i) in TYPE_WORDS -> {
                    while (isSign(i - 1, ".") && isName(i - 2)) i -= 2
                    return if (isSign(i - 1, ".")) -1 else i
                }
                else -> return -1
            }
        }
        return -1
    }

    /** The piece around [at], or [at] itself, that stands right in the bracket [outer]. */
    fun beginInside(at: Int, outer: Int): Int {
        var i = at
        while (parent(i) > outer) i = parent(i)
        return i
    }

    companion object {
        private val KOTLIN_FUNCTIONS = setOf("fun", "get", "set", "constructor")
        private val ACCESSORS = setOf("get", "set", "init", "add", "remove")
        private val IN_TYPES = setOf(",", ".", "?", "*", "&", "|", ":", "->", "=>", "[", "]", "...", "@", "=")
        private val TYPE_PREFIXES = setOf("suspend", "typeof", "keyof", "readonly", "chan", "map", "in", "out", "unique", "infer")
        private val TYPE_WORDS = setOf(
            "int", "long", "short", "byte", "char", "double", "float", "bool", "boolean", "string", "object", "decimal", "var", "dynamic", "uint", "ulong",
            "ushort", "sbyte", "nint", "nuint",
        )
        val TYPES = setOf("class", "interface", "enum", "record", "struct")
        val GOES_ON = setOf("else", "catch", "finally")
        val PYTHON_GOES_ON = setOf("else", "elif", "except", "finally")
        val LOOPS = setOf("for", "while", "do", "foreach")
        private val ENDS = setOf("return", "break", "continue", "pass", "fallthrough")
        private val WITHOUT_CONDITION = setOf("else", "do", "try", "finally")
        val CONTROLS = setOf("if", "while", "for", "foreach", "using", "lock", "switch", "when", "catch", "synchronized", "with", "select", "try", "fixed")
        private val HEADS = setOf("fun", "get", "set", "init", "constructor", "function", "func", "val", "var", "object")
    }
}
