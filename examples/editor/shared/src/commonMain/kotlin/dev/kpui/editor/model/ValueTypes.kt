package dev.kpui.editor.model

/** What others know of the code that a refactoring reads: a language server, and the other files of the project. */
interface KnownCode {
    /** The type of the variable whose name ends at [offset], where somebody knows it. */
    fun typeOf(offset: Int): String? = null

    /** How the functions, properties and classes named [name] are declared in the project's files, each as one line; `null` where nobody asked yet. */
    fun declarationsOf(name: String): List<String>? = emptyList()

    /** Nobody knows more than the text says. */
    object Nothing : KnownCode
}

/** What a Kotlin lambda is given: [receiver] as `this` and [parameters]; [returnsNothing] is `null` where nobody knows. */
internal class LambdaShape(val receiver: String?, val parameters: List<String?>, val returnsNothing: Boolean?, val isSuspending: Boolean = false)

/** How a function or a property is declared. */
internal class Signature(val parameters: List<String?>, val result: String?, val isFunction: Boolean)

/**
 * Says what type a value has, as far as the text tells: by its declaration, by what a literal, a comparison or a
 * constructor is, by the functions of this file and of the project that have only one type for their name, and by some of
 * the most used functions of the standard libraries. `null` is an answer like any other: somebody has to write the type then.
 */
internal class ValueTypes(private val shape: CodeShape, private val names: LocalNames, private val known: KnownCode) {
    private val code = shape.code
    private val rope = shape.rope
    private val language = shape.language
    private val isKotlin = language == KotlinTokenizer
    private val isScript = language is ScriptTokenizer
    private val isGo = language == GoTokenizer

    /** The names whose declarations in other files would have helped, see [KnownCode.declarationsOf]. */
    val missing = LinkedHashSet<String>()

    private val locals = HashMap<Local, String?>()
    private val signatures = HashMap<String, List<Signature>>()
    private var depth = 0

    private val string = when {
        isKotlin || language == JavaTokenizer -> "String"
        else -> "string"
    }
    private val bool = if (isKotlin) "Boolean" else if (language == JavaTokenizer || isScript) "boolean" else "bool"
    private val int = if (isKotlin) "Int" else if (isScript) "number" else "int"

    // -----------------------------------------------------------------------------------------
    // Names
    // -----------------------------------------------------------------------------------------

    /** The type of [local], or `null` where nothing says it. */
    fun of(local: Local): String? {
        if (local in locals) return locals[local]
        // What it is made of can lead back to it in code that is still being typed.
        locals[local] = null
        val type = local.type ?: known.typeOf(code.until(local.at))?.let(::cleaned) ?: deeper { inferred(local) }
        locals[local] = type
        return type
    }

    private inline fun <T> deeper(ask: () -> T?): T? {
        if (depth > DEEPEST) return null
        depth++
        try {
            return ask()
        } finally {
            depth--
        }
    }

    // `: List<String!>` as a server writes it; one that it cut off says nothing.
    private fun cleaned(label: String): String? = label.trim().removePrefix(":").replace("!", "").trim().takeIf { it.isNotEmpty() && '…' !in it && "..." !in it && '{' !in it }

    private fun inferred(local: Local): String? {
        val value = local.value
        if (isGo) {
            if (code.text(value?.last ?: 0) == ")" && shape.isSign(code.partner(value!!.last) - 1, ".")) return if (local.index == 1) "bool" else asserted(value)
            // By custom, unless a generic function says that it is something else.
            if (local.name == "err" && (value == null || value.none { code.isSign(it) && code.text(it) == "[" })) return "error"
            if (local.name == "ok" && local.index == 1) return "bool"
        }
        return when (local.kind) {
            LocalKind.Loop -> {
                val through = of(value ?: return null)
                if (!isGo) return through?.let(::elementOf)?.let { if (local.index >= 0) partOf(it, local.index) else it }
                val isMap = through?.startsWith("map[") == true
                when {
                    through == null -> null
                    through == "string" -> if (local.index <= 0) "int" else "rune"
                    through == "int" -> "int"
                    isMap -> goMap(through)?.let { if (local.index <= 0) it.first else it.second }
                    local.index <= 0 -> if (through.startsWith("chan")) elementOf(through) else "int"
                    else -> elementOf(through)
                }
            }
            LocalKind.Variable -> {
                val type = of(value ?: return null)
                if (local.index < 0 || type == null) return type
                // One of several.
                if (isGo) parts(type.removeSurrounding("(", ")")).getOrNull(local.index)?.takeIf { type.startsWith("(") } else partOf(type, local.index)
            }
            LocalKind.Parameter -> {
                val open = shape.parent(local.at)
                if (isKotlin) return if (open >= 0 && code.text(open) == "{") lambda(open)?.parameters?.getOrNull(maxOf(0, local.index)) else null
                arrowParameter(local, open)
            }
            else -> null
        }
    }

    // `next.(*Cup)`
    private fun asserted(value: IntRange): String? {
        val open = code.partner(value.last)
        return text(open + 1, value.last - 1).takeIf { it != "type" }
    }

    // `val (name, price) = cup`
    private fun partOf(type: String, index: Int): String? = when {
        !isKotlin -> null
        type.startsWith("Pair<") || type.startsWith("Triple<") || type.startsWith("Map.Entry<") -> argumentsOf(type).getOrNull(index)
        type.startsWith("IndexedValue<") -> if (index == 0) "Int" else argumentsOf(type).singleOrNull()
        else -> null
    }

    // `cups.map(cup => ...)`: one of the cups.
    private fun arrowParameter(local: Local, open: Int): String? {
        // `(cup, i) => ` has brackets of its own.
        val isList = open >= 0 && code.text(open) == "(" && code.text(code.partner(open) + 1).let { it == "=>" || it == "->" }
        val call = if (isList) shape.parent(open) else open
        if (call < 1 || code.text(call) != "(" || !shape.isName(call - 1) || !names.isMember(call - 1)) return null
        val name = code.text(call - 1)
        val from = of(beginOfChain(call - 1)..call - 3)?.let(::elementOf) ?: return null
        return when {
            isScript && name in SCRIPT_ELEMENTS -> if (local.index <= 0) from else if (local.index == 1) "number" else null
            language == JavaTokenizer && name in JAVA_ELEMENTS && local.index <= 0 -> from
            language == CSharpTokenizer && name in CSHARP_ELEMENTS && local.index <= 0 -> from
            else -> null
        }
    }

    // Where the value begins on which the name at [at] is called: `kitchen` of `kitchen.cups(1).size`.
    private fun beginOfChain(at: Int): Int {
        var i = at
        while (i >= 2 && names.isMember(i)) {
            i -= 2
            while (i > 0 && (code.closes(i) || shape.isSign(i, "!!"))) {
                if (shape.isSign(i, "!!")) {
                    i--
                    continue
                }
                val open = code.partner(i)
                if (open <= 0) return maxOf(open, 0)
                i = if (code.isSign(open - 1) && !code.closes(open - 1)) return open else open - 1
            }
        }
        return i
    }

