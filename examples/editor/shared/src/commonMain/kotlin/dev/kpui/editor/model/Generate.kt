package dev.kpui.editor.model

/**
 * What Generate makes: the text from [start] to [end] replaced by [text], and where the caret
 * goes afterwards, as an offset into [text].
 */
data class Generated(val start: Int, val end: Int, val text: String, val caret: Int)

/**
 * IntelliJ's (and Rider's) Alt+Insert for C#: constructors from the fields and properties of
 * a class, with the base class's parameters handed on; the protected parameterless
 * constructor EF Core needs; Equals and GetHashCode, ToString; and the DbSet properties of a
 * DbContext. Each returns one edit, placed as Rider places it: at a blank line of the class
 * body the caret is on, else constructors after the last field or property and methods at
 * the end of the body. Lines end as the file's do.
 */
object Generate {
    /**
     * Which [members] a constructor takes unless the person says otherwise: everything that
     * can be assigned, but not static ones, ones with an initializer, a key named `Id`, the
     * foreign key next to its navigation property (`PatientId` beside `Patient`) and
     * collections, which are usually filled later.
     */
    fun preselected(members: List<CsMember>): List<Boolean> {
        val names = members.map { it.name }.toSet()
        return members.map { m ->
            !m.isStatic && !m.hasInitializer && m.name != "Id" &&
                !(m.name.endsWith("Id") && m.name.removeSuffix("Id") in names) &&
                COLLECTIONS.none { m.type.startsWith("$it<") }
        }
    }

    /**
     * A constructor of [cls] that sets [members] from parameters of the same names, after the
     * parameters of [base] (a constructor of the base class), which it hands on with
     * `: base(...)`. An abstract class's constructor is protected.
     */
    fun constructor(rope: Rope, cls: CsClass, members: List<CsMember>, base: List<CsParameter>, indentUnit: String, caret: Int): Generated {
        val used = HashSet<String>()
        val baseNames = base.map { unique(it.name, used) }
        val own = members.map { unique(parameterName(it.name), used) }
        val parameters = base.mapIndexed { i, p -> "${p.type} ${baseNames[i]}" } + members.mapIndexed { i, m -> "${m.type} ${own[i]}" }
        val visibility = if (cls.isAbstract) "protected" else "public"
        val header = "$visibility ${cls.name}(${parameters.joinToString(", ")})" + if (base.isEmpty()) "" else " : base(${baseNames.joinToString(", ")})"
        val lines = ArrayList<String>()
        lines += header
        lines += "{"
        members.forEachIndexed { i, m ->
            val target = if (m.name == own[i]) "this.${m.name}" else m.name
            lines += "$indentUnit$target = ${own[i]};"
        }
        lines += "}"
        return place(rope, cls, lines, indentUnit, caret, atEnd = false, afterConstructors = true)
    }

    /**
     * The protected constructor without parameters that EF Core uses to make the objects it
     * reads, between the pragmas that keep the compiler from warning about the non-nullable
     * properties it leaves unset (which `TreatWarningsAsErrors` makes errors).
     */
    fun efConstructor(rope: Rope, cls: CsClass, indentUnit: String, caret: Int): Generated = place(
        rope, cls,
        listOf(
            "#pragma warning disable CS8618 // Non-nullable field must contain a non-null value when exiting constructor.",
            "protected ${cls.name}() { }",
            "#pragma warning restore CS8618",
        ),
        indentUnit, caret, atEnd = false, afterConstructors = true,
    )

    /** Equals and GetHashCode that compare [members], as a value object needs. */
    fun equality(rope: Rope, cls: CsClass, members: List<CsMember>, indentUnit: String, caret: Int): Generated {
        val names = members.map { it.name }
        val lines = ArrayList<String>()
        lines += if (names.isEmpty()) {
            "public override bool Equals(object? obj) => ReferenceEquals(this, obj);"
        } else {
            "public override bool Equals(object? obj) => obj is ${cls.name} other && ${names.joinToString(" && ") { "$it == other.$it" }};"
        }
        lines += ""
        when {
            names.isEmpty() -> lines += "public override int GetHashCode() => base.GetHashCode();"
            // HashCode.Combine takes eight values at most.
            names.size <= 8 -> lines += "public override int GetHashCode() => HashCode.Combine(${names.joinToString(", ")});"
            else -> {
                lines += "public override int GetHashCode()"
                lines += "{"
                lines += "${indentUnit}var hash = new HashCode();"
                for (name in names) lines += "${indentUnit}hash.Add($name);"
                lines += "${indentUnit}return hash.ToHashCode();"
                lines += "}"
            }
        }
        return place(rope, cls, lines, indentUnit, caret, atEnd = true)
    }

