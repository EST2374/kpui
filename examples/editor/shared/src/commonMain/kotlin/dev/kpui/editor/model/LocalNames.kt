package dev.kpui.editor.model

/** What a name in a function was declared as, see [LocalNames]. */
internal enum class LocalKind { Variable, Parameter, Loop, Pattern, Function }

/**
 * A name that is known only in a part of a function: declared by piece [at], known from piece [from] until piece [until]. Its
 * [type] is what the declaration says; without one, [value] is what it begins with, or what a loop goes through ([LocalKind.Loop]).
 * [word] is what declares it: `val`, `let`.
 */
internal class Local(
    val name: String,
    val at: Int,
    val from: Int,
    val until: Int,
    val kind: LocalKind,
    val type: String? = null,
    val value: IntRange? = null,
    val word: String = "",
    /** Which of several names that get one value together it is, or -1. */
    val index: Int = -1,
)

/**
 * The names that the functions around and in the pieces [first] to [last] declare, and what a name there means. It reads the
 * pieces of the code, so in the languages it knows ([reads]) a declaration is what looks like one.
 */
internal class LocalNames(private val shape: CodeShape, private val first: Int, private val last: Int, constructor: Int = -1) {
    private val code = shape.code
    private val rope = shape.rope
    private val language = shape.language
    private val statements = shape.statements

    private val found = ArrayList<Local>()
    private val byName = HashMap<String, MutableList<Local>>()
    private val byPiece = HashMap<Int, Local>()

    init {
        // What Kotlin's `class Cup(size: Int) {` is given is known where its properties get their values.
        if (constructor >= 0) for (i in constructor + 1 until code.partner(constructor)) {
            if (shape.isName(i) && shape.parent(i) == constructor && shape.isSign(i + 1, ":") && !shape.isWord(i - 1, "val") && !shape.isWord(i - 1, "var")) add(Local(code.text(i), i, first, last + 1, LocalKind.Parameter, typeFrom(i + 2).first))
        }
        for (i in first..last) if (shape.isName(i) && !isMember(i)) when (language) {
            KotlinTokenizer -> kotlin(i)
            JavaTokenizer, CSharpTokenizer -> typed(i)
            is ScriptTokenizer -> script(i)
            GoTokenizer -> go(i)
            PythonTokenizer -> python(i)
        }
    }

    val all: List<Local> get() = found

    private fun add(local: Local) {
        found += local
        byName.getOrPut(local.name) { ArrayList() } += local
        byPiece[local.at] = local
    }

    /** What piece [at] declares, or `null`. */
    fun declaredAt(at: Int): Local? = byPiece[at]

    /** What the name at piece [at] means, or `null` where no function around it declares it. */
    fun meaning(at: Int): Local? = byPiece[at] ?: known(code.text(at), at)

    /** What [name] means at piece [at], by what is declared before it. */
    fun known(name: String, at: Int): Local? = byName[name]?.filter { at >= it.from && at < it.until }?.maxByOrNull { it.from }

    // -----------------------------------------------------------------------------------------
    // Where names stand
    // -----------------------------------------------------------------------------------------

    /** Whether the name at [at] belongs to what stands before it: `size` of `cup.size`. */
    fun isMember(at: Int): Boolean = code.isSign(at - 1) && code.text(at - 1) in CodeBefore.CHAINS &&
        // `filter(::isCold)`: a function of its own.
        !(code.text(at - 1) == "::" && code.isSign(at - 2) && !code.closes(at - 2))

    /** Whether the name at [at] says which parameter or which field gets a value: `size` of `cup(size = 1)` and of `{ size: 1 }`. */
    fun isLabel(at: Int): Boolean {
        val next = code.text(at + 1)
        if (!code.isSign(at + 1) || !code.isSign(at - 1) && language != CSharpTokenizer) return false
        val before = code.text(at - 1)
        val open = shape.parent(at)
        if (before != "(" && before != "," && before != "{" && before != "?") return false
        if (next == "=") return when (language) {
            KotlinTokenizer, PythonTokenizer -> open >= 0 && code.text(open) == "("
            CSharpTokenizer -> open >= 0 && code.text(open) == "{" && !shape.isBlock(open)
            else -> false
        }
        if (next != ":") return false
        return when (language) {
            // `{ cup ? size : 1 }` can be a block.
            is ScriptTokenizer -> before != "?" && open >= 0 && code.text(open) == "{"
            CSharpTokenizer -> before != "?"
            // `map[string]int{name: 1}` has a value there.
            GoTokenizer -> open >= 0 && code.text(open) == "{" && !shape.isBlock(open) && !isOfMap(open)
            else -> false
        }
    }

    private fun isOfMap(open: Int): Boolean {
        var i = open
        while (i > first && !shape.isWord(i, "map") && (i == open || code.closes(i - 1) || !code.isSign(i - 1) || code.text(i - 1) in TYPE_SIGNS)) i = shape.before(i)
        return shape.isWord(i, "map")
    }

