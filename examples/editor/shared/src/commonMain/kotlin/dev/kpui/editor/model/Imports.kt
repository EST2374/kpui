package dev.kpui.editor.model

import kotlin.concurrent.Volatile

/** The languages whose files say at the top what they take from elsewhere. */
enum class ImportLanguage {
    /** `import java.io.File`; a target is the whole name, `java.io.File`. */
    Kotlin,

    /** `import java.util.List;`; a target is the whole name, with `static ` before a static one. */
    Java,

    /** `using System.Linq;`; a target is the namespace. */
    CSharp,

    /** `#include <stdio.h>`; a target is the header as written, with its brackets or quotes. */
    C,

    /** C++, the same as [C] with C++'s headers (`<cstdio>` for `printf`). */
    Cpp,
    ;

    /** The tokenizer of the language's files. */
    val tokenizer: Tokenizer get() = when (this) {
        Kotlin -> KotlinTokenizer
        Java -> JavaTokenizer
        CSharp -> CSharpTokenizer
        C, Cpp -> CTokenizer
    }

    companion object {
        /**
         * The language of a file named [name], or null when it has no imports; a `.h` header is
         * C++ when [text] reads like it (a class, a namespace, `std::`).
         */
        fun of(name: String, text: CharSequence? = null): ImportLanguage? {
            val extension = name.substringAfterLast('.', "").lowercase()
            return when (extension) {
                "kt", "kts" -> Kotlin
                "java" -> Java
                "cs", "csx" -> CSharp
                "c" -> C
                "h" -> if (text != null && CPP_HINT.containsMatchIn(text)) Cpp else C
                in CPP_EXTENSIONS -> Cpp
                else -> null
            }
        }

        private val CPP_EXTENSIONS = setOf("cpp", "cc", "cxx", "c++", "hpp", "hh", "hxx", "ino", "ipp", "tpp")
        private val CPP_HINT = Regex("""\b(class|namespace|template)\b|std::|#include\s*<[a-z_]+>""")
    }
}

/**
 * A line of the file that imports [target] (under [alias], where it has one), from [start] to
 * [end], its line break included. [conditional] is an `#include` inside an `#if` block other
 * than the include guard: it counts as there, but no other include is put beside it.
 */
data class ImportLine(val target: String, val start: Int, val end: Int, val alias: String? = null, val conditional: Boolean = false)

/** A name of the project, and what a file needs to import to use it. */
data class ImportSymbol(val name: String, val target: String, val language: ImportLanguage)

/**
 * A name a file uses without importing it: [name] as written (`File`, `std::vector`, `.Where`
 * for an extension method, `[Key` for a C# attribute), first at [offset], and what would import
 * it, each a target of [ImportLine]; more than one when it is ambiguous. Not [certain] when
 * something the editor cannot look into may bring the name already (a Kotlin star import of a
 * package it does not know): then it is offered, but not imported without asking.
 */
data class MissingImport(val name: String, val offset: Int, val targets: List<String>, val certain: Boolean = true)

/** A change to a file's text: from [start] to [end] becomes [text]. */
data class TextChange(val start: Int, val end: Int, val text: String)

/**
 * What a file imports and what it is missing, as IntelliJ's auto-import knows it: reading and
 * writing the imports of each [ImportLanguage] (sorted where they go, as IntelliJ and Rider
 * sort them), finding the names that are used but not imported, and tidying the imports
 * (Ctrl+Alt+O). Where a name comes from is told by the caller, from the project's files
 * ([ImportSymbols]) and the standard libraries ([StandardImports]).
 */
object Imports {
    /** The imports of [rope], in the order of the file. */
    fun read(rope: Rope, language: ImportLanguage): List<ImportLine> = header(rope, language).imports

    /** The package (Kotlin, Java) or namespace (C#) the file declares, or null. */
    fun ownerOf(rope: Rope, language: ImportLanguage): String? = header(rope, language).owner

    /** Where the line with the package or namespace is, its line break included, or null. */
    internal fun ownerLine(rope: Rope, language: ImportLanguage): IntRange? = header(rope, language).ownerLine

    /** Where a package's line goes in a file that has none: before the imports, or before the first line of code. */
    internal fun top(rope: Rope, language: ImportLanguage): Int = header(rope, language).let { it.imports.firstOrNull()?.start ?: it.insertAt }

    /** The line that says a file of Kotlin or Java is in the package [name]. */
    internal fun packageLine(language: ImportLanguage, name: String): String = if (language == ImportLanguage.Java) "package $name;" else "package $name"

    /**
     * The names that the code of [rope] uses under its header and does not declare itself, for
     * [Uses.has]. One that it declares somewhere counts where it can mean another one all the
     * same: where it is called, and as the name of a type, which a class in here may have for
     * something inside it.
     */
    internal fun uses(rope: Rope, language: ImportLanguage): Uses {
        val code = blanked(rope, language, header(rope, language))
        val declared = declaredNames(code)
        val plain = HashSet<String>()
        val members = HashSet<String>()
        for (match in WORD.findAll(code)) {
            val at = match.range.first
            if (at > 0 && code[at - 1].isLetterOrDigit()) continue
            var p = at - 1
            // A call may go on in the next line: `list\n    .sorted()`; a `::` is no member's dot.
            while (p >= 0 && code[p].isWhitespace()) p--
            val afterDot = p >= 0 && code[p] == '.'
            val name = match.value
            when {
                afterDot -> members += name
                name !in declared -> plain += name
                name[0].isUpperCase() || nextChar(code, match.range.last + 1) == '(' -> if (wordBefore(code, p) !in DECLARING) plain += name
            }
        }
        return Uses(plain, members, code)
    }

