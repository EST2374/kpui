package dev.kpui.editor.model

/**
 * What Rename finds at a caret without a language server: the [name] that stands at [range] and is known only in a
 * function, or the reason why it cannot be renamed ([refusal]).
 */
class LocalRename internal constructor(
    val name: String,
    val range: IntRange?,
    val refusal: String?,
    /** The function whose callers may say the name, as `boil(size = 3)` does, where it is the name of a parameter. */
    val function: String? = null,
    private val finder: RenameLocal? = null,
    private val target: RenameLocal.Scope? = null,
) {
    /** In how many places the name stands. */
    val places: Int get() = if (finder == null || target == null) 0 else finder.uses(target).size

    /** Why the name cannot become [new], or `null` where it can. */
    fun problem(new: String): String? = if (finder == null || target == null) refusal else finder.problem(target, new)

    /** What makes [new] of the name wherever it means the same, in the order of the text. */
    fun edits(new: String): List<Edit> = if (finder == null || target == null) emptyList() else finder.edits(target, new)
}

/**
 * Renames what only a function knows: its parameters, its variables and the functions in it. Where such a name is known is
 * told by the brackets and the declarations around it ([LocalNames]), so nobody has to know types or other files. Whatever
 * others can see is left to a language server.
 */
class RenameLocal(private val highlighter: Highlighter) {
    private val rope = highlighter.rope
    private val language = highlighter.languageAt(0)
    private val shape = CodeShape(highlighter)
    private val code = shape.code
    private val names = LocalNames(shape, 0, code.size - 1)
    private val scopes = HashMap<String, List<Scope>>()
    private val inStrings = HashMap<Int, List<Use>>()

    private val isScript = language is ScriptTokenizer
    private val isPython = language == PythonTokenizer
    private val isKotlin = language == KotlinTokenizer
    private val isCSharp = language == CSharpTokenizer
    private val isGo = language == GoTokenizer

    /** Where a local name is known: from piece [from] until piece [until], but [without] some, and in the pieces that declare it. */
    internal class Scope(val name: String, val local: Local, val from: Int, val until: Int, val without: IntRange = IntRange.EMPTY) {
        val declares = ArrayList<Int>().apply { add(local.at) }

        fun covers(at: Int): Boolean = at in from until until && at !in without || at in declares
    }

    /** A place that a name stands in: [from] until [until]; what has to be written [before] a new one there, `size: `. */
    internal class Use(val from: Int, val until: Int, val before: String = "")

    private class Refused(val why: String) : Exception(why)

    /** The name at [offset], in code or in what a string has in its brackets. */
    fun at(offset: Int): LocalRename {
        val at = code.at(offset)
        var name = code.text(at)
        var range: IntRange? = null
        return try {
            if (code.isString(at)) {
                val use = inString(at).firstOrNull { offset in it.from..it.until } ?: throw Refused(NO_NAME)
                name = rope.substring(use.from, use.until)
                range = use.from until use.until
            } else {
                if (!shape.isName(at)) throw Refused(NO_NAME)
                range = code.from(at) until code.until(at)
                if (names.isMember(at) || isKey(at) || isAnothers(at, null)) throw Refused(NOT_LOCAL)
            }
            val scope = meaning(name, at) ?: throw Refused(NOT_LOCAL)
            check(scope)
            LocalRename(name, range, null, callersSay(scope), this, scope)
        } catch (refused: Refused) {
            LocalRename(name, range, refused.why)
        }
    }

    // -----------------------------------------------------------------------------------------
    // What a name means
    // -----------------------------------------------------------------------------------------

    private fun scopesOf(name: String): List<Scope> = scopes.getOrPut(name) {
        val found = ArrayList<Scope>()
        for (local in names.all) {
            if (local.name != name) continue
            val scope = scopeOf(local)
            // `var` twice in a function is one variable, and so is a parameter that `var` declares again.
            val same = if (isScript && local.word == "var") found.firstOrNull { it.until == scope.until && (it.local.word == "var" || it.local.kind == LocalKind.Parameter) } else null
            val again = same ?: if (isPython) found.firstOrNull { it.from == scope.from && it.until == scope.until } else null
            if (again != null) again.declares += local.at else found += scope
        }
        found
    }