    /** ToString that names the class and [members] with their values. */
    fun toStringOf(rope: Rope, cls: CsClass, members: List<CsMember>, indentUnit: String, caret: Int): Generated {
        val values = members.joinToString(", ") { "${it.name} = {${it.name}}" }
        val line = if (members.isEmpty()) "public override string ToString() => \"${cls.name}\";"
        else "public override string ToString() => \$\"${cls.name} {{ $values }}\";"
        return place(rope, cls, listOf(line), indentUnit, caret, atEnd = true)
    }

    /** A DbSet property for each class of [entities], named in the plural: `DbSet<Patient> Patients`. */
    fun dbSets(rope: Rope, cls: CsClass, entities: List<String>, indentUnit: String, caret: Int): Generated =
        place(rope, cls, entities.map { "public DbSet<$it> ${plural(it)} => Set<$it>();" }, indentUnit, caret, atEnd = false)

    /** The name of the parameter that sets [member]: `Firstname` → `firstname`, `_count` → `count`, `Event` → `@event`. */
    fun parameterName(member: String): String {
        val bare = member.removePrefix("@").trimStart('_').ifEmpty { member.removePrefix("@") }
        // `ID` and `URL` become `id` and `url`; `XMLFile` becomes `xmlFile`.
        val upper = bare.takeWhile { it.isUpperCase() }.length
        val name = when {
            upper == 0 -> bare
            upper >= bare.length -> bare.lowercase()
            upper == 1 -> bare[0].lowercaseChar() + bare.substring(1)
            else -> bare.substring(0, upper - 1).lowercase() + bare.substring(upper - 1)
        }
        return if (name in RESERVED) "@$name" else name
    }

    /** [name] in the plural, as EF Core's conventions and most code bases name a DbSet. */
    fun plural(name: String): String = when {
        name.endsWith("y") && name.length > 1 && name[name.length - 2].lowercaseChar() !in "aeiou" -> name.dropLast(1) + "ies"
        name.endsWith("s") || name.endsWith("x") || name.endsWith("z") || name.endsWith("ch") || name.endsWith("sh") -> name + "es"
        else -> name + "s"
    }

    private fun unique(name: String, used: MutableSet<String>): String {
        var candidate = name
        var n = 2
        while (!used.add(candidate)) candidate = name + n++
        return candidate
    }