    /** What [uses] found: names on their own, and names after a dot. */
    internal class Uses(private val plain: Set<String>, private val members: Set<String>, private val code: String) {
        /**
         * Whether [name] is used on its own or, with [member], after a dot, where an extension
         * is; or where the sign stands that calls it without its name (`a[b]` for `get`).
         */
        fun has(name: String, member: Boolean): Boolean =
            name in plain || member && (name in members || name in KOTLIN_OPERATORS && OPERATOR_SIGNS[name].let { it == null || it in code })
    }

    /** The text that imports [target]: `import a.B`, `using A;`, `#include <a>`. */
    fun lineFor(language: ImportLanguage, target: String): String = when (language) {
        ImportLanguage.Kotlin -> "import $target"
        ImportLanguage.Java -> "import $target;"
        ImportLanguage.CSharp -> "using $target;"
        ImportLanguage.C, ImportLanguage.Cpp -> "#include $target"
    }

    /** What Alt+Enter calls importing [target]. */
    fun actionTitle(language: ImportLanguage, target: String): String = when (language) {
        ImportLanguage.Kotlin, ImportLanguage.Java -> "Import $target"
        ImportLanguage.CSharp -> "Add using $target"
        ImportLanguage.C, ImportLanguage.Cpp -> "Add #include $target"
    }

    /**
     * The changes that import [targets] into [rope], each where it sorts among the imports
     * there (or where the first import goes); none for a target imported already. [path] is
     * the file's, which says which header is a C or C++ file's own: that one stays first.
     */
    fun add(rope: Rope, language: ImportLanguage, targets: Collection<String>, path: String? = null): List<TextChange> {
        val head = header(rope, language)
        val have = head.imports.map { it.target }.toHashSet()
        val comparator = order(language, head)
        // A Java class without a package cannot be imported.
        val wanted = targets.filter { it !in have && (language != ImportLanguage.Java || '.' in it) }.distinct().sortedWith(comparator)
        if (wanted.isEmpty()) return emptyList()
        val br = Generate.lineBreakOf(rope)
        // An include inside an `#if` block is no place to put another one beside.
        val anchors = head.imports.filter { !it.conditional }
        if (anchors.isEmpty()) {
            val text = StringBuilder()
            if (head.insertAt > bomEnd(rope) && rope[head.insertAt - 1] != '\n') text.append(br)
            if (head.blankBefore) text.append(br)
            for (t in wanted) text.append(lineFor(language, t)).append(br)
            if (head.blankAfter(rope)) text.append(br)
            return listOf(TextChange(head.insertAt, head.insertAt, text.toString()))
        }
        val c = language == ImportLanguage.C || language == ImportLanguage.Cpp
        // A source file's own header stays the first include, the system's headers after it.
        val own = anchors.first().takeIf { c && path != null && it.target.startsWith("\"") && stem(it.target) == stem(path) }
        val byPlace = LinkedHashMap<Int, StringBuilder>()
        val blankFirst = HashSet<Int>()
        for (t in wanted) {
            // Before the first of the same group that sorts after it, else after the last of
            // its group, else before the first of a later group, else after the last import
            // that is not an alias (IntelliJ and Rider keep those last).
            val plain = anchors.filter { it.alias == null && it !== own }
            val sameGroup = plain.filter { sameGroup(comparator, language, it.target, t) }
            val next = sameGroup.firstOrNull { comparator.compare(it.target, t) > 0 }
                ?: plain.firstOrNull { comparator.compare(it.target, t) > 0 }.takeIf { sameGroup.isEmpty() }
            val at = when {
                next != null -> next.start
                sameGroup.isNotEmpty() -> sameGroup.last().end
                own != null && plain.isEmpty() -> own.end.also { blankFirst += it }
                plain.isNotEmpty() -> plain.last().end
                own != null -> own.end
                else -> anchors.first().start
            }
            // Indented as the import beside it: usings inside a namespace block are.
            val beside = anchors.firstOrNull { it.start == at } ?: anchors.lastOrNull { it.end == at } ?: anchors.last()
            val indent = rope.substring(beside.start, beside.end).takeWhile { it == ' ' || it == '\t' }
            val lastEndsLine = at > 0 && (rope[at - 1] == '\n')
            val piece = byPlace.getOrPut(at) { StringBuilder() }
            if (!lastEndsLine && at == rope.length) piece.append(br)
            piece.append(indent).append(lineFor(language, t)).append(br)
        }
        val out = ArrayList<TextChange>()
        for ((at, text) in byPlace.entries.sortedBy { it.key }) {
            // After the own header: a blank line, and one before what follows if that is code or another include.
            if (at in blankFirst) {
                text.insert(0, br)
                if (at < rope.length && rope.line(rope.lineOf(at)).isNotBlank()) text.append(br)
            }
            out += TextChange(at, at, text.toString())
        }
        return out
    }