    private fun scopeOf(local: Local): Scope {
        val at = local.at
        val open = shape.parent(at)
        fun scope(from: Int, until: Int = local.until) = Scope(local.name, local, from, until)
        if (isPython) {
            if (local.kind == LocalKind.Loop && open >= 0) return Scope(local.name, local, open, local.until, firstThrough(open))
            // What a parameter is by default is worked out where the function stands.
            val colon = colonBehind(if (local.kind != LocalKind.Parameter) local.from else if (open >= 0 && shape.isWord(open - 2, "def")) open else at)
            return scope(if (colon >= 0) colon else local.from)
        }
        if (isGo && local.kind == LocalKind.Parameter) return scope(if (code.text(local.until - 1) == "}") code.partner(local.until - 1) else local.until)
        if (isScript && local.word == "var") {
            val body = shape.functionAround(at)
            if (body >= 0) return scope(body, code.partner(body).let { if (it < 0) code.size else it + 1 })
        }
        // Known in all of its block, also in the functions above it.
        val isEverywhere = isScript && (local.kind == LocalKind.Variable || local.kind == LocalKind.Function) || isCSharp && local.kind == LocalKind.Function
        if (isEverywhere || shape.isType(open)) return scope(minOf(maxOf(blockAround(at), 0), at))
        return scope(local.from)
    }

    // What the first loop in Python's brackets at [open] goes through, which is worked out before they know their names.
    private fun firstThrough(open: Int): IntRange {
        val end = code.partner(open)
        var i = open + 1
        while (i < end && !shape.isWord(i, "for")) i = shape.after(i)
        while (i < end && !shape.isWord(i, "in")) i = shape.after(i)
        val first = i + 1
        while (i < end && !shape.isWord(i, "for") && !shape.isWord(i, "if") && !shape.isWord(i, "async")) i = shape.after(i)
        return first until i
    }

    private fun colonBehind(first: Int): Int {
        var i = first
        while (i < code.size) {
            if (shape.isSign(i, ":")) return i
            i = shape.after(i)
        }
        return -1
    }

    // The bracket of the statements, or of a loop's header, that the declaration at [at] stands in, out of its patterns.
    private fun blockAround(at: Int): Int {
        var open = shape.parent(at)
        while (open >= 0 && !shape.isBlock(open) && !shape.isType(open) && !(code.text(open) == "(" && code.kind(open - 1) == PieceKind.Word && code.text(open - 1) !in GROUPS)) open = shape.parent(open)
        return open
    }

    // What [name] means at piece [at]: the innermost one that is known there.
    private fun meaning(name: String, at: Int): Scope? {
        val all = scopesOf(name)
        return all.firstOrNull { at in it.declares } ?: all.filter { it.covers(at) }.maxByOrNull { it.from }
    }

    // Whether what [scope] declares is known to nobody outside of its function.
    private fun check(scope: Scope) {
        val local = scope.local
        for (at in scope.declares) {
            val word = code.text(at - 1)
            if (code.kind(at - 1) == PieceKind.Word && word in TYPES) throw Refused(NOT_LOCAL)
            val block = blockAround(at)
            val isIn = shape.isType(block) && !shape.isWord(block - 1, "init")
            // `class Cup private constructor(val size: Int)`
            if (isKotlin && isOfConstructor(at)) throw Refused(NOT_LOCAL)
            when (local.kind) {
                LocalKind.Variable, LocalKind.Function -> if (!isPython && (block < 0 || isIn)) throw Refused(NOT_LOCAL)
                LocalKind.Loop, LocalKind.Pattern -> {}
                LocalKind.Parameter -> if (isOfConstructor(at)) throw Refused(NOT_LOCAL)
            }
            if (isScript && local.word == "var" && shape.functionAround(at) < 0) throw Refused(NOT_LOCAL)
        }
        if (scope.declares.any { isImported(it) && shape.isSign(it + 1, ".") }) throw Refused(NOT_LOCAL)
        if (isPython) for (i in 0 until code.size) {
            // `nonlocal size` and `global size` mean one of another function.
            if (!shape.isWord(i, "global") && !shape.isWord(i, "nonlocal")) continue
            var j = i + 1
            while (shape.isName(j)) {
                if (code.text(j) == scope.name && scope.covers(j)) throw Refused("${scope.name} is known outside of this function as well")
                if (!shape.isSign(j + 1, ",")) break
                j += 2
            }
        }
        for (i in scope.from until minOf(scope.until, code.size)) {
            // `set as Cups`, which reads as a word of the language there.
            if (shape.isWord(i, scope.name)) throw Refused("${scope.name} is a word of the language as well")
            if (!shape.isName(i) || code.text(i) != scope.name || i in scope.declares) continue
            // `cup("a")` can be the function, where a variable of its name is known as well.
            if (isKotlin && local.kind == LocalKind.Function && shape.isSign(i + 1, "(") && !names.isMember(i) && names.declaredAt(i) == null && meaning(scope.name, i).let { it != null && it !== scope && isCalled(it) != true }) throw Refused("${scope.name}( may be another function")
            if (isMemberDeclared(i)) throw Refused("${scope.name} is the name of a member further in as well")
            if (isKotlin && shape.isSign(i + 1, "(") && !names.isMember(i) && meaning(scope.name, i) === scope && isCalled(scope) == null) throw Refused("${scope.name}( may be another function")
        }
    }