    /** Whether the name at [at] gets a value there, or a new one. */
    fun isWritten(at: Int): Boolean {
        val next = code.text(at + 1)
        val before = code.text(at - 1)
        if (code.isSign(at + 1) && (next in CodeBefore.ASSIGNS && next != "@" && next != "<-" || (next == "++" || next == "--") && !shape.breaks(at, at + 1))) return !isLabel(at)
        if (code.isSign(at - 1) && (before == "++" || before == "--") && code.touchesNext(at - 1)) return true
        if (language == CSharpTokenizer && (before == "ref" || before == "out")) return true
        if (language == GoTokenizer && shape.isSign(at - 1, "&") && !shape.isName(at - 2) && !code.closes(at - 2)) return true
        if (language == PythonTokenizer && byPiece[at] != null) return true
        // `a, b = b, a`
        if ((language == PythonTokenizer || language == GoTokenizer) && (next == "," || before == ",")) {
            var i = shape.beginOf(at)
            if (!shape.begins(i)) return false
            if (shape.isWord(i, "for") || shape.isWord(i, "if")) i++
            if (shape.parent(at) != shape.parent(i)) return false
            while (i < at) i = shape.after(i)
            while (i <= last && !shape.begins(i + 1)) {
                i = shape.after(i)
                if (shape.isSign(i, "=") || shape.isSign(i, ":=") || shape.isWord(i, "in")) return true
                if (code.isSign(i) && code.text(i) != "," && code.text(i) != ".") return false
            }
            return false
        }
        // `[a, b] = [b, a]`, `(a, b) = (b, a)`
        if (language is ScriptTokenizer || language == CSharpTokenizer) {
            val open = shape.parent(at)
            if (open < 0 || !(next == "," || code.closes(at + 1)) || !(before == "," || open == at - 1)) return false
            return code.text(open) != "{" && shape.isSign(code.partner(open) + 1, "=") && shape.begins(open)
        }
        return false
    }

    /** The names in the string at piece [at], as Kotlin's `"$size"` and what others have in brackets. */
    fun inString(at: Int): List<String> {
        val names = ArrayList<String>()
        val tokens = Tokens()
        for (line in code.line(at)..code.lastLine(at)) {
            val text = shape.highlighter.tokens(line, tokens)
            val start = rope.lineStart(line)
            for (i in 0 until tokens.count) {
                if (start + tokens.start(i) < code.from(at) || start + tokens.end(i) > code.until(at)) continue
                val token = text.substring(tokens.start(i), tokens.end(i))
                when (tokens.kind(i)) {
                    TokenKind.Template -> if (!token.startsWith("\\") || language == JavaTokenizer) NAMES.findAll(token).mapTo(names) { it.value }
                    TokenKind.String, TokenKind.Whitespace, TokenKind.Comment, TokenKind.Punctuation, TokenKind.Operator, TokenKind.Number, TokenKind.Keyword -> {}
                    else -> if (tokens.start(i) == 0 || text[tokens.start(i) - 1] != '.') names += token
                }
            }
        }
        return names
    }

    // -----------------------------------------------------------------------------------------
    // Declarations
    // -----------------------------------------------------------------------------------------

    // Where what is declared at [at] is known in ends: the bracket around it.
    private fun endOfBlock(at: Int): Int {
        val open = shape.parent(at)
        val end = if (open < 0) code.size else code.partner(open).let { if (it < 0) code.size else it }
        // Each `case` is a block of its own.
        if (language == GoTokenizer && open >= 0 && shape.controlOf(open).let { it == "switch" || it == "select" }) {
            for (i in at + 1 until end) if (shape.parent(i) == open && (shape.isWord(i, "case") || shape.isWord(i, "default"))) return i
        }
        // What Kotlin's `do { }` declares is known in its condition too.
        if (language == KotlinTokenizer && shape.isWord(open - 1, "do") && shape.isWord(end + 1, "while")) return maxOf(end, code.partner(end + 2)) + 1
        return end
    }

    // Where what the bracket [open] declares is known in ends: the function, the loop or the arrow behind it.
    private fun endBehind(open: Int): Int {
        val close = code.partner(open)
        if (close < 0) return code.size
        var i = close + 1
        // What comes back can have commas and braces of its own.
        if ((language == KotlinTokenizer || language is ScriptTokenizer) && shape.isSign(i, ":")) i = shape.endOfType(i + 1)
        if (language is ScriptTokenizer) {
            if (shape.isSign(i, "=>")) return endOfArrow(i + 1)
            // `boil(cup: Cup): number` without a body, and another one below.
            if (i < code.size && code.lastLine(i - 1) < code.line(i) && !shape.isSign(i, "{") && !shape.isSign(i, "=>")) return i
        }
        // `throws Cold, Late {`, `where T : Cup, new() {`
        if (shape.isWord(i, "throws") || language == CSharpTokenizer && code.text(i) == "where") while (i < code.size && !shape.isSign(i, "{") && !shape.isSign(i, ";") && !shape.isSign(i, "=>")) i = shape.after(i)
        val body = i
        while (i < code.size) {
            // A lambda does not end it: `for (cup in cups) names.getOrPut(cup) { ArrayList() } += cup`.
            if (shape.isSign(i, "{") && (shape.isBlock(i) || shape.isFunctionBody(i)) && (language != KotlinTokenizer || i == body || shape.controlOf(i) != null)) {
                val end = maxOf(i, code.partner(i)) + 1
                if (i == body || GOES_ON.none { shape.isWord(end, it) }) return end
            }
            if (code.closes(i) || shape.isSign(i, ";") || shape.isSign(i, ",")) return i
            if (i > close + 1 && shape.begins(i)) return i
            if (shape.linesEnd && shape.isType(shape.parent(i)) && shape.breaks(i - 1, i)) return i
            i = shape.after(i)
        }
        return code.size
    }