    // Whether [a] and [b] sort in the same group: Kotlin's and Java's java imports, C#'s System usings, a kind of header.
    private fun sameGroup(comparator: Comparator<String>, language: ImportLanguage, a: String, b: String): Boolean {
        val ga = groupOf(language, a)
        val gb = groupOf(language, b)
        if (ga == gb) return true
        // C# sorted by name alone: System is no group of its own.
        return language == ImportLanguage.CSharp && ga < 2 && gb < 2 && comparator.compare("System", "A") > 0
    }

    // The name of a header or a source file without its folders and its extension: `shape` for `"geo/shape.hpp"`.
    private fun stem(file: String): String = file.trim('"', '<', '>').replace('\\', '/').substringAfterLast('/').substringBeforeLast('.')

    /**
     * The imports of [rope] tidied, as IntelliJ's Optimize Imports does: duplicates and (in
     * Kotlin and Java) the ones no name of the file uses taken out, the rest sorted; C and C++ keep
     * their order, which can matter there. Null when they are tidy already.
     */
    fun optimize(rope: Rope, language: ImportLanguage): TextChange? {
        val head = header(rope, language)
        val lines = head.imports
        if (lines.isEmpty()) return null
        val start = lines.first().start
        val end = lines.last().end
        val br = Generate.lineBreakOf(rope)
        // Only a block of imports and blank lines is rewritten as a whole.
        val contiguous = rope.substring(start, end).lines().all { line ->
            val t = line.trim()
            t.isEmpty() || lines.any { rope.substring(it.start, it.end).trim() == t }
        }
        if (!contiguous) return null
        val kept: List<ImportLine> = when (language) {
            ImportLanguage.Kotlin, ImportLanguage.Java -> {
                val used = usedWords(rope, head)
                lines.distinctBy { it.target to it.alias }.filter { line ->
                    val name = line.alias ?: line.target.substringAfterLast('.')
                    name == "*" || name in used || language == ImportLanguage.Kotlin && name in KOTLIN_OPERATORS
                }.sortedWith(compareBy<ImportLine> { if (it.alias != null) 1 else 0 }.thenComparator { a, b -> order(language).compare(a.target, b.target) })
            }
            // Namespaces first, then `using static`, then aliases, as Rider and Visual Studio sort them.
            ImportLanguage.CSharp -> lines.distinctBy { rope.substring(it.start, it.end).trim() }.sortedWith(
                compareBy<ImportLine> { if (it.alias != null) 1 else 0 }.thenComparator { a, b -> order(language).compare(a.target, b.target) },
            )
            else -> lines.distinctBy { it.target }
        }
        val text = StringBuilder()
        // Java's groups stay apart where the file has blank lines between its imports.
        val apart = language == ImportLanguage.Java && rope.substring(start, end).lines().dropLast(1).any { it.isBlank() }
        for ((i, line) in kept.withIndex()) {
            if (apart && i > 0 && groupOf(language, line.target) != groupOf(language, kept[i - 1].target)) text.append(br)
            text.append(rope.substring(line.start, line.end).trimEnd('\r', '\n')).append(br)
        }
        // Everything gone: the blank line that followed the imports goes with them.
        var cut = end
        if (kept.isEmpty()) while (cut < rope.length && (rope[cut] == '\n' || rope[cut] == '\r')) cut++
        val replacement = text.toString()
        if (replacement == rope.substring(start, cut)) return null
        return TextChange(start, cut, replacement)
    }