    // `class Cup(size: Int)`: those who make a cup can say it, and so can the members' values.
    private fun isOfConstructor(at: Int): Boolean {
        val open = shape.parent(at)
        if (open < 0 || code.text(open) != "(") return false
        if (isScript) return shape.isWord(at - 1, "private") || shape.isWord(at - 1, "public") || shape.isWord(at - 1, "protected") || shape.isWord(at - 1, "readonly")
        if (language == JavaTokenizer || isCSharp) {
            // `record Pot<T>(int size)`
            var name = open - 1
            if (shape.isSign(name, ">")) {
                var depth = 0
                while (name > 0) {
                    if (shape.isSign(name, ">")) depth++ else if (shape.isSign(name, "<") && --depth == 0) break
                    name--
                }
                name--
            }
            return shape.isName(name) && (shape.isWord(name - 1, "record") || shape.isWord(name - 1, "class") || shape.isWord(name - 1, "struct"))
        }
        if (!isKotlin) return false
        if (shape.isWord(at - 1, "val") || shape.isWord(at - 1, "var")) return !shape.isWord(open - 1, "when")
        var i = open - 1
        while (i >= 0 && !shape.isWord(i, "fun") && !code.opens(i) && !code.closes(i) && !shape.isSign(i, "=") && !shape.isSign(i, "->")) {
            if (shape.isWord(i, "class") || shape.isWord(i, "constructor")) return true
            i--
        }
        return false
    }

    // Whether a class or an object further in declares its own at [at].
    private fun isMemberDeclared(at: Int): Boolean {
        val open = shape.parent(at)
        if (isKotlin) {
            if (!shape.isWord(at - 1, "val") && !shape.isWord(at - 1, "var") && !shape.isWord(at - 1, "fun")) return false
            return shape.isType(open) && !shape.isWord(open - 1, "init") || open >= 0 && code.text(open) == "(" && !shape.isWord(open - 1, "when")
        }
        if (language == JavaTokenizer || isCSharp) return shape.isType(open) && shape.typeBefore(at) >= 0 && !shape.isSign(at + 1, "(")
        return false
    }

    // Whether what [scope] declares is a function that a call means: `null` where that is not known. Kotlin has another function of a
    // variable's name beside it, `val max = max(a, b)`.
    private fun isCalled(scope: Scope): Boolean? {
        val local = scope.local
        if (local.kind == LocalKind.Function) return true
        val type = local.type
        if (type != null) {
            if ("->" in type) return true
            return if (type.substringBefore('<').removeSuffix("?") in PLAIN) false else null
        }
        val value = local.value ?: return null
        val first = value.first
        if (shape.isSign(first, "{") || shape.isSign(first, "::") || shape.isWord(first, "fun")) return true
        if (code.kind(first) == PieceKind.Value) return false
        // `val max = max(a, b)`: it is not the function that it is made with.
        return if (shape.isName(first) && code.text(first) == local.name && shape.isSign(first + 1, "(")) false else null
    }

    // -----------------------------------------------------------------------------------------
    // Where it stands
    // -----------------------------------------------------------------------------------------

    private var last: Pair<Scope, List<Use>>? = null

    // What was asked last about a new name: the field for it asks each time it is drawn.
    private var asked: Triple<Scope, String, String?>? = null

    internal fun uses(scope: Scope): List<Use> {
        last?.let { (of, uses) -> if (of === scope) return uses }
        val uses = ArrayList<Use>()
        val pieces = (scope.declares + (scope.from until minOf(scope.until, code.size))).distinct().sorted()
        for (i in pieces) {
            if (code.isString(i)) {
                for (use in inString(i)) if (rope.substring(use.from, use.until) == scope.name && meaning(scope.name, i) === scope) uses += use
            } else if (shape.isName(i) && code.text(i) == scope.name && !names.isMember(i) && !isKey(i) && !isAnothers(i, scope) && meaning(scope.name, i) === scope) {
                uses += useAt(i)
            } else if ((if (isKotlin) labelled(i, scope) else decorator(i)) == scope.name && meaning(scope.name, i) === scope) {
                uses += Use(code.from(i) + 1, code.from(i) + 1 + scope.name.length)
            }
        }
        for (label in labels(scope)) uses += Use(code.from(label), code.until(label))
        uses += documented(scope)
        uses.sortBy { it.from }
        last = scope to uses
        return uses
    }

