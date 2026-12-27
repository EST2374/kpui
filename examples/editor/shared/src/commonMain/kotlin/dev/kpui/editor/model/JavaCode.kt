package dev.kpui.editor.model

/**
 * Reads the classes of a Java file for Generate, as [CSharpCode] does for C#: fields, the
 * parameters of constructors, which methods there are, and where generated code can go. A
 * record's components are its members. Interfaces hold nothing to generate from and are left out.
 */
object JavaCode {
    /** The classes, records and enums of [rope], nested ones too, in the order they start. */
    fun classes(rope: Rope): List<CsClass> = located(rope).map { it.second }

    /** The innermost class whose header or body holds [offset], or null; null in an interface as well. */
    fun classAt(rope: Rope, offset: Int): CsClass? {
        val code = blanked(rope)
        return HEADER.findAll(code).mapNotNull { m ->
            val open = code.indexOf('{', m.range.last).takeIf { it >= 0 } ?: return@mapNotNull null
            val close = KotlinCode.matching(code, open, '{', '}') ?: return@mapNotNull null
            if (offset in lineStart(code, m.range.first)..close) m else null
        }.lastOrNull()?.let { read(code, it) }
    }

    private fun located(rope: Rope): List<Pair<Int, CsClass>> {
        val code = blanked(rope)
        return HEADER.findAll(code).mapNotNull { m -> read(code, m)?.let { m.range.first to it } }.toList()
    }

    private fun blanked(rope: Rope): String =
        Imports.blank(rope, JavaTokenizer) { it == TokenKind.Comment || it == TokenKind.String || it == TokenKind.Template }

    private fun read(code: String, m: MatchResult): CsClass? {
        val keyword = m.groupValues[1]
        val name = m.groupValues[2]
        if (keyword == "interface") return null
        var i = skipSpaces(code, m.range.last + 1)
        var generics = ""
        if (code.getOrNull(i) == '<') {
            val end = KotlinCode.matching(code, i, '<', '>') ?: return null
            generics = code.substring(i, end + 1)
            i = skipSpaces(code, end + 1)
        }
        val members = ArrayList<CsMember>()
        if (keyword == "record") {
            // `record` is a name as well: only one with components declares a record.
            if (code.getOrNull(i) != '(') return null
            val end = KotlinCode.matching(code, i, '(', ')') ?: return null
            for (p in parameters(code.substring(i + 1, end))) members += CsMember(p.name, p.type, false, false, false, end, mutable = false)
            i = end + 1
        }
        val open = code.indexOf('{', i).takeIf { it >= 0 } ?: return null
        val close = KotlinCode.matching(code, open, '{', '}') ?: return null
        val header = code.substring(i, open)
        if (';' in header) return null
        val baseClass = EXTENDS.find(header)?.groupValues?.get(1)?.substringAfterLast('.')
        // The words before the keyword, back to the end of what is declared before it.
        var from = m.range.first
        while (from > 0 && code[from - 1] !in ";{}") from--
        val modifiers = withoutAnnotations(code.substring(from, m.range.first)).split(SPACES).toSet()

        val body = Body(code, name, members)
        var start = open + 1
        if (keyword == "enum") {
            // The entries end at a `;`; without one there is no place for a member yet.
            start = body.entriesEnd(open + 1, close)
            if (start < 0) {
                return CsClass(name, false, null, emptyList(), emptyList(), open, close, close, isEnum = true)
            }
            body.lastField = lineEnd(code, start - 1)
        }
        body.read(start, close)
        return CsClass(
            name, "abstract" in modifiers, baseClass, members, body.constructors, open, close, body.first.let { if (it < 0) close else it },
            lastFieldEnd = body.lastField, lastConstructorEnd = body.lastConstructor, isData = keyword == "record", typeParameters = generics,
            isEnum = keyword == "enum", methods = body.methods,
        )
    }

    // What a class's body declares, read from semicolon to semicolon and block to block.
    private class Body(val code: String, val name: String, val members: MutableList<CsMember>) {
        val constructors = ArrayList<List<CsParameter>>()
        val methods = HashSet<String>()
        var first = -1
        var lastField = -1
        var lastConstructor = -1

        /** Where the entries of an enum's body end, after their `;`; -1 when nothing ends them. */
        fun entriesEnd(from: Int, close: Int): Int {
            var i = from
            while (i < close) {
                when (code[i]) {
                    ';' -> return i + 1
                    '(' -> i = KotlinCode.matching(code, i, '(', ')') ?: return -1
                    '{' -> i = KotlinCode.matching(code, i, '{', '}') ?: return -1
                }
                i++
            }
            return -1
        }

        fun read(from: Int, close: Int) {
            var start = from
            var i = from
            var assigned = -1
            while (i < close) {
                when (code[i]) {
                    // Parameters, and an annotation's values, `@Table(name = "x")`.
                    '(' -> i = KotlinCode.matching(code, i, '(', ')') ?: return
                    '=' -> if (assigned < 0) assigned = i
                    ';' -> {
                        declaration(start, i, assigned, i)
                        start = i + 1
                        assigned = -1
                    }
                    '{' -> {
                        val end = KotlinCode.matching(code, i, '{', '}') ?: return
                        // `= { 1, 2 }`, `= () -> { ... }`: the value of a field, which goes on to its `;`.
                        if (assigned < 0) {
                            declaration(start, i, -1, end)
                            start = end + 1
                        }
                        i = end
                    }
                }
                i++
            }
        }

