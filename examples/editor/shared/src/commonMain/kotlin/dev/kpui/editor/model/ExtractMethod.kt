package dev.kpui.editor.model

/** Code that can become a method: whole statements, or an expression. [text] is what it says. */
class MethodCode internal constructor(val from: Int, val until: Int, val text: String, internal val first: Int, internal val last: Int, internal val isExpression: Boolean, internal val isChoice: Boolean = false)

/**
 * What makes a method of a piece of code: the [edits], and where things stand once they are made: the method's name where it is called
 * and where it is declared ([names], in the order of the text), the types that nothing told ([gaps]), and the end of the call.
 */
class ExtractedMethod internal constructor(internal val edits: List<Edit>, val names: List<IntRange>, val gaps: List<IntRange>, val end: Int)

/**
 * Makes a method of statements or of an expression, as IntelliJ's Extract Method does: what the code uses of the function
 * around it becomes a parameter, what it changes or declares for the lines below comes back. It
 * reads the code in pieces as [ExtractVariable] does. What it cannot do right it refuses ([refusal]);
 * a type that neither the text nor [known] tells is left for the user to write.
 */
class ExtractMethod(private val highlighter: Highlighter, private val indentUnit: String, private val known: KnownCode = KnownCode.Nothing) {
    private val rope = highlighter.rope
    private val language = highlighter.languageAt(0)
    private val shape = CodeShape(highlighter)
    private val statements = shape.statements
    private val code = shape.code

    private val isKotlin = language == KotlinTokenizer
    private val isJava = language == JavaTokenizer
    private val isCSharp = language == CSharpTokenizer
    private val isScript = language is ScriptTokenizer
    private val isTyped = isScript && language != ScriptTokenizer.JavaScript
    private val isGo = language == GoTokenizer
    private val isPython = language == PythonTokenizer
    private val hasTypesFirst = isJava || isCSharp
    private val semicolon = if (hasTypesFirst || isScript && Postfixes.usesSemicolons(rope, language)) ";" else ""
    private val nl = Generate.lineBreakOf(rope)

    private class Refused(val why: String) : Exception(why)

    // -----------------------------------------------------------------------------------------
    // What can become a method
    // -----------------------------------------------------------------------------------------

    /** The expressions around [from] when that is a caret, the smallest first, or what is selected: whole statements or one expression. */
    fun candidates(from: Int, until: Int): List<MethodCode> {
        if (from < until) statementsIn(from, until)?.let { return listOf(it) }
        val found = statements.expressions(from, until).filter { !isGivenAValue(it) }.mapNotNull { if (isWhole(it)) statementsIn(it.from, code.until(shape.endOf(it.first))) else MethodCode(it.from, it.until, it.text, it.first, it.last, isExpression = true) }
        return if (found.isEmpty() && from < until) listOfNotNull(choiceIn(from, until)) else found
    }

    // `count++`, `&cup`: a place for a value, not only the value.
    private fun isGivenAValue(expression: Extraction): Boolean {
        val next = expression.last + 1
        val before = expression.first - 1
        // `*cups` in a call is as many values as there are.
        val first = code.text(expression.first)
        if (code.isSign(expression.first) && (first == "**" || first == "..." || first == "*" && (isKotlin || isPython))) return true
        // A type: `size: Int`, `is Cup`.
        if (isKotlin && shape.isSign(before, ":") || code.kind(before) == PieceKind.Word && code.text(before).let { it == "is" || it == "as" || it == "instanceof" }) return true
        return code.isSign(next) && code.text(next).let { it == "++" || it == "--" || it in CodeBefore.ASSIGNS && it != "@" } || shape.isSign(before, "++") || shape.isSign(before, "--") || isGo && shape.isSign(before, "&")
    }

    // Whether [expression] is all of a statement, `cups.wash()`.
    private fun isWhole(expression: Extraction): Boolean {
        if (!shape.begins(expression.first)) return false
        val end = shape.endOf(expression.first)
        return end == expression.last || end == expression.last + 1 && shape.isSign(end, ";")
    }

    // `ready ? 1 : 2` or `if (ready) 1 else 2` as all that is behind a `=`, a `return` or in brackets, which [ExtractVariable]
    // does not take for an expression.
    private fun choiceIn(from: Int, until: Int): MethodCode? {
        val (first, last) = piecesIn(from, until) ?: return null
        val before = first - 1
        if (before < 0 || shape.parent(first) != shape.parent(last) && shape.parent(first) != shape.parent(code.partner(last).coerceAtLeast(0))) return null
        if (!shape.isWord(before, "return") && !(code.isSign(before) && code.text(before) in BEFORE_A_VALUE)) return null
        val next = last + 1
        val ends = next >= code.size || code.closes(next) || shape.isSign(next, ",") || shape.isSign(next, ";") || shape.breaks(last, next) && !shape.isWord(next, "else")
        if (!ends) return null
        val level = shape.parent(first)
        fun has(text: String, from: Int = first) = (from..last).firstOrNull { shape.parent(it) == level && code.kind(it) != PieceKind.Value && code.text(it) == text } ?: -1
        val isChoice = when {
            isKotlin -> code.kind(first) == PieceKind.Word && code.text(first) in VALUE_HEADS && (code.text(first) != "if" || has("else") > 0) && shape.endOf(first) >= last
            isPython -> has("if") > first && has("else") > has("if")
            isGo -> false
            else -> has("?").let { it > first && !shape.isSign(it + 1, ":") && has(":", it) > it }
        }
        if (!isChoice || !isKotlin && has(",") >= 0 || has(";") >= 0 || has("=") >= 0) return null
        return MethodCode(code.from(first), code.until(last), rope.substring(code.from(first), code.until(last)), first, last, isExpression = true, isChoice = true)
    }

    // The first and the last piece from [from] to [until], or `null` where one is cut or there is none.
    private fun piecesIn(from: Int, until: Int): Pair<Int, Int>? {
        var first = 0
        while (first < code.size && code.from(first) < from) first++
        if (first > 0 && code.until(first - 1) > from) return null
        var last = first - 1
        while (last + 1 < code.size && code.until(last + 1) <= until) last++
        if (last < first || last + 1 < code.size && code.from(last + 1) < until) return null
        // A bracket without its other half.
        for (i in first..last) if ((code.closes(i) || code.opens(i)) && code.partner(i) !in first..last) return null
        return first to last
    }

    private fun statementsIn(from: Int, until: Int): MethodCode? {
        val pieces = piecesIn(from, until) ?: return null
        val first = pieces.first
        var last = pieces.second
        val open = shape.parent(first)
        if (!shape.isBlock(open) || code.closes(first)) return null
        if (shape.isSign(last + 1, ";") && !shape.linesEnd) last++
        // The semicolon stays, for what comes behind it on the line.
        if (shape.linesEnd && last > first && shape.isSign(last, ";") && last + 1 < code.size && code.line(last + 1) == code.line(last)) last--
        // `cup ->`
        if (isKotlin && (first..last).any { shape.isSign(it, "->") && shape.parent(it) == open && statements.isLambdaArrow(it, open) }) return null
        val isBehind = statements.isBehindCondition(first - 1) && !shape.isSign(first, "{") && !shape.isWord(first, "if")
        if (!shape.begins(first) && !isBehind) return null
        var i = first
        while (i <= last) {
            // Neither the end of an `if`, nor a function of its own.
            if (code.kind(i) != PieceKind.Value && !code.isSign(i) && code.text(i) in NO_STATEMENT || isDeclaration(i, open)) return null
            // All in one block, which only the space in front says in Python.
            if (isPython && (!shape.isLine(i) || statements.indentOf(i) != statements.indentOf(first))) return null
            val end = shape.endOf(i)
            if (end > last && !(end == last + 1 && shape.isSign(end, ";")) || isBehind && end < last) return null
            // A decorator without its function, and the other way round.
            if (isPython && (shape.isSign(i, "@") && end == last || i == first && first > 0 && shape.isSign(shape.beginOf(first - 1), "@"))) return null
            i = end + 1
        }
        // An `else` that would be left behind.
        val next = last + 1
        if (isPython && next < code.size && !shape.isLine(next)) return null
        if (next < code.size && !code.isSign(next) && code.text(next) in (if (isPython) CodeShape.PYTHON_GOES_ON else CodeShape.GOES_ON) && !shape.isSign(last, ";")) {
            if (!isPython || statements.indentOf(next) == statements.indentOf(first)) return null
        }
        // One expression alone gives its value back in Kotlin, where the block around it may be waiting for it.
        val start = startOf(from, first)
        val end = if (shape.isSign(last + 1, ";")) code.until(last) else endOf(until, last)
        return MethodCode(start, end, rope.substring(start, end), first, last, isExpression = false)
    }

    private fun isDeclaration(at: Int, open: Int): Boolean {
        if (open >= 0 && !isPython) return false
        val text = code.text(at)
        if (code.kind(at) == PieceKind.Value || code.isSign(at) && text != "@") return false
        if (isPython) return text == "import" || text == "from" || shape.statements.indentOf(at) == 0 && (text == "def" || text == "class" || text == "@" || text == "async")
        return text in TOP_LEVEL || isJava || isGo || isKotlin && (text in KOTLIN_MODIFIERS || text == "@" || (0 until code.size).none { shape.parent(it) < 0 && shape.begins(it) && isCallAt(it) })
    }

    // `println(x)` at the top of a script.
    private fun isCallAt(at: Int): Boolean = shape.isName(at) && (shape.isSign(at + 1, "(") || shape.isSign(at + 1, "{"))

    // The selection from [from] on without blank space, or with less where a comment would be cut.
    private fun startOf(from: Int, first: Int): Int {
        var start = from
        while (start < code.from(first) && rope[start].isWhitespace()) start++
        return if (start == code.from(first) || isInComment(start, atEnd = false)) code.from(first) else start
    }