    // -----------------------------------------------------------------------------------------
    // Values
    // -----------------------------------------------------------------------------------------

    /** The type of the value that the pieces [value] are, or `null` where nothing says it. */
    fun of(value: IntRange): String? = deeper { value(value.first, value.last) }

    private fun text(first: Int, last: Int): String = rope.substring(code.from(first), code.until(last)).replace(SPACES, " ")

    private fun value(first: Int, last: Int): String? {
        if (first < 0 || first > last || last >= code.size) return null
        if (isGo) composite(first, last)?.let { return it }
        // `(...)` alone.
        if (code.text(first) == "(" && code.partner(first) == last) return value(first + 1, last - 1)
        val joined = shape.statements.joined(first, last) ?: return choice(first, last)
        if (joined.levels.isEmpty()) return operand(first, joined.cores[0], last)
        val level = joined.levels.min()
        val k = joined.levels.indexOfLast { it == level }
        val left = joined.operands[0].first..joined.operands[k].last
        val right = joined.operands[k + 1].first..joined.operands.last().last
        val sign = code.text(left.last + 1)
        if (level < ExtractVariable.SHIFT && (sign in COMPARES || sign == "!" && code.kind(left.last + 2) == PieceKind.Word)) return bool
        return when (sign) {
            "as" -> text(right.first, right.last) + if (isKotlin && shape.isSign(left.last + 2, "?")) "?" else ""
            "?:", "??" -> value(left.first, left.last)?.let(::withoutNull) ?: value(right.first, right.last)
            "+" -> {
                val a = value(left.first, left.last)
                val b = value(right.first, right.last)
                if (a == string || b == string && !isKotlin) string else number(a, b, left, right)
            }
            "-", "*", "/", "%", "**" -> number(value(left.first, left.last), value(right.first, right.last), left, right)
            "..", "..<", "..=", "until", "downTo", "step" -> when (value(left.first, left.last)) {
                "Int" -> if (sign == "downTo" || sign == "step") "IntProgression" else "IntRange"
                "Char" -> "CharRange"
                "Long" -> "LongRange"
                "IntRange", "IntProgression" -> "IntProgression"
                else -> null
            }
            "to" -> {
                val a = value(left.first, left.last)
                val b = value(right.first, right.last)
                if (a != null && b != null) "Pair<$a, $b>" else null
            }
            "&", "|", "^", "<", ">", "shl", "shr", "ushr", "and", "or", "xor" -> value(left.first, left.last)
            else -> null
        }
    }

    // `ready ? 1 : 2`, `if (ready) 1 else 2`: what both have.
    private fun choice(first: Int, last: Int): String? {
        var from = first
        val other: Int
        if (isKotlin) {
            if (!shape.isWord(first, "if") || !shape.isSign(first + 1, "(")) return null
            from = shape.after(first + 1)
            other = level(from, last, "else")
        } else {
            from = level(first, last, "?") + 1
            if (from == 0) return null
            other = level(from, last, ":")
        }
        if (other <= from || shape.isSign(from, "{")) return null
        val a = value(from, other - 1) ?: return null
        val b = value(other + 1, last) ?: return null
        return if (a == b) a else null
    }

    // Where [text] is between [first] and [last], in no other brackets, or -1.
    private fun level(first: Int, last: Int, text: String): Int {
        var i = first
        while (i <= last) if (code.kind(i) != PieceKind.Value && code.text(i) == text) return i else i = shape.after(i)
        return -1
    }

    private fun number(a: String?, b: String?, left: IntRange, right: IntRange): String? {
        if (isScript) return if (a == "number" || b == "number") "number" else null
        // In Go both have one type, which a number takes on.
        if (isGo) return if (isNumber(left)) b else a
        val order = if (isKotlin) KOTLIN_NUMBERS else OTHER_NUMBERS
        val i = order.indexOf(a)
        val j = order.indexOf(b)
        if (i == 0 || j == 0) return order[0]
        if (i < 0 || j < 0) return null
        return order[minOf(i, j)]
    }

    private fun isNumber(value: IntRange): Boolean = value.first == value.last && code.kind(value.first) == PieceKind.Value && !code.isString(value.first)

    // Go's `Cup{Size: 1}`, `&Cup{}`, `[]string{"a"}`, `map[string]int{}`.
    private fun composite(first: Int, last: Int): String? {
        val isPointer = shape.isSign(first, "&")
        val from = if (isPointer) first + 1 else first
        if (code.isSign(from) && code.text(from) != "[" || code.kind(from) == PieceKind.Value) return null
        val end = shape.endOfType(from)
        if (end > last || !shape.isSign(end, "{") || code.partner(end) != last) return null
        return if (code.text(from) == "func") null else (if (isPointer) "*" else "") + text(from, end - 1)
    }

    private fun operand(first: Int, core: Int, last: Int): String? {
        if (first < core) {
            val sign = code.text(first)
            // `(int) size`
            if (sign == "(" && code.partner(first) in first..core) return text(first + 1, code.partner(first) - 1)
            return when (sign) {
                "!", "not" -> bool
                "new" -> {
                    val end = shape.endOfType(core)
                    val made = text(core, minOf(end, last + 1) - 1)
                    // `new ArrayList<>()` leaves out what it is of; what is called on it is something else.
                    if (made.endsWith("<>") || !shape.isSign(end, "(") && !shape.isSign(end, "{") || code.partner(end) != last && !(code.partner(end) + 1 == last || shape.isSign(code.partner(end) + 1, "{"))) null else made
                }
                "-", "+", "~", "++", "--" -> operandBehind(first + 1, core, last)
                "await" -> operandBehind(first + 1, core, last)?.let { type -> if (type.startsWith("Task<") || type.startsWith("ValueTask<") || type.startsWith("Promise<")) argumentsOf(type).singleOrNull() else null }
                "&" -> if (isGo) operandBehind(first + 1, core, last)?.let { "*$it" } else null
                "*" -> if (isGo) operandBehind(first + 1, core, last)?.takeIf { it.startsWith("*") }?.drop(1) else null
                else -> null
            }
        }
        return chain(core, last)
    }

    private fun operandBehind(first: Int, core: Int, last: Int): String? = if (first < core) operand(first, core, last) else chain(core, last)