    /**
     * The names [rope] uses but does not import, each with what would import it: [targets]
     * tells what imports a name (`File`, `std::vector`, `.Where`, `[Key` for a C# attribute),
     * [implicit] what every file of the project has already (C#'s global and implicit usings),
     * [knownPackage] whether every name of a Kotlin or Java package is known to [targets], so that a
     * star import of it leaves no doubt. A name the file declares itself, or that one of its
     * imports already brings, is not missing.
     */
    fun missing(
        rope: Rope,
        language: ImportLanguage,
        targets: (String) -> List<String>,
        implicit: Set<String> = emptySet(),
        knownPackage: (String) -> Boolean = { true },
    ): List<MissingImport> {
        val head = header(rope, language)
        val code = blanked(rope, language, head)
        val declared = declaredNames(code)
        val imported = head.imports
        val owner = head.owner
        val c = language == ImportLanguage.Cpp || language == ImportLanguage.C
        val stdNamespace = c && USING_STD.containsMatchIn(code)
        val keywords = language.tokenizer.keywords
        // A star import of a package nobody can look into may bring any name.
        val jvm = language == ImportLanguage.Kotlin || language == ImportLanguage.Java
        val certain = !jvm ||
            imported.none { it.target.endsWith(".*") && !knownPackage(it.target.removeSuffix(".*")) }
        val seen = HashSet<String>()
        val out = ArrayList<MissingImport>()
        for (match in WORD.findAll(code)) {
            val word = match.value
            val at = match.range.first
            if (at > 0 && code[at - 1].isLetterOrDigit()) continue
            if (word in keywords || word in declared) continue
            val p = previousIndex(code, at)
            val before = if (p >= 0) code[p] else ' '
            val next = nextChar(code, match.range.last + 1)
            val key = when {
                before == '.' || before == '>' && p >= 1 && code[p - 1] == '-' -> {
                    // A member: only C#'s extension methods need a using.
                    if (language != ImportLanguage.CSharp || next !in "(<") continue
                    ".$word"
                }
                before == ':' && p >= 1 && code[p - 1] == ':' -> {
                    val qualifier = WORD_BEFORE.find(code.substring(maxOf(0, p - 64), p - 1))?.value?.trim()
                    if (qualifier != "std") continue
                    "std::$word"
                }
                // `this@Outer`, `return@forEach`: a label, not a name.
                before == '@' && p >= 1 && code[p - 1].isLetter() -> continue
                language == ImportLanguage.CSharp && inAttribute(code, at) -> "[$word"
                c -> when {
                    // With `using namespace std`, a name of the standard library where a type or a call can stand.
                    stdNamespace && targets("std::$word").isNotEmpty() ->
                        if (next in "(<:{" || next.isLetter() || next == '_' || word in STD_OBJECTS) "std::$word" else continue
                    // A function is meant where it is called: `time` alone is somebody's variable,
                    // and `Shape *remove(int)` declares one of the same name.
                    !StandardImports.isCFunction(word) -> word
                    next != '(' || before.isLetterOrDigit() && wordBefore(code, p) !in keywords -> continue
                    else -> word
                }
                else -> word
            }
            if (key in seen) continue
            seen += key
            var found = targets(key)
            // `[Audit]` is the project's `AuditAttribute`.
            if (found.isEmpty() && key.startsWith("[")) found = targets(word + "Attribute")
            if (found.isEmpty()) continue
            if (found.any { resolved(language, key, it, imported, owner, implicit) }) continue
            // Another import under that name already (java.sql.Date for Date): it means that one.
            if (jvm && imported.any { (it.alias ?: it.target.substringAfterLast('.')) == key }) continue
            // The project's class of that name without a package: no other file can import it.
            if (language == ImportLanguage.Java) found = found.filter { '.' in it }.ifEmpty { continue }
            out += MissingImport(key, at, found.distinct(), certain)
        }
        // What a header that is coming anyway brings as well needs none of its own: `size_t` beside `malloc`.
        if (c) {
            val coming = out.filter { it.targets.size == 1 }.map { it.targets[0] }
            out.removeAll { m -> StandardImports.alsoIn(m.name).any { also -> coming.any { it != m.targets.singleOrNull() && sameHeader(also, it) } } }
        }
        return out
    }

    /**
     * Whether the name at [offset] of [rope], a C# file, is an attribute's: in brackets that
     * open where an attribute list can, not where an index or a collection is written.
     */
    fun inAttribute(rope: Rope, offset: Int): Boolean {
        val from = maxOf(0, offset - ATTRIBUTE_SCAN)
        return inAttribute(rope.substring(from, offset), offset - from)
    }

    private fun inAttribute(code: String, at: Int): Boolean {
        var i = at - 1
        var depth = 0
        // No further back than an attribute reaches, as for the rope above.
        val least = maxOf(0, at - ATTRIBUTE_SCAN)
        while (i >= least) {
            val ch = code[i]
            when {
                ch == ')' -> depth++
                ch == '(' -> if (depth == 0) return false else depth--
                depth > 0 -> {}
                ch == '[' -> break
                ch == ']' || ch == ';' || ch == '{' || ch == '}' || ch == '=' -> return false
            }
            i--
        }
        if (i < least) return false
        var p = i - 1
        while (p >= 0 && code[p].isWhitespace()) p--
        return p < 0 || code[p] in "{};](,"
    }

    // The word that ends at [end] of [code], inclusive.
    private fun wordBefore(code: String, end: Int): String {
        if (end < 0) return ""
        var start = end
        while (start > 0 && (code[start - 1].isLetterOrDigit() || code[start - 1] == '_')) start--
        return code.substring(start, end + 1)
    }

    /** Whether [rope] still has to import [target] to use [key]: not imported, not its own package or namespace, not [implicit]. */
    fun needsImport(rope: Rope, language: ImportLanguage, key: String, target: String, implicit: Set<String> = emptySet()): Boolean {
        val head = header(rope, language)
        return !resolved(language, key, target, head.imports, head.owner, implicit)
    }

    // Whether [target] for [key] is already there: imported, the file's own package, a
    // namespace around the file's own, or one every file has.
    private fun resolved(language: ImportLanguage, key: String, target: String, imported: List<ImportLine>, owner: String?, implicit: Set<String>): Boolean =
        when (language) {
            ImportLanguage.Kotlin, ImportLanguage.Java -> {
                val pkg = target.substringBeforeLast('.', "")
                pkg == (owner ?: "") || imported.any { it.target == target || it.target == "$pkg.*" } ||
                    if (language == ImportLanguage.Java) pkg == "java.lang" else pkg in KOTLIN_DEFAULT_PACKAGES
            }
            ImportLanguage.CSharp -> target in implicit || imported.any { it.target == target && it.alias == null } ||
                (owner != null && (owner == target || owner.startsWith("$target.")))
            ImportLanguage.C, ImportLanguage.Cpp -> imported.any { line ->
                line.target == target || sameHeader(line.target, target) || StandardImports.alsoIn(key).any { sameHeader(line.target, it) }
            }
        }