    private fun endOf(until: Int, last: Int): Int {
        var end = maxOf(until, code.until(last))
        while (end > code.until(last) && rope[end - 1].isWhitespace()) end--
        return if (end == code.until(last) || isInComment(end, atEnd = true)) code.until(last) else end
    }

    // Whether [offset] is in the middle of a comment.
    private fun isInComment(offset: Int, atEnd: Boolean): Boolean {
        val line = rope.lineOf(offset)
        val tokens = Tokens()
        highlighter.tokens(line, tokens)
        val column = offset - rope.lineStart(line)
        if (column == 0) return highlighter.startsInside(line)
        for (i in 0 until tokens.count) if (tokens.kind(i) == TokenKind.Comment && tokens.start(i) < column && column < tokens.end(i)) return true
        // A comment over lines that goes on below, or came from above.
        return !atEnd && highlighter.startsInside(line) && (0 until tokens.count).none { tokens.kind(it) == TokenKind.Comment && tokens.start(it) == column }
    }

    // -----------------------------------------------------------------------------------------
    // Where the method goes
    // -----------------------------------------------------------------------------------------

    // The function, or what else stands in a type or in the file, that the code is in: the pieces [first] to [last] in the bracket
    // [open]. The method goes behind it. [body] is the function's block or a sign, [name] the function's name, both -1 where there is none.
    private class Place(val first: Int, val last: Int, val open: Int, val name: Int, val words: Set<String>)

    private fun placeOf(target: MethodCode): Place {
        if (isPython) return placeInPython(target)
        var child = target.first
        var open = shape.parent(child)
        while (open >= 0 && !shape.isType(open)) {
            child = open
            open = shape.parent(open)
        }
        if (open < 0 && (isGo || isJava) || hasTypesFirst && open >= 0 && isNamespace(open)) if (!isGo || child == target.first) throw Refused(PLACE)
        if (isGo && shape.functionAround(target.first) < 0 && !shape.isWord(shape.beginOf(child), "var")) throw Refused(PLACE)
        var first = child
        while (first - 1 > open && !(if (open < 0) shape.begins(first) else beginsMember(first))) first = shape.before(first)
        var last = if (open >= 0) endOfMember(child) else if (child == target.first && !target.isExpression) target.last else shape.endOf(child)
        if (isKotlin) {
            // A property and what it does when it is read and written.
            while (code.text(first).let { it == "get" || it == "set" } && first - 1 > open) {
                first--
                while (first - 1 > open && !(if (open < 0) shape.begins(first) else beginsMember(first))) first = shape.before(first)
            }
            while (code.text(last + 1).let { it == "get" || it == "set" } && shape.isSign(last + 2, "(")) last = if (open < 0) shape.endOf(last + 1) else endOfMember(last + 1)
        }
        var name = -1
        val words = HashSet<String>()
        var i = first
        while (i <= child && i <= last) {
            if (shape.isSign(i, "(") || shape.isSign(i, "{") || shape.isSign(i, "=") || shape.isSign(i, "=>")) {
                if (shape.isName(i - 1)) name = i - 1
                break
            }
            if (!code.isSign(i)) words += code.text(i)
            if (shape.isSign(i, "<")) {
                val end = shape.endOfTypes(i)
                if (end > 0) {
                    if (shape.isSign(end, "(") && shape.isName(i - 1)) name = i - 1
                    i = end
                    continue
                }
            }
            if (isGo && shape.isSign(i, "[") && shape.isName(i - 1)) {
                name = i - 1
                break
            }
            // An annotation's own brackets, and Go's receiver.
            val next = i + 1
            i = if (shape.isSign(i, "@") && shape.isSign(next, "(") || shape.isWord(i, "func") && shape.isSign(next, "(") || shape.isSign(i, "[")) shape.after(if (shape.isSign(i, "[")) i else next) else next
        }
        if (hasTypesFirst || isKotlin && open >= 0) {
            // Between the entries of an enum there is no place, nor in front of a constructor's body.
            if (isKotlin && words.none { it in KOTLIN_MEMBERS }) throw Refused(PLACE)
        }
        if (first <= target.first && inAnnotation(target.first, first)) throw Refused("The value of an annotation has to be a constant")
        // What a namespace of TypeScript holds are functions like those of the file.
        return Place(first, last, if (isScript && open >= 0 && isNamespace(open)) -1 else open, name, words)
    }

    private fun isNamespace(open: Int): Boolean {
        var i = open - 1
        while (i >= 0 && !(code.isSign(i) && code.text(i).let { it == ";" || it == "{" || it == "}" })) if (!code.isSign(i) && code.text(i) == "namespace") return true else i--
        return false
    }

    private fun beginsMember(at: Int): Boolean {
        val before = at - 1
        if (before == shape.parent(at)) return true
        if (shape.isSign(before, ";")) return true
        if (hasTypesFirst) return shape.isSign(before, "}") && !code.isSign(at) || shape.breaks(before, at) && shape.isSign(before, "}")
        // Annotations stand on lines of their own.
        return shape.breaks(before, at)
    }

    private fun endOfMember(at: Int): Int {
        var i = at
        while (true) {
            if (code.opens(i)) i = code.partner(i).also { if (it < 0) return code.size - 1 }
            val next = i + 1
            if (next >= code.size || code.closes(next)) return i
            if (shape.isSign(next, ";")) return next
            if (beginsMember(next)) return i
            i = next
        }
    }

    private fun inAnnotation(at: Int, first: Int): Boolean {
        var open = shape.parent(at)
        while (open > first) {
            if (shape.isSign(open - 1, "@") || shape.isSign(open - 2, "@") && shape.isName(open - 1)) return true
            if (isCSharp && code.text(open) == "[" && (open == 0 || beginsMember(open) || shape.isSign(open - 1, "]"))) return true
            open = shape.parent(open)
        }
        return isCSharp && open == first && open >= 0 && code.text(open) == "["
    }

    private fun placeInPython(target: MethodCode): Place {
        // The outermost function: what stands in one of its own is a closure.
        var header = -1
        var i = target.first
        while (true) {
            val next = shape.headerAround(i) { code.text(it) == "def" || code.text(it) == "class" }
            if (next < 0) break
            if (code.text(next) == "def") header = next else if (header >= 0) break
            if (code.text(next) == "class" && header < 0) throw Refused(PLACE)
            i = next
        }
        if (header < 0) {
            var first = target.first
            while (first > 0 && !(shape.isLine(first) && statements.indentOf(first) == 0 && code.text(first) !in CodeShape.PYTHON_GOES_ON)) first--
            return Place(first, shape.endOf(target.last), -1, -1, emptySet())
        }
        val cls = shape.headerAround(header) { code.text(it) == "class" || code.text(it) == "def" }
        val first = if (shape.isWord(header - 1, "async")) header - 1 else header
        val words = HashSet<String>()
        if (first != header) words += "async"
        var line = code.line(first) - 1
        while (line >= 0 && rope.line(line).trim().startsWith("@")) words += rope.line(line--).trim()
        return Place(first, shape.endOf(first), if (cls >= 0 && code.text(cls) == "class") cls else -1, header + 1, words)
    }

    // -----------------------------------------------------------------------------------------
    // What the code needs and what it leaves
    // -----------------------------------------------------------------------------------------

    private class Parameter(val name: String, val type: String?, val isSaid: Boolean = false)

    // How the value of the code comes back: [Value] of the expression, [Results] in variables, [Leaves] with a `return` of the function around it.
    private enum class Way { Nothing, Value, Results, Leaves }