    // The name that a decorator at piece [at] begins with, `functools` of `@functools.wraps`, which is a sign with all that is in it.
    private fun decorator(at: Int): String? =
        if ((isPython || isScript) && shape.isSign(at, "@") && code.until(at) > code.from(at) + 1) rope.substring(code.from(at) + 1, code.until(at)).substringBefore('.') else null

    // The name in Kotlin's `return@boil` at piece [at], where that is the call of the function in [scope]: `boil { return@boil }`.
    private fun labelled(at: Int, scope: Scope): String? {
        if (scope.local.kind != LocalKind.Function || !shape.isSign(at, "@") || !code.touchesNext(at - 1) || code.kind(at - 1) != PieceKind.Word) return null
        val name = rope.substring(code.from(at) + 1, code.until(at))
        var open = shape.parent(at)
        while (open >= 0) {
            if (code.text(open) == "{") {
                val call = if (shape.isSign(open - 1, ")")) code.partner(open - 1) - 1 else open - 1
                if (call >= 0 && shape.isName(call) && code.text(call) == name) return if (names.isMember(call)) null else name
            }
            open = shape.parent(open)
        }
        return null
    }

    private fun useAt(at: Int): Use {
        val from = code.from(at)
        val until = code.until(at)
        val name = code.text(at)
        val open = shape.parent(at)
        if (isImported(at)) return Use(from, until, "$name as ")
        if (open < 0) return Use(from, until)
        val before = code.text(at - 1)
        val next = code.text(at + 1)
        if (isScript && code.text(open) == "{" && isObject(open) && code.isSign(at - 1) && (before == "{" || before == ",") && (next == "}" || next == "," || next == "=")) return Use(from, until, "$name: ")
        if (isCSharp && code.text(open) == "{" && shape.isWord(open - 1, "new") && (before == "{" || before == ",") && (next == "}" || next == ",")) return Use(from, until, "$name = ")
        if (isCSharp && isInTuple(at, open)) return Use(from, until, "$name: ")
        return Use(from, until)
    }

    // Whether the `{` at [open] holds the fields of an object or of a pattern, and not the value of an attribute: `<Cup size={size}>`.
    private fun isObject(open: Int): Boolean =
        (shape.statements.isLiteral(open) || shape.isSign(open - 1, "...")) && !(shape.isSign(open - 1, "=") && isAttribute(open - 2))

    // `size={size}` and `size="1"` between tags.
    private fun isAttribute(at: Int): Boolean =
        shape.isName(at) && shape.isSign(at + 1, "=") && (kindOf(at) == TokenKind.Property || language != ScriptTokenizer.TypeScript && code.touchesNext(at) && code.touchesNext(at + 1) &&
            (shape.isSign(at + 2, "{") || code.isString(at + 2)) && !shape.begins(at) && !shape.isSign(at - 1, ",") && !code.opens(at - 1) && code.kind(at - 1) != PieceKind.Word)

    // Whether Python's `import` at [at] takes the name from somewhere else: `import os`, `from kitchen import cup`.
    private fun isImported(at: Int): Boolean {
        if (!isPython || shape.isWord(at - 1, "as")) return false
        val first = shape.beginOf(if (shape.parent(at) >= 0) shape.parent(at) else at)
        return shape.isWord(first, "import") || shape.isWord(first, "from")
    }

    // `(size, name)`, whose parts are called what the variables are.
    private fun isInTuple(at: Int, open: Int): Boolean {
        if (code.text(open) != "(" || code.partner(open) < 0) return false
        if (!(at == open + 1 || shape.isSign(at - 1, ",")) || !(at + 1 == code.partner(open) || shape.isSign(at + 1, ","))) return false
        val lead = open - 1
        val isValue = code.isSign(lead) && code.text(lead).let { it == "=" || it == "(" || it == "," || it == "=>" || it == ":" || it == "?" || it == "??" } || code.kind(lead) == PieceKind.Word && code.text(lead).let { it == "return" || it == "in" }
        if (!isValue) return false
        val behind = code.partner(open) + 1
        if (shape.isSign(behind, "=>") || shape.isSign(behind, "=")) return false
        return (open + 1 until code.partner(open)).any { shape.isSign(it, ",") && shape.parent(it) == open }
    }