    // The piece behind what an arrow function gives, which begins at [first] and can be one itself: `cup => <T>(size: T): Cup => { }`.
    private fun endOfArrow(first: Int): Int {
        if (shape.isSign(first, "{")) return maxOf(first, code.partner(first)) + 1
        var i = if (shape.isSign(first, "<")) shape.endOfTypes(first) else first
        if (i > 0 && shape.isSign(i, "(")) {
            i = shape.after(i)
            if (shape.isSign(i, ":")) i = shape.endOfType(i + 1)
            if (shape.isSign(i, "=>")) return endOfArrow(i + 1)
        }
        return endOfValue(first) + 1
    }

    // A variable with a value behind [sign]; it is known after that only: `val cup = cup.next`.
    private fun variable(at: Int, type: String?, sign: Int, word: String, until: Int = endOfBlock(at), index: Int = -1, from: Int = at + 1) {
        val value = if (sign > 0) sign + 1..endOfValue(sign + 1) else null
        add(Local(code.text(at), at, if (value != null) value.last + 1 else from, until, LocalKind.Variable, type, value, word, index))
    }

    private fun endOfValue(first: Int): Int {
        var i = first
        while (i < code.size) {
            var next = shape.after(i)
            // `boil<Cup, Tea>(size)`
            val behind = if (shape.isSign(next, "<") && code.touchesNext(i)) shape.endOfTypes(next) else -1
            if (behind > 0 && shape.isSign(behind, "(")) next = behind
            if (next >= code.size || code.closes(next) || shape.isSign(next, ";") || shape.isSign(next, ",") || shape.begins(next)) return next - 1
            // `switch cup := next().(type) {`, and a line in `var ( ... )`.
            if (language == GoTokenizer && (shape.isSign(next, "{") && shape.isBlock(next) && shape.controlOf(next) != null || isGroup(shape.parent(next)) && shape.breaks(next - 1, next))) return next - 1
            i = next
        }
        return code.size - 1
    }

    private fun parameter(at: Int, type: String?, until: Int, kind: LocalKind = LocalKind.Parameter, value: IntRange? = null, index: Int = -1) =
        add(Local(code.text(at), at, at, until, kind, type, value, index = index))

    // The type from piece [from] on, up to a sign that ends it, and the piece behind it.
    private fun typeFrom(from: Int): Pair<String, Int> {
        val until = shape.endOfType(from)
        return textOf(from, until) to until
    }

    private fun textOf(from: Int, until: Int): String = if (until > from) rope.substring(code.from(from), code.until(until - 1)) else ""

    private fun kotlin(at: Int) {
        val next = code.text(at + 1)
        val open = shape.parent(at)
        val word = if (code.kind(at - 1) == PieceKind.Word) code.text(at - 1) else ""
        if (word == "val" || word == "var") {
            val (type, end) = if (shape.isSign(at + 1, ":")) typeFrom(at + 2) else null to at + 1
            // In `when (val cup = next())` it is known in the branches.
            val until = if (open >= 0 && code.text(open) == "(") endBehind(open) else endOfBlock(at)
            return variable(at, type, if (shape.isSign(end, "=")) end else -1, word, until)
        }
        // `fun String.boil(`: what stands behind the `fun` is a type.
        if (word == "fun" && next == "(" || next == "(" && word.isEmpty() && isKotlinFunction(at)) {
            return add(Local(code.text(at), at, at, endOfBlock(at), LocalKind.Function))
        }
        if (word == "class" || word == "object" || word == "interface") return add(Local(code.text(at), at, at, endOfBlock(at), LocalKind.Function))
        if (open < 0) return
        // `for (cup in cups)`
        if (shape.isWord(open - 1, "for") && at == open + 1) {
            val (type, end) = if (shape.isSign(at + 1, ":")) typeFrom(at + 2) else null to at + 1
            if (shape.isWord(end, "in")) return parameter(at, type, endBehind(open), LocalKind.Loop, end + 1..code.partner(open) - 1)
        }
        val ends = next == "," || next == ")" || next == ":" || next == "->"
        if (!ends || !code.isSign(at + 1)) return
        // `val (a, b) = pair`, `for ((a, b) in map)`, `{ (a, b) ->`
        if (code.text(open) == "(" && code.partner(open) > 0) {
            val behind = code.partner(open) + 1
            val type = if (next == ":") typeFrom(at + 2).first else null
            val index = (open + 1 until at).count { shape.isSign(it, ",") && shape.parent(it) == open }
            val before = code.text(open - 1)
            if (shape.isWord(open - 1, "val") || shape.isWord(open - 1, "var")) return variable(at, type, if (shape.isSign(behind, "=")) behind else -1, before, endOfBlock(open), index)
            if (shape.isWord(behind, "in") && shape.isWord(shape.parent(open) - 1, "for")) return parameter(at, type, endBehind(shape.parent(open)), LocalKind.Pattern)
            val brace = shape.parent(open)
            if (brace >= 0 && code.text(brace) == "{" && arrowOf(brace) > at) return parameter(at, type, code.partner(brace).orEnd(), LocalKind.Pattern)
            if (next == ":") {
                val many = shape.isWord(at - 1, "vararg")
                return parameter(at, if (many && type != null) arrayOf(type) else type, endBehind(open))
            }
            if (shape.isWord(open - 1, "set") || code.text(open - 1) == "set") return parameter(at, null, endBehind(open))
        }
        // `{ cup, size: Int ->`
        if (code.text(open) == "{" && (at == open + 1 || shape.isSign(at - 1, ",")) && arrowOf(open) > at) {
            val type = if (next == ":") typeFrom(at + 2).first else null
            val index = (open + 1 until at).count { shape.isSign(it, ",") && shape.parent(it) == open }
            parameter(at, type, code.partner(open).orEnd(), index = index)
        }
    }