    private inner class Plan(val target: MethodCode) {
        private val code = this@ExtractMethod.code
        val place = placeOf(target)

        // At the top of a script everything below can use what the code declares.
        val isTop = place.open < 0 && place.name < 0 && shape.parent(target.first) < 0
        val names = LocalNames(shape, place.first, if (place.open < 0 && place.name < 0) code.size - 1 else place.last, constructorOf(place))
        val types = ValueTypes(shape, names, known)
        val function = shape.functionAround(target.first)

        private val inside = target.first..target.last

        val parameters = ArrayList<Parameter>()
        val results = ArrayList<Local>()

        // What the method declares by itself, since the variable outside has no value for it.
        val declared = HashMap<Int, String>()
        val copied = ArrayList<Local>()
        var way = Way.Nothing
        var value: IntRange? = null
        var receiver: String? = null
        var usesThis = false
        var isSuspending = false
        val isAsync = !isKotlin && inside.any { shape.isWord(it, "await") && !isInFunction(it) }

        init {
            read()
        }

        // `const val SIZE = 3 * 4`, `case 3 * 4:`
        private fun isConstant(): Boolean {
            var i = shape.beginOf(target.first)
            if (hasTypesFirst && shape.isWord(i, "case")) return true
            while (i < target.first) {
                if (shape.isWord(i, "const")) return true
                i = shape.after(i)
            }
            return isGo && shape.parent(target.first) > 0 && shape.isWord(shape.parent(target.first) - 1, "const")
        }

        // The brackets behind the name of the class, for its properties and for `init`.
        private fun constructorOf(place: Place): Int {
            if (!isKotlin || place.open < 0 || "fun" in place.words) return -1
            var i = place.open - 1
            while (i > 0 && !shape.isWord(i, "class")) if (shape.isSign(i, "}") || shape.isSign(i, "{") || shape.isWord(i, "object")) return -1 else i = shape.before(i)
            while (i in 1 until place.open && !shape.isSign(i, "(")) if (shape.isSign(i, ":")) return -1 else i++
            return if (shape.isSign(i, "(") && code.partner(i) in i..place.open) i else -1
        }

        private fun isInFunction(at: Int): Boolean = shape.functionAround(at).let { it >= target.first && it <= target.last }

        private fun read() {
            if (hasTypesFirst && inside.any { (shape.isWord(it, "super") || shape.isWord(it, "this")) && shape.isSign(it + 1, "(") }) throw Refused("A constructor's call of another one stays where it is")
            if (inside.any { shape.isWord(it, "yield") && !isInFunction(it) }) throw Refused("The code gives values with yield")
            if (isPython && inside.any { (shape.isWord(it, "global") || shape.isWord(it, "nonlocal")) && !isInFunction(it) }) throw Refused("Leave the ${code.text(inside.first { shape.isWord(it, "global") || shape.isWord(it, "nonlocal") })} line out")
            if (isGo && inside.any { shape.isWord(it, "defer") && !isInFunction(it) }) throw Refused("The code has a defer, which runs when the function around it ends")
            if (isScript && inside.any { code.text(it) == "arguments" && shape.isName(it) && !names.isMember(it) }) throw Refused("The code uses the arguments of the function around it")
            if (isGo && inside.any { shape.isWord(it, "goto") }) throw Refused(JUMP)
            // A label that others go to.
            if ((place.first..place.last).any { it !in inside && code.text(it).let { word -> word == "goto" || word == "break" || word == "continue" } && shape.isName(it + 1) && inside.any { at -> shape.isSign(at + 1, ":") && code.text(at) == code.text(it + 1) && shape.begins(at) } }) throw Refused(JUMP)
            if (target.isExpression && !isScript && isConstant()) throw Refused("The value has to be a constant")
            jumps()
            val used = usesOf(inside)
            usesThis = inside.any { shape.isWord(it, "this") || shape.isWord(it, "super") }
            if (isScript && usesThis && place.open < 0) throw Refused("this means something else outside of this function")
            val returns = inside.filter { shape.isWord(it, "return") && !isInFunction(it) }
            // Where the end of the code is never reached, what called it has to say so with a `return` of its own.
            val throws = returns.isEmpty() && !isPython && !isScript && !target.isExpression && resultText().let { !it.isNullOrEmpty() && it != "void" }
            val leaves = (returns.isNotEmpty() || throws) && leaves(lastStatement())
            if (returns.isNotEmpty() && target.isExpression) throw Refused("The expression returns from the function around it")
            if (returns.isNotEmpty() && !leaves) {
                // At the end of a function without a value it makes no difference which `return` ends it.
                if (returns.any { hasValue(it) } || !endsFunction()) throw Refused("Only a part of the code returns: select up to the last return as well")
            }
            for ((local, places) in used) read(local, places, leaves)
            results.sortBy { it.at }
            if (target.isExpression) {
                val changed = results.firstOrNull()
                if (changed != null) throw Refused(if (changed.at in inside) "${changed.name} is declared in this expression and used outside of it" else "${changed.name} gets another value in this expression")
                way = Way.Value
                value = inside
            } else if (leaves) {
                way = Way.Leaves
                if (isGo && returns.any { !hasValue(it) } && resultText()?.contains(' ') == true) throw Refused("A return without values needs the names of this function")
            } else if (results.isNotEmpty()) {
                way = Way.Results
                check()
                // The value of the last line is one more.
                val last = lastStatement()
                if (isKotlin && isAwaited(last, isSure = true)) throw Refused("The code gives more than one value to the lines below")
            } else {
                val last = lastStatement()
                if (isKotlin && isAwaited(last)) {
                    way = Way.Value
                    value = last..target.last
                }
            }
            if (isKotlin) lambdas()
            // A class that only this function knows.
            val told = parameters.map { it.type } + (if (way == Way.Results) results.map(types::of) else if (way == Way.Value) listOf(value?.let(types::of)) else emptyList())
            for (type in told) for (word in WORDS.findAll(type.orEmpty())) if (names.known(word.value, target.first).let { it != null && it.kind == LocalKind.Function && it.at !in inside }) throw Refused("${word.value} is declared in this function")
        }

        // The variables of the functions around the code and in it that the pieces [range] use, each with the places.
        private fun usesOf(range: IntRange): Map<Local, List<Int>> {
            val found = LinkedHashMap<Local, MutableList<Int>>()
            for (i in range) {
                if (code.isString(i)) {
                    for (name in names.inString(i)) names.known(name, i)?.let { found.getOrPut(it) { ArrayList() } += i }
                } else if (shape.isName(i) && !names.isMember(i)) {
                    val local = names.meaning(i) ?: continue
                    if (names.isLabel(i) && local.at != i || isOtherFunction(i, local)) continue
                    found.getOrPut(local) { ArrayList() } += i
                }
            }
            return found
        }

        // `size()` beside a variable `size`.
        private fun isOtherFunction(at: Int, local: Local): Boolean {
            if (!shape.isSign(at + 1, "(") || !code.touchesNext(at) || local.kind == LocalKind.Function) return false
            if (isJava) return true
            if (!isKotlin && !isCSharp) return false
            val value = local.value
            if (value != null && (shape.isSign(value.first, "{") || shape.isSign(value.first, "::") || shape.isWord(value.first, "fun"))) return false
            val type = types.of(local) ?: return local.kind == LocalKind.Variable && value != null
            return "->" !in type && "Action" !in type && "Func<" !in type && !type.first().isUpperCase()
        }

        private fun read(local: Local, places: List<Int>, leaves: Boolean) {
            val isInside = local.at in inside
            if (local.kind == LocalKind.Function && !isInside) {
                if (isScript) {
                    parameters += Parameter(local.name, null)
                    return
                }
                if (isTop || isPython && place.first == local.at - 1) return
                throw Refused("${local.name} is declared in this function")
            }
            val writes = if (isKotlin && !isInside && local.word != "var") emptyList() else places.filter { !code.isString(it) && it != local.at && names.isWritten(it) || isGo && isFilled(it, local) }
            if (!isInside && writes.isNotEmpty() && isCSharp && local.type != null && shape.isWord(shape.typeBefore(local.at) - 1, "out")) throw Refused("${local.name} has to get its value in this function")
            if (!isInside && !isTop && !isReceiver(local)) {
                val first = places.first()
                if (writes.isNotEmpty() && if (isPython) isSetFirst(places, local) else isSetFirst(first, local) && !isCaptured(local)) {
                    declareAgain(local, first, writes.size)
                } else {
                    if (hasTypesFirst || isKotlin) if (writes.isNotEmpty() && local.kind == LocalKind.Variable && local.value == null) throw Refused("${local.name} may have no value yet where the code begins")
                    val type = types.of(local)?.let { narrowed(local, it) } ?: smartType(local) ?: caseType(local)
                    parameters += Parameter(local.name, type, isSaid = local.type != null)
                    if (writes.isNotEmpty() && isKotlin) copied += local
                }
            }
            if (leaves) {
                if (!isInside && writes.isNotEmpty() && isCaptured(local)) throw Refused("${local.name} gets another value in this code")
                return
            }
            if (isInside) {
                if (isUsedBehind(local)) {
                    if (local.kind == LocalKind.Function) throw Refused("${local.name} is declared in this code and used below it")
                    results += local
                }
            } else if (writes.isNotEmpty() && (isUsedBehind(local) || isRepeated(local) || isCaptured(local) || isResult(local) || isTop && isPython)) {
                if (!(isTop && !isPython)) results += local
            }
        }

        private fun isReceiver(local: Local): Boolean = isPython && place.open >= 0 && local.kind == LocalKind.Parameter && local.at == firstParameter() && !isStatic() ||
            isGo && place.name >= 0 && local.at == place.first + 2

        // In Go a field of a value that is no pointer.
        private fun isFilled(at: Int, local: Local): Boolean {
            if (code.isString(at) || !shape.isSign(at + 1, ".") && !shape.isSign(at + 1, "[")) return false
            var i = at + 1
            while (code.isSign(i)) i = if (code.text(i) == ".") i + 2 else if (code.text(i) == "[" && code.partner(i) > i) code.partner(i) + 1 else break
            if (!code.isSign(i) || code.text(i) !in CodeBefore.ASSIGNS && code.text(i) != "++" && code.text(i) != "--") return false
            val type = types.of(local) ?: return false
            return !type.startsWith("*") && !type.startsWith("[]") && !type.startsWith("map[")
        }

        private fun isUsedBehind(local: Local): Boolean {
            val end = if (isTop) code.size - 1 else place.last
            return isUsed(local, target.last + 1..end)
        }

        private fun isUsed(local: Local, range: IntRange): Boolean {
            for (i in range) {
                if (code.isString(i)) {
                    if (names.inString(i).any { names.known(it, i) === local }) return true
                } else if (code.text(i) == local.name && shape.isName(i) && !names.isMember(i) && names.meaning(i) === local && !names.isLabel(i)) {
                    return true
                } else if (isScript && isTop && code.text(i) == local.name && shape.isName(i) && !names.isMember(i)) {
                    return true
                }
            }
            return false
        }

        // Whether a loop around the code, but not around the variable, comes back to it.
        private fun isRepeated(local: Local): Boolean {
            if (isPython) {
                val loop = shape.headerAround(target.first) { code.text(it) == "for" || code.text(it) == "while" || code.text(it) == "def" }
                return loop > local.at && code.text(loop) != "def" && isUsed(local, loop..target.last)
            }
            var open = shape.parent(target.first)
            while (open > local.at) {
                if (shape.controlOf(open) in CodeShape.LOOPS) return true
                open = shape.parent(open)
            }
            return false
        }

        // Whether the code is in a function that the variable is outside of, and that may be called again.
        private fun isCaptured(local: Local): Boolean {
            if (isPython) return false
            var open = shape.parent(target.first)
            while (open > local.at) {
                // The function's own block is behind its parameters.
                if ((shape.isFunctionBody(open) || types.isLambda(open)) && local.until > code.partner(open) + 1) return true
                open = shape.parent(open)
            }
            return false
        }

        // `(cups int, err error)` behind Go's parameters: a `return` without values gives it back.
        private fun isResult(local: Local): Boolean {
            if (!isGo || local.kind != LocalKind.Parameter || !shape.isSign(shape.parent(local.at) - 1, ")")) return false
            return (place.first..place.last).any { shape.isWord(it, "defer") || it > target.last && shape.isWord(it, "return") && !hasValue(it) }
        }

        // What Go's `switch cup := next.(type)` says about it where the code is.
        private fun caseType(local: Local): String? {
            val value = local.value ?: return null
            if (!isGo || code.text(value.last - 1) != "type") return null
            var i = target.first
            while (shape.parent(i) > value.last + 1) i = shape.parent(i)
            while (i > value.last + 1 && !shape.isWord(i, "case") && !shape.isWord(i, "default")) i = shape.before(i)
            if (!shape.isWord(i, "case")) return null
            val end = shape.endOfType(i + 1)
            return if (shape.isSign(end, ":") && code.text(i + 1) != "nil") rope.substring(code.from(i + 1), code.until(end - 1)) else null
        }

        // In Python, where a name belongs to the whole function: whether the code gives it a value before it asks for one.
        private fun isSetFirst(places: List<Int>, local: Local): Boolean {
            val at = places.first()
            if (code.isString(at) || !names.isWritten(at)) return false
            val next = code.text(at + 1)
            if (code.isSign(at + 1) && next != "=" && next in CodeBefore.ASSIGNS) return false
            val begin = shape.beginOf(at)
            val isLoop = shape.isWord(begin, "for")
            if (!shape.begins(begin)) return false
            var end = begin
            if (isLoop) while (end < code.size && !shape.isSign(end, ":")) end = shape.after(end) else end = shape.endOf(begin)
            if (places.any { it in at + 1..end }) return false
            val indent = statements.indentOf(begin)
            if (indent != statements.indentOf(target.first) && isUsedBehind(local)) return false
            return places.none { place -> (begin + 1..place).any { shape.isLine(it) && statements.indentOf(it) < indent } }
        }

        // Whether the first thing the code does with the variable at [at] is to give it a value.
        private fun isSetFirst(at: Int, local: Local): Boolean {
            if (code.isString(at) || !shape.isSign(at + 1, "=") || shape.parent(at) != shape.parent(target.first)) return false
            if (!shape.begins(at) || isPython && statements.indentOf(at) != statements.indentOf(target.first)) return false
            return !isUsed(local, at + 1..shape.endOf(at))
        }

        private fun declareAgain(local: Local, at: Int, writes: Int) {
            declared[at] = when {
                isKotlin -> if (writes == 1) "val " else "var "
                hasTypesFirst -> (local.type ?: types.of(local) ?: "var") + " "
                isScript -> if (writes == 1) "const " else "let "
                isGo -> "var "
                else -> ""
            }
        }

        // `Cup` for a `Cup?` that a condition around the code has looked at.
        private fun narrowed(local: Local, type: String): String {
            if (!isKotlin && !isCSharp || !type.endsWith("?")) return checkedType(local) ?: typeofType(local) ?: type
            checkedType(local)?.let { return it }
            for (i in local.at + 1 until target.first) {
                if (!shape.isName(i) || code.text(i) != local.name || names.isMember(i) || names.meaning(i) !== local) continue
                val behind = i + 1
                // `if (cup != null) {`, `cup != null && ...`
                if (shape.isSign(behind, "!=") && code.text(behind + 1) == "null" && isUnder(i)) return type.dropLast(1)
                // `if (cup == null) return`
                if (shape.isSign(behind, "==") && code.text(behind + 1) == "null" && isWayOut(i)) return type.dropLast(1)
                // `cup ?: return`
                if (shape.isSign(behind, "?:") && code.text(behind + 1).let { it == "return" || it == "continue" || it == "break" || it == "throw" } && isAbove(i)) return type.dropLast(1)
                if (shape.isSign(i - 1, "(") && code.text(i - 2).let { it == "requireNotNull" || it == "checkNotNull" } && isAbove(i)) return type.dropLast(1)
            }
            return if (isKotlin && isTaken(local)) type.dropLast(1) else type
        }

        // Whether the code calls something on [local] that nothing nullable has, `cup.size`, and does not look first.
        private fun isTaken(local: Local): Boolean {
            for (i in inside) {
                if (!shape.isName(i) || code.text(i) != local.name || names.isMember(i) || names.meaning(i) !== local) continue
                if (!shape.isSign(i + 1, ".")) return false
                if (code.text(i + 2) !in KOTLIN_ON_NULL) return true
            }
            return false
        }

        private fun smartType(local: Local): String? = if (isKotlin) checkedType(local) else null

        // `if (typeof cup === "string") {`
        private fun typeofType(local: Local): String? {
            if (!isTyped || !isScript) return null
            for (i in local.at + 1 until target.first) {
                if (!shape.isWord(i, "typeof") || code.text(i + 1) != local.name || names.meaning(i + 1) !== local || !shape.isSign(i + 2, "===") || !isUnder(i)) continue
                return rope.substring(code.from(i + 3), code.until(i + 3)).trim('"', '\'').takeIf { it in SCRIPT_TYPES }
            }
            return null
        }

        // `if (drink is Tea) {`, `when (drink) { is Tea -> `
        private fun checkedType(local: Local): String? {
            if (!isKotlin) return null
            for (i in local.at + 1 until target.first) {
                if (!shape.isWord(i, "is") || shape.isSign(i - 1, "!")) continue
                val type = shape.endOfType(i + 1).let { rope.substring(code.from(i + 1), code.until(it - 1)) }
                if (code.text(i - 1) == local.name && !names.isMember(i - 1) && names.meaning(i - 1) === local && isUnder(i)) return type
                val open = shape.parent(i)
                if (open >= 0 && statements.isOfBranches(open) && code.text(open - 2) == local.name && shape.isSign(open - 3, "(") && names.meaning(open - 2) === local) {
                    var arrow = i
                    while (arrow < target.first && !shape.isSign(arrow, "->")) if (shape.isSign(arrow, ",")) return null else arrow++
                    if (shape.isSign(arrow, "->") && (arrow + 1 until target.first).none { shape.isSign(it, "->") && shape.parent(it) == open }) return type
                }
            }
            return null
        }

        // Whether the code only runs where the condition at [at] holds: no `||`, and in the block behind it or further on in it.
        private fun isUnder(at: Int): Boolean {
            val open = shape.parent(at)
            if (open < 0 || !shape.isSign(open, "(")) return false
            val close = code.partner(open)
            if ((open + 1 until close).any { shape.isSign(it, "||") && shape.parent(it) == open }) return false
            if (target.first in at..close) return (at until target.first).any { shape.isSign(it, "&&") && shape.parent(it) == open }
            if (!shape.isWord(open - 1, "if") && !shape.isWord(open - 1, "while")) return false
            return target.first in shape.bodyOf(open - 1)
        }

        // Whether the `if` that the condition at [at] is in leaves, above the code.
        private fun isWayOut(at: Int): Boolean {
            val open = shape.parent(at)
            if (open < 1 || !shape.isWord(open - 1, "if") || !isAbove(at)) return false
            if ((open + 1 until code.partner(open)).any { shape.isSign(it, "&&") }) return false
            val body = shape.bodyOf(open - 1)
            return leaves(if (shape.isSign(body.first, "{")) lastIn(body.first) else body.first)
        }

        // Whether what stands at [at] has run before the code: it is in a block around it.
        private fun isAbove(at: Int): Boolean {
            var open = shape.parent(at)
            while (open >= 0 && !shape.isBlock(open)) open = shape.parent(open)
            var around = shape.parent(target.first)
            while (around >= 0 && around != open) around = shape.parent(around)
            return around == open
        }

        // -------------------------------------------------------------------------------------
        // Ways out
        // -------------------------------------------------------------------------------------

        private fun jumps() {
            for (i in inside) {
                if (shape.isWord(i, "return") && isKotlin && shape.isSign(i + 1, "@") && code.touchesNext(i)) {
                    // `return@forEach` of a lambda that is not all in the code.
                    if (isKotlin && lambdaAround(i) !in inside) throw Refused(JUMP)
                }
                if (!shape.isWord(i, "break") && !shape.isWord(i, "continue")) continue
                if (code.line(i + 1) == code.line(i) && (shape.isName(i + 1) || shape.isSign(i + 1, "@"))) throw Refused(JUMP)
                if (!isInLoop(i)) throw Refused(JUMP)
            }
        }

        private fun lambdaAround(at: Int): Int {
            var open = shape.parent(at)
            while (open >= 0 && !types.isLambda(open)) open = shape.parent(open)
            return open
        }

        // Whether the loop, or the `switch`, that the `break` at [at] ends is in the code.
        private fun isInLoop(at: Int): Boolean {
            val isBreak = code.text(at) == "break"
            for (i in at - 1 downTo target.first) {
                if (code.kind(i) != PieceKind.Word) continue
                val word = code.text(i)
                if (word !in CodeShape.LOOPS && !(isBreak && !isKotlin && !isPython && (word == "switch" || word == "select"))) continue
                if (at in shape.bodyOf(i)) return true
            }
            return false
        }

        private fun hasValue(at: Int): Boolean {
            val next = at + 1
            return next < code.size && !code.closes(next) && !shape.isSign(next, ";") && !shape.breaks(at, next)
        }

        private fun lastStatement(): Int {
            var i = target.first
            while (true) {
                val next = shape.endOf(i) + 1
                if (next > target.last) return i
                i = next
            }
        }

        // The last statement in the block that [open] begins, or -1 for an empty one.
        private fun lastIn(open: Int): Int {
            var i = open + 1
            val close = code.partner(open)
            if (close <= i) return -1
            while (true) {
                val next = shape.endOf(i) + 1
                if (next >= close) return i
                i = next
            }
        }

        // Whether nothing runs behind the statement at [at], whichever way it goes.
        private fun leaves(at: Int): Boolean {
            if (at < 0) return false
            if (shape.isWord(at, "return") || shape.isWord(at, "throw") || shape.isWord(at, "raise") || isGo && code.text(at) == "panic") return true
            if (!shape.isWord(at, "if")) return false
            if (isPython) return leavesInPython(at)
            val body = shape.bodyOf(at)
            val end = if (shape.isSign(body.first, "{")) maxOf(body.first, code.partner(body.first)) else shape.endOf(body.first)
            if (!leaves(if (shape.isSign(body.first, "{")) lastIn(body.first) else body.first)) return false
            // An `if` without braces ends its statement with the `else` as well.
            var other = if (shape.isSign(body.first, "{")) end + 1 else (body.first..target.last).firstOrNull { shape.isWord(it, "else") && shape.parent(it) == shape.parent(at) } ?: return false
            if (!shape.isWord(other, "else")) return false
            other++
            return leaves(if (shape.isSign(other, "{")) lastIn(other) else other)
        }

        private fun leavesInPython(at: Int): Boolean {
            val indent = statements.indentOf(at)
            var hasElse = false
            var i = at
            while (i <= target.last) {
                val word = code.text(i)
                if (i > at && word !in CodeShape.PYTHON_GOES_ON) return false
                if (word == "else") hasElse = true
                // The last line that is one level further in.
                var last = -1
                var next = i + 1
                var inner = -1
                while (next <= target.last && !(shape.isLine(next) && statements.indentOf(next) <= indent)) {
                    if (shape.isLine(next)) {
                        if (inner < 0) inner = statements.indentOf(next)
                        if (statements.indentOf(next) == inner && code.text(next) !in CodeShape.PYTHON_GOES_ON) last = next
                    }
                    next++
                }
                if (!leaves(last)) return false
                i = next
            }
            return hasElse
        }

        // Whether the code is the last of the function that it is in.
        private fun endsFunction(): Boolean {
            if (isPython) return function >= 0 && target.last >= shape.endOf(function)
            return function >= 0 && shape.parent(target.first) == function && code.partner(function) == target.last + 1
        }

        // Whether the value of the last statement is one that somebody waits for: the last in a lambda, or in an `if` that is a value.
        private fun isAwaited(last: Int, isSure: Boolean = false): Boolean {
            if (!isValue(last)) return false
            var at = target.last
            var begin = last
            while (true) {
                val open = shape.parent(at)
                if (open < 0 || code.partner(open) != at + 1 || shape.isType(open)) return false
                if (types.isLambda(open)) return types.lambda(open)?.returnsNothing.let { it == false || it == null && (!isSure || code.kind(target.last) != PieceKind.Sign) }
                if (shape.isFunctionBody(open) || code.text(open - 1) == "init") return false
                begin = shape.beginOf(open)
                // `val cup = if (ready) { ... }`
                val head = code.text(begin)
                if (code.kind(begin) == PieceKind.Word && head in CodeShape.LOOPS) return false
                if (!(code.kind(begin) == PieceKind.Word && head in VALUE_HEADS)) return true
                at = shape.endOf(begin)
                if (statements.isOfBranches(shape.parent(begin))) return true
            }
        }

        private fun isValue(at: Int): Boolean {
            if (shape.isWord(at, "if") && (at..target.last).none { shape.isWord(it, "else") && shape.parent(it) == shape.parent(at) }) return false
            if (code.kind(at) == PieceKind.Word && code.text(at).let { it == "val" || it == "var" || it == "for" || it == "while" || it == "do" || it == "fun" || it == "throw" || it == "return" }) return false
            return (at..target.last).none { shape.parent(it) == shape.parent(at) && code.isSign(it) && code.text(it) in CodeBefore.ASSIGNS && code.text(it) != "@" }
        }

        // -------------------------------------------------------------------------------------
        // What comes back
        // -------------------------------------------------------------------------------------

        private fun check() {
            if (statements.isBehindCondition(target.first - 1)) throw Refused("Put braces around this statement first")
            if (results.size == 1) return
            val list = results.joinToString(", ") { it.name }
            if (isJava) throw Refused("The code gives more than one value to the lines below: $list")
            if (isKotlin && results.size > 3) throw Refused("The code gives more than three values to the lines below: $list")
            val own = results.count { it.at in inside }
            if (isPython) return
            if (own == results.size) return
            if (isKotlin || own > 0 && !isCSharp && !isGo) throw Refused("The code gives more than one value to the lines below: $list")
            // `a, err := boil()` takes the `err` of its own block only.
            if (isGo && own > 0 && results.any { it.at !in inside && shape.parent(it.at) != shape.parent(target.first) }) throw Refused("The code gives more than one value to the lines below: $list")
        }

        // -------------------------------------------------------------------------------------
        // Kotlin's lambdas
        // -------------------------------------------------------------------------------------

        // What the lambdas around the code give it without a name: `it`, `this` and the right to suspend.
        private fun lambdas() {
            var open = shape.parent(target.first)
            var needsIt = inside.any { isImplicit(it) }
            var mayWait = true
            while (open > place.first) {
                if (types.isLambda(open)) {
                    val lambda = types.lambda(open)
                    if (lambda?.isSuspending == true && mayWait) isSuspending = true
                    if (!types.mayWait(open)) mayWait = false
                    // One that takes nothing has no `it`; where nobody knows, it is the nearest that names nothing.
                    if (needsIt && names.arrowOf(open) < 0 && (lambda == null || lambda.parameters.isNotEmpty())) {
                        parameters += Parameter("it", lambda?.parameters?.singleOrNull())
                        needsIt = false
                    }
                    val own = lambda?.receiver
                    if (receiver == null && own != null && needsReceiver(own)) receiver = own
                }
                open = shape.parent(open)
            }
            if ("suspend" in place.words && mayWait) isSuspending = true
            if (receiver != null) usesThis = false
        }

        // Whether the `it` at [at], or one in a string there, is that of a lambda around the code.
        private fun isImplicit(at: Int): Boolean {
            if (code.isString(at)) {
                if ("it" !in names.inString(at) || names.known("it", at) != null) return false
            } else if (code.text(at) != "it" || !shape.isName(at) || names.isMember(at) || names.isLabel(at) || names.meaning(at) != null) return false
            var open = shape.parent(at)
            while (open >= target.first) {
                if (types.isLambda(open) && names.arrowOf(open) < 0 && types.lambda(open)?.parameters?.isEmpty() != true) return false
                open = shape.parent(open)
            }
            return true
        }

        // Whether the code says something that nothing around it declares, which `this` of a lambda of the type [type] can have.
        private fun needsReceiver(type: String): Boolean {
            if (inside.any { shape.isWord(it, "this") && !shape.isSign(it + 1, "@") }) return true
            for (i in inside) {
                if (!shape.isName(i) || names.isMember(i) || names.isLabel(i) || names.meaning(i) != null) continue
                val name = code.text(i)
                if (name == "it" || name[0].isUpperCase() || types.isDeclaredHere(name)) continue
                if (type == "CoroutineScope" && name !in SCOPE) continue
                if (name in PLAIN_FUNCTIONS) continue
                // Another lambda in the code can be what it belongs to.
                var open = shape.parent(i)
                while (open >= target.first && !(types.isLambda(open) && types.lambda(open)?.receiver == type)) open = shape.parent(open)
                if (open >= target.first) continue
                return true
            }
            return false
        }

        // -------------------------------------------------------------------------------------
        // The function around
        // -------------------------------------------------------------------------------------

        fun firstParameter(): Int = if (shape.isSign(place.name + 1, "(") && !shape.isSign(place.name + 2, ")")) place.name + 2 else -1

        fun isStatic(): Boolean = if (isPython) "@staticmethod" in place.words else "static" in place.words

        /** What the function around the code says that it returns, as text; `null` where it says nothing, and empty for nothing. */
        fun resultText(): String? {
            if (function < 0) return null
            if (isPython) {
                val open = function + 2
                val close = code.partner(open)
                return if (shape.isSign(close + 1, "->")) shape.endOfType(close + 2).let { rope.substring(code.from(close + 2), code.until(it - 1)) } else null
            }
            // `int Size { get {`
            if (isCSharp && code.text(function - 1) == "get") {
                val property = shape.parent(function) - 1
                val start = if (shape.isName(property)) shape.typeBefore(property) else -1
                return if (start < 0) null else rope.substring(code.from(start), code.until(property - 1))
            }
            // From the block back to the parameters.
            var i = function
            while (i > 0 && !(shape.isSign(i, ")") && isParameters(code.partner(i), function))) {
                if (i < function && (shape.isSign(i, ";") || shape.isSign(i, "}") || shape.isSign(i, "{") && !isScript)) return null
                i--
            }
            if (i <= 0) return null
            val name = code.partner(i) - 1
            if (hasTypesFirst) {
                if (shape.isSign(i + 1, "->") || shape.isSign(i + 1, "=>") || !shape.isName(name) && !shape.isSign(name, ">")) return null
                var at = name
                if (shape.isSign(at, ">")) while (at > 0 && !shape.isSign(at, "<")) at--
                if (shape.isSign(at, "<")) at--
                if (shape.isWord(at - 1, "void")) return ""
                val start = shape.typeBefore(at)
                // A constructor.
                return if (start < 0) "" else rope.substring(code.from(start), code.until(at - 1))
            }
            if (isGo) return if (i + 1 == function) "" else Signatures.goResult(rope.substring(code.from(i + 1), code.until(function - 1)))
            if (shape.isSign(i + 1, ":")) return rope.substring(code.from(i + 2), code.until(shape.endOfType(i + 2) - 1))
            return if (isKotlin) if (code.text(name) == "get") propertyType(name) else "" else null
        }

        private fun propertyType(get: Int): String? {
            var i = get - 1
            while (i > 0 && !shape.isWord(i, "val") && !shape.isWord(i, "var")) i--
            while (i < get && !shape.isSign(i, ":")) i++
            return if (i < get) rope.substring(code.from(i + 1), code.until(shape.endOfType(i + 1) - 1)) else null
        }

        private fun isParameters(open: Int, body: Int): Boolean {
            if (open < 0) return false
            if (!isGo) return true
            // `func (k Kitchen) boil(n int) (int, error) {`: the brackets behind the name.
            return if (shape.isSign(open - 1, "]")) true else shape.isName(open - 1) || shape.isWord(open - 1, "func") && open < body && !(shape.isName(code.partner(open) + 1) && code.text(code.partner(open) + 2).let { it == "(" || it == "[" })
        }
    }