    // Whether the name at [at] says which field, which parameter or which member something is, and none that is known here.
    private fun isKey(at: Int): Boolean {
        if (names.isLabel(at)) return true
        // `cups:` before a loop, and `continue cups`.
        if (!isPython && !isKotlin && (code.kind(at - 1) == PieceKind.Word && code.text(at - 1) in JUMPS || shape.isSign(at + 1, ":") && shape.begins(at))) return true
        val open = shape.parent(at)
        val opened = if (open >= 0) code.text(open) else ""
        // `@Test(size = 1)`
        if (language == JavaTokenizer) return opened == "(" && shape.isSign(at + 1, "=") && shape.isName(open - 1) && shape.isSign(open - 2, "@")
        // `boil@ {`
        if (isKotlin) return isInfix(at) || shape.isSign(at + 1, "@") && code.touchesNext(at)
        // `struct { size int }`
        if (isGo) return opened == "{" && (shape.isWord(open - 1, "struct") || shape.isWord(open - 1, "interface")) && (at == open + 1 || shape.isSign(at - 1, ";") || code.lastLine(at - 1) < code.line(at) || shape.isSign(at - 1, ","))
        if (!isScript) return false
        if (isAttribute(at)) return true
        // `<input required>`, and the words between two tags.
        if (isOptional(at) || language != ScriptTokenizer.TypeScript && (code.from(at) in texts || kindOf(at) == TokenKind.Property)) return true
        // `Array<Cup>` where a variable has the name of a type.
        if (code.text(at)[0].isUpperCase() && !shape.isWord(at - 1, "typeof") && names.isInTypes(at, maxOf(open, shape.beginOf(at) - 1))) return true
        // `(cup: Cup) => number` where only a type stands.
        if ((opened == "(" || opened == "[") && shape.isSign(at + 1, ":") && !shape.isSign(at - 1, "?") && names.declaredAt(at) == null) return true
        if (opened != "{" || shape.isBlock(open)) return false
        var i = at - 1
        while (code.kind(i) == PieceKind.Word && code.text(i) in BEFORE_MEMBERS || shape.isSign(i, "*")) i--
        val isFirst = i == open || shape.isSign(i, ",") || shape.isSign(i, ";") || shape.isSign(i, "}") || code.lastLine(i) < code.line(i + 1)
        if (!isFirst) return false
        if (i < at - 1 && !shape.isSign(at + 1, ",") && !shape.isSign(at + 1, "}")) return true
        if (shape.isSign(at + 1, ":")) return true
        if (shape.isSign(at + 1, "(") || shape.isType(open)) return !shape.isSign(i, "...")
        return false
    }

    // `1 to size`: Kotlin's functions between two values.
    private fun isInfix(at: Int): Boolean {
        val before = at - 1
        if (before < 0 || at + 1 >= code.size || code.kind(at + 1) == PieceKind.Word && code.text(at + 1) !in BEGIN_VALUES || code.lastLine(before) != code.line(at) || code.lastLine(at) != code.line(at + 1) || shape.begins(at) || names.declaredAt(at) != null) return false
        val isBehindValue = when {
            code.closes(before) -> !shape.isWord(code.partner(before) - 1, "if") && !shape.isWord(code.partner(before) - 1, "while") && !shape.isWord(code.partner(before) - 1, "for") && !shape.isWord(code.partner(before) - 1, "when")
            code.kind(before) == PieceKind.Word -> code.text(before).let { it == "this" || it == "null" || it == "true" || it == "false" }
            // `1 to size`: the second name is the value.
            shape.isName(before) -> !isInfix(before)
            else -> !code.isSign(before)
        }
        return isBehindValue && (!code.isSign(at + 1) || code.opens(at + 1) || shape.isSign(at + 1, "-") || shape.isSign(at + 1, "!") || shape.isSign(at + 1, "::"))
    }

    // `{ size?: number }`
    private fun isOptional(at: Int): Boolean = shape.isSign(at + 1, "?:") || shape.isSign(at + 1, "?") && shape.isSign(at + 2, ":") && code.touchesNext(at + 1)

    // Where the words between two tags begin, `<p>Two cups</p>`, which are pieces like the names in code.
    private val texts: Set<Int> by lazy {
        val found = HashSet<Int>()
        if (!isScript || language == ScriptTokenizer.TypeScript) return@lazy found
        // What is open: an element (1), a tag that opens one (2), one that closes one (3), a bracket in code (0).
        val open = ArrayList<Int>()
        val tokens = Tokens()
        var before = ' '
        for (line in 0 until rope.lineCount) {
            val text = highlighter.tokens(line, tokens)
            for (i in 0 until tokens.count) {
                val token = text.substring(tokens.start(i), tokens.end(i))
                // Signs beside each other can be one token: `}>`.
                if (tokens.kind(i) == TokenKind.Punctuation) for (c in token) {
                    when (c) {
                        '<' -> open += 2
                        '/' -> if (before == '<') open[open.lastIndex] = 3
                        '{' -> open += 0
                        '}' -> if (open.lastOrNull() == 0) open.removeAt(open.lastIndex)
                        '>' -> {
                            val tag = if ((open.lastOrNull() ?: 0) >= 2) open.removeAt(open.lastIndex) else 0
                            if (tag == 2 && before != '/') open += 1 else if (tag == 3 && open.lastOrNull() == 1) open.removeAt(open.lastIndex)
                        }
                    }
                    before = c
                } else if (open.lastOrNull() == 1) {
                    found += rope.lineStart(line) + tokens.start(i)
                }
                if (token.isNotBlank()) before = token.last()
            }
        }
        found
    }

