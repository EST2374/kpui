package dev.kpui.editor.model

/**
 * Reads the classes of a Kotlin file for Generate, as [CSharpCode] does for C#: the
 * properties of the primary constructor (`val`, `var`) and of the body, and where the body
 * is. A class without a body gets one where its header ends ([CsClass.headerEnd]).
 */
object KotlinCode {
    /** The classes and objects of [rope], nested ones too, in the order they start. */
    fun classes(rope: Rope): List<CsClass> = located(rope).map { it.second }

    /** The innermost class whose header or body holds [offset], or null. */
    fun classAt(rope: Rope, offset: Int): CsClass? = located(rope)
        .filter { (start, c) -> offset in start..(if (c.openBrace >= 0) c.closeBrace else c.headerEnd) }
        .maxByOrNull { it.first }?.second

    // Each class with where its declaration starts.
    private fun located(rope: Rope): List<Pair<Int, CsClass>> {
        val code = Imports.blank(rope, KotlinTokenizer) { it == TokenKind.Comment || it == TokenKind.String || it == TokenKind.Template }
        return CLASS.findAll(code).mapNotNull { m -> read(code, m)?.let { m.range.first + m.value.length - m.value.trimStart().length to it } }.toList()
    }

    private fun read(code: String, m: MatchResult): CsClass? {
        val modifiers = m.groupValues[1]
        if ("interface" in modifiers) return null
        val name = m.groupValues[3]
        var i = m.range.last + 1
        // Type parameters, then modifiers of the constructor, then its parameters.
        i = skipSpaces(code, i)
        var generics = ""
        if (i < code.length && code[i] == '<') {
            val end = matching(code, i, '<', '>') ?: return null
            generics = code.substring(i, end + 1)
            i = end + 1
        }
        val isObject = m.groupValues[2] == "object"
        val isEnum = Regex("""\benum\b""").containsMatchIn(modifiers)
        val members = ArrayList<CsMember>()
        var hasPrimary = false
        val parenAt = code.indexOf('(', i).takeIf { it >= 0 && code.substring(i, it).isBlank() || it >= 0 && CONSTRUCTOR_HEAD.matches(code.substring(i, it)) }
        if (parenAt != null) {
            val close = matching(code, parenAt, '(', ')') ?: return null
            val parameters = splitTopLevel(code.substring(parenAt + 1, close))
            hasPrimary = parameters.any { it.isNotBlank() }
            for (p in parameters) {
                val pm = PARAMETER.find(p) ?: continue
                if (pm.groupValues[2].isEmpty()) continue
                members += CsMember(pm.groupValues[3], pm.groupValues[4].trim(), true, pm.groupValues[5].isNotEmpty(), false, -1, pm.groupValues[2] == "var")
            }
            i = close + 1
        }
        // The supertypes, up to the body's brace or the end of the header.
        var depth = 0
        var j = i
        while (j < code.length) {
            val c = code[j]
            if (c == '(' || c == '<') depth++
            if (c == ')' || c == '>') depth--
            if (depth <= 0 && c == '{') break
            if (depth <= 0 && c == '\n') {
                val before = code.substring(i, j).trimEnd()
                val next = code.substring(j + 1).trimStart()
                if (!(before.endsWith(",") || before.endsWith(":") || next.startsWith(":") || next.startsWith(",") || next.startsWith("{"))) break
            }
            j++
        }
        val start = m.range.first + m.groupValues[0].indexOf(m.groupValues[2])
        val headerEnd = code.substring(0, j).trimEnd().length
        if (j >= code.length || code[j] != '{') {
            return CsClass(name, "abstract" in modifiers, null, members, emptyList(), -1, -1, start, headerEnd = headerEnd,
                isData = "data" in modifiers, hasPrimaryParameters = hasPrimary, typeParameters = generics, isObject = isObject, isEnum = isEnum)
        }
        val open = j
        val close = matching(code, open, '{', '}') ?: return null
        var lastProperty = -1
        var lastConstructor = -1
        // The body's own lines: its properties, and where its constructors and init blocks end.
        var level = 0
        var inConstructor = false
        var lineStart = open + 1
        for (k in open + 1..close) {
            if (k < close && code[k] != '\n') continue
            val line = code.substring(lineStart, k)
            if (level == 0) {
                val pm = PROPERTY.find(line)
                if (pm != null) {
                    lastProperty = lineEnd(code, lineStart)
                    // A computed property has nothing to set.
                    if (!line.contains("get()")) {
                        members += CsMember(pm.groupValues[3], pm.groupValues[4].trim(), true, pm.groupValues[5].isNotEmpty(), false, lastProperty, pm.groupValues[2] == "var")
                    }
                }
                if (CONSTRUCTOR_LINE.containsMatchIn(line)) inConstructor = true
            }
            for (c in line) {
                if (c == '{') level++
                if (c == '}') level--
            }
            if (inConstructor && level <= 0) {
                lastConstructor = lineEnd(code, lineStart)
                inConstructor = false
            }
            lineStart = k + 1
        }
        val first = firstMember(code, open + 1, close)
        return CsClass(
            name, "abstract" in modifiers, null, members, emptyList(), open, close, first, lastProperty, lastConstructor,
            isData = "data" in modifiers, hasPrimaryParameters = hasPrimary, headerEnd = headerEnd,
            typeParameters = generics, isObject = isObject, isEnum = isEnum,
        )
    }