    // What `kitchen.cups(1)[2].size` comes to: piece by piece from the left.
    private fun chain(core: Int, last: Int): String? {
        var isStatic = false
        var mayBeNull = false
        var i: Int
        var type: String?
        val text = code.text(core)
        when {
            code.kind(core) == PieceKind.Value -> {
                type = literal(core)
                i = core + 1
                while (i <= last && code.isString(i)) i++
            }
            text == "(" -> {
                type = value(core + 1, code.partner(core) - 1)
                i = code.partner(core) + 1
            }
            text == "[" -> {
                type = if (isScript) listOf(core)?.let { "$it[]" } else null
                i = code.partner(core) + 1
            }
            code.kind(core) == PieceKind.Word -> {
                type = when (text) {
                    "true", "false" -> bool
                    "this" -> typeAround(core)
                    else -> null
                }
                // `string.Join(...)`
                isStatic = type == null && text in CSHARP_WORDS
                if (isStatic) type = text
                i = core + 1
            }
            shape.isName(core) -> {
                val call = Call.behind(this, core, last)
                val local = if (call == null || names.meaning(core)?.kind != LocalKind.Function) names.meaning(core) else null
                when {
                    call != null -> type = if (local == null) called(null, false, text, call) else null
                    local != null -> type = of(local)
                    text[0].isUpperCase() && text.any { it.isLowerCase() } && core < last -> {
                        type = text
                        isStatic = true
                    }
                    else -> type = property(null, text, isMember = false)
                }
                i = (call?.last ?: core) + 1
            }
            else -> return null
        }
        while (i <= last) {
            val sign = code.text(i)
            when {
                sign == "." || sign == "?." -> {
                    if (sign == "?.") mayBeNull = true
                    val name = code.text(i + 1)
                    if (!shape.isName(i + 1)) return null
                    val call = Call.behind(this, i + 1, last)
                    val receiver = type?.let(::withoutNull)
                    val next = (call?.last ?: (i + 1)) + 1
                    if (isStatic && name[0].isUpperCase() && name.any { it.isLowerCase() } && isKotlin) {
                        // `Shape.Circle(4)`; one without parentheses can be anything.
                        type = "$type.$name"
                        isStatic = call == null
                        if (isStatic && next > last) return null
                    } else {
                        type = if (call != null) called(receiver, isStatic, name, call) else if (isStatic) constant(receiver, name) else property(receiver, name, isMember = true)
                        isStatic = false
                    }
                    i = next
                }
                sign == "!!" || sign == "!" -> {
                    type = type?.let(::withoutNull)
                    mayBeNull = false
                    i++
                }
                sign == "[" -> {
                    // `cups[1:3]` is as many as there are, not one of them.
                    val isPart = isGo && level(i + 1, code.partner(i) - 1, ":") >= 0
                    type = if (isPart) type?.takeIf { it.startsWith("[]") || it == "string" } ?: return null else indexed(type ?: return null)
                    i = code.partner(i) + 1
                }
                else -> return null
            }
        }
        if (isStatic) return null
        return if (mayBeNull && type != null && isKotlin && !type.endsWith("?")) "$type?" else type
    }

    // What is behind a name that is called: its types, its parentheses and the lambda behind them.
    private class Call(val types: String?, val arguments: List<IntRange>, val lambda: Int, val last: Int, val isMember: Boolean) {
        companion object {
            fun behind(types: ValueTypes, name: Int, last: Int): Call? {
                val shape = types.shape
                val code = shape.code
                var i = name + 1
                var of: String? = null
                if (shape.isSign(i, "<") && code.touchesNext(name)) {
                    val end = shape.endOfTypes(i)
                    if (end < 0 || end > last || !shape.isSign(end, "(") && !shape.isSign(end, "{")) return null
                    of = types.text(i, end - 1)
                    i = end
                }
                val arguments = ArrayList<IntRange>()
                var isCall = false
                if (i <= last && shape.isSign(i, "(") && code.touchesNext(i - 1) && code.partner(i) > 0) {
                    isCall = true
                    var from = i + 1
                    val close = code.partner(i)
                    var j = from
                    while (j <= close) {
                        if (j == close || shape.isSign(j, ",")) {
                            if (j > from) arguments += from..j - 1
                            from = j + 1
                            j++
                        } else {
                            j = shape.after(j)
                        }
                    }
                    i = close + 1
                }
                var lambda = -1
                if (types.isKotlin && i <= last && shape.isSign(i, "{") && code.partner(i) > 0) {
                    lambda = i
                    i = code.partner(i) + 1
                }
                return if (isCall || lambda >= 0) Call(of, arguments, lambda, i - 1, types.names.isMember(name)) else null
            }
        }
    }

    private fun literal(at: Int): String? {
        val said = rope.substring(code.from(at), code.until(at))
        if (code.isString(at)) return if (said[0] == '\'' && !isScript) if (isKotlin) "Char" else if (isGo) "rune" else "char" else string
        if (isScript) return if (said.endsWith("n")) "bigint" else "number"
        val isHex = said.startsWith("0x", ignoreCase = true)
        val end = said.last().lowercaseChar()
        return when {
            isGo -> if ('.' in said || !isHex && 'e' in said) "float64" else "int"
            end == 'l' -> if (isKotlin) "Long" else "long"
            isHex || said.startsWith("0b", ignoreCase = true) -> if (end == 'u') if (isKotlin) "UInt" else "uint" else int
            end == 'u' -> if (isKotlin) "UInt" else "uint"
            end == 'f' -> if (isKotlin) "Float" else "float"
            end == 'm' && language == CSharpTokenizer -> "decimal"
            '.' in said || 'e' in said.lowercase() || end == 'd' -> if (isKotlin) "Double" else "double"
            else -> int
        }
    }

    // The type that all in the brackets at [open] have, or `null`.
    private fun listOf(open: Int): String? {
        val close = code.partner(open)
        var type: String? = null
        var from = open + 1
        var i = from
        while (i <= close) {
            if (i == close || shape.isSign(i, ",")) {
                if (i > from) {
                    val own = value(from, i - 1) ?: return null
                    if (type != null && type != own) return null
                    type = own
                }
                from = i + 1
                i++
            } else {
                i = shape.after(i)
            }
        }
        return type
    }

    // The name of the type around piece [at].
    private fun typeAround(at: Int): String? {
        var open = shape.parent(at)
        while (open >= 0 && !shape.isType(open)) {
            // Another `this`.
            if (isKotlin && lambda(open)?.receiver != null) return lambda(open)?.receiver
            open = shape.parent(open)
        }
        return if (open < 0) null else nameOfType(open)
    }

    /** The name of the type whose members the `{` at [open] begins, or `null` for one without. */
    fun nameOfType(open: Int): String? {
        var i = open - 1
        while (i > 0) {
            if (code.kind(i) == PieceKind.Word && code.text(i) in CodeShape.TYPES || shape.isWord(i, "object")) return if (shape.isName(i + 1)) code.text(i + 1).takeIf { !shape.isSign(i + 2, "<") } else null
            if (shape.isSign(i, ";") || shape.isSign(i, "}") || shape.isSign(i, "{")) return null
            i = shape.before(i)
        }
        return null
    }

    // -----------------------------------------------------------------------------------------
    // What is called
    // -----------------------------------------------------------------------------------------