    // What the highlighter takes piece [at] for.
    private fun kindOf(at: Int): TokenKind? {
        val tokens = Tokens()
        val line = code.line(at)
        highlighter.tokens(line, tokens)
        val from = code.from(at) - rope.lineStart(line)
        return (0 until tokens.count).firstOrNull { tokens.start(it) <= from && tokens.end(it) > from }?.let { tokens.kind(it) }
    }

    // Whether the name before a `(` is one of a function that has nothing to do with the variable in [scope].
    private fun isAnothers(at: Int, scope: Scope?): Boolean {
        if (!shape.isSign(at + 1, "(")) return false
        if (language == JavaTokenizer) return !shape.isWord(at - 1, "new")
        if (!isKotlin) return false
        val of = scope ?: meaning(code.text(at), at) ?: return false
        return at !in of.declares && isCalled(of) == false
    }

    // -----------------------------------------------------------------------------------------
    // Strings
    // -----------------------------------------------------------------------------------------

    // The names in what the string at piece [at] has in its brackets.
    private fun inString(at: Int): List<Use> = inStrings.getOrPut(at) {
        val uses = ArrayList<Use>()
        val tokens = Tokens()
        // JavaScript's code in a string has tokens of its own, from `${` to `}`.
        var opened = -1
        var depth = 0
        for (line in code.line(at)..code.lastLine(at)) {
            highlighter.tokens(line, tokens)
            val start = rope.lineStart(line)
            for (i in 0 until tokens.count) {
                val from = start + tokens.start(i)
                val until = start + tokens.end(i)
                if (tokens.kind(i) != TokenKind.Template || from < code.from(at) || until > code.until(at)) continue
                if (!isScript) {
                    inTemplate(from, until, code.from(at), uses)
                    continue
                }
                val text = rope.substring(from, until)
                if (text.startsWith("}") && depth > 0 && --depth == 0) inCode(opened, from, uses)
                if (text.endsWith("\${") && depth++ == 0) opened = until
            }
        }
        uses
    }

    // The names in `${size}`, `$size` or `{size:0}` of one token, which can be several of them.
    private fun inTemplate(from: Int, until: Int, string: Int, uses: MutableList<Use>) {
        val text = rope.substring(from, until)
        // `$$"""{{size}} { }"""` in C#: as many brackets as signs.
        val many = if (isCSharp) rope.substring(string, minOf(string + 8, until)).count { it == '$' }.coerceAtLeast(1) else 1
        var i = 0
        while (i < text.length) {
            if (isKotlin) {
                if (text[i] != '$') {
                    i++
                    continue
                }
                while (i < text.length && text[i] == '$') i++
                if (i >= text.length) return
                if (text[i] != '{') {
                    var end = i
                    if (text[i] == '`') end = text.indexOf('`', i + 1) + 1 else while (end < text.length && Scan.isWord(text[end])) end++
                    if (end <= i) return
                    uses += Use(from + i, from + end)
                    i = end
                    continue
                }
                val end = endOfCode(text, i + 1)
                inCode(from + i + 1, from + end, uses)
                i = end + 1
                continue
            }
            if (text[i] != '{') {
                i++
                continue
            }
            var brackets = i
            while (brackets < text.length && text[brackets] == '{') brackets++
            if (many == 1 && (brackets - i) % 2 == 0) {
                i = brackets
                continue
            }
            i = value(from, text, brackets, uses)
        }
    }