        // The declaration from [start] to [end], its value after [assigned], over with [last].
        private fun declaration(start: Int, end: Int, assigned: Int, last: Int) {
            var at = start
            while (at < end && code[at].isWhitespace()) at++
            if (at == end) return
            if (first < 0) first = lineStart(code, at).coerceAtLeast(start)
            val head = withoutAnnotations(code.substring(at, if (assigned < 0) end else assigned)).trim()
            if (NOT_A_MEMBER.containsMatchIn(head)) return
            val paren = head.indexOf('(')
            if (paren >= 0) {
                val called = nameBefore(head, paren) ?: return
                if (called == name) {
                    val close = KotlinCode.matching(head, paren, '(', ')') ?: return
                    constructors += parameters(head.substring(paren + 1, close))
                    lastConstructor = lineEnd(code, last)
                } else {
                    methods += called
                }
                return
            }
            val words = head.split(SPACES)
            val modifiers = words.takeWhile { it in MODIFIERS }
            val declared = words.drop(modifiers.size).joinToString(" ")
            // A record's short constructor, `public Point { ... }`.
            if (declared == name && code[end] == '{') {
                lastConstructor = lineEnd(code, last)
                return
            }
            // A block of `static { ... }` or `{ ... }`.
            if (declared.isEmpty()) return
            val typeEnd = typeEnd(declared)
            if (typeEnd <= 0) return
            val type = declared.substring(0, typeEnd).trim()
            lastField = lineEnd(code, last)
            // `int width, height = 2, grid[];`
            val all = declared.substring(typeEnd) + if (assigned < 0) "" else code.substring(assigned, end)
            for (part in KotlinCode.splitTopLevel(all)) {
                val d = DECLARATOR.matchEntire(part) ?: continue
                members += CsMember(
                    d.groupValues[1], type + d.groupValues[2].filterNot { it.isWhitespace() }, false, d.groupValues[3].isNotEmpty(),
                    "static" in modifiers, lineEnd(code, last), mutable = "final" !in modifiers,
                )
            }
        }
    }

    /** The parameters of a parameter list's text, `final String name, int... values`. */
    fun parameters(list: String): List<CsParameter> = KotlinCode.splitTopLevel(list).mapNotNull { part ->
        val text = withoutAnnotations(part).trim().removePrefix("final ").trim().replace(SPACES, " ")
        val end = typeEnd(text)
        val d = if (end <= 0) null else DECLARATOR.matchEntire(text.substring(end))
        if (d == null) null else CsParameter(text.substring(0, end).trim() + d.groupValues[2].filterNot { it.isWhitespace() }, d.groupValues[1])
    }

    // Where the type that [text] starts with ends: `Map<String, List<Integer>>[] all` -> before ` all`; -1 for none.
    private fun typeEnd(text: String): Int {
        var i = 0
        while (true) {
            val start = i
            while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '$' || text[i] == '.')) i++
            if (i == start) return -1
            var next = skipSpaces(text, i)
            if (text.getOrNull(next) == '<') {
                i = (KotlinCode.matching(text, next, '<', '>') ?: return -1) + 1
                // `Outer<T>.Inner`
                if (text.getOrNull(i) == '.') {
                    i++
                    continue
                }
                next = skipSpaces(text, i)
            }
            while (text.getOrNull(next) == '[') {
                i = (KotlinCode.matching(text, next, '[', ']') ?: return -1) + 1
                next = skipSpaces(text, i)
            }
            if (text.startsWith("...", next)) i = next + 3
            return i
        }
    }

    // [text] without its annotations and their values: `@Column(name = "a") private` -> ` private`.
    private fun withoutAnnotations(text: String): String {
        if ('@' !in text) return text
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            if (text[i] != '@') {
                out.append(text[i++])
                continue
            }
            i++
            while (i < text.length && (text[i].isLetterOrDigit() || text[i] in "_$.")) i++
            val paren = skipSpaces(text, i)
            if (text.getOrNull(paren) == '(') i = (KotlinCode.matching(text, paren, '(', ')') ?: return out.toString()) + 1
            out.append(' ')
        }
        return out.toString()
    }

    // The name that ends before [at], spaces between them or not. By hand: a pattern would try it from each of its letters.
    private fun nameBefore(text: String, at: Int): String? {
        var end = at
        while (end > 0 && text[end - 1].isWhitespace()) end--
        var start = end
        while (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] in "_$")) start--
        return if (start == end) null else text.substring(start, end)
    }

    private fun skipSpaces(text: String, from: Int): Int {
        var i = from
        while (i < text.length && text[i].isWhitespace()) i++
        return i
    }

    private fun lineStart(code: String, at: Int): Int = code.lastIndexOf('\n', at - 1) + 1

    private fun lineEnd(code: String, at: Int): Int {
        var i = at
        while (i < code.length && code[i] != '\n' && code[i] != '\r') i++
        return i
    }

    // Not `Point.class`.
    private val HEADER = Regex("""(?<![\w.$])(class|record|enum|interface)\s+([A-Za-z_$][\w$]*)""")
    private val EXTENDS = Regex("""\bextends\s+([\w.$]+)""")
    private val SPACES = Regex("""\s+""")
    private val NOT_A_MEMBER = Regex("""(?<![\w.$])(class|enum|interface|record\s+[\w$]+\s*[(<])""")
    // A pattern goes one call deeper with every repeat of a group: brackets without end would end the stack.
    private val DECLARATOR = Regex("""\s*([A-Za-z_$][\w$]*)\s*((?:\[\s*]\s*){0,16})(=[\s\S]*)?""")
    private val MODIFIERS = setOf(
        "public", "private", "protected", "static", "final", "transient", "volatile", "abstract", "native", "synchronized", "strictfp", "default",
        "sealed", "non-sealed",
    )
}