    private fun Int.orEnd(): Int = if (this < 0) code.size else this

    private fun arrayOf(type: String): String = if (type in KOTLIN_ARRAYS) type + "Array" else "Array<out $type>"

    // `fun Cup.boil(`, `fun <T> boil(`: the name before the parentheses.
    private fun isKotlinFunction(at: Int): Boolean {
        var i = at - 1
        while (i > first && code.kind(i) != PieceKind.Word && !shape.begins(i)) if (code.isSign(i) && code.text(i) !in TYPE_SIGNS && code.text(i) != "<" && code.text(i) != ">") return false else i--
        return shape.isWord(i, "fun")
    }

    /** The arrow that ends the parameters of the Kotlin lambda at [open], or -1. */
    fun arrowOf(open: Int): Int {
        var i = open + 1
        val end = code.partner(open).orEnd()
        while (i < end) {
            if (shape.isSign(i, "->") && shape.parent(i) == open) return if (statements.isLambdaArrow(i, open)) i else -1
            if (code.kind(i) == PieceKind.Value || code.kind(i) == PieceKind.Word || code.isSign(i) && code.text(i) !in HEADER_SIGNS) return -1
            i++
        }
        return -1
    }

    // Java and C#: `Cup cup = next();`
    private fun typed(at: Int) {
        val open = shape.parent(at)
        val next = code.text(at + 1)
        val before = code.text(at - 1)
        val opened = if (open >= 0) code.text(open) else ""
        // `cup -> `, `(cup, size) => `
        // C#'s `public bool IsCold => size == 0;` is no lambda.
        val isProperty = next == "=>" && shape.isType(open) && !shape.isSign(at - 1, "=")
        if (code.isSign(at + 1) && (next == "->" || next == "=>") && !isProperty && !shape.isWord(at - 1, "case") && !(shape.isName(at - 1)) && !isBranch(at)) {
            return parameter(at, null, endOfValue(at + 2) + 1)
        }
        if (opened == "(" && (next == "," || next == ")") && (before == "," || before == "(")) {
            val behind = code.text(code.partner(open) + 1)
            if (behind == "->" || behind == "=>") {
                val index = (open + 1 until at).count { shape.isSign(it, ",") && shape.parent(it) == open }
                return parameter(at, null, endBehind(open), index = index)
            }
            // `foreach (var (name, cups) in all) {`
            if (code.text(open - 1) == "var" && behind == "in") return parameter(at, null, endBehind(shape.parent(open)), LocalKind.Loop)
            // `var (a, b) = pair;`
            if (code.text(open - 1) == "var" && behind == "=") {
                val index = (open + 1 until at).count { shape.isSign(it, ",") }
                return variable(at, null, code.partner(open) + 1, "var", endOfBlock(open), index)
            }
        }
        val start = shape.typeBefore(at)
        if (start < 0) {
            if (language == CSharpTokenizer && next == "(" && shape.isWord(at - 1, "void") && open >= 0 && shape.isBlock(open)) return add(Local(code.text(at), at, at, endOfBlock(at), LocalKind.Function))
            // `int a = 1, b = 2;`
            if (before == "," && shape.isBlock(open) && (next == "=" || next == "," || next == ";")) {
                val first = shape.beginOf(at)
                val named = declared(first)
                if (named > 0 && named < at) variable(at, plainType(shape.typeBefore(named), named), if (next == "=") at + 1 else -1, "")
            }
            if (before == "class" || before == "record" || before == "enum" || before == "interface") if (shape.isBlock(open)) add(Local(code.text(at), at, at, endOfBlock(at), LocalKind.Function))
            return
        }
        val type = plainType(start, at)
        val lead = code.text(start - 1)
        if (next == "(") {
            // A function in a function, in C#.
            if (language == CSharpTokenizer && open >= 0 && shape.isBlock(open) && beginsDeclaration(start)) add(Local(code.text(at), at, at, endOfBlock(at), LocalKind.Function))
            return
        }
        // `void Fill(out int cups) {`: what is given away has no value yet.
        if (lead == "out" && open >= 0 && code.text(code.partner(open) + 1).let { it == "{" || it == "=>" || it == "where" }) return add(Local(code.text(at), at, at, endBehind(open), LocalKind.Variable, type))
        // `case (Kind.Cold, Cup cup):`
        var pattern = if (language == CSharpTokenizer && opened == "(") open else -1
        while (pattern >= 0 && !shape.isBlock(pattern) && !isPattern(pattern)) pattern = shape.parent(pattern)
        if (pattern >= 0 && isPattern(pattern) || lead == "is" || lead == "instanceof" || lead == "out" || lead == "case" && next != ":" || lead == "case" && language == CSharpTokenizer) {
            var block = open
            while (block >= 0 && !shape.isBlock(block)) block = shape.parent(block)
            return parameter(at, type, if (block < 0) code.size else code.partner(block).orEnd(), LocalKind.Pattern)
        }
        if (opened == "(" && open >= 0) {
            if (shape.isWord(open - 1, "foreach") || shape.isWord(open - 1, "for") && (next == ":" || next == "in")) {
                return parameter(at, type, endBehind(open), LocalKind.Loop, at + 2..code.partner(open) - 1)
            }
            if (next == "=" && code.text(open - 1).let { it == "for" || it == "using" || it == "try" || it == "fixed" }) return variable(at, type, at + 1, "", endBehind(open))
            if (next == "," || next == ")" || next == "=" || next == "[") {
                val many = shape.isSign(at - 1, "...")
                // `List<(string Name, int Size)> cups`: the parts of a type.
                if (language == CSharpTokenizer && !shape.isName(open - 1) && !shape.isSign(open - 1, ">") && !shape.isWord(open - 1, "delegate") && !shape.isWord(open - 2, "operator") && !shape.isSign(code.partner(open) + 1, "=>")) return
                if (lead == "(" || lead == "," || lead in BEFORE_PARAMETERS || code.closes(start - 1)) parameter(at, if (many) "$type[]" else type, endBehind(open))
            }
            return
        }
        if (shape.isBlock(open) && (next == "=" || next == ";" || next == ",") && beginsDeclaration(start)) variable(at, type, if (next == "=") at + 1 else -1, "")
    }