    // Puts [lines] into the class: on the blank body line the caret is on, else after the
    // last field or property ([afterConstructors]: or constructor) or before the closing
    // brace (methods, [atEnd]).
    private fun place(rope: Rope, cls: CsClass, lines: List<String>, indentUnit: String, caret: Int, atEnd: Boolean, afterConstructors: Boolean = false): Generated {
        val nl = lineBreakOf(rope)
        val classIndent = indentOf(rope, rope.lineOf(cls.openBrace))
        val indent = if (cls.firstMemberOffset < cls.closeBrace) indentOf(rope, rope.lineOf(cls.firstMemberOffset)) else classIndent + indentUnit
        val code = lines.joinToString(nl) { if (it.isEmpty()) "" else indent + it }
        // An empty body on one line, `{ }`: it opens up around the code.
        if (rope.lineOf(cls.openBrace) == rope.lineOf(cls.closeBrace)) {
            val text = "{$nl$code$nl$classIndent}"
            // C# puts the brace on a line of its own: `class X { }` becomes `class X`, then `{`.
            val lineStart = rope.lineStart(rope.lineOf(cls.openBrace))
            var start = cls.openBrace
            while (start > lineStart && rope[start - 1] == ' ') start--
            val bracePrefix = if (start == lineStart) "" else "$nl$classIndent"
            return Generated(start, cls.closeBrace + 1, bracePrefix + text, bracePrefix.length + 1 + nl.length + code.length)
        }
        val caretLine = rope.lineOf(caret)
        if (caret > cls.openBrace && caret <= cls.closeBrace && caretLine != rope.lineOf(cls.openBrace) && caretLine != rope.lineOf(cls.closeBrace) &&
            rope.line(caretLine).isBlank() && atBodyDepth(rope, cls, caret)
        ) {
            return Generated(rope.lineStart(caretLine), rope.lineEnd(caretLine), code, code.length)
        }
        // A constructor goes after the others, any other member after the fields and properties.
        val lastMember = (if (afterConstructors) maxOf(cls.lastFieldEnd, cls.lastConstructorEnd) else cls.lastFieldEnd).takeIf { it >= 0 }
        if (!atEnd && lastMember != null) {
            val after = if (nextLineIsCode(rope, rope.lineOf(lastMember), cls)) nl else ""
            val text = nl + nl + code + after
            return Generated(lastMember, lastMember, text, nl.length * 2 + code.length)
        }
        if (!atEnd) {
            // No field or property yet: after the brace and the comments right after it.
            var line = rope.lineOf(cls.openBrace)
            while (line + 1 < rope.lineOf(cls.closeBrace) && rope.line(line + 1).trimStart().startsWith("//")) line++
            val at = rope.lineEnd(line)
            val after = if (nextLineIsCode(rope, line, cls)) nl else ""
            return Generated(at, at, nl + code + after, nl.length + code.length)
        }
        // At the end: after the last line of the body.
        val closeLine = rope.lineOf(cls.closeBrace)
        val previous = closeLine - 1
        val at = rope.lineEnd(previous)
        val blank = rope.line(previous).isBlank() || previous == rope.lineOf(cls.openBrace)
        val text = (if (blank) "" else nl) + nl + code
        return Generated(at, at, text, text.length)
    }

    // Whether the line after [line] holds code of the body (not blank, not the closing brace).
    private fun nextLineIsCode(rope: Rope, line: Int, cls: CsClass): Boolean {
        val next = line + 1
        return next < rope.lineOf(cls.closeBrace) && rope.line(next).isNotBlank()
    }

    // Whether [offset] is in the class body itself, not inside a member's braces.
    private fun atBodyDepth(rope: Rope, cls: CsClass, offset: Int): Boolean {
        var depth = 0
        for (i in cls.openBrace + 1 until offset) {
            when (rope[i]) {
                '{' -> depth++
                '}' -> depth--
            }
        }
        return depth == 0
    }

    private fun indentOf(rope: Rope, line: Int): String = rope.line(line).takeWhile { it == ' ' || it == '\t' }

    /** The line break the file uses: `"\r\n"` when its first line ends so, else `"\n"`. */
    fun lineBreakOf(rope: Rope): String {
        if (rope.lineCount < 2) return "\n"
        val end = rope.lineEnd(0)
        return if (end < rope.length && rope[end] == '\r') "\r\n" else "\n"
    }

    // C#'s reserved words, which a parameter may take only with `@`; contextual ones (`value`, `var`) are fine.
    private val RESERVED = setOf(
        "abstract", "as", "base", "bool", "break", "byte", "case", "catch", "char", "checked", "class", "const", "continue",
        "decimal", "default", "delegate", "do", "double", "else", "enum", "event", "explicit", "extern", "false", "finally",
        "fixed", "float", "for", "foreach", "goto", "if", "implicit", "in", "int", "interface", "internal", "is", "lock",
        "long", "namespace", "new", "null", "object", "operator", "out", "override", "params", "private", "protected",
        "public", "readonly", "ref", "return", "sbyte", "sealed", "short", "sizeof", "stackalloc", "static", "string",
        "struct", "switch", "this", "throw", "true", "try", "typeof", "uint", "ulong", "unchecked", "unsafe", "ushort",
        "using", "virtual", "void", "volatile", "while",
    )

    private val COLLECTIONS = listOf("List", "IList", "ICollection", "IEnumerable", "IReadOnlyList", "IReadOnlyCollection", "HashSet", "ISet", "Dictionary", "IDictionary")
}