    private fun firstMember(code: String, from: Int, close: Int): Int {
        var k = from
        while (k < close && code[k].isWhitespace()) k++
        return if (k < close) code.lastIndexOf('\n', k).let { if (it < from) k else it + 1 } else close
    }

    private fun lineEnd(code: String, at: Int): Int {
        var k = at
        while (k < code.length && code[k] != '\n' && code[k] != '\r') k++
        return k
    }

    private fun skipSpaces(code: String, from: Int): Int {
        var k = from
        while (k < code.length && (code[k] == ' ' || code[k] == '\t')) k++
        return k
    }

    internal fun matching(code: String, open: Int, opening: Char, closing: Char): Int? {
        var depth = 0
        for (k in open until code.length) {
            if (code[k] == opening) depth++
            if (code[k] == closing && --depth == 0) return k
        }
        return null
    }

    internal fun splitTopLevel(text: String): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        var start = 0
        for ((k, c) in text.withIndex()) {
            when (c) {
                '(', '<', '[', '{' -> depth++
                ')', '>', ']', '}' -> depth--
                ',' -> if (depth == 0) {
                    out += text.substring(start, k)
                    start = k + 1
                }
            }
        }
        out += text.substring(start)
        return out
    }

    // The words before a declaration are counted: a pattern goes one call deeper with every
    // repeat of a group, and a file of five thousand times "public " ended the editor with the
    // end of the stack. Nobody writes sixteen of them.
    private val CLASS = Regex("""(?m)^[ \t]*((?:(?:public|internal|private|protected|data|sealed|abstract|open|inner|value|annotation|enum|expect|actual|interface)\s+){0,16})((?:class|object))\s+([A-Za-z_]\w*)""")
    private val CONSTRUCTOR_HEAD = Regex("""\s*(?:(?:public|internal|private|protected|@\w+)\s+){0,16}constructor\s*""")
    private val PARAMETER = Regex("""^\s*(?:@\w+(?:\([^)]*\))?\s+){0,16}((?:(?:private|public|internal|protected|override|open|final)\s+){0,16})(val|var)?\s*([A-Za-z_]\w*)\s*:\s*([^=]+?)\s*(=.*)?$""", RegexOption.DOT_MATCHES_ALL)
    private val PROPERTY = Regex("""^\s*((?:(?:private|public|internal|protected|override|open|final|lateinit|const|abstract)\s+){0,16})(val|var)\s+([A-Za-z_]\w*)\s*(?::\s*([^=]+?))?\s*(=(?!=).*|by\s.*)?$""")
    private val CONSTRUCTOR_LINE = Regex("""^\s*(?:(?:public|internal|private|protected)\s+){0,16}(constructor\s*\(|init\s*\{|init\s*$)""")
}