    // Whether two includes name the same header: in quotes or brackets, with folders or
    // without, and C's `<stdio.h>` is C++'s `<cstdio>`.
    internal fun sameHeader(a: String, b: String): Boolean {
        if (a.length <= 2 || b.length <= 2) return false
        val x = a.substring(1, a.length - 1).substringAfterLast('/')
        val y = b.substring(1, b.length - 1).substringAfterLast('/')
        return x == y || "c" + x.removeSuffix(".h") == y || "c" + y.removeSuffix(".h") == x
    }

    // The words the file uses outside its header, comments and strings included (KDoc names
    // a class with [File], a string template uses a function).
    private fun usedWords(rope: Rope, head: Header): Set<String> {
        val text = rope.toString()
        val out = HashSet<String>()
        val skip = head.imports.map { it.start until it.end } + listOfNotNull(head.ownerLine)
        for (m in WORD.findAll(text)) if (skip.none { m.range.first in it }) out += m.value
        return out
    }

    // The order imports sort in: Kotlin puts java, javax and kotlin last, as IntelliJ's
    // default layout does; Java puts javax, java and then the static ones last; C# puts System first, as Rider and Visual Studio do.
    private fun order(language: ImportLanguage, systemFirst: Boolean = true): Comparator<String> = Comparator { a, b ->
        var ga = groupOf(language, a)
        var gb = groupOf(language, b)
        if (!systemFirst) {
            if (ga == 0) ga = 1
            if (gb == 0) gb = 1
        }
        if (ga != gb) ga - gb else a.compareTo(b)
    }

    // The order for a new import among those of [head]: a C# file whose usings are sorted by
    // name alone, System among the others, keeps that.
    private fun order(language: ImportLanguage, head: Header): Comparator<String> {
        if (language != ImportLanguage.CSharp) return order(language)
        val plain = head.imports.filter { it.alias == null && groupOf(language, it.target) < 2 }
        val firstOther = plain.indexOfFirst { groupOf(language, it.target) == 1 }
        val lastSystem = plain.indexOfLast { groupOf(language, it.target) == 0 }
        return order(language, systemFirst = firstOther < 0 || lastSystem < firstOther)
    }

    private fun groupOf(language: ImportLanguage, target: String): Int = when (language) {
        ImportLanguage.Kotlin -> when {
            target.startsWith("java.") -> 1
            target.startsWith("javax.") -> 2
            target.startsWith("kotlin.") -> 3
            else -> 0
        }
        ImportLanguage.Java -> when {
            target.startsWith("static ") -> 3
            target.startsWith("java.") -> 2
            target.startsWith("javax.") -> 1
            else -> 0
        }
        ImportLanguage.CSharp -> when {
            target.startsWith("static ") -> 2
            target == "System" || target.startsWith("System.") -> 0
            else -> 1
        }
        ImportLanguage.C, ImportLanguage.Cpp -> if (target.startsWith("<")) 0 else 1
    }

    // ---------------------------------------------------------------------------------------
    // The header of a file: its package or namespace, its imports, where a first one goes
    // ---------------------------------------------------------------------------------------

    private class Header(
        val imports: List<ImportLine>,
        val owner: String?,
        val ownerLine: IntRange?,
        // Where the first import goes when there is none, and whether a blank line goes before it.
        val insertAt: Int,
        val blankBefore: Boolean,
    ) {
        // Whether a blank line goes after a first import: unless one is there already.
        fun blankAfter(rope: Rope): Boolean {
            if (insertAt >= rope.length) return false
            val line = rope.lineOf(insertAt)
            return rope.line(line).isNotBlank()
        }
    }

    // The last header read: completion asks for it once per proposal of the same text.
    private class Cached(val rope: Rope, val language: ImportLanguage, val header: Header)

    // From several threads: the files of a project are read at a time.
    @Volatile
    private var cached: Cached? = null

    private fun header(rope: Rope, language: ImportLanguage): Header {
        cached?.let { if (it.rope === rope && it.language == language) return it.header }
        val head = when (language) {
            ImportLanguage.Kotlin, ImportLanguage.Java -> jvmHeader(rope, language)
            ImportLanguage.CSharp -> csharpHeader(rope)
            ImportLanguage.C, ImportLanguage.Cpp -> cHeader(rope)
        }
        cached = Cached(rope, language, head)
        return head
    }

    // The lines of a text from the top with their comments blanked, read only as far as asked.
    private class CodeLines(rope: Rope, tokenizer: Tokenizer) {
        private val highlighter = Highlighter(rope, tokenizer)
        private val tokens = Tokens()