    private fun called(receiver: String?, isStatic: Boolean, name: String, call: Call): String? {
        // `Cup(4)`, `ArrayList<Int>()`
        if (isKotlin && receiver == null && name[0].isUpperCase()) {
            if (call.types != null) return name + call.types
            return if (name in KOTLIN_GENERICS) null else name.takeIf { signaturesOf(name).none { it.isFunction } }
        }
        val own = when {
            isKotlin -> kotlinCall(receiver, name, call)
            isStatic -> STATIC_CALLS["$receiver.$name"]
            receiver == null -> if (isGo) goCall(name, call) else null
            isScript -> SCRIPT_CALLS[name] ?: if (name in SCRIPT_SAME) receiver else if (name in SCRIPT_ELEMENT) elementOf(receiver)?.let { "$it | undefined" } else null
            language == JavaTokenizer -> JAVA_CALLS[name] ?: if (name == "get" || name in JAVA_ELEMENT) indexed(receiver) else null
            language == CSharpTokenizer -> CSHARP_CALLS[name] ?: when (name) {
                "ToList" -> elementOf(receiver)?.let { "List<$it>" }
                "ToArray" -> elementOf(receiver)?.let { "$it[]" }
                in CSHARP_SAME -> elementOf(receiver)?.let { "IEnumerable<$it>" }
                in CSHARP_ELEMENT -> elementOf(receiver)
                else -> null
            }
            else -> null
        } ?: if (receiver == null || isGo) null else EVERYWHERE_CALLS[name]?.let { if (it == "String") string else if (it == "Boolean") bool else int }
        if (receiver != null && isBuiltIn(receiver)) return own
        // `textproto.NewReader()` of a package is another one than the `NewReader` here.
        if (isGo && receiver == null && call.isMember) return null
        // One of the library's as long as nobody knows on what it is called.
        if (isKotlin && receiver == null && call.isMember && (name in KOTLIN_IT || name in KOTLIN_INDEXED || name in KOTLIN_ELEMENTS || name in KOTLIN_PLAIN || name in KOTLIN_TEXT || name in EVERYWHERE_CALLS)) return own
        if (receiver != null && !isOurs(receiver)) return own
        return agreed(own, signaturesOf(name).filter { it.isFunction })?.takeIf { it.isNotEmpty() && it != "void" && it != "Unit" }
    }

    private fun property(receiver: String?, name: String, isMember: Boolean): String? {
        val own = when {
            receiver == null -> null
            isKotlin && (name == "keys" || name == "values") && MAPS.any { receiver.startsWith(it) } -> argumentsOf(receiver).let { if (it.size != 2) null else if (name == "keys") "Set<${it[0]}>" else "Collection<${it[1]}>" }
            isKotlin && (name == "key" || name == "value") && receiver.startsWith("Map.Entry<") -> argumentsOf(receiver).getOrNull(if (name == "key") 0 else 1)
            isKotlin && (name == "first" || name == "second") && receiver.startsWith("Pair<") -> argumentsOf(receiver).getOrNull(if (name == "first") 0 else 1)
            else -> null
        } ?: if (receiver == null || isGo) null else PROPERTIES[name]?.let { if (it == "Int") int else it }.takeIf { it != "IntRange" || isKotlin }
        if (receiver != null) {
            if (isBuiltIn(receiver)) return own
            propertyOf(receiver, name)?.let { return it }
            if (!isOurs(receiver)) return own
        } else if (isMember) {
            // Many classes have a `name`.
            return null
        }
        // The one of this file is nearer than all others.
        if (!isMember) signaturesHere(name).filter { !it.isFunction }.let { here -> if (here.isNotEmpty()) return agreed(own, here) }
        return agreed(own, signaturesOf(name).filter { !it.isFunction })
    }

    // Whether the project declares the type [type], and so what it has.
    private fun isOurs(type: String): Boolean {
        val name = type.substringBefore('<').substringBefore('?').substringAfterLast('.')
        if (isDeclaredHere(name)) return true
        val there = known.declarationsOf(name)
        if (there == null) missing += name
        return !there.isNullOrEmpty()
    }

    // `class Cup(val size: Int)`: the type of a property that stands behind the name of its class.
    private fun propertyOf(type: String, name: String): String? {
        if (!isKotlin) return null
        val cls = type.substringBefore('<').substringBefore('?').substringAfterLast('.')
        for (at in declaredHere[cls].orEmpty()) Signatures.property(shape, at, name)?.let { return it }
        for (line in known.declarationsOf(cls).orEmpty()) Signatures.property(line, cls, name)?.let { return it }
        return null
    }

    private fun constant(type: String?, name: String): String? = when (name) {
        "MAX_VALUE", "MIN_VALUE", "MaxValue", "MinValue" -> if (type == "Integer") "int" else type
        "Empty" -> if (type == "string") "string" else null
        else -> signaturesOf(name).filter { !it.isFunction }.let { agreed(null, it) }
    }

    // A name that means one thing in the libraries and another one in the project says nothing.
    private fun agreed(own: String?, declared: List<Signature>): String? {
        if (declared.isEmpty()) return own
        val type = declared.map { it.result }.distinct().singleOrNull() ?: return null
        return if (own == null || own == type) type else null
    }

    private fun isBuiltIn(type: String): Boolean = type.substringBefore('<').let { it in BUILT_IN || it in OTHER_NUMBERS } || type.endsWith("[]")

    private fun kotlinCall(receiver: String?, name: String, call: Call): String? {
        val of = call.types?.removeSurrounding("<", ">")
        if (receiver == null) {
            val kind = when (name) {
                "listOf", "listOfNotNull", "List", "emptyList" -> "List"
                "mutableListOf" -> "MutableList"
                "arrayListOf" -> "ArrayList"
                "setOf", "emptySet" -> "Set"
                "mutableSetOf" -> "MutableSet"
                "hashSetOf" -> "HashSet"
                "arrayOf" -> "Array"
                "mapOf", "emptyMap" -> "Map"
                "mutableMapOf" -> "MutableMap"
                "hashMapOf" -> "HashMap"
                "sequenceOf" -> "Sequence"
                else -> return when (name) {
                    "buildString", "readln" -> "String"
                    "maxOf", "minOf", "max", "min", "abs", "requireNotNull", "checkNotNull" -> call.arguments.firstOrNull()?.let(::of)?.let(::withoutNull)
                    "intArrayOf" -> "IntArray"
                    "buildList" -> of?.let { "List<$it>" }
                    "sqrt", "sin", "cos", "pow" -> "Double".takeIf { call.arguments.firstOrNull()?.let(::of) == "Double" }
                    else -> null
                }
            }
            if (of != null) return "$kind<$of>"
            val types = call.arguments.map { of(it) ?: return null }.distinct()
            val one = types.singleOrNull() ?: return null
            return if (kind.endsWith("Map")) one.takeIf { it.startsWith("Pair<") }?.let { kind + it.removePrefix("Pair") } else "$kind<$one>"
        }
        return when (name) {
            "apply", "also", "copy", "coerceIn", "coerceAtLeast", "coerceAtMost" -> receiver
            "toLong", "toDouble", "toFloat", "toShort", "toByte", "toChar", "toUInt" -> name.removePrefix("to")
            "toIntOrNull" -> "Int?"
            "toDoubleOrNull" -> "Double?"
            "toLongOrNull" -> "Long?"
            "first", "last", "single", "random", "removeAt", "removeFirst", "removeLast", "elementAt", "reduce" -> elementOf(receiver)
            "firstOrNull", "lastOrNull", "singleOrNull", "find", "findLast", "getOrNull", "maxOrNull", "minOrNull", "maxByOrNull", "minByOrNull", "randomOrNull", "removeLastOrNull", "removeFirstOrNull" ->
                if (receiver == "Regex") "MatchResult?" else elementOf(receiver)?.let { if (it.endsWith("?")) it else "$it?" }
            "get" -> indexed(receiver)
            "getValue", "getOrPut" -> argumentsOf(receiver).getOrNull(1)
            "getOrDefault" -> argumentsOf(receiver).getOrNull(1)
            "split", "lines" -> "List<String>"
            "withIndex" -> elementOf(receiver)?.let { "Iterable<IndexedValue<$it>>" }
            "substringBefore", "substringAfter", "substringBeforeLast", "substringAfterLast", "removePrefix", "removeSuffix", "padStart", "padEnd", "ifEmpty", "ifBlank", "trimStart", "trimEnd", "repeat" -> if (receiver == "String") "String" else null
            "filter", "take", "drop", "takeWhile", "dropWhile", "takeLast", "dropLast", "filterNot" -> if (receiver == "String") "String" else elementOf(receiver)?.let { "List<$it>" }.takeIf { !receiver.startsWith("Sequence") && MAPS.none { receiver.startsWith(it) } }
            "sorted", "sortedBy", "sortedByDescending", "sortedDescending", "sortedWith", "reversed", "distinct", "distinctBy", "shuffled", "toList", "filterNotNull" ->
                elementOf(receiver)?.let { "List<${if (name == "filterNotNull") withoutNull(it) else it}>" }.takeIf { !receiver.startsWith("Sequence") || name == "toList" }
            "matchEntire", "matchAt" -> if (receiver == "Regex") "MatchResult?" else null
            "findAll" -> if (receiver == "Regex") "Sequence<MatchResult>" else null
            "toMutableList" -> elementOf(receiver)?.let { "MutableList<$it>" }
            "toSet" -> elementOf(receiver)?.let { "Set<$it>" }
            "toMutableSet" -> elementOf(receiver)?.let { "MutableSet<$it>" }
            "asSequence" -> elementOf(receiver)?.let { "Sequence<$it>" }
            else -> null
        }
    }