    // -----------------------------------------------------------------------------------------
    // What is written
    // -----------------------------------------------------------------------------------------

    /** Why no method can be made of [target], or `null` where one can. */
    fun refusal(target: MethodCode): String? = try {
        Plan(target)
        null
    } catch (refused: Refused) {
        refused.why
    }

    /** The names whose declarations in other files could tell a type that this one needs, see [KnownCode.declarationsOf]. */
    fun questions(target: MethodCode): Set<String> = try {
        Plan(target).let { plan ->
            write(plan)
            plan.types.missing
        }
    } catch (refused: Refused) {
        emptySet()
    }

    /** Makes a method of [target], which is called in its place. */
    fun extract(target: MethodCode): ExtractedMethod = write(Plan(target))

    // Text with the places in it that somebody goes to.
    private class Draft {
        val text = StringBuilder()
        val names = ArrayList<Int>()
        val gaps = ArrayList<IntRange>()

        fun add(more: String): Draft = apply { text.append(more) }

        fun name(name: String): Draft = apply {
            names += text.length
            text.append(name)
        }

        fun type(type: String?, instead: String): Draft = apply {
            if (type == null) gaps += text.length until text.length + instead.length
            text.append(type ?: instead)
        }
    }

    private val anything = if (isKotlin) "Any" else if (isJava) "Object" else if (isCSharp) "object" else "any"