        fun line(line: Int): String {
            val content = highlighter.tokens(line, tokens)
            val chars = content.toCharArray()
            for (i in 0 until tokens.count) {
                if (tokens.kind(i) == TokenKind.Comment) for (at in tokens.start(i) until tokens.end(i)) chars[at] = ' '
            }
            return chars.concatToString()
        }
    }

    // [text] with one blank for each run of blanks and tabs. The patterns of a package, an import
    // and a using take blanks before a name, in it and behind it, and tried every way to share a
    // long run between the three: "import", three thousand blanks and a bracket held the editor
    // up for a quarter of a minute, thirty thousand for hours.
    private fun singleBlanks(text: String): String {
        var at = 0
        while (at < text.length && !(isSpace(text[at]) && (text[at] != ' ' || at + 1 < text.length && isSpace(text[at + 1])))) at++
        if (at == text.length) return text
        val out = StringBuilder(text.length)
        out.append(text, 0, at)
        var blank = false
        for (i in at until text.length) {
            val c = text[i]
            if (!isSpace(c)) out.append(c) else if (!blank) out.append(' ')
            blank = isSpace(c)
        }
        return out.toString()
    }

    // As a pattern's `\s` has it.
    private fun isSpace(c: Char): Boolean = c == ' ' || c in '\t'..'\r'

    private fun lineEndWithBreak(rope: Rope, line: Int): Int = if (line + 1 < rope.lineCount) rope.lineStart(line + 1) else rope.length

    // Kotlin and Java: comments, `@file:` annotations, the package and the imports, up to the
    // first other line.
    private fun jvmHeader(rope: Rope, language: ImportLanguage): Header {
        val java = language == ImportLanguage.Java
        val code = CodeLines(rope, language.tokenizer)
        val imports = ArrayList<ImportLine>()
        var owner: String? = null
        var ownerLine: IntRange? = null
        var firstCode = -1
        for (line in 0 until rope.lineCount) {
            val start = rope.lineStart(line)
            val text = singleBlanks(code.line(line).trim().removePrefix("\uFEFF"))
            if (text.isEmpty() || text.startsWith("@file:") || line == 0 && text.startsWith("#!")) continue
            val pkg = KOTLIN_PACKAGE.matchEntire(text)
            val imp = if (java) JAVA_IMPORT.matchEntire(text) else KOTLIN_IMPORT.matchEntire(text)
            when {
                pkg != null -> {
                    owner = pkg.groupValues[1].replace(" ", "")
                    ownerLine = start until lineEndWithBreak(rope, line)
                }
                imp != null && java -> imports += ImportLine(
                    (if (imp.groupValues[1].isEmpty()) "" else "static ") + imp.groupValues[2].replace(" ", ""), start, lineEndWithBreak(rope, line),
                )
                imp != null -> imports += ImportLine(imp.groupValues[1].replace(" ", ""), start, lineEndWithBreak(rope, line), imp.groupValues[2].ifEmpty { null })
                else -> {
                    firstCode = start
                    break
                }
            }
        }
        val afterOwner = ownerLine?.last?.plus(1)
        return when {
            afterOwner != null -> Header(imports, owner, ownerLine, afterOwner, blankBefore = true)
            else -> Header(imports, owner, null, if (firstCode >= 0) firstCode else bomEnd(rope), blankBefore = false)
        }
    }

    // C#: comments, preprocessor lines, usings and the namespace, up to the first other line;
    // usings inside a namespace block count as well.
    private fun csharpHeader(rope: Rope): Header {
        val code = CodeLines(rope, CSharpTokenizer)
        val imports = ArrayList<ImportLine>()
        var owner: String? = null
        var ownerLine: IntRange? = null
        var firstCode = -1
        for (line in 0 until rope.lineCount) {
            val start = rope.lineStart(line)
            val text = singleBlanks(code.line(line).trim().removePrefix("\uFEFF"))
            if (text.isEmpty() || text.startsWith("#") || text == "{") continue
            val ns = CSHARP_NAMESPACE.matchEntire(text)
            val using = CSHARP_USING.matchEntire(text)
            when {
                ns != null -> {
                    if (owner == null) {
                        owner = ns.groupValues[1]
                        ownerLine = start until lineEndWithBreak(rope, line)
                    }
                }
                using != null -> {
                    val alias = using.groupValues[3].ifEmpty { null }
                    val static = if (using.groupValues[2].isEmpty()) "" else "static "
                    imports += ImportLine(static + using.groupValues[4].replace(" ", ""), start, lineEndWithBreak(rope, line), alias)
                }
                else -> {
                    firstCode = start
                    break
                }
            }
        }
        // The first using goes before the namespace, or before the first line of code.
        val at = ownerLine?.first ?: if (firstCode >= 0) firstCode else bomEnd(rope)
        return Header(imports, owner, ownerLine, maxOf(at, bomEnd(rope)), blankBefore = false)
    }