    private fun goCall(name: String, call: Call): String? = when (name) {
        "len", "cap", "copy" -> "int"
        "make", "new" -> call.arguments.firstOrNull()?.let { (if (name == "new") "*" else "") + text(it.first, it.last) }
        "append" -> call.arguments.firstOrNull()?.let(::of)
        in GO_NUMBERS, "string" -> name
        else -> null
    }

    // -----------------------------------------------------------------------------------------
    // What a type is made of
    // -----------------------------------------------------------------------------------------

    private fun withoutNull(type: String): String = if (isKotlin || language == CSharpTokenizer) type.removeSuffix("?") else type

    private fun elementOf(whole: String): String? {
        val type = withoutNull(whole)
        if (isGo) return if (type.startsWith("[]")) type.drop(2) else if (type.startsWith("chan ")) type.drop(5) else null
        if (type.endsWith("[]")) return type.dropLast(2)
        if (type == "String" || type == "CharRange") return "Char".takeIf { isKotlin }
        if (type == "string") return if (isScript) "string" else "char"
        if (type == "IntRange" || type == "IntProgression" || type == "IntArray") return "Int"
        if (isKotlin && type.endsWith("Array") && type != "Array") return type.removeSuffix("Array")
        if (type == "LongRange") return "Long"
        val arguments = argumentsOf(type)
        val name = type.substringBefore('<')
        if (arguments.size == 2 && name.endsWith("Map") && isKotlin) return "Map.Entry" + type.substring(name.length)
        if (arguments.size == 2 && name.endsWith("Dictionary")) return "KeyValuePair" + type.substring(name.length)
        return arguments.singleOrNull()?.removePrefix("out ")?.removePrefix("in ")?.removePrefix("? extends ")?.takeIf { it != "*" && it != "?" && COLLECTIONS.any { word -> name.endsWith(word) } }
    }

    // `cups[1]`, `prices["tea"]`
    private fun indexed(whole: String): String? {
        val type = withoutNull(whole)
        if (isGo) return goMap(type)?.second ?: elementOf(type)
        val arguments = argumentsOf(type)
        if (arguments.size == 2) return if (type.substringBefore('<').let { it.endsWith("Map") || it.endsWith("Dictionary") }) arguments[1] + if (isKotlin && !arguments[1].endsWith("?")) "?" else "" else null
        return elementOf(type)
    }

    private fun goMap(type: String): Pair<String, String>? {
        if (!type.startsWith("map[")) return null
        var depth = 0
        for (i in 3 until type.length) {
            if (type[i] == '[') depth++ else if (type[i] == ']' && --depth == 0) return type.substring(4, i) to type.substring(i + 1)
        }
        return null
    }

    private fun argumentsOf(type: String): List<String> {
        val open = type.indexOf('<')
        return if (open < 0 || !type.endsWith(">")) emptyList() else parts(type.substring(open + 1, type.length - 1))
    }

    // -----------------------------------------------------------------------------------------
    // Declarations
    // -----------------------------------------------------------------------------------------

    private val declaredHere: Map<String, List<Int>> by lazy {
        val found = HashMap<String, MutableList<Int>>()
        // The outline of C# leaves the fields out.
        if (language == CSharpTokenizer) for (i in 0 until code.size) {
            if (shape.isName(i) && (shape.isSign(i + 1, ";") || shape.isSign(i + 1, "=")) && shape.isType(shape.parent(i)) && shape.typeBefore(i) >= 0) found.getOrPut(code.text(i)) { ArrayList() } += i
        }
        if (Outline.reads(language)) for (symbol in Outline.of(rope, language)) found.getOrPut(symbol.name) { ArrayList() } += code.at(symbol.offset)
        found
    }

    /** Whether this file declares something named [name] outside of functions. */
    fun isDeclaredHere(name: String): Boolean = name in declaredHere

    private fun signaturesOf(name: String): List<Signature> = signatures.getOrPut(name) {
        val here = signaturesHere(name)
        val there = known.declarationsOf(name)
        if (there == null) missing += name
        here + there.orEmpty().filter { !it.contains(PRIVATE) }.mapNotNull { Signatures.read(it, name, language) }
    }

    private fun signaturesHere(name: String): List<Signature> =
         declaredHere[name].orEmpty().mapNotNull { at -> Signatures.read(shape, at)?.let { if (it.result == null && isKotlin) Signature(it.parameters, valueOf(at, it.isFunction), it.isFunction) else it } }

    // `val size = 3`, `fun size() = 3`: the type of what is behind the `=`.
    private fun valueOf(at: Int, isFunction: Boolean): String? {
        val sign = if (isFunction) shape.after(at + 1) else at + 1
        return if (shape.isSign(sign, "=")) of(sign + 1..shape.endOf(sign + 1)) else null
    }

    /** What the function named [name] gives back, where there is one alone. */
    fun resultOf(at: Int): Signature? = Signatures.read(shape, at)

