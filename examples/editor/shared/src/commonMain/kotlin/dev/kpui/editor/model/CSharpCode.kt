package dev.kpui.editor.model

/** A parameter of a constructor: its [type] as written and its [name]. */
data class CsParameter(val type: String, val name: String)

/**
 * A field or property of a class, as Generate offers it (C#, and Kotlin, Java and C++ read the same
 * way): its [name] and [type] as written, whether it is a [property], whether it has an
 * initializer (`= new()`), and whether it is static. Computed properties (`=> ...`, a getter
 * with a body) are not members here: nothing assigns them.
 */
data class CsMember(
    val name: String,
    val type: String,
    val property: Boolean,
    val hasInitializer: Boolean,
    val isStatic: Boolean,
    /** Where the declaration ends: the end of its line, after which generated code may go. */
    val endOffset: Int,
    /** Whether it can be assigned after construction: C#'s but `readonly` fields, C++'s but `const` ones, Java's but `final` ones, Kotlin's `var` and not `val`. */
    val mutable: Boolean = true,
)

/**
 * A class, record or struct of a C# file (or a class of Kotlin, Java or C++, read by
 * [KotlinCode], [JavaCode] and [CppCode]): its [name], what it derives from ([baseClass], the first type of its base
 * list unless that names an interface by the `I` convention), its members and constructors,
 * and where its body is: the offsets of its braces, -1 for a Kotlin class without a body.
 */
data class CsClass(
    val name: String,
    val isAbstract: Boolean,
    val baseClass: String?,
    val members: List<CsMember>,
    val constructors: List<List<CsParameter>>,
    val openBrace: Int,
    val closeBrace: Int,
    /** Where the first member's declaration starts, or [closeBrace] in an empty body. */
    val firstMemberOffset: Int,
    /** The end of the line of the last field or property, constants and computed ones too; -1 without any. */
    val lastFieldEnd: Int = -1,
    /** The end of the line of the last constructor's body; -1 without any. */
    val lastConstructorEnd: Int = -1,
    /** Kotlin: a data class, which has equals, hashCode and toString already. Java: a record, which has a constructor as well. */
    val isData: Boolean = false,
    /** Kotlin: whether the primary constructor takes parameters, which a secondary one must hand on. */
    val hasPrimaryParameters: Boolean = false,
    /** Kotlin: where a body goes for a class without one, the end of its header. */
    val headerEnd: Int = -1,
    /** C++: whether what goes at the end of the body is public (a struct, or after `public:`). */
    val publicAtEnd: Boolean = true,
    /** C# and Kotlin: the type parameters as written after the name, `<TKey>`; empty without any. */
    val typeParameters: String = "",
    /** C#: a sealed class, in which nothing can be protected. */
    val isSealed: Boolean = false,
    /** Kotlin: an `object`, which nobody constructs and which is equal to itself alone. */
    val isObject: Boolean = false,
    /** Kotlin and Java: an enum, whose equals and hashCode are final. */
    val isEnum: Boolean = false,
    /** C#: a static class, which has no objects: nothing to construct, compare or print. */
    val isStatic: Boolean = false,
    /** C#: a struct, which EF Core does not make and which cannot have a protected member. */
    val isStruct: Boolean = false,
    /** C#: a class declared inside another one. */
    val isNested: Boolean = false,
    /** C#: the names of its properties and constants that are no [members], since nothing assigns them. */
    val computed: Set<String> = emptySet(),
    /** Java: the names of its methods, so that no getter is offered twice. */
    val methods: Set<String> = emptySet(),
)

/**
 * Reads the classes of a C# file from its text, for code generation (Alt+Insert): without a
 * language server and without a syntax tree. Comments and strings are blanked out first with
 * the tokenizer, then braces, semicolons and parentheses give the shape: what the usual style
 * of C# needs, and code it does not understand costs members, not the rest.
 */
object CSharpCode {
    /** The classes of [rope], nested ones too, in the order they start. */
    fun classes(rope: Rope): List<CsClass> {
        val code = blanked(rope)
        val out = ArrayList<CsClass>()
        val header = Regex("""\b(class|record|struct)\s+([A-Za-z_]\w*)""")
        for (match in header.findAll(code)) {
            // `record class X` and `record struct X` name the type after the second keyword.
            if (match.groupValues[2] == "class" || match.groupValues[2] == "struct") continue
            readClass(code, match.range.first, match.groupValues[2], match.range.last + 1)?.let { found ->
                out += if (match.groupValues[1] == "struct") found.copy(isStruct = true) else found
            }
        }
        // A class whose braces lie inside another's is nested.
        return out.map { c -> if (out.any { it.openBrace < c.openBrace && c.closeBrace < it.closeBrace }) c.copy(isNested = true) else c }
    }