    // C and C++: every #include of the file; the first goes after an include guard or
    // `#pragma once`, else before the first line of code. An include inside an `#if` block
    // other than the guard is conditional.
    private fun cHeader(rope: Rope): Header {
        val highlighter = Highlighter(rope, CTokenizer)
        val imports = ArrayList<ImportLine>()
        var guardEnd = -1
        var firstCode = -1
        var sawOther = false
        var depth = 0
        var guardDepth = 0
        for (line in 0 until rope.lineCount) {
            if (highlighter.stateAt(line) != CTokenizer.NORMAL) continue
            val text = rope.line(line).trim().removePrefix("\uFEFF")
            val include = C_INCLUDE.matchEntire(text)
            val directive = if (text.startsWith("#")) text.substring(1).trimStart().takeWhile { it.isLetter() } else ""
            when {
                include != null -> imports += ImportLine(include.groupValues[1], rope.lineStart(line), lineEndWithBreak(rope, line), conditional = depth > guardDepth)
                directive == "ifndef" && !sawOther && imports.isEmpty() && depth == 0 && guardEnd < 0 -> {
                    // The guard: what it encloses is the file, not a condition.
                    depth = 1
                    guardDepth = 1
                    guardEnd = lineEndWithBreak(rope, line)
                }
                directive == "if" || directive == "ifdef" || directive == "ifndef" -> depth++
                directive == "endif" -> depth = maxOf(0, depth - 1)
                !sawOther && depth <= guardDepth && (text.startsWith("#pragma once") || directive == "define") -> guardEnd = lineEndWithBreak(rope, line)
                text.isEmpty() || text.startsWith("#") || text.startsWith("//") || text.startsWith("/*") || text.startsWith("*") -> {}
                else -> {
                    sawOther = true
                    if (firstCode < 0) firstCode = rope.lineStart(line)
                }
            }
        }
        return when {
            guardEnd >= 0 -> Header(imports, null, null, guardEnd, blankBefore = true)
            else -> Header(imports, null, null, if (firstCode >= 0) firstCode else bomEnd(rope), blankBefore = false)
        }
    }

    private fun bomEnd(rope: Rope): Int = if (rope.length > 0 && rope[0] == '\uFEFF') 1 else 0

    // ---------------------------------------------------------------------------------------
    // The code without what is not code
    // ---------------------------------------------------------------------------------------

    // The code alone: comments, strings, preprocessor lines and the header blanked.
    private fun blanked(rope: Rope, language: ImportLanguage, head: Header): String {
        val text = blank(rope, language.tokenizer) {
            it == TokenKind.Comment || it == TokenKind.String || it == TokenKind.Template || it == TokenKind.Annotation && language != ImportLanguage.Kotlin && language != ImportLanguage.Java
        }
        val chars = text.toCharArray()
        val skip = head.imports.map { it.start until it.end } + listOfNotNull(head.ownerLine)
        for (range in skip) for (i in range) if (i < chars.size && chars[i] != '\n' && chars[i] != '\r') chars[i] = ' '
        return chars.concatToString()
    }

    internal fun blank(rope: Rope, tokenizer: Tokenizer, drop: (TokenKind) -> Boolean): String {
        val highlighter = Highlighter(rope, tokenizer)
        val tokens = Tokens()
        val text = rope.toString()
        val chars = text.toCharArray()
        var start = 0
        for (line in 0 until rope.lineCount) {
            highlighter.tokens(line, tokens)
            for (i in 0 until tokens.count) {
                if (drop(tokens.kind(i))) chars.fill(' ', start + tokens.start(i), start + tokens.end(i))
            }
            start = text.indexOf('\n', start) + 1
        }
        return chars.concatToString()
    }

    // The names the file declares itself: its types, functions, properties and variables.
    private fun declaredNames(code: String): Set<String> {
        val out = HashSet<String>()
        for (m in DECLARATION.findAll(code)) out += m.groupValues[2]
        for (m in MEMBER.findAll(code)) out += m.groupValues[1]
        for (m in C_VARIABLE.findAll(code)) out += m.groupValues[1]
        // `<T, R : Any>`, `<in T>`: the name comes first, after its variance.
        for (m in TYPE_PARAMETERS.findAll(code)) m.groupValues[1].split(',').forEach { p ->
            WORD.findAll(p).map { it.value }.firstOrNull { it !in VARIANCE }?.let { out += it }
        }
        enumEntries(code, out)
        return out
    }

    // The entries of every enum of [code]: `enum class Kind { File, Folder }` declares `File`.
    private fun enumEntries(code: String, out: MutableSet<String>) {
        for (m in ENUM.findAll(code)) {
            var i = m.range.last + 1
            var depth = 0
            var wantsName = true
            while (i < code.length) {
                val ch = code[i]
                when {
                    ch == '{' || ch == '(' || ch == '[' -> depth++
                    ch == '}' || ch == ')' || ch == ']' -> if (depth == 0) break else depth--
                    depth > 0 -> {}
                    ch == ';' -> break
                    ch == ',' -> wantsName = true
                    // An entry's annotation: `@SerialName("a") A`.
                    ch == '@' -> {
                        i++
                        while (i < code.length && (code[i].isLetterOrDigit() || code[i] == '_' || code[i] == '.')) i++
                        continue
                    }
                    wantsName && (ch.isLetter() || ch == '_') -> {
                        val start = i
                        while (i < code.length && (code[i].isLetterOrDigit() || code[i] == '_')) i++
                        out += code.substring(start, i)
                        wantsName = false
                        continue
                    }
                }
                i++
            }
        }
    }