    private fun write(plan: Plan): ExtractedMethod {
        val target = plan.target
        val place = plan.place
        val name = nameFor(plan)
        val indent = when {
            isPython && place.name < 0 -> ""
            else -> indentOf(place.first)
        }
        val body = bodyOf(plan)
        val call = Draft()
        callOf(plan, name, call)
        val method = Draft()
        declarationOf(plan, name, indent, body, method)

        val edits = ArrayList<Edit>()
        val names = ArrayList<IntRange>()
        val gaps = ArrayList<IntRange>()
        var shift = 0
        var end = 0
        fun put(from: Int, until: Int, draft: Draft, isCall: Boolean) {
            for (at in draft.names) names += from + shift + at until from + shift + at + name.length
            for (gap in draft.gaps) gaps += from + shift + gap.first..from + shift + gap.last
            edits += Edit(from, until, draft.text.toString())
            if (isCall) end = from + shift + draft.text.length
            shift += draft.text.length - (until - from)
        }
        if (isPython && place.name < 0) {
            // A module runs from the top: the function has to be there first.
            val at = rope.lineStart(code.line(place.first))
            method.add(nl + nl + nl)
            var blank = 0
            while (blank < 2 && code.line(place.first) - 1 - blank >= 0 && rope.line(code.line(place.first) - 1 - blank).isBlank()) blank++
            val lead = if (rope.lineOf(at) == 0) 0 else 2 - blank
            val before = Draft().add(nl.repeat(lead)).add(method.text.toString())
            method.names.mapTo(before.names) { it + lead * nl.length }
            put(at, at, before, isCall = false)
            put(target.from, target.until, call, isCall = true)
        } else {
            put(target.from, target.until, call, isCall = true)
            val line = rope.lineOf(code.until(place.last))
            val rest = rope.substring(code.until(place.last), rope.lineEnd(line)).trim()
            val isAlone = rest.isEmpty() || rest.startsWith("//") || rest.startsWith("#") || rest.startsWith("/*") && rest.endsWith("*/")
            val at = maxOf(target.until, if (isAlone) rope.lineEnd(line) else code.until(place.last))
            val before = Draft().add(nl + nl + if (isPython && place.open < 0) nl else "")
            val lead = before.text.length
            before.add(method.text.toString())
            method.names.mapTo(before.names) { it + lead }
            method.gaps.mapTo(before.gaps) { it.first + lead..it.last + lead }
            // `class Cup { fun boil() { ... } }` on one line.
            if (!isAlone) before.add(nl + if (place.open >= 0) indentOf(place.open) else "")
            put(at, at, before, isCall = false)
        }
        return ExtractedMethod(edits, names, gaps, end)
    }