    // Whether the bracket at [open] is one of what `case` or `is` compares with.
    private fun isPattern(open: Int): Boolean {
        val word = if (shape.isName(open - 1)) open - 2 else open - 1
        return shape.isWord(word, "case") || shape.isWord(word, "is")
    }

    // Whether the arrow behind [at] is one of a `switch`: `case Red ->`, `Red => 1,`.
    private fun isBranch(at: Int): Boolean {
        val open = shape.parent(at)
        if (open < 0 || code.text(open) != "{") return false
        return shape.isWord(open - 1, "switch") || shape.controlOf(open) == "switch"
    }

    // The name that the declaration from [begin] on begins with, or -1.
    private fun declared(begin: Int): Int {
        var i = begin
        while (i <= last && !shape.isSign(i, "=") && !shape.isSign(i, ";") && !shape.isSign(i, ",")) i = if (shape.isSign(i, "<")) shape.endOfTypes(i).let { if (it < 0) return -1 else it } else shape.after(i)
        return if (shape.isName(i - 1) && shape.typeBefore(i - 1) >= 0) i - 1 else -1
    }

    // Whether the type at [start] is the first of its statement, behind `final` and the like.
    private fun beginsDeclaration(start: Int): Boolean {
        var i = start
        while (i > first && !shape.begins(i)) {
            val before = i - 1
            if (code.kind(before) == PieceKind.Word && code.text(before) in BEFORE_VARIABLES || shape.isSign(before, "@") || shape.isWord(before, "await")) i = before else return false
        }
        return true
    }

    private fun plainType(from: Int, until: Int): String? = textOf(from, until).let { if (it == "var" || it.endsWith("...")) it.removeSuffix("...").takeIf { type -> type != "var" } else it }