    /** What the lambda that the `{` at [open] begins is given in Kotlin, or `null` for another block and where nobody knows. */
    fun lambda(open: Int): LambdaShape? {
        if (!isKotlin || !isLambda(open)) return null
        val name = calleeOf(open)
        if (name < 0) return null
        val said = code.text(name)
        val receiver by lazy { if (names.isMember(name)) of(beginOfChain(name)..name - 2)?.let(::withoutNull) else null }
        val element by lazy { receiver?.let(::elementOf) }
        val isMember = names.isMember(name)
        return deeper {
            when {
                isMember && said in KOTLIN_IT -> LambdaShape(null, listOf(receiver), said == "also")
                isMember && (said == "apply" || said == "run") -> LambdaShape(receiver, emptyList(), said == "apply")
                said == "with" -> LambdaShape(code.partner(open - 1).takeIf { it > 0 }?.let { of(it + 1..open - 2) }, emptyList(), false)
                isMember && said in KOTLIN_INDEXED -> LambdaShape(null, listOf("Int", element), said.startsWith("forEach") || said.startsWith("onEach"))
                isMember && said in KOTLIN_ELEMENTS -> LambdaShape(null, listOf(element), said == "forEach" || said == "onEach")
                said == "repeat" -> LambdaShape(null, listOf("Int"), true)
                said == "buildString" -> LambdaShape("StringBuilder", emptyList(), true)
                said == "buildList" || said == "buildSet" -> LambdaShape(typesBefore(open)?.let { "Mutable" + said.removePrefix("build") + it }, emptyList(), true)
                said in KOTLIN_COROUTINES -> LambdaShape("CoroutineScope", emptyList(), said == "launch", isSuspending = true)
                said in KOTLIN_PLAIN -> LambdaShape(null, emptyList(), false)
                else -> {
                    val shapes = signaturesOf(said).filter { it.isFunction }.mapNotNull { signature -> signature.parameters.lastOrNull()?.let(Signatures::lambda) }
                    val first = shapes.firstOrNull()
                    first?.takeIf { shapes.all { other -> other.receiver == first.receiver && other.parameters == first.parameters && other.returnsNothing == first.returnsNothing } }
                }
            }
        }
    }

    private fun typesBefore(open: Int): String? {
        if (!shape.isSign(open - 1, ">")) return null
        var i = open - 1
        while (i > 0 && !shape.isSign(i, "<")) i--
        return text(i, open - 1)
    }

    /** Whether the `{` at [open] begins a lambda in Kotlin, not the body of something. */
    fun isLambda(open: Int): Boolean = isKotlin && code.text(open) == "{" && !shape.isType(open) && !shape.isFunctionBody(open) && shape.controlOf(open) == null &&
        !shape.statements.isOfBranches(open) && !shape.isSign(open - 1, "->") && code.text(open - 1).let { it != "init" && it != "try" }

    /** Whether what runs the lambda at [open] can wait for what is in it, as far as somebody knows; a lambda that is only kept cannot. */
    fun mayWait(open: Int): Boolean {
        val callee = calleeOf(open)
        if (callee < 0) return false
        val name = code.text(callee)
        if (name.startsWith("sort") || name == "sequence" || name == "generateSequence" || name == "lazy" || name == "Thread") return false
        return name in KOTLIN_IT || name in KOTLIN_INDEXED || name in KOTLIN_ELEMENTS || name in KOTLIN_PLAIN || name in KOTLIN_COROUTINES || name == "repeat" || name == "with" || name == "apply" || lambda(open)?.isSuspending != false
    }

    // The name of the function that gets the lambda at [open], or -1.
    private fun calleeOf(open: Int): Int {
        var i = open - 1
        if (shape.isSign(i, ")")) i = code.partner(i) - 1
        if (shape.isSign(i, ">")) {
            while (i > 0 && !shape.isSign(i, "<")) i--
            i--
        }
        return if (shape.isName(i)) i else -1
    }