    /** The innermost class whose body, or header line, holds [offset]. */
    fun classAt(rope: Rope, offset: Int): CsClass? =
        classes(rope).filter { offset in it.openBrace..it.closeBrace || rope.lineOf(offset) == rope.lineOf(it.openBrace) - 1 && offset < it.openBrace }
            .maxByOrNull { it.openBrace }

    // The text with every comment and string replaced by spaces, lines kept.
    private fun blanked(rope: Rope): String {
        val highlighter = Highlighter(rope, CSharpTokenizer)
        val tokens = Tokens()
        val out = StringBuilder(rope.length)
        for (line in 0 until rope.lineCount) {
            val content = highlighter.tokens(line, tokens)
            val chars = content.toCharArray()
            for (i in 0 until tokens.count) {
                val kind = tokens.kind(i)
                if (kind == TokenKind.Comment || kind == TokenKind.String || kind == TokenKind.Template) {
                    for (at in tokens.start(i) until tokens.end(i)) chars[at] = ' '
                }
            }
            // Preprocessor lines (#pragma, #region) are not code either.
            if (content.trimStart().startsWith("#")) chars.fill(' ')
            out.append(chars)
            // A line's end as the text has it, so that offsets stay those of the rope.
            val end = rope.lineEnd(line)
            if (line + 1 < rope.lineCount) out.append(rope.substring(end, rope.lineStart(line + 1)))
        }
        return out.toString()
    }

    private fun readClass(code: String, keywordAt: Int, name: String, afterName: Int): CsClass? {
        // The header runs to the body's brace, over generics, a primary constructor and the
        // base list; a `;` first means a record without a body.
        var at = afterName
        var depth = 0
        var colon = -1
        while (at < code.length) {
            val c = code[at]
            when {
                c == '(' || c == '<' || c == '[' -> depth++
                c == ')' || c == '>' || c == ']' -> depth--
                c == ':' && depth == 0 && colon < 0 -> colon = at
                c == '{' && depth <= 0 -> break
                // A record without a body: a class all the same, for a DbSet of it.
                c == ';' && depth <= 0 -> return CsClass(name, false, null, emptyList(), emptyList(), at, at, at)
            }
            at++
        }
        if (at >= code.length) return null
        val open = at
        val close = matching(code, open) ?: return null
        val baseList = if (colon < 0) "" else code.substring(colon + 1, open).substringBefore(" where ")
        val first = topLevelSplit(baseList).firstOrNull()?.trim()?.substringBefore('<')?.substringBefore('(')?.trim()
        val baseClass = first?.takeIf { it.isNotEmpty() && !(it.length > 1 && it[0] == 'I' && it[1].isUpperCase()) }
        val lineStart = code.lastIndexOf('\n', keywordAt) + 1
        val isAbstract = Regex("""\babstract\b""").containsMatchIn(code.substring(lineStart, keywordAt))
        val isStatic = Regex("""\bstatic\b""").containsMatchIn(code.substring(lineStart, keywordAt))
        // `Entity<TKey>`: the parameters right after the name, which a use of the type repeats.
        var generics = ""
        if (code.getOrNull(afterName) == '<') {
            var d = 0
            for (k in afterName until open) {
                if (code[k] == '<') d++
                if (code[k] == '>' && --d == 0) {
                    generics = code.substring(afterName, k + 1)
                    break
                }
            }
        }
        val members = ArrayList<CsMember>()
        val constructors = ArrayList<List<CsParameter>>()
        var firstMember = close
        var lastField = -1
        var lastConstructor = -1
        val computed = HashSet<String>()
        val fieldEnds = { end: Int -> if (end > lastField) lastField = end }
        // The body's declarations: each ends at a `;` or with a block, at the body's own depth.
        var start = open + 1
        var i = open + 1
        while (i < close) {
            val c = code[i]
            if (c == ';') {
                if (code.substring(start, i).isNotBlank()) firstMember = minOf(firstMember, firstNonBlank(code, start))
                declaration(code.substring(start, i), null, false, name, lineEndAfter(code, i), members, constructors, computed, fieldEnds)
                start = i + 1
            } else if (c == '{') {
                val end = matching(code, i) ?: break
                var next = end + 1
                while (next < close && code[next].isWhitespace()) next++
                val head = code.substring(start, i)
                if (head.isNotBlank()) firstMember = minOf(firstMember, firstNonBlank(code, start))
                if (next < close && code[next] == '=' && code.getOrNull(next + 1) != '>') {
                    // A property with an initializer: `{ get; set; } = new();`
                    val semi = code.indexOf(';', next).let { if (it < 0 || it > close) close else it }
                    declaration(head, code.substring(i + 1, end), true, name, lineEndAfter(code, semi), members, constructors, computed, fieldEnds)
                    i = semi
                } else {
                    val before = constructors.size
                    declaration(head, code.substring(i + 1, end), false, name, lineEndAfter(code, end), members, constructors, computed, fieldEnds)
                    if (constructors.size > before) lastConstructor = lineEndAfter(code, end)
                    i = end
                }
                start = i + 1
            }
            i++
        }
        return CsClass(
            name, isAbstract, baseClass, members, constructors, open, close, firstMember, lastField, lastConstructor,
            typeParameters = generics, isStatic = isStatic, computed = computed,
            isSealed = Regex("""\bsealed\b""").containsMatchIn(code.substring(lineStart, keywordAt)),
        )
    }