    private fun script(at: Int) {
        val next = code.text(at + 1)
        val open = shape.parent(at)
        val before = code.text(at - 1)
        val isWord = code.kind(at - 1) == PieceKind.Word
        if (isWord && before == "function" || shape.isSign(at - 1, "*") && shape.isWord(at - 2, "function")) {
            var word = if (before == "function") at - 1 else at - 2
            while (code.kind(word - 1) == PieceKind.Word && code.text(word - 1).let { it == "async" || it == "export" || it == "default" }) word--
            // `boil(function next() { })`: only the function itself knows its name.
            if (!shape.isBlock(open) || !shape.begins(word) && !(code.isSign(word - 1) && code.text(word - 1).let { it == "}" || it == ";" || it == ")" })) return add(Local(code.text(at), at, at, if (shape.isSign(at + 1, "(")) endBehind(at + 1) else endOfBlock(at), LocalKind.Function))
            return add(Local(code.text(at), at, if (open < 0) 0 else open, endOfBlock(at), LocalKind.Function))
        }
        if (isWord && (before == "class" || before == "enum") && shape.isBlock(open)) return add(Local(code.text(at), at, at, endOfBlock(at), LocalKind.Function))
        val word = namingWord(at)
        if (word >= 0) {
            val (type, end) = if (shape.isSign(at + 1, ":")) typeFrom(at + 2) else null to at + 1
            if (open >= 0 && code.text(open) == "(") {
                // `for (const cup of cups)`
                val inside = shape.isWord(end, "of")
                val until = endBehind(open)
                return if (inside) parameter(at, type, until, LocalKind.Loop, end + 1..code.partner(open) - 1) else variable(at, type, if (shape.isSign(end, "=")) end else -1, code.text(word), until)
            }
            // `var` is known in the whole function.
            return variable(at, type, if (shape.isSign(end, "=")) end else -1, code.text(word))
        }
        // What an arrow function gives stands before the arrow too: `(cup: Cup): Tea | Water => `.
        val isResult = !isWord && !code.isSign(at - 1) && !shape.begins(at) || before == "|" || before == "&" || before == ":" && shape.isSign(at - 2, ")")
        if (code.isSign(at + 1) && next == "=>") return if (isResult) Unit else parameter(at, null, endOfArrow(at + 2))
        // In a pattern: `const { cups, size: many = 1, ...rest } = kitchen`.
        if (open < 0 || next == ":" && code.text(open) == "{" || shape.isSign(at - 1, ":") && code.text(open) == "(") return
        if (next != "," && next != "=" && next != ":" && next != "?" && !code.closes(at + 1)) return
        // `<A, E>(cup: A) => `
        if (code.text(open) == "(" && isInTypes(at, open)) return
        if (!code.isSign(at - 1) && !(isWord && before in BEFORE_FIELDS) || code.isSign(at - 1) && before !in IN_PATTERNS) return
        var outer = open
        while (outer >= 0 && (code.text(outer) == "{" || code.text(outer) == "[") && shape.parent(outer) >= 0 && code.isSign(outer - 1) && code.text(outer - 1) in IN_PATTERNS) outer = shape.parent(outer)
        if (outer < 0) return
        val isPattern = outer != open
        if (code.text(outer) == "(") {
            // `({ size }: { size: Size })`: no pattern behind the colon.
            val top = shape.beginInside(at, outer)
            if (top != outer + 1 && !shape.isSign(top - 1, ",") && !shape.isSign(top - 1, "...") && top != at || isInTypes(top, outer)) return
        }
        if (code.text(outer) != "(") {
            val naming = namingWord(outer)
            if (naming < 0) return
            val behind = code.partner(outer) + 1
            return variable(at, null, if (shape.isSign(behind, "=")) behind else -1, code.text(naming), shape.parent(outer).let { if (it >= 0 && code.text(it) == "(") endBehind(it) else endOfBlock(outer) }, index = 0)
        }
        if (isPattern && namingWord(shape.beginInside(at, outer)) >= 0) return parameter(at, null, endBehind(outer), LocalKind.Pattern)
        if (!isParameterList(outer)) return
        if (next == ":" || next == "?" && shape.isSign(at + 2, ":")) {
            val optional = next == "?"
            val type = typeFrom(if (optional) at + 3 else at + 2).first
            return parameter(at, if (optional) "$type | undefined" else type, endBehind(outer))
        }
        if (shape.isWord(outer - 1, "catch")) return parameter(at, if (language == ScriptTokenizer.JavaScript) null else "unknown", endBehind(outer))
        parameter(at, null, endBehind(outer), if (isPattern) LocalKind.Pattern else LocalKind.Parameter)
    }

    /** Whether piece [at] stands in the `<A, E>` of something behind piece [from], in TypeScript. */
    fun isInTypes(at: Int, from: Int): Boolean {
        if (language == ScriptTokenizer.JavaScript) return false
        var i = from + 1
        while (i < at) {
            val end = if (shape.isSign(i, "<")) shape.endOfTypes(i) else -1
            if (end > at) return true
            i = if (end > 0) end else shape.after(i)
        }
        return false
    }

    // The `const` that declares piece [at], also as one of several, or -1.
    private fun namingWord(at: Int): Int {
        if (code.kind(at - 1) == PieceKind.Word && code.text(at - 1) in NAMING) return at - 1
        if (!shape.isSign(at - 1, ",")) return -1
        val open = shape.parent(at)
        // `for (let i = 0, n = cups.length; i < n; i++)`
        val isLoop = open >= 0 && code.text(open) == "(" && shape.isWord(open - 1, "for")
        if (!isLoop && !shape.isBlock(open)) return -1
        if (isLoop) for (i in open + 1 until at) if (shape.isSign(i, ";") && shape.parent(i) == open) return -1
        val begin = if (isLoop) open + 1 else shape.beginOf(at)
        val word = if (shape.isWord(begin, "export")) begin + 1 else begin
        return if (code.kind(word) == PieceKind.Word && code.text(word) in NAMING && !isInTypes(at, word)) word else -1
    }

    // Whether the `(` at [open] holds the parameters of a function, of an arrow function or of a method.
    private fun isParameterList(open: Int): Boolean {
        if (shape.isWord(open - 1, "function") || shape.isWord(open - 1, "catch") || shape.isWord(open - 2, "function")) return true
        val behind = code.partner(open) + 1
        if (behind <= 0) return false
        if (shape.isSign(behind, "=>")) return true
        val end = if (shape.isSign(behind, ":")) shape.endOfType(behind + 1) else behind
        if (shape.isSign(behind, ":") && shape.isSign(end, "=>")) return true
        return shape.isSign(end, "{") && !(code.kind(open - 1) == PieceKind.Word && code.text(open - 1) in CodeShape.CONTROLS) && shape.isFunctionBody(end)
    }