    // The code of a value from [start] on, behind its bracket, up to how it is written: `{size:>{width}}`. The place behind it.
    private fun value(from: Int, text: String, start: Int, uses: MutableList<Use>): Int {
        val end = endOfCode(text, start)
        val pieces = CodePieces(Highlighter(Rope.of(text.substring(start, end)), language))
        var stop = end
        var level = 0
        for (i in 0 until pieces.size) {
            if (pieces.opens(i)) level++ else if (pieces.closes(i)) level--
            if (level > 0 || !pieces.isSign(i)) continue
            // `{size!r}`, `{size:x}`, `{size=}`, and `{size,10}` in C#.
            val sign = pieces.text(i)
            if (sign == ":" || sign == ":=" || sign == "::" || isPython && sign == "!" || isCSharp && sign == ",") {
                stop = start + pieces.from(i)
                break
            }
        }
        inCode(from + start, from + stop, uses)
        // What says how to write it can have values too.
        var i = stop
        while (i < end) if (text[i] == '{') i = value(from, text, i + 1, uses) else i++
        return end + 1
    }

    // Where the code from [start] on ends in [text], at the `}` that nothing in it opens.
    private fun endOfCode(text: String, start: Int): Int {
        val pieces = CodePieces(Highlighter(Rope.of(text.substring(start)), language))
        val end = (0 until pieces.size).firstOrNull { pieces.text(it) == "}" && pieces.partner(it) < 0 && pieces.isSign(it) }
        return if (end != null) start + pieces.from(end) else text.length
    }