    companion object {
        private const val DEEPEST = 12
        private val SPACES = Regex("\\s+")

        /** [text] parted at the commas that are in no brackets. */
        fun parts(text: String): List<String> {
            val found = ArrayList<String>()
            var depth = 0
            var from = 0
            for ((i, c) in text.withIndex()) when (c) {
                '<', '(', '[', '{' -> depth++
                '>' -> if (i == 0 || text[i - 1] != '-' && text[i - 1] != '=') depth--
                ')', ']', '}' -> depth--
                ',' -> if (depth == 0) {
                    found += text.substring(from, i).trim()
                    from = i + 1
                }
            }
            val rest = text.substring(from).trim()
            if (rest.isNotEmpty()) found += rest
            return found
        }

        private val COMPARES = setOf("==", "!=", "===", "!==", "<", ">", "<=", ">=", "&&", "||", "in", "is", "instanceof", "not")
        private val KOTLIN_NUMBERS = listOf("Double", "Float", "Long", "Int")
        private val OTHER_NUMBERS = listOf("double", "decimal", "float", "long", "int")
        private val GO_NUMBERS = setOf("int", "int8", "int16", "int32", "int64", "uint", "uint8", "uint16", "uint32", "uint64", "float32", "float64", "byte", "rune")
        private val CSHARP_WORDS = setOf("string", "int", "double", "long", "decimal", "float", "char", "bool")
        private val MAPS = listOf("Map<", "MutableMap<", "HashMap<", "LinkedHashMap<")
        private val COLLECTIONS = listOf("List", "Set", "Collection", "Iterable", "Sequence", "Array", "Queue", "Deque", "Stream", "IEnumerable", "IQueryable", "Flow", "Stack")
        private val BUILT_IN = setOf(
            "String", "Int", "Long", "Double", "Float", "Boolean", "Char", "List", "MutableList", "Set", "MutableSet", "Map", "MutableMap", "Collection", "Array", "IntArray", "Sequence",
            "ArrayList", "HashMap", "HashSet", "IntRange", "string", "number", "boolean", "bool", "char", "Dictionary", "IEnumerable", "StringBuilder",
        )
        private val KOTLIN_GENERICS = setOf("ArrayList", "HashMap", "HashSet", "LinkedHashMap", "LinkedHashSet", "ArrayDeque", "Pair", "Triple", "List", "MutableList", "Array", "MutableStateFlow", "MutableSharedFlow", "Channel", "CompletableDeferred", "Comparator", "Regex.Companion")

        private val EVERYWHERE_CALLS = HashMap<String, String>().apply {
            for (name in listOf("isEmpty", "isNotEmpty", "isBlank", "isNotBlank", "contains", "startsWith", "endsWith", "any", "all", "none", "equals", "containsKey", "isNullOrEmpty", "isNullOrBlank", "exists", "isDigit", "isLetter")) put(name, "Boolean")
            for (name in listOf("toString", "trim", "substring", "lowercase", "uppercase", "joinToString", "trimIndent", "trimMargin", "toUpperCase", "toLowerCase", "toLocaleString")) put(name, "String")
            for (name in listOf("indexOf", "lastIndexOf", "hashCode", "compareTo", "count", "toInt", "indexOfFirst", "indexOfLast")) put(name, "Int")
        }
        private val PROPERTIES = mapOf("size" to "Int", "length" to "Int", "lastIndex" to "Int", "ordinal" to "Int", "indices" to "IntRange", "Length" to "Int", "Count" to "Int")

        private val SCRIPT_ELEMENTS = setOf("map", "filter", "forEach", "some", "every", "find", "findIndex", "flatMap", "findLast")
        private val SCRIPT_ELEMENT = setOf("find", "pop", "shift", "at", "findLast")
        private val SCRIPT_SAME = setOf("filter", "slice", "concat", "reverse", "sort", "splice")
        private val SCRIPT_CALLS = mapOf("includes" to "boolean", "some" to "boolean", "every" to "boolean", "join" to "string", "split" to "string[]", "toFixed" to "string", "replace" to "string", "charCodeAt" to "number", "findIndex" to "number", "has" to "boolean")
        private val JAVA_ELEMENTS = setOf("forEach", "filter", "map", "anyMatch", "allMatch", "noneMatch", "flatMap", "removeIf", "mapToInt", "mapToLong", "mapToDouble", "peek", "mapToObj")
        private val JAVA_ELEMENT = setOf("getFirst", "getLast", "removeFirst", "removeLast", "poll", "peek", "pop")
        private val JAVA_CALLS = mapOf("size" to "int", "length" to "int", "charAt" to "char", "equalsIgnoreCase" to "boolean", "strip" to "String", "repeat" to "String", "formatted" to "String", "split" to "String[]", "hasNext" to "boolean", "toCharArray" to "char[]")
        private val CSHARP_ELEMENTS = setOf("Where", "Select", "Any", "All", "First", "FirstOrDefault", "Single", "SingleOrDefault", "Last", "LastOrDefault", "OrderBy", "OrderByDescending", "ForEach", "Sum", "Count", "GroupBy", "SelectMany", "ToDictionary", "Max", "Min", "MaxBy", "MinBy", "Average", "Find", "FindAll", "RemoveAll", "Exists", "TakeWhile", "SkipWhile")
        private val CSHARP_ELEMENT = setOf("First", "Single", "Last", "ElementAt", "MaxBy", "MinBy")
        private val CSHARP_SAME = setOf("Where", "OrderBy", "OrderByDescending", "Distinct", "Take", "Skip", "Reverse", "Concat", "TakeWhile", "SkipWhile")
        private val CSHARP_CALLS = mapOf(
            "ToString" to "string", "Any" to "bool", "All" to "bool", "Contains" to "bool", "ContainsKey" to "bool", "Count" to "int", "StartsWith" to "bool", "EndsWith" to "bool", "Trim" to "string", "Substring" to "string",
            "Replace" to "string", "ToUpper" to "string", "ToLower" to "string", "IndexOf" to "int", "Split" to "string[]", "Equals" to "bool", "GetHashCode" to "int", "CompareTo" to "int", "SaveChanges" to "int",
        )
        private val STATIC_CALLS = mapOf(
            "String.format" to "String", "String.valueOf" to "String", "String.join" to "String", "Integer.parseInt" to "int", "Integer.valueOf" to "Integer", "Long.parseLong" to "long", "Double.parseDouble" to "double",
            "Boolean.parseBoolean" to "boolean", "System.currentTimeMillis" to "long", "System.nanoTime" to "long", "Objects.hash" to "int", "Objects.equals" to "boolean", "Files.readString" to "String", "Math.sqrt" to "double", "Math.pow" to "double", "Math.random" to "double",
            "string.Join" to "string", "string.Format" to "string", "string.IsNullOrEmpty" to "bool", "string.IsNullOrWhiteSpace" to "bool", "string.Concat" to "string", "int.Parse" to "int", "int.TryParse" to "bool", "double.Parse" to "double", "double.TryParse" to "bool", "decimal.Parse" to "decimal",
            "Console.ReadLine" to "string?", "Math.Sqrt" to "double", "Math.Pow" to "double", "File.ReadAllText" to "string", "File.ReadAllLines" to "string[]", "File.Exists" to "bool", "Path.Combine" to "string", "Guid.NewGuid" to "Guid", "DateTime.Parse" to "DateTime",
            "JSON.stringify" to "string", "Math.floor" to "number", "Math.round" to "number", "Math.ceil" to "number", "Math.max" to "number", "Math.min" to "number", "Math.abs" to "number", "Date.now" to "number",
        )

        private val KOTLIN_IT = setOf("let", "also", "takeIf", "takeUnless", "use")
        private val KOTLIN_INDEXED = setOf("forEachIndexed", "mapIndexed", "filterIndexed", "onEachIndexed", "mapIndexedNotNull", "flatMapIndexed")
        private val KOTLIN_ELEMENTS = setOf(
            "forEach", "onEach", "map", "filter", "filterNot", "any", "all", "none", "first", "last", "find", "findLast", "firstOrNull", "lastOrNull", "single", "singleOrNull", "sortedBy", "sortedByDescending", "sortBy", "sortByDescending",
            "groupBy", "associateBy", "associateWith", "associate", "sumOf", "count", "maxOf", "minOf", "maxBy", "minBy", "maxByOrNull", "minByOrNull", "maxOfOrNull", "minOfOrNull", "flatMap", "mapNotNull", "partition", "takeWhile",
            "dropWhile", "indexOfFirst", "indexOfLast", "removeAll", "retainAll", "distinctBy", "joinToString", "firstNotNullOfOrNull", "firstNotNullOf", "dropLastWhile", "takeLastWhile",
        )
        private val KOTLIN_TEXT = setOf(
            "removePrefix", "removeSuffix", "removeSurrounding", "substringBefore", "substringAfter", "substringBeforeLast", "substringAfterLast", "split", "lines", "replace", "replaceFirstChar", "padStart", "padEnd", "trimStart", "trimEnd", "append",
            "add", "remove", "clear", "put", "get", "set", "apply", "toList", "toSet", "take", "drop", "sorted", "reversed", "iterator", "next", "toMap", "plus", "minus", "close", "read", "write",
        )
        private val PRIVATE = Regex("^[^(=]*\\bprivate\\b")
        private val KOTLIN_COROUTINES = setOf("launch", "async", "withContext", "coroutineScope", "supervisorScope", "runBlocking", "runTest", "withTimeout", "withTimeoutOrNull")
        private val KOTLIN_PLAIN = setOf("run", "synchronized", "withLock", "lazy", "runCatching", "getOrPut", "getOrElse", "require", "check", "ifEmpty", "generateSequence", "remember", "assertFailsWith")
    }
}

/** Reads how a function or a property is declared. */
internal object Signatures {
    /** What [line], a declaration of [name] in a file of the language [tokenizer] reads, says. */
    fun read(line: String, name: String, tokenizer: Tokenizer): Signature? {
        val shape = CodeShape(Highlighter(Rope.of(line.substringBefore("\n\n")), tokenizer))
        val at = (0 until shape.code.size).firstOrNull { shape.isName(it) && shape.code.text(it) == name && !shape.isSign(it - 1, "@") } ?: return null
        return read(shape, at)
    }