    private fun go(at: Int) {
        val open = shape.parent(at)
        val isWord = code.kind(at - 1) == PieceKind.Word
        val before = code.text(at - 1)
        if (code.text(at) == "_") return
        if (isWord && before == "type" && shape.isBlock(open)) return add(Local(code.text(at), at, at, endOfBlock(at), LocalKind.Function))
        val isGroup = isGroup(open)
        if (open >= 0 && code.text(open) == "(" && !isGroup) return goParameter(at, open)
        // The names before `:=`, or behind `var`.
        var start = at
        while (shape.isSign(start - 1, ",") && shape.isName(start - 2) && shape.parent(start - 2) == open) start -= 2
        var end = at + 1
        while (shape.isSign(end, ",") && shape.isName(end + 1)) end += 2
        val index = if (start + 1 < end) (at - start) / 2 else -1
        if (shape.isWord(start - 1, "var") || shape.isWord(start - 1, "const") || isGroup && (start == open + 1 || shape.isSign(start - 1, ";") || shape.breaks(start - 1, start))) {
            // One of a row of constants says nothing but its name.
            val hasType = !shape.isSign(end, "=") && !code.closes(end) && !shape.breaks(end - 1, end)
            val typed = if (hasType) shape.endOfType(end) else end
            return variable(at, if (hasType) textOf(end, typed) else null, if (shape.isSign(typed, "=")) typed else -1, "var", if (isGroup) endOfBlock(open) else endOfBlock(at), index, typed)
        }
        if (!shape.isSign(end, ":=")) return
        val head = if (code.kind(start - 1) == PieceKind.Word) code.text(start - 1) else ""
        val inHeader = head == "if" || head == "for" || head == "switch"
        val until = if (inHeader) shape.endOf(start) + 1 else endOfBlock(at)
        // A name that this block has already gets a new value.
        if (byName[code.text(at)]?.any { shape.parent(it.at) == open && it.from <= at && it.until > at && !inHeader } == true) return
        if (!inHeader && isParameterOf(code.text(at), open)) return
        if (shape.isWord(end + 1, "range")) return parameter(at, null, until, LocalKind.Loop, end + 2..shape.bodyOf(start - 1).first - 1, index = maxOf(0, index))
        variable(at, null, end, ":=", until, index)
    }

    // `var (` and `const (`, with a declaration on each line.
    private fun isGroup(open: Int): Boolean = open >= 0 && code.text(open) == "(" && (shape.isWord(open - 1, "var") || shape.isWord(open - 1, "const"))

    // Whether [name] is a parameter of the function whose body [open] begins: `:=` gives it a value there.
    private fun isParameterOf(name: String, open: Int): Boolean =
        open >= 0 && shape.isFunctionBody(open) && byName[name]?.any { it.kind == LocalKind.Parameter && it.from < open && it.until == code.partner(open) + 1 } == true

    private fun goParameter(at: Int, open: Int) {
        if (at != open + 1 && !shape.isSign(at - 1, ",") || shape.isSign(at + 1, ".")) return
        val close = code.partner(open)
        if (close < 0) return
        // `func (k Kitchen) boil(`, `func boil(`, `func(`, and what comes back: `(n int, err error)`.
        var i = open
        while (i > first && !shape.isWord(i, "func") && !(shape.begins(i))) {
            i = shape.before(i)
            if (shape.isSign(i, "{") || code.isSign(i) && code.text(i) !in GO_HEADER && !code.opens(i)) return
        }
        if (!shape.isWord(i, "func")) return
        // Only types: `(int, error)`.
        var hasNames = false
        var j = open + 1
        while (j < close) {
            if (shape.isName(j) && (j == open + 1 || shape.isSign(j - 1, ",")) && !shape.isSign(j + 1, ",") && !shape.isSign(j + 1, ".") && j + 1 < close) hasNames = true
            j = shape.after(j)
        }
        if (!hasNames) return
        var end = at + 1
        while (shape.isSign(end, ",") && shape.isName(end + 1)) end += 2
        if (end >= close || shape.isSign(end, ",")) return
        val many = shape.isSign(end, "...")
        val type = typeFrom(if (many) end + 1 else end).first
        parameter(at, if (many) "[]$type" else type, endBehind(open))
    }