    private fun inCode(from: Int, until: Int, uses: MutableList<Use>) {
        if (until <= from) return
        // In parentheses, since it is a value: `{ size }` would be a block on its own.
        val inner = RenameLocal(Highlighter(Rope.of("(" + rope.substring(from, until) + ")"), language))
        for (i in 0 until inner.code.size) {
            val found = when {
                inner.code.isString(i) -> inner.inString(i)
                inner.shape.isName(i) && !inner.names.isMember(i) && !inner.isKey(i) -> listOf(inner.useAt(i))
                else -> continue
            }
            for (use in found) uses += Use(from - 1 + use.from, from - 1 + use.until, use.before)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Callers and comments
    // -----------------------------------------------------------------------------------------

    // The function that [scope] is a parameter of, where a call can say the parameter's name.
    private fun functionOf(scope: Scope): Int {
        if (scope.local.kind != LocalKind.Parameter) return -1
        val open = shape.parent(scope.local.at)
        return if (open > 0 && code.text(open) == "(" && shape.isName(open - 1) && (isCSharp || !shape.isSign(code.partner(open) + 1, "=>"))) open - 1 else -1
    }

    private fun callersSay(scope: Scope): String? {
        if (!isKotlin && !isCSharp && !isPython) return null
        val function = functionOf(scope)
        return if (function < 0 || isPython && (shape.isSign(scope.local.at - 1, "*") || shape.isSign(scope.local.at - 1, "**"))) null else code.text(function)
    }

    // Where calls in this file say the parameter's name. With another function of the same name nobody knows which one is meant.
    private fun labels(scope: Scope): List<Int> {
        val function = callersSay(scope) ?: return emptyList()
        return labelled(function, scope.name)
    }

    private fun labelled(function: String, name: String): List<Int> = (0 until code.size).filter { i ->
        shape.isName(i) && code.text(i) == name && names.isLabel(i) && shape.parent(i).let { it > 0 && code.text(it) == "(" && shape.isName(it - 1) && code.text(it - 1) == function }
    }

    /** Whether a call of [function] says its parameter [name] in this text: `boil(size = 3)`. */
    fun says(function: String, name: String): Boolean = labelled(function, name).isNotEmpty()

    // Whether more than one function here is declared as [function].
    private fun isDeclaredTwice(function: String): Boolean = (0 until code.size).count { i ->
        shape.isName(i) && code.text(i) == function && shape.isSign(i + 1, "(") && when {
            isPython -> shape.isWord(i - 1, "def")
            isKotlin -> names.declaredAt(i)?.kind == LocalKind.Function
            else -> (shape.typeBefore(i) >= 0 || shape.isWord(i - 1, "void")) && !shape.isWord(i - 1, "new") && code.text(code.partner(i + 1).coerceAtLeast(0) + 1).let { it == "{" || it == "=>" || it == "where" || it == ";" && shape.isType(shape.parent(i)) }
        }
    } > 1

    // What the comment of the function says about its parameter: `@param size`.
    private fun documented(scope: Scope): List<Use> {
        val function = functionOf(scope)
        if (function < 0) return emptyList()
        val name = Regex.escape(scope.name)
        if (isPython) {
            val text = scope.from + 1
            if (!code.isString(text)) return emptyList()
            return found(Regex("(?::param (?:[\\w.\\[\\]]+ )?|^\\s*)($name)(?=\\s*(?:\\([^)\\n]*\\))?\\s*:)", RegexOption.MULTILINE), code.from(text), code.until(text))
        }
        // The comment above what the function begins with: annotations, `public`, its type.
        var i = function
        var steps = 0
        while (i >= 0 && steps++ < MOST_BEFORE) {
            val from = if (i > 0) code.until(i - 1) else 0
            val gap = rope.substring(from, code.from(i))
            if ("*/" in gap || "///" in gap) {
                val signs = when {
                    isKotlin -> "(?:@param\\s+|\\[)($name)(?!\\w)"
                    isCSharp -> "<param(?:ref)? name=\"($name)\""
                    isScript -> "@param\\s+(?:\\{[^}\\n]*\\}\\s*)?\\[?($name)(?![\\w.])"
                    else -> "@param\\s+($name)(?!\\w)"
                }
                return found(Regex(signs), from, code.from(i))
            }
            if (code.isSign(i - 1) && code.text(i - 1).let { it == ";" || it == "{" || it == "}" }) return emptyList()
            i--
        }
        return emptyList()
    }

    private fun found(pattern: Regex, from: Int, until: Int): List<Use> {
        val text = rope.substring(from, until)
        return pattern.findAll(text).map { match ->
            // Where the group is, which not every platform tells: at the end of the match, but for a quote.
            val at = from + match.range.first + match.value.lastIndexOf(match.groupValues[1])
            Use(at, at + match.groupValues[1].length)
        }.toList()
    }

    // -----------------------------------------------------------------------------------------
    // The new name
    // -----------------------------------------------------------------------------------------

    internal fun problem(scope: Scope, new: String): String? {
        asked?.let { (of, name, answer) -> if (of === scope && name == new) return answer }
        return found(scope, new).also { asked = Triple(scope, new, it) }
    }

    private fun found(scope: Scope, new: String): String? {
        if (new == scope.name) return null
        if (!isName(new)) return "$new is not a name here"
        val function = callersSay(scope)
        if (function != null && labels(scope).isNotEmpty() && isDeclaredTwice(function)) return "Calls of $function say ${scope.name}, and there is more than one $function"
        for (i in scope.declares) if (meaning(new, i) != null || scopesOf(new).any { shape.parent(it.local.at) == shape.parent(i) && i < it.until && scope.until > it.local.at }) return "$new is already declared here"
        for (i in scope.from until minOf(scope.until, code.size)) {
            val isThere = if (code.isString(i)) inString(i).any { rope.substring(it.from, it.until) == new } else decorator(i) == new || shape.isName(i) && code.text(i) == new && !names.isMember(i) && !isKey(i)
            if (isThere) return "$new already means something here"
        }
        return null
    }

    // Whether [text] is a name in this language, and no word of its own.
    private fun isName(text: String): Boolean {
        if (text.isEmpty() || !text.all { Scan.isWord(it) } || text[0].isDigit()) return false
        val pieces = CodePieces(Highlighter(Rope.of(text), language))
        return pieces.size == 1 && pieces.kind(0) == PieceKind.Name && !(isGo && text == "_") && text !in NO_NAMES
    }

    internal fun edits(scope: Scope, new: String): List<Edit> = uses(scope).map { Edit(it.from, it.until, it.before + new) }

    companion object {
        /** Whether it knows how [tokenizer]'s language declares names. */
        fun knows(tokenizer: Tokenizer): Boolean = LocalNames.reads(tokenizer)

        private const val NO_NAME = "No name here"
        private const val NOT_LOCAL = "Without a language server only names inside a function can be renamed"

        // Pieces between a function's name and the comment above it.
        private const val MOST_BEFORE = 60
        private val TYPES = setOf("class", "interface", "enum", "record", "struct", "object", "type", "typealias")
        private val JUMPS = setOf("break", "continue", "goto")

        // Go's `var ( ... )` holds declarations and no more.
        private val BEGIN_VALUES = setOf("this", "super", "null", "true", "false", "if", "when", "try", "object", "fun")
        private val GROUPS = setOf("var", "const", "import", "type")
        private val BEFORE_MEMBERS = setOf("get", "set", "async", "static", "readonly", "public", "private", "protected", "abstract", "declare", "override")
        private val NO_NAMES = setOf("this", "super", "self", "cls", "it", "field", "null", "true", "false", "arguments", "eval")
        private val PLAIN = setOf(
            "Int", "Long", "Short", "Byte", "Char", "Double", "Float", "Boolean", "String", "Unit", "Any", "List", "MutableList", "Set", "MutableSet", "Map", "MutableMap",
            "Array", "IntArray", "LongArray", "FloatArray", "DoubleArray", "BooleanArray", "ByteArray", "CharArray", "CharSequence", "Collection", "Iterable", "Sequence", "Pair", "IntRange", "Regex",
        )
    }
}