    private val MODIFIERS = setOf(
        "public", "private", "protected", "internal", "static", "readonly", "const", "virtual", "override",
        "abstract", "sealed", "new", "required", "volatile", "unsafe", "extern", "partial", "file",
    )

    // One declaration of a class body: its [head] up to its `;` or block, and the [block]'s text.
    private fun declaration(
        rawHead: String,
        block: String?,
        initialized: Boolean,
        className: String,
        end: Int,
        members: MutableList<CsMember>,
        constructors: MutableList<List<CsParameter>>,
        computed: MutableSet<String>,
        fieldEnds: (Int) -> Unit,
    ) {
        // Attributes go: `[Key]`, `[MaxLength(64)]`.
        val head = rawHead.replace(Regex("""\[[^\[\]]*]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (head.isEmpty()) return
        if (Regex("""\b(class|record|struct|interface|enum|delegate|event|operator)\b""").containsMatchIn(head)) return
        val paren = head.indexOf('(')
        val initializer = head.indexOf('=')
        // The parentheses of `List<int> xs = new();` make no method of it.
        if (paren >= 0 && (initializer < 0 || paren < initializer)) {
            // A method or a constructor: a constructor has the class's name before its parameters.
            val before = head.substring(0, paren).trim()
            val words = before.split(' ')
            if (words.last() == className && words.dropLast(1).all { it in MODIFIERS }) {
                var depth = 0
                var close = -1
                for (i in paren until head.length) {
                    if (head[i] == '(') depth++
                    if (head[i] == ')' && --depth == 0) {
                        close = i
                        break
                    }
                }
                if (close > paren) constructors += parameters(head.substring(paren + 1, close))
            }
            return
        }
        // Fields and properties, constants and computed ones too: what goes before constructors.
        fieldEnds(end)
        val declared = if (initializer >= 0) head.substring(0, initializer).trim() else head
        val words = declared.split(' ')
        val modifiers = words.takeWhile { it in MODIFIERS }
        // `int X => 1;` is computed.
        if (block == null && "=>" in head || "const" in modifiers) {
            computed += words.last()
            return
        }
        val rest = words.drop(modifiers.size)
        if (rest.size < 2) return
        val name = rest.last()
        if (!name.matches(Regex("""@?[A-Za-z_]\w*"""))) return
        val type = rest.dropLast(1).joinToString(" ")
        if (block != null) {
            // A property: auto accessors only, a body or an arrow computes it.
            if ('{' in block || "=>" in block || !Regex("""\b(get|set|init)\b""").containsMatchIn(block)) {
                computed += name
                return
            }
        }
        members += CsMember(name, type, block != null, initialized || initializer >= 0, "static" in modifiers, end, mutable = "readonly" !in modifiers)
    }

    /** The parameters of a parameter list's text, `string a, int b = 1`. */
    fun parameters(list: String): List<CsParameter> = topLevelSplit(list).mapNotNull { part ->
        val text = part.replace(Regex("""\[[^\[\]]*]"""), " ").substringBefore('=').trim().replace(Regex("""\s+"""), " ")
        val words = text.split(' ').filter { it !in setOf("this", "params", "ref", "out", "in", "scoped") }
        if (words.size < 2) null else CsParameter(words.dropLast(1).joinToString(" "), words.last())
    }

    // [text] split at its commas outside brackets.
    private fun topLevelSplit(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val parts = ArrayList<String>()
        var depth = 0
        var start = 0
        for ((i, c) in text.withIndex()) {
            when (c) {
                '(', '<', '[', '{' -> depth++
                ')', '>', ']', '}' -> depth--
                ',' -> if (depth == 0) {
                    parts += text.substring(start, i)
                    start = i + 1
                }
            }
        }
        parts += text.substring(start)
        return parts.filter { it.isNotBlank() }
    }

    private fun matching(code: String, open: Int): Int? {
        var depth = 0
        for (i in open until code.length) {
            if (code[i] == '{') depth++
            if (code[i] == '}' && --depth == 0) return i
        }
        return null
    }

    private fun firstNonBlank(code: String, from: Int): Int {
        var i = from
        while (i < code.length && code[i].isWhitespace()) i++
        return i
    }

    private fun lineEndAfter(code: String, at: Int): Int {
        val end = code.indexOf('\n', at).let { if (it < 0) code.length else it }
        return if (end > at && code[end - 1] == '\r') end - 1 else end
    }
}
