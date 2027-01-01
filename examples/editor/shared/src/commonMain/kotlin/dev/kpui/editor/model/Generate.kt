package dev.kpui.editor.model

/**
 * What Generate makes: the text from [start] to [end] replaced by [text], and where the caret
 * goes afterwards, as an offset into [text].
 */
data class Generated(val start: Int, val end: Int, val text: String, val caret: Int)

/**
 * IntelliJ's (and Rider's) Alt+Insert for C#: constructors from the fields and properties of
 * a class, with the base class's parameters handed on; the protected parameterless
 * constructor EF Core needs; properties for fields; Equals and GetHashCode, ToString; and
 * the DbSet properties of a DbContext. Below them what IntelliJ and CLion make for Kotlin,
 * Java and C++. Each returns one edit, placed as Rider places it: at a blank line of the class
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
     * properties it leaves unset (which `TreatWarningsAsErrors` makes errors). Private in a
     * sealed class, where nothing can be protected; EF Core uses it all the same.
     */
    fun efConstructor(rope: Rope, cls: CsClass, indentUnit: String, caret: Int): Generated = place(
        rope, cls,
        listOf(
            "#pragma warning disable CS8618 // Non-nullable field must contain a non-null value when exiting constructor.",
            "${if (cls.isSealed) "private" else "protected"} ${cls.name}() { }",
            "#pragma warning restore CS8618",
        ),
        indentUnit, caret, atEnd = false, afterConstructors = true,
    )

    /**
     * The name of the property that Generate makes for the field [member] of [cls]: `_count`
     * and `count` become `Count`. `null` for a property, and for a field that [cls] has such a
     * property for already or that has the name itself.
     */
    fun propertyName(member: CsMember, cls: CsClass): String? {
        if (member.property) return null
        val bare = member.name.removePrefix("@").removePrefix("m_").trim('_')
        if (bare.isEmpty() || !bare[0].isLetter()) return null
        val name = bare.replaceFirstChar { it.uppercaseChar() }
        return name.takeIf { it != cls.name && it !in cls.computed && cls.members.none { m -> m.name == it } }
    }

    /**
     * A property for each field of [members] that reads and writes it, or only reads it:
     * [readOnly], or where the field is `readonly`.
     */
    fun properties(rope: Rope, cls: CsClass, members: List<CsMember>, readOnly: Boolean, indentUnit: String, caret: Int): Generated {
        val lines = members.mapNotNull { m ->
            val name = propertyName(m, cls) ?: return@mapNotNull null
            val shared = if (m.isStatic) "static " else ""
            "public $shared${m.type} $name " + if (readOnly || !m.mutable) "=> ${m.name};" else "{ get => ${m.name}; set => ${m.name} = value; }"
        }
        return place(rope, cls, lines, indentUnit, caret, atEnd = false)
    }

    /** Equals and GetHashCode that compare [members], as a value object needs. */
    fun equality(rope: Rope, cls: CsClass, members: List<CsMember>, indentUnit: String, caret: Int): Generated {
        val names = members.map { it.name }
        val lines = ArrayList<String>()
        lines += if (names.isEmpty()) {
            "public override bool Equals(object? obj) => ReferenceEquals(this, obj);"
        } else {
            // `==` where the language defines it for the type; anything else, a type parameter
            // or a struct of one's own among it, has it only if somebody wrote it.
            "public override bool Equals(object? obj) => obj is ${cls.name}${cls.typeParameters} other && " +
                members.joinToString(" && ") { if (comparesWithOperator(it.type)) "${it.name} == other.${it.name}" else "Equals(${it.name}, other.${it.name})" } + ";"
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

    // -----------------------------------------------------------------------------------------
    // Kotlin, as IntelliJ generates it
    // -----------------------------------------------------------------------------------------

    /** A secondary constructor that sets [members], for a class without a primary one. */
    fun kotlinConstructor(rope: Rope, cls: CsClass, members: List<CsMember>, indentUnit: String, caret: Int): Generated {
        val lines = ArrayList<String>()
        if (members.isEmpty()) {
            lines += "constructor()"
        } else {
            lines += "constructor(${members.joinToString(", ") { "${it.name}: ${it.type.ifEmpty { "Any?" }}" }}) {"
            for (m in members) lines += "${indentUnit}this.${m.name} = ${m.name}"
            lines += "}"
        }
        return place(rope, cls, lines, indentUnit, caret, atEnd = false, afterConstructors = true, braceOnOwnLine = false)
    }

    /** equals and hashCode that compare [members]. */
    fun kotlinEquality(rope: Rope, cls: CsClass, members: List<CsMember>, indentUnit: String, caret: Int): Generated {
        val lines = ArrayList<String>()
        lines += "override fun equals(other: Any?): Boolean {"
        lines += "${indentUnit}if (this === other) return true"
        // A generic class is checked with stars: `other !is Box<*>`.
        val stars = if (cls.typeParameters.isEmpty()) "" else "<" + List(topLevelCommas(cls.typeParameters) + 1) { "*" }.joinToString(", ") + ">"
        lines += "${indentUnit}if (other !is ${cls.name}$stars) return false"
        lines += "${indentUnit}return " + if (members.isEmpty()) "true" else members.joinToString(" && ") { "${it.name} == other.${it.name}" }
        lines += "}"
        lines += ""
        fun hash(m: CsMember, alone: Boolean): String = when {
            !m.type.endsWith("?") -> "${m.name}.hashCode()"
            alone -> "${m.name}?.hashCode() ?: 0"
            else -> "(${m.name}?.hashCode() ?: 0)"
        }
        when (members.size) {
            0 -> lines += "override fun hashCode(): Int = this::class.hashCode()"
            1 -> lines += "override fun hashCode(): Int = ${hash(members[0], alone = true)}"
            else -> {
                lines += "override fun hashCode(): Int {"
                lines += "${indentUnit}var result = ${hash(members[0], alone = true)}"
                for (m in members.drop(1)) lines += "${indentUnit}result = 31 * result + ${hash(m, alone = false)}"
                lines += "${indentUnit}return result"
                lines += "}"
            }
        }
        return place(rope, cls, lines, indentUnit, caret, atEnd = true, braceOnOwnLine = false)
    }

    /** toString that names the class and [members] with their values, as a data class writes itself. */
    fun kotlinToString(rope: Rope, cls: CsClass, members: List<CsMember>, indentUnit: String, caret: Int): Generated {
        val values = members.joinToString(", ") { "${it.name}=\$${it.name}" }
        return place(rope, cls, listOf("override fun toString(): String = \"${cls.name}($values)\""), indentUnit, caret, atEnd = true, braceOnOwnLine = false)
    }

    // -----------------------------------------------------------------------------------------
    // Java, as IntelliJ generates it
    // -----------------------------------------------------------------------------------------

    /**
     * A constructor of [cls] that sets [members] from parameters of the same names, after those
     * of [base] (a constructor of the superclass), which it hands on with `super(...)`. An
     * abstract class's is protected, and an enum's can only be private, which goes unsaid.
     */
    fun javaConstructor(rope: Rope, cls: CsClass, members: List<CsMember>, base: List<CsParameter>, indentUnit: String, caret: Int): Generated {
        val used = HashSet<String>()
        val handed = base.map { unique(it.name, used) }
        val own = members.map { unique(it.name, used) }
        val types = base.map { it.type } + members.map { it.type }
        // Only the last parameter can take any number of values.
        val parameters = types.zip(handed + own).withIndex().joinToString(", ") { (i, p) ->
            "${if (i < types.lastIndex) p.first.replace("...", "[]") else p.first} ${p.second}"
        }
        val visibility = if (cls.isEnum) "" else if (cls.isAbstract) "protected " else "public "
        if (parameters.isEmpty()) return placeJava(rope, cls, listOf("$visibility${cls.name}() {", "}"), indentUnit, caret, constructor = true)
        val lines = ArrayList<String>()
        lines += "$visibility${cls.name}($parameters) {"
        if (base.isNotEmpty()) lines += "${indentUnit}super(${handed.joinToString(", ")});"
        members.forEachIndexed { i, m -> lines += "${indentUnit}this.${m.name} = ${own[i]};" }
        lines += "}"
        return placeJava(rope, cls, lines, indentUnit, caret, constructor = true)
    }

    /**
     * The name of the getter of a Java field: `getName`, `isOpen` for a `boolean`. As the
     * JavaBeans have it, a second capital keeps the first letter small: `getxAxis`.
     */
    fun javaGetterName(member: CsMember): String {
        if (member.type != "boolean") return "get" + beanName(member.name)
        // `boolean isOpen` has the name already.
        return if (IS_NAME.matches(member.name)) member.name else "is" + beanName(member.name)
    }

    /** The name of the setter of a Java field: `setName`, also `setOpen` for a `boolean isOpen`. */
    fun javaSetterName(member: CsMember): String =
        "set" + if (member.type == "boolean" && IS_NAME.matches(member.name)) member.name.substring(2) else beanName(member.name)

    private fun beanName(field: String): String =
        if (field.length > 1 && field[1].isUpperCase()) field else field.replaceFirstChar { it.uppercaseChar() }

    private val IS_NAME = Regex("""is[A-Z].*""")

    /** A getter, a setter or both for each of [members]; none that [cls] has already, and no setter for a `final` one. */
    fun javaAccessors(rope: Rope, cls: CsClass, members: List<CsMember>, getters: Boolean, setters: Boolean, indentUnit: String, caret: Int): Generated {
        val lines = ArrayList<String>()
        fun method(head: String, body: String) {
            if (lines.isNotEmpty()) lines += ""
            lines += "$head {"
            lines += indentUnit + body
            lines += "}"
        }
        for (m in members) {
            val shared = if (m.isStatic) "static " else ""
            if (getters && javaGetterName(m) !in cls.methods) method("public $shared${m.type} ${javaGetterName(m)}()", "return ${m.name};")
            if (setters && m.mutable && javaSetterName(m) !in cls.methods) {
                method("public ${shared}void ${javaSetterName(m)}(${m.type} ${m.name})", "${if (m.isStatic) cls.name else "this"}.${m.name} = ${m.name};")
            }
        }
        return placeJava(rope, cls, lines, indentUnit, caret)
    }

    /**
     * equals and hashCode that compare [members], and what the superclass compares where it
     * has an equals of its own ([callSuper]). They use `java.util.Objects`, and `Arrays` for
     * arrays, which the editor imports.
     */
    fun javaEquality(rope: Rope, cls: CsClass, members: List<CsMember>, callSuper: Boolean, indentUnit: String, caret: Int): Generated {
        // Names that no field has, which they would hide.
        val used = members.mapTo(HashSet()) { it.name }
        val parameter = unique("o", used)
        val that = unique("that", used)
        val lines = ArrayList<String>()
        lines += "@Override"
        lines += "public boolean equals(Object $parameter) {"
        lines += "${indentUnit}if (this == $parameter) return true;"
        lines += "${indentUnit}if ($parameter == null || getClass() != $parameter.getClass()) return false;"
        if (callSuper) lines += "${indentUnit}if (!super.equals($parameter)) return false;"
        if (members.isEmpty()) {
            lines += "${indentUnit}return true;"
        } else {
            val stars = if (cls.typeParameters.isEmpty()) "" else "<" + List(topLevelCommas(cls.typeParameters) + 1) { "?" }.joinToString(", ") + ">"
            lines += "$indentUnit${cls.name}$stars $that = (${cls.name}$stars) $parameter;"
            lines += "${indentUnit}return " + members.joinToString(" && ") { m ->
                val other = "$that.${m.name}"
                when {
                    m.type.endsWith("[][]") -> "Arrays.deepEquals(${m.name}, $other)"
                    m.type.endsWith("[]") -> "Arrays.equals(${m.name}, $other)"
                    // `==` says that NaN differs from itself, and an object has to equal itself.
                    m.type == "double" -> "Double.compare(${m.name}, $other) == 0"
                    m.type == "float" -> "Float.compare(${m.name}, $other) == 0"
                    m.type in JAVA_PRIMITIVES -> "${m.name} == $other"
                    else -> "Objects.equals(${m.name}, $other)"
                }
            } + ";"
        }
        lines += "}"
        lines += ""
        lines += "@Override"
        lines += "public int hashCode() {"
        val values = (if (callSuper) listOf("super.hashCode()") else emptyList()) + members.map { m ->
            if (m.type.endsWith("[][]")) "Arrays.deepHashCode(${m.name})" else if (m.type.endsWith("[]")) "Arrays.hashCode(${m.name})" else m.name
        }
        lines += "${indentUnit}return " + if (values.isEmpty()) "getClass().hashCode();" else "Objects.hash(${values.joinToString(", ")});"
        lines += "}"
        return placeJava(rope, cls, lines, indentUnit, caret)
    }

    /** toString that names the class and [members] with their values, as IntelliJ writes it: `Point{x=1, name='a'}`. */
    fun javaToString(rope: Rope, cls: CsClass, members: List<CsMember>, indentUnit: String, caret: Int): Generated {
        val lines = ArrayList<String>()
        lines += "@Override"
        lines += "public String toString() {"
        if (members.isEmpty()) {
            lines += "${indentUnit}return \"${cls.name}{}\";"
        } else {
            lines += "${indentUnit}return \"${cls.name}{\" +"
            members.forEachIndexed { i, m ->
                val before = if (i == 0) "" else ", "
                val value = when {
                    m.type.endsWith("[][]") -> "Arrays.deepToString(${m.name})"
                    m.type.endsWith("[]") -> "Arrays.toString(${m.name})"
                    else -> m.name
                }
                lines += indentUnit.repeat(3) + if (m.type == "String") "\"$before${m.name}='\" + $value + '\\'' +" else "\"$before${m.name}=\" + $value +"
            }
            lines += indentUnit.repeat(3) + "'}';"
        }
        lines += "}"
        return placeJava(rope, cls, lines, indentUnit, caret)
    }

    private fun placeJava(rope: Rope, cls: CsClass, lines: List<String>, indentUnit: String, caret: Int, constructor: Boolean = false): Generated =
        place(rope, cls, lines, indentUnit, caret, atEnd = !constructor, afterConstructors = constructor, braceOnOwnLine = false)

    private val JAVA_PRIMITIVES = setOf("boolean", "byte", "char", "short", "int", "long", "float", "double")

    // -----------------------------------------------------------------------------------------
    // C++, as CLion generates it, inside the class
    // -----------------------------------------------------------------------------------------

    /** A constructor that initializes [members] from parameters, in its initializer list. */
    fun cppConstructor(rope: Rope, cls: CsClass, members: List<CsMember>, indentUnit: String, caret: Int): Generated {
        val line = if (members.isEmpty()) {
            "${cls.name}() = default;"
        } else {
            val parameters = members.joinToString(", ") { "${cppParameterType(it.type)} ${cppParameterName(it.name)}" }
            val explicit = if (members.size == 1) "explicit " else ""
            "$explicit${cls.name}($parameters) : ${members.joinToString(", ") { "${it.name}(${cppParameterName(it.name)})" }} {}"
        }
        return place(rope, cls, cppPublic(cls, listOf(line)), indentUnit, caret, atEnd = true, braceOnOwnLine = false)
    }

    /** A getter, a setter or both for each of [members]: `int getAge() const`, `void setAge(int age)`. */
    fun cppAccessors(rope: Rope, cls: CsClass, members: List<CsMember>, getters: Boolean, setters: Boolean, indentUnit: String, caret: Int): Generated {
        val lines = ArrayList<String>()
        for (m in members) {
            val bare = cppParameterName(m.name)
            val cap = bare.replaceFirstChar { it.uppercaseChar() }
            val type = m.type.removePrefix("const ").trim()
            if (getters) {
                val returned = if (cppByValue(type)) type else "const $type&"
                lines += "$returned ${if (type == "bool") "is" else "get"}$cap() const { return ${m.name}; }"
            }
            if (setters && m.mutable) {
                val target = if (bare == m.name) "this->${m.name}" else m.name
                lines += "void set$cap(${cppParameterType(type)} $bare) { $target = $bare; }"
            }
        }
        return place(rope, cls, cppPublic(cls, lines), indentUnit, caret, atEnd = true, braceOnOwnLine = false)
    }

    /** `operator==` that compares [members], and `operator!=`. */
    fun cppEquality(rope: Rope, cls: CsClass, members: List<CsMember>, indentUnit: String, caret: Int): Generated {
        val compared = if (members.isEmpty()) "true" else members.joinToString(" && ") { "${it.name} == other.${it.name}" }
        val lines = listOf(
            "bool operator==(const ${cls.name}& other) const { return $compared; }",
            "bool operator!=(const ${cls.name}& other) const { return !(*this == other); }",
        )
        return place(rope, cls, cppPublic(cls, lines), indentUnit, caret, atEnd = true, braceOnOwnLine = false)
    }

    /** `operator<<` that writes the class and [members] to a stream, as a friend. */
    fun cppStreamOutput(rope: Rope, cls: CsClass, members: List<CsMember>, indentUnit: String, caret: Int): Generated {
        val body = if (members.isEmpty()) {
            "os << \"${cls.name}\""
        } else {
            "os << \"${cls.name}{" + members.withIndex().joinToString("") { (i, m) ->
                (if (i == 0) "" else " << \", ") + "${m.name}: \" << value.${m.name}"
            } + " << \"}\""
        }
        val lines = listOf(
            "friend std::ostream& operator<<(std::ostream& os, const ${cls.name}& value) {",
            "$indentUnit$body;",
            "${indentUnit}return os;",
            "}",
        )
        return place(rope, cls, cppPublic(cls, lines), indentUnit, caret, atEnd = true, braceOnOwnLine = false)
    }

    // [lines] after a `public:` label where the end of the class is not public.
    private fun cppPublic(cls: CsClass, lines: List<String>): List<String> = if (cls.publicAtEnd) lines else listOf("${LABEL}public:") + lines

    /** The name of the parameter for a C++ member: `m_name`, `_name` and `name_` become `name`. */
    fun cppParameterName(member: String): String {
        val bare = member.removePrefix("m_").trim('_')
        return bare.ifEmpty { member }
    }

    // How a value of [type] is passed: by value for numbers, pointers and the like, else as a const reference.
    private fun cppParameterType(type: String): String = if (cppByValue(type)) type.removePrefix("const ").trim() else "const ${type.removePrefix("const ").trim()}&"

    private fun cppByValue(type: String): Boolean {
        val t = type.removePrefix("const ").trim()
        return t.endsWith("*") || t.endsWith("&") || t in CPP_SCALARS || t.removePrefix("std::") in CPP_SCALARS ||
            t.startsWith("unsigned") || t.startsWith("signed") || t.endsWith("_t")
    }

    private const val LABEL = "\u0001"
    private val CPP_SCALARS = setOf(
        "bool", "char", "short", "int", "long", "long long", "float", "double", "long double", "size_t", "wchar_t",
        "char8_t", "char16_t", "char32_t", "auto",
    )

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

    // The commas of `<A, B : Map<K, V>>` that part its own parameters.
    private fun topLevelCommas(generics: String): Int {
        var depth = 0
        var commas = 0
        for (c in generics) {
            if (c == '<' || c == '(') depth++
            if (c == '>' || c == ')') depth--
            if (c == ',' && depth == 1) commas++
        }
        return commas
    }

    // Whether `==` compares two values of the C# type [type] by what they hold.
    private fun comparesWithOperator(type: String): Boolean = type.removeSuffix("?") in CS_COMPARED

    private val CS_COMPARED = setOf(
        "bool", "byte", "sbyte", "char", "short", "ushort", "int", "uint", "long", "ulong", "float", "double", "decimal", "string",
        "DateTime", "DateOnly", "TimeOnly", "TimeSpan", "DateTimeOffset", "Guid",
    )

    private fun unique(name: String, used: MutableSet<String>): String {
        var candidate = name
        var n = 2
        while (!used.add(candidate)) candidate = name + n++
        return candidate
    }

    // Puts [lines] into the class: on the blank body line the caret is on, else after the
    // last field or property ([afterConstructors]: or constructor) or before the closing
    // brace (methods, [atEnd]).
    // A line of [lines] that starts with LABEL goes at the class's own indentation (`public:`).
    private fun place(
        rope: Rope, cls: CsClass, lines: List<String>, indentUnit: String, caret: Int, atEnd: Boolean,
        afterConstructors: Boolean = false, braceOnOwnLine: Boolean = true,
    ): Generated {
        val nl = lineBreakOf(rope)
        // A Kotlin class without a body gets one: `class A(val x: Int) {`.
        if (cls.openBrace < 0) {
            val classIndent = indentOf(rope, rope.lineOf(cls.firstMemberOffset))
            val code = lines.joinToString(nl) { if (it.isEmpty()) "" else classIndent + indentUnit + it }
            return Generated(cls.headerEnd, cls.headerEnd, " {$nl$code$nl$classIndent}", 2 + nl.length + code.length)
        }
        val classIndent = indentOf(rope, rope.lineOf(cls.openBrace))
        val indent = memberIndent(rope, cls) ?: (classIndent + indentUnit)
        val code = lines.joinToString(nl) {
            when {
                it.isEmpty() -> ""
                it.startsWith(LABEL) -> classIndent + it.substring(LABEL.length)
                else -> indent + it
            }
        }
        // A body on one line, `{ }`: it opens up around the code, after what was in it.
        if (rope.lineOf(cls.openBrace) == rope.lineOf(cls.closeBrace)) {
            val inside = rope.substring(cls.openBrace + 1, cls.closeBrace).trim()
            val before = if (inside.isEmpty()) "" else "$indent$inside$nl$nl"
            val text = "{$nl$before$code$nl$classIndent}"
            // C# puts the brace on a line of its own: `class X { }` becomes `class X`, then `{`.
            val lineStart = rope.lineStart(rope.lineOf(cls.openBrace))
            var start = cls.openBrace
            if (braceOnOwnLine) while (start > lineStart && rope[start - 1] == ' ') start--
            val bracePrefix = if (start == lineStart || !braceOnOwnLine) "" else "$nl$classIndent"
            return Generated(start, cls.closeBrace + 1, bracePrefix + text, bracePrefix.length + 1 + nl.length + before.length + code.length)
        }
        val caretLine = rope.lineOf(caret)
        if (caret > cls.openBrace && caret <= cls.closeBrace && caretLine != rope.lineOf(cls.openBrace) && caretLine != rope.lineOf(cls.closeBrace) &&
            rope.line(caretLine).isBlank() && atBodyDepth(rope, cls, caret)
        ) {
            return Generated(rope.lineStart(caretLine), rope.lineEnd(caretLine), code, code.length)
        }
        // A constructor goes after the others, any other member after the fields and properties.
        var lastMember = (if (afterConstructors) maxOf(cls.lastFieldEnd, cls.lastConstructorEnd) else cls.lastFieldEnd).takeIf { it >= 0 }
        // Not between a constructor and the `#pragma warning restore` that belongs to it.
        if (lastMember != null && afterConstructors) {
            val next = rope.lineOf(lastMember) + 1
            if (next < rope.lineOf(cls.closeBrace) && rope.line(next).trimStart().startsWith("#pragma warning restore")) lastMember = rope.lineEnd(next)
        }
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

    // The indentation of the body's first line of code, labels such as `public:` left out; null in an empty body.
    private fun memberIndent(rope: Rope, cls: CsClass): String? {
        if (cls.firstMemberOffset >= cls.closeBrace) return null
        for (line in rope.lineOf(cls.firstMemberOffset) until rope.lineOf(cls.closeBrace)) {
            val text = rope.line(line)
            if (text.isBlank() || ACCESS_LABEL.matches(text.trim())) continue
            return text.takeWhile { it == ' ' || it == '\t' }
        }
        return null
    }

    private val ACCESS_LABEL = Regex("""(public|private|protected)\s*:""")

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