    private fun indentOf(at: Int): String = rope.line(code.line(at)).takeWhile { it == ' ' || it == '\t' }

    private fun nameFor(plan: Plan): String {
        val target = plan.target
        var said = "extracted"
        if (target.isExpression && !target.isChoice) {
            val named = Postfixes.nameFor(target.text)
            if (named != "name" && named != "get") said = "get" + named.replaceFirstChar { it.uppercase() }
            val value = target.text
            // A question gets the name of one.
            if (named != "name" && (value.trimEnd().endsWith(")") || value.last().isLetterOrDigit()) && QUESTION.containsMatchIn(named)) said = named
        } else if (plan.results.size == 1) {
            said = "get" + plan.results[0].name.trimStart('_').replaceFirstChar { it.uppercase() }
        }
        val name = when {
            isPython -> buildString {
                for ((i, c) in said.withIndex()) {
                    if (c.isUpperCase() && i > 0 && !said[i - 1].isUpperCase() && said[i - 1] != '_') append('_')
                    append(c.lowercaseChar())
                }
            }
            isCSharp -> said.replaceFirstChar { it.uppercase() }
            else -> said
        }
        val taken = HashSet<String>()
        for (i in 0 until code.size) if (shape.isName(i)) taken += code.text(i)
        if (name !in taken) return name
        var n = 1
        while ("$name$n" in taken) n++
        return "$name$n"
    }

    // -----------------------------------------------------------------------------------------
    // The call
    // -----------------------------------------------------------------------------------------

    private fun callOf(plan: Plan, name: String, out: Draft) {
        val given = plan.parameters.joinToString(", ") { it.name }
        fun call() {
            if (plan.isAsync) out.add("await ")
            when {
                isScript && plan.place.open >= 0 -> out.add(if (plan.isStatic()) (plan.types.nameOfType(plan.place.open) ?: "this") + "." else "this.")
                isPython && plan.place.open >= 0 -> out.add(if (plan.isStatic()) code.text(plan.place.open + 1) + "." else code.text(plan.firstParameter().coerceAtLeast(0)) + ".")
                isGo && plan.place.name >= 0 && goReceiver(plan) != null -> out.add(goReceiver(plan) + ".")
            }
            val types = typeParametersOf(plan)
            val explicit = types != null && types.names.any { type -> plan.parameters.none { it.type != null && mentions(it.type, type) } }
            if (isJava && explicit) out.add((if (plan.isStatic()) plan.types.nameOfType(plan.place.open) ?: "this" else "this") + ".<" + types!!.names.joinToString(", ") + ">")
            out.name(name)
            if (explicit && !isJava) out.add((if (isGo) "[" else "<") + types!!.names.joinToString(", ") + if (isGo) "]" else ">")
            out.add("($given)")
        }
        when (plan.way) {
            Way.Value -> call()
            Way.Nothing -> {
                call()
                if (!isGo && !isKotlin && !isPython) out.add(semicolon)
            }
            Way.Leaves -> {
                val isVoid = plan.resultText().let { it != null && (it.isEmpty() || it == "void" || isCSharp && it == "Task") }
                if (isVoid && (hasTypesFirst || isGo)) {
                    call()
                    // At the end of the function nothing is left to return from.
                    if (plan.function >= 0 && code.partner(plan.function) == plan.target.last + 1) out.add(semicolon) else out.add(semicolon + nl + indentOf(plan.target.first) + "return" + semicolon)
                } else {
                    out.add("return ")
                    call()
                    out.add(semicolon)
                }
            }
            Way.Results -> {
                val results = plan.results
                val inside = plan.target.first..plan.target.last
                val own = results.count { it.at in inside }
                val list = results.joinToString(", ") { it.name }
                val one = results.singleOrNull()
                when {
                    isPython -> out.add("$list = ")
                    isGo -> out.add("$list ${if (own > 0) ":=" else "="} ")
                    isKotlin -> out.add(if (own == 0) "$list = " else (if (results.any { it.word == "var" }) "var " else "val ") + if (one != null) "$list = " else "($list) = ")
                    isScript -> {
                        val word = results.map { it.word }.let { words -> if ("var" in words) "var" else if ("let" in words) "let" else "const" }
                        out.add(if (own == 0) if (one != null) "$list = " else "[$list] = " else if (one != null) "$word $list = " else "$word { $list } = ")
                    }
                    one != null -> out.add(if (own == 0) "$list = " else (one.type ?: "var") + " $list = ")
                    own == results.size -> out.add("var ($list) = ")
                    else -> out.add("(" + results.joinToString(", ") { if (it.at in inside) "var ${it.name}" else it.name } + ") = ")
                }
                call()
                out.add(semicolon)
            }
        }
    }

    private fun goReceiver(plan: Plan): String? {
        val open = plan.place.first + 1
        return if (shape.isSign(open, "(") && code.partner(open) + 1 == plan.place.name && shape.isName(open + 1) && !shape.isSign(open + 2, ")") && code.text(open + 1) != "_") code.text(open + 1) else null
    }

    private class TypeParameters(val names: List<String>, val text: String, val where: String)

