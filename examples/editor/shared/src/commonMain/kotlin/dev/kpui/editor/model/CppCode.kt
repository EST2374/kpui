package dev.kpui.editor.model

/**
 * Reads the classes and structs of a C++ file for Generate, as [CSharpCode] does for C#: their
 * data members (fields), constructors, and where the body is, with whether code added at its
 * end would be public.
 */
object CppCode {
    /** The classes and structs of [rope] that have a body, nested ones too, in the order they start. */
    fun classes(rope: Rope): List<CsClass> {
        val code = Imports.blank(rope, CTokenizer) { it == TokenKind.Comment || it == TokenKind.String || it == TokenKind.Annotation }
        return CLASS.findAll(code).mapNotNull { read(code, it) }.toList()
    }

    /** The innermost class whose body holds [offset], or null. */
    fun classAt(rope: Rope, offset: Int): CsClass? =
        classes(rope).filter { offset in it.firstMemberOffset..it.closeBrace }.maxByOrNull { it.openBrace }

    private fun read(code: String, m: MatchResult): CsClass? {
        val struct = m.groupValues[1] == "struct"
        val name = m.groupValues[2]
        val open = m.range.last
        val close = KotlinCode.matching(code, open, '{', '}') ?: return null
        val base = m.groupValues[3].takeIf { it.isNotBlank() }?.let { BASE.find(it)?.groupValues?.get(1) }
        var public = struct
        val members = ArrayList<CsMember>()
        val constructors = ArrayList<List<CsParameter>>()
        var lastField = -1
        var lastConstructor = -1
        var statementStart = open + 1
        var k = open + 1
        while (k < close) {
            val c = code[k]
            when (c) {
                '{' -> {
                    val head = code.substring(statementStart, k)
                    val end = KotlinCode.matching(code, k, '{', '}') ?: return null
                    // A field's braces, `int x{0};`: the statement goes on to its semicolon.
                    val headClean = withoutLabels(head).first.trim()
                    if (headClean.isNotEmpty() && '(' !in headClean && !NOT_FIELD.containsMatchIn(headClean) && NAME_AT_END.containsMatchIn(headClean)) {
                        k = end + 1
                        continue
                    }
                    // A function's body or a nested type: what came before it is no field.
                    val clean = withoutLabels(head).let { public = it.second ?: public; it.first }
                    if (constructorOf(clean, name) != null) {
                        constructors += constructorOf(clean, name)!!
                        lastConstructor = lineEnd(code, end)
                    }
                    k = end + 1
                    // `struct Inner { } inner;` and `{ };` end at their semicolon.
                    var after = k
                    while (after < close && code[after].isWhitespace()) after++
                    if (after < close && code[after] == ';') k = after + 1
                    statementStart = k
                    continue
                }
                ';' -> {
                    val (statement, access) = withoutLabels(code.substring(statementStart, k))
                    public = access ?: public
                    val ctor = constructorOf(statement, name)
                    when {
                        ctor != null -> {
                            constructors += ctor
                            lastConstructor = lineEnd(code, k)
                        }
                        isField(statement) -> {
                            lastField = lineEnd(code, k)
                            members += fields(statement, lastField)
                        }
                    }
                    statementStart = k + 1
                }
                ':' -> {
                    // An access label ends a statement of its own.
                    val access = labelEndingAt(code, statementStart, k)
                    if (access != null) {
                        public = access
                        statementStart = k + 1
                    }
                }
            }
            k++
        }
        // A label after the last member still decides what the end of the body is.
        withoutLabels(code.substring(statementStart, close)).second?.let { public = it }
        var first = open + 1
        while (first < close && code[first].isWhitespace()) first++
        val firstLine = if (first < close) code.lastIndexOf('\n', first).let { if (it < open) first else it + 1 } else close
        return CsClass(name, false, base, members, constructors, open, close, firstLine, lastField, lastConstructor, publicAtEnd = public)
    }

    // The access label whose colon is at [colon] (true for `public:`), or null: looked for at
    // the colon and not in all of the statement before it, which is long for a statement of
    // nothing but colons.
    private fun labelEndingAt(code: String, from: Int, colon: Int): Boolean? {
        var end = colon
        while (end > from && code[end - 1].isWhitespace()) end--
        for (word in ACCESS) {
            val start = end - word.length
            if (start < from || !code.startsWith(word, start)) continue
            if (start > 0 && (code[start - 1].isLetterOrDigit() || code[start - 1] == '_')) continue
            return word == "public"
        }
        return null
    }