    private fun python(at: Int) {
        val next = code.text(at + 1)
        val open = shape.parent(at)
        val before = code.text(at - 1)
        val isWord = code.kind(at - 1) == PieceKind.Word
        if (isWord && (before == "def" || before == "class")) return addPython(at, LocalKind.Function)
        if ((shape.isWord(at - 1, "lambda") || before == "," || before == "*" || before == "**") && isLambda(at)) {
            // `lambda cup, size=1: cup.of(size)`
            var colon = at
            while (colon < code.size - 1 && !shape.isSign(colon, ":")) colon = shape.after(colon)
            return parameter(at, null, endOfValue(colon + 1) + 1)
        }
        if (open >= 0) {
            // `for cup in cups` in brackets is known only there.
            val word = loopWord(at, open)
            if (word >= 0) return parameter(at, null, code.partner(open).orEnd(), LocalKind.Loop).also { found.last().let { local -> replaceFrom(local, open) } }
            if (code.text(open) == "(" && isDefinition(open) && (at == open + 1 || before == "," || before == "*" || before == "**")) {
                val type = if (next == ":") typeFrom(at + 2).first else null
                val header = shape.beginOf(open)
                return add(Local(code.text(at), at, at, shape.endOf(header) + 1, LocalKind.Parameter, type))
            }
            if (next == ":=") return addPython(at, LocalKind.Variable, at + 1)
            // `from kitchen import (kettle, cup)`
            if (shape.isWord(open - 1, "import") && (next == "," || code.closes(at + 1))) return addPython(at, LocalKind.Variable)
            // `(a, b) = pair`
            if (shape.isSign(code.partner(open) + 1, "=") && shape.begins(open) && (next == "," || code.closes(at + 1))) return addPython(at, LocalKind.Pattern)
            return
        }
        if (isWord && before == "as") return addPython(at, LocalKind.Pattern)
        if (isWord && before == "import" || before == "," && shape.beginOf(at).let { shape.isWord(it, "import") || shape.isWord(it, "from") }) return addPython(at, LocalKind.Variable)
        if (loopWord(at, open) >= 0) return addPython(at, LocalKind.Loop)
        if (next == ":=") return addPython(at, LocalKind.Variable, at + 1)
        // `cup = mug = next()` as well.
        if ((shape.begins(at) || before == "=") && next == "=") return addPython(at, LocalKind.Variable, at + 1)
        if (shape.begins(at) && next == ":") {
            val (type, end) = typeFrom(at + 2)
            return addPython(at, LocalKind.Variable, if (shape.isSign(end, "=")) end else -1, type)
        }
        // `a, b = pair`
        if (next == "," || before == ",") {
            // `size, self.cups[0] = pair` as well.
            var i = shape.beginOf(at)
            while (shape.isName(i) || shape.isWord(i, "self") || shape.isSign(i, ",") || shape.isSign(i, "*") || shape.isSign(i, ".") || shape.isSign(i, "[")) i = shape.after(i)
            if (i > at && shape.isSign(i, "=")) addPython(at, LocalKind.Pattern)
        }
    }

    private fun replaceFrom(local: Local, from: Int) {
        val whole = Local(local.name, local.at, from, local.until, local.kind)
        found[found.lastIndex] = whole
        byName.getValue(local.name).let { it[it.lastIndex] = whole }
        byPiece[local.at] = whole
    }

    // A name that is known in the whole function, wherever it gets a value first.
    private fun addPython(at: Int, kind: LocalKind, sign: Int = -1, type: String? = null) {
        val header = shape.headerAround(at) { code.text(it) == "def" || code.text(it) == "class" }
        // Those of a module and of a class are no local ones.
        if (header < 0 || code.text(header) == "class") return
        val end = shape.endOf(header) + 1
        val known = byName[code.text(at)]?.firstOrNull { it.until == end && it.from <= at }
        val value = if (sign > 0) sign + 1..endOfValue(sign + 1) else null
        val local = known ?: Local(code.text(at), at, header, end, kind, type, value)
        if (known == null) add(local) else byPiece[at] = local
    }

    // The `for` whose names piece [at] is among, or -1.
    private fun loopWord(at: Int, open: Int): Int {
        var i = at - 1
        while (i > open && (shape.isName(i) || shape.isSign(i, ",") || shape.isSign(i, "*") || code.closes(i))) i--
        if (!shape.isWord(i, "for")) return -1
        i = at + 1
        while (shape.isName(i) || shape.isSign(i, ",") || shape.isSign(i, "*")) i++
        return if (shape.isWord(i, "in")) i else -1
    }

    private fun isDefinition(open: Int): Boolean = shape.isWord(open - 2, "def") && shape.isName(open - 1)

    private fun isLambda(at: Int): Boolean {
        var i = at - 1
        while (i > 0 && !shape.isSign(i, ":") && !shape.begins(i)) {
            if (shape.isWord(i, "lambda")) return true
            if (code.opens(i)) return false
            i = shape.before(i)
        }
        return shape.isWord(i, "lambda")
    }

    companion object {
        /** Whether it knows how the language [tokenizer] reads declares names. */
        fun reads(tokenizer: Tokenizer): Boolean =
            tokenizer == KotlinTokenizer || tokenizer == JavaTokenizer || tokenizer == CSharpTokenizer || tokenizer is ScriptTokenizer || tokenizer == GoTokenizer || tokenizer == PythonTokenizer

        private val NAMES = Regex("(?<![\\w.\"'])[A-Za-z_]\\w*")
        private val NAMING = setOf("const", "let", "var")
        private val HEADER_SIGNS = setOf(",", ":", "<", ">", ".", "?", "(", ")", "->", "*")
        private val GOES_ON = listOf("else", "catch", "finally")
        private val TYPE_SIGNS = setOf(".", ",", "?", "*", "[", "]")
        private val GO_HEADER = setOf(",", ".", "*", "[", "]", "...", ")", "<-")
        private val IN_PATTERNS = setOf("{", "[", "(", ",", ":", "...")
        private val BEFORE_FIELDS = setOf("private", "public", "protected", "readonly")
        private val BEFORE_VARIABLES = setOf("final", "const", "using", "ref", "readonly", "static")
        private val BEFORE_PARAMETERS = setOf("final", "ref", "out", "in", "params", "this", "scoped", "readonly", "@")
        private val KOTLIN_ARRAYS = setOf("Int", "Long", "Short", "Byte", "Char", "Double", "Float", "Boolean")
    }
}