    // The type parameters of the function around that the method mentions as well: all of them, or none.
    private fun typeParametersOf(plan: Plan): TypeParameters? {
        val place = plan.place
        if (place.name < 0 || isPython) return null
        val list = when {
            isKotlin -> place.name.let { name -> (place.first until name).firstOrNull { shape.isWord(it, "fun") }?.plus(1) } ?: return null
            isJava -> (place.first until place.name).firstOrNull { shape.isSign(it, "<") && !shape.isName(it - 1) } ?: return null
            else -> place.name + 1
        }
        val end = if (isGo) if (shape.isSign(list, "[")) code.partner(list) + 1 else return null else if (shape.isSign(list, "<")) shape.endOfTypes(list) else return null
        if (end <= 0) return null
        val names = (list + 1 until end).filter { shape.isName(it) && (code.text(it - 1).let { before -> before == "<" || before == "[" || before == "," || before == "reified" }) }.map { code.text(it) }
        val body = (plan.target.first..plan.target.last).filter { shape.isName(it) }.mapTo(HashSet()) { code.text(it) }
        val result = if (plan.way == Way.Leaves) plan.resultText() else null
        val isUsed = names.any { name -> name in body || plan.parameters.any { it.type != null && mentions(it.type, name) } || result != null && mentions(result, name) || plan.results.any { local -> plan.types.of(local)?.let { mentions(it, name) } == true } }
        if (!isUsed) return null
        var where = ""
        if (isCSharp) {
            val close = shape.after(end)
            if (shape.isWord(close, "where")) {
                var i = close
                while (i < code.size && !shape.isSign(i, "{") && !shape.isSign(i, "=>") && !shape.isSign(i, ";")) i = shape.after(i)
                where = " " + rope.substring(code.from(close), code.until(i - 1))
            }
        }
        return TypeParameters(names, rope.substring(code.from(list), code.until(end - 1)), where)
    }

    private fun mentions(type: String, name: String): Boolean = Regex("(?<!\\w)" + Regex.escape(name) + "(?!\\w)").containsMatchIn(type)

    // -----------------------------------------------------------------------------------------
    // The declaration
    // -----------------------------------------------------------------------------------------

    private fun declarationOf(plan: Plan, name: String, indent: String, body: Body, out: Draft) {
        val place = plan.place
        val types = typeParametersOf(plan)
        val isMember = place.open >= 0
        out.add(indent)
        fun parameters() {
            out.add("(")
            var isFirst = true
            fun next() = if (isFirst) isFirst = false else out.add(", ").let { }
            if (isPython && isMember && !plan.isStatic()) {
                next()
                out.add(code.text(plan.firstParameter().coerceAtLeast(0)))
            }
            for (parameter in plan.parameters) {
                next()
                when {
                    hasTypesFirst -> out.type(parameter.type, anything).add(" ${parameter.name}")
                    isGo -> out.add("${parameter.name} ").type(parameter.type, anything)
                    isKotlin || isTyped -> out.add("${parameter.name}: ").type(parameter.type, anything)
                    isPython && parameter.isSaid -> out.add("${parameter.name}: ${parameter.type}")
                    else -> out.add(parameter.name)
                }
            }
            out.add(")")
        }
        // The type of what comes back; without one there is nothing.
        fun result(before: String, after: String) {
            when (plan.way) {
                Way.Nothing -> return
                Way.Leaves -> {
                    val said = plan.resultText()
                    if (said != null && said.isEmpty()) return
                    out.add(before).type(said, anything).add(after)
                }
                Way.Value -> out.add(before).type(plan.value?.let(plan.types::of), anything).add(after)
                Way.Results -> {
                    val given = plan.results.map { plan.types.of(it) }
                    out.add(before)
                    if (given.size == 1) {
                        out.type(given[0], anything)
                    } else {
                        out.add(if (isKotlin) if (given.size == 2) "Pair<" else "Triple<" else "(")
                        for ((i, type) in given.withIndex()) {
                            if (i > 0) out.add(", ")
                            out.type(type, anything)
                            if (isCSharp) out.add(" ${plan.results[i].name}")
                        }
                        out.add(if (isKotlin) ">" else ")")
                    }
                    out.add(after)
                }
            }
        }
        val inner = indent + indentUnit
        when {
            isKotlin -> {
                if (isMember || !isScriptFile(plan)) out.add("private ")
                // What an inline function is given cannot be handed on to another one.
                if (types != null && "reified" in types.text || "inline" in place.words && plan.parameters.any { "->" in it.type.orEmpty() }) out.add("inline ")
                if (plan.isSuspending) out.add("suspend ")
                out.add("fun ")
                if (types != null) out.add(types.text + " ")
                (plan.receiver ?: ownReceiver(place))?.let { out.add("$it.") }
                out.name(name)
                parameters()
                val isOpen = body.isValue && OPEN_VALUE.matches(body.text)
                if (isOpen) result(": ", "")
                if (body.isValue) {
                    // One value needs neither a block nor a type.
                    if ('\n' in body.text) out.add(" =$nl$inner").add(body.text) else out.add(" = ").add(body.text)
                    return
                }
                result(": ", "")
                out.add(" {$nl$inner").add(body.text).add("$nl$indent}")
            }
            hasTypesFirst -> {
                if (isMember) out.add("private ")
                if (isMember && plan.isStatic()) out.add("static ")
                if (plan.isAsync) out.add("async ")
                if (isJava && types != null) out.add(types.text + " ")
                val isVoid = plan.way == Way.Nothing || plan.way == Way.Leaves && plan.resultText().let { it != null && (it.isEmpty() || it == "void") }
                when {
                    isVoid -> out.add(if (plan.isAsync) "Task " else "void ")
                    // The function around is async as well, and says so already.
                    plan.isAsync && plan.way != Way.Leaves -> result("Task<", "> ")
                    else -> result("", " ")
                }
                out.name(name)
                if (isCSharp && types != null) out.add(types.text)
                parameters()
                if (isCSharp && types != null) out.add(types.where)
                if (isJava) out.add(throwsOf(plan))
                out.add(if (opensOnOwnLine(place)) "$nl$indent{" else " {").add("$nl$inner").add(body.text).add("$nl$indent}")
            }
            isScript -> {
                if (isMember) {
                    if (isTyped) out.add("private ")
                    if (plan.isStatic()) out.add("static ")
                }
                if (plan.isAsync) out.add("async ")
                if (!isMember) out.add("function ")
                out.name(name)
                if (types != null) out.add(types.text)
                parameters()
                out.add(" {$nl$inner").add(body.text).add("$nl$indent}")
            }
            isGo -> {
                out.add("func ")
                val open = place.first + 1
                if (goReceiver(plan) != null) out.add(rope.substring(code.from(open), code.until(code.partner(open))) + " ")
                out.name(name)
                if (types != null) out.add(types.text)
                parameters()
                result(" ", "")
                out.add(" {$nl$inner").add(body.text).add("$nl$indent}")
            }
            else -> {
                if (isMember && plan.isStatic()) out.add("@staticmethod$nl$indent")
                if (isMember && "@classmethod" in place.words) out.add("@classmethod$nl$indent")
                if (plan.isAsync) out.add("async ")
                out.add("def ").name(name)
                parameters()
                if (plan.way == Way.Leaves) plan.resultText()?.takeIf { it.isNotEmpty() }?.let { out.add(" -> $it") }
                out.add(":$nl$inner").add(body.text)
            }
        }
    }

    // In a script, functions stand among the statements, where nothing is private.
    private fun isScriptFile(plan: Plan): Boolean = plan.isTop

    // `Cup.` of `fun Cup.boil()`: what the function around is of, which the method is of as well.
    private fun ownReceiver(place: Place): String? {
        if (place.name < 0 || !shape.isSign(place.name - 1, ".") && !shape.isSign(place.name - 1, "?.")) return null
        var from = place.name - 1
        while (from > place.first && !shape.isWord(from - 1, "fun") && !shape.isWord(from - 1, "val") && !shape.isWord(from - 1, "var")) from--
        if (shape.isSign(from, "<")) from = shape.endOfTypes(from).let { if (it in from until place.name) it else from }
        return rope.substring(code.from(from), code.until(place.name - 2)) + if (shape.isSign(place.name - 1, "?.")) "?" else ""
    }

    private fun opensOnOwnLine(place: Place): Boolean {
        for (i in place.first..place.last) if (shape.isSign(i, "{") && shape.parent(i) == place.open) return statements.isFirstOnLine(i)
        return if (place.open >= 0) statements.isFirstOnLine(place.open) else isCSharp
    }

    // What the method can throw, as far as somebody around it catches it or the function says so.
    private fun throwsOf(plan: Plan): String {
        val thrown = LinkedHashSet<String>()
        var open = shape.parent(plan.target.first)
        var isInLambda = false
        while (open > plan.place.first) {
            if (shape.isSign(open - 1, "->")) isInLambda = true
            if (shape.isWord(open - 1, "try") || shape.isSign(open - 1, ")") && shape.isWord(code.partner(open - 1) - 1, "try")) {
                var i = code.partner(open) + 1
                while (shape.isWord(i, "catch") && !isInLambda) {
                    val name = code.partner(i + 1) - 1
                    val type = rope.substring(code.from(i + 2), code.until(name - 1)).removePrefix("final ")
                    type.split('|').mapTo(thrown) { it.trim() }
                    i = shape.after(shape.after(i + 1))
                }
            }
            open = shape.parent(open)
        }
        if (!isInLambda && plan.place.name >= 0) {
            val at = shape.after(plan.place.name + 1)
            if (shape.isWord(at, "throws")) {
                var end = at + 1
                while (end < code.size && !shape.isSign(end, "{")) end++
                rope.substring(code.from(at + 1), code.until(end - 1)).split(',').mapTo(thrown) { it.trim() }
            }
        }
        // Everything that is one of these anyway.
        if ("Exception" in thrown) thrown.retainAll(setOf("Exception"))
        return if (thrown.isEmpty()) "" else " throws " + thrown.joinToString(", ")
    }