    // Where the last character before [at] that is not a space is; -1 at the start.
    private fun previousIndex(code: String, at: Int): Int {
        var i = at - 1
        while (i >= 0 && (code[i] == ' ' || code[i] == '\t')) i--
        return i
    }

    private fun nextChar(code: String, at: Int): Char {
        var i = at
        while (i < code.length && (code[i] == ' ' || code[i] == '\t')) i++
        return if (i < code.length) code[i] else ' '
    }

    private val WORD = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
    private val WORD_BEFORE = Regex("""[A-Za-z_][A-Za-z0-9_]*\s*$""")
    private val KOTLIN_PACKAGE = Regex("""package\s+([\w.\s]+?)\s*;?""")
    private val KOTLIN_IMPORT = Regex("""import\s+([\w.\s]+?(?:\.\*)?)(?:\s+as\s+(\w+))?\s*;?""")
    private val JAVA_IMPORT = Regex("""import\s+(static\s+)?([\w$.\s]+?(?:\.\s*\*)?)\s*;""")
    private val CSHARP_NAMESPACE = Regex("""namespace\s+([\w.]+)\s*[;{]?""")
    private val CSHARP_USING = Regex("""(global\s+)?using\s+(static\s+)?(?:(\w+)\s*=\s*)?([\w.<>,\s]+?)\s*;""")
    private val C_INCLUDE = Regex("""#\s*include\s*([<"][^>"]+[>"]).*""")
    private val USING_STD = Regex("""\busing\s+namespace\s+std\s*;""")
    // `enum class`, `record struct` and `fun interface` name what follows both words.
    private val DECLARATION = Regex(
        """\b(enum\s+class|enum\s+struct|record\s+struct|record\s+class|fun\s+interface|class|interface|object|struct|enum|record|typealias|typedef|fun|val|var|union|delegate|define)\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?([A-Za-z_]\w*)""",
    )
    // An enum's body: Kotlin's and C++'s `enum class` may have parentheses before it, C's `enum` in a function's head has not.
    // No further than a head reaches: each "enum" of a file that opens no body would look to its end.
    private val ENUM = Regex("""\benum\s+(?:class|struct)\b[^{;]{0,1000}\{|\benum\b[^{;()]{0,1000}\{""")
    private val DECLARING = setOf("fun", "class", "interface", "object", "typealias", "enum", "record")
    private val VARIANCE = setOf("in", "out", "reified")
    private val STD_OBJECTS = setOf("cout", "cin", "cerr", "clog", "endl", "nullopt")
    private const val ATTRIBUTE_SCAN = 400
    // A C# field, property or method: modifiers, a type, the name.
    private val MEMBER = Regex(
        """\b(?:public|private|protected|internal|static|virtual|override|abstract|readonly|required|sealed|async|const)\s+(?:[\w<>\[\],.?]+\s+)?([A-Za-z_]\w*)\s*(?:\{|;|=|\()""",
    )

    // A C or C++ variable, parameter or function of a built-in type.
    private val C_VARIABLE = Regex("""\b(?:int|char|float|double|long|short|unsigned|signed|bool|void|size_t|auto|FILE)(?:\s+|\s*[*&][\s*&]*)([A-Za-z_]\w*)""")

    private val TYPE_PARAMETERS = Regex("""\b(?:class|interface|struct|record|fun)\s+(?:\w+\s*)?<([\w\s,:]+)>""")

    // Packages whose names every Kotlin file has without importing them.
    private val KOTLIN_DEFAULT_PACKAGES = setOf(
        "kotlin", "kotlin.annotation", "kotlin.collections", "kotlin.comparisons", "kotlin.io",
        "kotlin.ranges", "kotlin.sequences", "kotlin.text", "kotlin.jvm", "java.lang",
    )

    // What calls some of [KOTLIN_OPERATORS]; the others are taken as called.
    private val OPERATOR_SIGNS = mapOf(
        "get" to "[", "set" to "[", "getValue" to " by ", "setValue" to " by ", "provideDelegate" to " by ", "iterator" to "for (", "next" to "for (", "hasNext" to "for (",
        "contains" to " in ", "rangeTo" to "..", "rangeUntil" to "..<", "times" to "*", "div" to "/", "rem" to "%", "inc" to "++", "dec" to "--",
        "component1" to "(", "plusAssign" to "+=", "minusAssign" to "-=", "timesAssign" to "*=", "divAssign" to "/=", "remAssign" to "%=",
    )

    // Names Kotlin uses without writing them (`by`, `+`, destructuring), which an import may bring.
    private val KOTLIN_OPERATORS = setOf(
        "getValue", "setValue", "provideDelegate", "plus", "minus", "times", "div", "rem", "invoke",
        "get", "set", "contains", "iterator", "next", "hasNext", "compareTo", "rangeTo", "rangeUntil",
        "inc", "dec", "not", "unaryMinus", "unaryPlus", "plusAssign", "minusAssign", "timesAssign",
        "divAssign", "remAssign", "component1", "component2", "component3", "component4", "component5",
    )
}