    /** The type of the property [name] that the class [cls] is given behind its name in [line], `class Cup(val size: Int)`. */
    fun property(line: String, cls: String, name: String): String? {
        val shape = CodeShape(Highlighter(Rope.of(line.substringBefore("\n\n")), KotlinTokenizer))
        val at = (0 until shape.code.size).firstOrNull { shape.isName(it) && shape.code.text(it) == cls && shape.isWord(it - 1, "class") } ?: return null
        return property(shape, at, name)
    }

    /** The same for the class whose name is piece [at]. */
    fun property(shape: CodeShape, at: Int, name: String): String? {
        if (at < 0 || !shape.isWord(at - 1, "class")) return null
        var open = at + 1
        if (shape.isSign(open, "<")) open = shape.endOfTypes(open)
        if (!shape.isSign(open, "(") || shape.code.partner(open) < 0) return null
        for (i in open + 1 until shape.code.partner(open)) {
            if (shape.isName(i) && shape.code.text(i) == name && shape.parent(i) == open && (shape.isWord(i - 1, "val") || shape.isWord(i - 1, "var"))) return read(shape, i)?.result
        }
        return null
    }

    /** What the declaration says whose name is piece [at]. */
    fun read(shape: CodeShape, at: Int): Signature? {
        val code = shape.code
        if (at < 0) return null
        val language = shape.language
        if (language == JavaTokenizer || language == CSharpTokenizer) {
            val open = at + 1
            val start = shape.typeBefore(at)
            val isVoid = shape.isWord(at - 1, "void")
            if (start < 0 && !isVoid) return null
            val type = if (isVoid) "void" else shape.rope.substring(code.from(start), code.until(at - 1))
            val isFunction = shape.isSign(open, "(")
            return Signature(emptyList(), type.takeIf { it != "var" && !isOpen(it, emptyList()) }, isFunction)
        }
        // The types that are only names here: `fun <T> first(`, `func first[T any](`.
        val open = ArrayList<String>()
        var end = at + 1
        if (language == GoTokenizer && shape.isSign(end, "[")) {
            for (i in end + 1 until code.partner(end)) if (shape.isName(i) && (shape.isSign(i - 1, "[") || shape.isSign(i - 1, ","))) open += code.text(i)
            end = shape.after(end)
        } else if (shape.isSign(end, "<")) {
            val behind = shape.endOfTypes(end)
            if (behind < 0) return null
            for (i in end + 1 until behind) if (shape.isName(i) && (shape.isSign(i - 1, "<") || shape.isSign(i - 1, ","))) open += code.text(i)
            end = behind
        }
        if (language == KotlinTokenizer) {
            var i = at - 1
            while (i > 0 && !shape.isWord(i, "fun") && !shape.isWord(i, "val") && !shape.isWord(i, "var") && !shape.begins(i)) i--
            if (shape.isSign(i + 1, "<")) for (j in i + 2 until at) if (shape.isName(j) && (shape.isSign(j - 1, "<") || shape.isSign(j - 1, ",") || shape.isWord(j - 1, "reified"))) open += code.text(j)
            if (shape.isWord(at - 1, "class") || shape.isWord(at - 1, "object") || shape.isWord(at - 1, "interface")) return null
        }
        fun typeAt(from: Int): String? = shape.rope.substring(code.from(from), code.until(maxOf(from, shape.endOfType(from) - 1))).takeIf { !isOpen(it, open) }
        if (!shape.isSign(end, "(")) return Signature(emptyList(), if (shape.isSign(end, ":") && end + 1 < code.size) typeAt(end + 1) else null, isFunction = false)
        val close = code.partner(end)
        if (close < 0) return null
        val parameters = ArrayList<String?>()
        if (language == KotlinTokenizer) {
            var i = end + 1
            while (i < close) {
                if (shape.isSign(i, ":")) parameters += typeAt(i + 1)
                // To the next one, past its type and what it is by itself.
                if (shape.isSign(i, ":")) while (i < close && !shape.isSign(i, ",")) i = if (shape.isSign(i, "<")) shape.endOfTypes(i).let { if (it < 0) i + 1 else it } else shape.after(i) else i = shape.after(i)
            }
        }
        val behind = close + 1
        val result = when (language) {
            GoTokenizer -> if (behind < code.size && !shape.isSign(behind, "{") && code.line(behind) == code.line(close)) typeAt(behind)?.let(::goResult) else ""
            else -> if (shape.isSign(behind, ":") && behind + 1 < code.size) typeAt(behind + 1) else if (language == KotlinTokenizer && !shape.isSign(behind, "=")) "Unit" else null
        }
        return Signature(parameters, result, isFunction = true)
    }

    /** `(int, error)` for Go's `(n int, err error)`, and `int` for `(n int)`. */
    fun goResult(result: String): String {
        if (!result.startsWith("(") || !result.endsWith(")")) return result
        val parts = ValueTypes.parts(result.substring(1, result.length - 1))
        if (parts.any { GO_NAMED.containsMatchIn(it) }) {
            val types = ArrayList<String>()
            // `(a, b int)`: the type of both.
            var last = ""
            for (part in parts.reversed()) {
                if (' ' in part) last = part.substringAfter(' ').trim()
                types += last
            }
            types.reverse()
            return if (types.size == 1) types[0] else types.joinToString(", ", "(", ")")
        }
        return if (parts.size == 1) parts[0] else result
    }

    // Whether [type] says something only together with what it is called with.
    private fun isOpen(type: String, names: List<String>): Boolean = WORDS.findAll(type).any { it.value in names || it.value.length == 1 && it.value[0].isUpperCase() }

    /** What a lambda of the type [type] is given, `Div.(Int) -> Unit`, or `null` where it is none. */
    fun lambda(type: String): LambdaShape? {
        var said = type.trim().removeSuffix("?").trim()
        if (said.startsWith("(") && said.endsWith(")")) said = said.drop(1).dropLast(1).trim()
        val isSuspending = said.startsWith("suspend ")
        if (isSuspending) said = said.removePrefix("suspend ").trim()
        // The parentheses before the last arrow outside of brackets.
        var depth = 0
        var close = -1
        var open = -1
        for ((i, c) in said.withIndex()) {
            if (c == '(' || c == '<') {
                if (c == '(' && depth == 0 && open < 0) open = i
                depth++
            } else if (c == ')' || c == '>' && (i == 0 || said[i - 1] != '-')) {
                depth--
                if (c == ')' && depth == 0 && close < 0) close = i
            }
        }
        if (open < 0 || close < 0 || !said.substring(close + 1).trimStart().startsWith("->")) return null
        val receiver = said.substring(0, open).trim().removeSuffix(".").trim()
        val parameters = ValueTypes.parts(said.substring(open + 1, close)).map { if (NAMED.containsMatchIn(it)) it.substringAfter(':').trim() else it }
        val result = said.substring(close + 1).trimStart().removePrefix("->").trim()
        return LambdaShape(receiver.ifEmpty { null }, parameters, result == "Unit", isSuspending)
    }

    private val WORDS = Regex("\\w+")
    private val GO_NAMED = Regex("^(?!chan |func |map |struct |interface )\\w+ ")
    private val NAMED = Regex("^\\w+\\s*:")
}