    // -----------------------------------------------------------------------------------------
    // The body
    // -----------------------------------------------------------------------------------------

    // With [isValue], only a value, which Kotlin writes behind an `=`.
    private class Body(val text: String, val isValue: Boolean)

    private fun bodyOf(plan: Plan): Body {
        val target = plan.target
        val inner = (if (isPython && plan.place.name < 0) "" else indentOf(plan.place.first)) + indentUnit
        val edits = ArrayList<Edit>()
        for ((at, word) in plan.declared) {
            val type = if (isGo || isKotlin && word == "var ") plan.names.meaning(at)?.let(plan.types::of) else null
            if (isGo && type == null) {
                edits += Edit(code.from(at + 1), code.until(at + 1), ":=")
            } else if (word.isNotEmpty()) {
                edits += Edit(code.from(at), code.from(at), word)
                if (type != null) edits += Edit(code.until(at), code.until(at), if (isKotlin) ": $type" else " $type")
            }
        }
        val head = StringBuilder()
        for (local in plan.copied) head.append("var ${local.name} = ${local.name}$nl$inner")
        var tail = ""
        when (plan.way) {
            Way.Value -> {
                if (target.isExpression && !isKotlin) return Body("return " + moved(target, inner, edits, isLoose = false) + if (hasTypesFirst) ";" else semicolon, isValue = false)
                val at = plan.value!!.first
                if (at == target.first) return Body(moved(target, inner, edits, isLoose = true), isValue = true)
                edits += Edit(code.from(at), code.from(at), "return ")
            }
            Way.Results -> {
                val only = valueAlone(plan)
                if (only != null) {
                    edits.removeAll { it.start >= code.from(only.first) }
                    // `val cup = boil()` as all there is: its value is the method's.
                    if (isKotlin && only.first == target.first && target.from == code.from(only.first) && head.isEmpty()) {
                        edits += Edit(code.from(only.first), code.from(only.last), "")
                        return Body(moved(target, inner, edits, isLoose = true), isValue = true)
                    }
                    edits += Edit(code.from(only.first), code.from(only.last), "return ")
                } else {
                    val list = plan.results.joinToString(", ") { it.name }
                    val given = when {
                        plan.results.size == 1 || isPython || isGo -> list
                        isKotlin -> (if (plan.results.size == 2) "Pair" else "Triple") + "($list)"
                        isScript -> if (plan.results.any { it.at in target.first..target.last }) "{ $list }" else "[$list]"
                        else -> "($list)"
                    }
                    tail = "$nl${inner}return $given$semicolon"
                }
            }
            else -> {}
        }
        return Body(head.toString() + moved(target, inner, edits, isLoose = false) + tail, isValue = false)
    }

    // The statement at the end that declares all that comes back, or gives it a value, up to that value: `return` takes the place of
    // `val cup =`. As pieces, the last one the first of the value.
    private fun valueAlone(plan: Plan): IntRange? {
        var last = plan.target.first
        while (shape.endOf(last) < plan.target.last) last = shape.endOf(last) + 1
        val names = ArrayList<Int>()
        var i = last
        while (i <= plan.target.last && !shape.isSign(i, "=") && !shape.isSign(i, ":=")) {
            if (shape.isName(i) && !names(plan, i)) return null
            if (code.isSign(i) && code.text(i) in CodeBefore.ASSIGNS && code.text(i) != "@") return null
            if (shape.isName(i) && plan.results.any { it.name == code.text(i) }) {
                if (shape.parent(i) != shape.parent(last)) return null
                names += i
            }
            if (code.opens(i) && !shape.isSign(i, "[")) return null
            // `cup.size = 4`, `cups[1] = 4`
            if (names.size > 0 && names.last() == i && code.isSign(i + 1) && code.text(i + 1).let { it == "." || it == "[" || it == "?." || it == "->" }) return null
            i++
        }
        if (i >= plan.target.last || names.isEmpty()) return null
        // In one place only, and nothing else gets a value with them.
        if (names.map { code.text(it) } != plan.results.map { it.name } || names.size > 1 && !isGo) return null
        val local = plan.results[0]
        if (names.size == 1) {
            if (plan.names.meaning(names[0]) !== local) return null
            if (code.text(names[0] + 1) == "," || shape.isSign(names[0] - 1, ",")) return null
        }
        if (code.kind(last) == PieceKind.Word && code.text(last) in OPEN_STATEMENTS) return null
        // `int[] sizes = {1, 2};` can only stand there, and `a = b = 1` is two.
        if (hasTypesFirst && shape.isSign(i + 1, "{")) return null
        var j = i + 1
        while (j <= plan.target.last) {
            if (shape.isSign(j, "=")) return null
            j = shape.after(j)
        }
        return last..i + 1
    }

    // Whether the name at [at], before a value, is a type or one of what comes back.
    private fun names(plan: Plan, at: Int): Boolean = plan.results.any { it.name == code.text(at) } || hasTypesFirst || isKotlin || isTyped || isGo && plan.results.size == 1 && shape.isWord(shape.beginOf(at), "var") || isPython && shape.parent(at) >= 0

    // The code with its [edits], its lines as far in as the method's body is. A value that stood in brackets can go over lines that would
    // end it, with [isLoose] not.
    private fun moved(target: MethodCode, inner: String, edits: MutableList<Edit>, isLoose: Boolean): String {
        val firstLine = rope.lineOf(target.from)
        val base = rope.line(firstLine).takeWhile { it == ' ' || it == '\t' }
        for (line in firstLine + 1..rope.lineOf(maxOf(target.from, target.until - 1))) {
            // The lines of a string are part of what it says.
            if (highlighter.startsInside(line) && isInString(rope.lineStart(line))) continue
            val text = rope.line(line)
            val own = text.takeWhile { it == ' ' || it == '\t' }
            val start = rope.lineStart(line)
            when {
                text.isBlank() -> if (own.isNotEmpty()) edits += Edit(start, start + own.length, "")
                own.startsWith(base) -> edits += Edit(start, start + base.length, inner)
                else -> edits += Edit(start, start + own.length, inner)
            }
        }
        val out = StringBuilder()
        var at = target.from
        for (edit in edits.sortedBy { it.start }) {
            if (edit.start < at) continue
            out.append(rope.substring(at, edit.start)).append(edit.text)
            at = edit.end
        }
        out.append(rope.substring(at, target.until))
        val text = out.toString()
        val needsBrackets = target.isExpression && !isLoose && (isPython || isGo || isScript) && '\n' in text && goesOverLines(target)
        return if (needsBrackets) "($text)" else text
    }

    private fun goesOverLines(target: MethodCode): Boolean {
        var i = target.first
        while (i < target.last) {
            val next = shape.after(i)
            if (next > target.last) return false
            if (isPython && code.line(next) > code.lastLine(next - 1) || statements.breaks(next - 1, next)) return true
            i = next
        }
        return false
    }

    private fun isInString(offset: Int): Boolean {
        val at = code.at(offset)
        return at >= 0 && code.isString(at) && code.from(at) < offset || (0 until code.size).any { code.isString(it) && code.from(it) < offset && code.until(it) > offset }
    }

    companion object {
        /** Whether code of the language [tokenizer] reads can become a method. */
        fun knows(tokenizer: Tokenizer): Boolean = LocalNames.reads(tokenizer)

        private const val PLACE = "No method can be written here"
        private const val JUMP = "The code jumps out of the lines that are selected"

        private val NO_STATEMENT = setOf("case", "default", "else", "elif", "except", "finally", "catch")
        private val TOP_LEVEL = setOf(
            "import", "package", "export", "class", "interface", "fun", "function", "func", "type", "enum", "namespace", "using", "typealias", "object", "abstract", "record", "struct", "public", "internal", "private", "const val",
        )
        private val KOTLIN_MODIFIERS = setOf("private", "internal", "public", "data", "sealed", "open", "const", "inline", "suspend", "expect", "actual", "operator", "infix", "annotation", "value", "lateinit", "external", "tailrec")
        private val KOTLIN_MEMBERS = setOf("fun", "val", "var", "init", "constructor", "class", "object", "interface")
        private val BEFORE_A_VALUE = setOf("=", ":=", "+=", "(", ",", "[", "=>", "->")
        private val VALUE_HEADS = setOf("if", "when", "try")
        private val SCOPE = setOf("launch", "async", "isActive", "ensureActive", "coroutineContext", "cancel", "produce")
        private val PLAIN_FUNCTIONS = setOf(
            "println", "print", "listOf", "mutableListOf", "mapOf", "mutableMapOf", "setOf", "mutableSetOf", "arrayOf", "maxOf", "minOf", "require", "check", "error", "run", "with", "repeat", "buildString", "emptyList", "TODO", "lazy",
            "to", "until", "downTo", "step", "shl", "shr", "and", "or", "xor", "abs", "max", "min", "assertEquals", "assertTrue", "assertFalse", "delay", "withContext", "coroutineScope",
        )
        private val KOTLIN_ON_NULL = setOf("let", "also", "run", "apply", "takeIf", "takeUnless", "toString", "hashCode", "orEmpty", "isNullOrEmpty", "isNullOrBlank", "equals", "plus")
        private val SCRIPT_TYPES = setOf("string", "number", "boolean", "bigint", "symbol")
        // What has statements of its own, so that an `=` in it is not the whole of it.
        private val OPEN_STATEMENTS = setOf("using", "for", "if", "while", "with", "try", "def", "class", "async")
        private val WORDS = Regex("\\w+")

        // `emptyList()` says what it is of only by what it is given to.
        private val OPEN_VALUE = Regex("(empty\\w+|\\w+Of|null|[A-Z]\\w*(List|Map|Set|Deque))(\\(\\))?")
        private val QUESTION = Regex("^(is|has|can|should|was|are)[A-Z_]")
    }
}