    private val ACCESS = listOf("public", "private", "protected")

    // [text] without the access labels in it, and the last of them (true for `public:`), or null.
    private fun withoutLabels(text: String): Pair<String, Boolean?> {
        var access: Boolean? = null
        val clean = LABEL.replace(text) { label ->
            access = label.groupValues[1] == "public"
            ""
        }
        return clean to access
    }

    // The parameters of a constructor of [name] declared by [statement], or null if it is none.
    private fun constructorOf(statement: String, name: String): List<CsParameter>? {
        val m = CONSTRUCTOR.find(statement.trim()) ?: return null
        if (m.groupValues[1] != name) return null
        val open = statement.indexOf('(')
        val close = KotlinCode.matching(statement, open, '(', ')') ?: return null
        return KotlinCode.splitTopLevel(statement.substring(open + 1, close)).filter { it.isNotBlank() }.mapNotNull { p ->
            val words = p.substringBefore('=').trim()
            val pname = NAME_AT_END.find(words)?.value ?: return@mapNotNull null
            CsParameter(words.removeSuffix(pname).trim(), pname)
        }
    }

    // Whether [statement] declares data members: not a function, a type, a using or a friend.
    private fun isField(statement: String): Boolean {
        val s = statement.trim()
        if (s.isEmpty() || NOT_FIELD.containsMatchIn(s)) return false
        // A function declaration: parentheses before any initializer.
        val beforeInit = s.substringBefore('=').substringBefore('{')
        return '(' !in beforeInit
    }

    // The data members of a statement such as `int x = 0, y;` or `std::string name{"a"};`.
    private fun fields(statement: String, end: Int): List<CsMember> {
        val s = statement.trim()
        val isStatic = STATIC.containsMatchIn(s)
        val parts = KotlinCode.splitTopLevel(s)
        val first = parts.first()
        val firstDecl = first.substringBefore('=').substringBefore('{').trim().substringBefore('[').trim()
        val firstName = NAME_AT_END.find(firstDecl)?.value ?: return emptyList()
        val type = firstDecl.removeSuffix(firstName).trim().removePrefix("static").removePrefix("mutable").trim()
        if (type.isEmpty()) return emptyList()
        val pointers = type.takeLastWhile { it == '*' || it == '&' || it == ' ' }
        val baseType = type.removeSuffix(pointers).trim()
        val out = ArrayList<CsMember>()
        for ((i, part) in parts.withIndex()) {
            val decl = part.substringBefore('=').substringBefore('{').trim().substringBefore('[').trim()
            val n = NAME_AT_END.find(decl)?.value ?: continue
            val t = if (i == 0) type else baseType + decl.removeSuffix(n).trim().let { if (it.isEmpty()) "" else " $it" }
            val initialized = '=' in part || '{' in part
            out += CsMember(n, t, false, initialized, isStatic, end, mutable = !t.startsWith("const ") && !isStatic)
        }
        return out
    }

    private fun lineEnd(code: String, at: Int): Int {
        var k = at
        while (k < code.length && code[k] != '\n' && code[k] != '\r') k++
        return k
    }

    // The list of bases is looked for as far as one goes: without an end it was read to the
    // file's end for every `class A :` that no brace follows.
    private val CLASS = Regex("""\b(class|struct)\s+(?:alignas\s*\([^)]*\)\s*)?([A-Za-z_]\w*)\s*(?:final\s*)?(:[^{;]{0,4000})?\{""")
    private val BASE = Regex("""\s*(?:(?:public|protected|private|virtual)\s*){0,16}([A-Za-z_][\w:<>]*)""")
    private val LABEL = Regex("""\b(public|private|protected)\s*:(?!:)""")
    private val CONSTRUCTOR = Regex("""^(?:(?:explicit|constexpr|inline)\s+){0,16}~?([A-Za-z_]\w*)\s*\(""")
    private val NAME_AT_END = Regex("""[A-Za-z_]\w*$""")
    private val NOT_FIELD = Regex("""^(using|typedef|friend|static_assert|template|enum|class|struct|union|virtual|explicit|operator)\b|~""")
    private val STATIC = Regex("""\bstatic\b""")
}
