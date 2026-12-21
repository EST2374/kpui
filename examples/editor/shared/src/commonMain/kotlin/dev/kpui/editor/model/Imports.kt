package dev.kpui.editor.model

/** The languages whose files say at the top what they take from elsewhere. */
enum class ImportLanguage {
    /** `import java.io.File`; a target is the whole name, `java.io.File`. */
    Kotlin,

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

/** A line of the file that imports [target] (under [alias], where it has one), from [start] to [end], its line break included. */
data class ImportLine(val target: String, val start: Int, val end: Int, val alias: String? = null)

/** A name of the project, and what a file needs to import to use it. */
data class ImportSymbol(val name: String, val target: String, val language: ImportLanguage)

/**
 * A name a file uses without importing it: [name] as written (`File`, `std::vector`, `.Where`
 * for an extension method), first at [offset], and what would import it, each a target of
 * [ImportLine]; more than one when it is ambiguous.
 */
data class MissingImport(val name: String, val offset: Int, val targets: List<String>)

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

    /** The package (Kotlin) or namespace (C#) the file declares, or null. */
    fun ownerOf(rope: Rope, language: ImportLanguage): String? = header(rope, language).owner

    /** The text that imports [target]: `import a.B`, `using A;`, `#include <a>`. */
    fun lineFor(language: ImportLanguage, target: String): String = when (language) {
        ImportLanguage.Kotlin -> "import $target"
        ImportLanguage.CSharp -> "using $target;"
        ImportLanguage.C, ImportLanguage.Cpp -> "#include $target"
    }

    /** What Alt+Enter calls importing [target]. */
    fun actionTitle(language: ImportLanguage, target: String): String = when (language) {
        ImportLanguage.Kotlin -> "Import $target"
        ImportLanguage.CSharp -> "Add using $target"
        ImportLanguage.C, ImportLanguage.Cpp -> "Add #include $target"
    }

    /**
     * The changes that import [targets] into [rope], each where it sorts among the imports
     * there (or where the first import goes); none for a target imported already.
     */
    fun add(rope: Rope, language: ImportLanguage, targets: Collection<String>): List<TextChange> {
        val head = header(rope, language)
        val have = head.imports.map { it.target }.toHashSet()
        val wanted = targets.filter { it !in have }.distinct().sortedWith(order(language))
        if (wanted.isEmpty()) return emptyList()
        val br = Generate.lineBreakOf(rope)
        val out = ArrayList<TextChange>()
        if (head.imports.isEmpty()) {
            val text = StringBuilder()
            if (head.blankBefore) text.append(br)
            for (t in wanted) text.append(lineFor(language, t)).append(br)
            if (head.blankAfter(rope)) text.append(br)
            return listOf(TextChange(head.insertAt, head.insertAt, text.toString()))
        }
        val comparator = order(language)
        val byPlace = LinkedHashMap<Int, StringBuilder>()
        for (t in wanted) {
            // Before the first of the same group that sorts after it, else after the last of
            // its group, else after the last import.
            val group = groupOf(language, t)
            val sameGroup = head.imports.filter { groupOf(language, it.target) == group && it.alias == null }
            val next = sameGroup.firstOrNull { comparator.compare(it.target, t) > 0 }
                ?: head.imports.firstOrNull { groupOf(language, it.target) > group && it.alias == null }
                    .takeIf { sameGroup.isEmpty() }
            val at = when {
                next != null -> next.start
                sameGroup.isNotEmpty() -> sameGroup.last().end
                else -> head.imports.last().end
            }
            val lastEndsLine = at > 0 && (rope[at - 1] == '\n')
            val piece = byPlace.getOrPut(at) { StringBuilder() }
            if (!lastEndsLine && at == rope.length) piece.append(br)
            piece.append(lineFor(language, t)).append(br)
        }
        for ((at, text) in byPlace.entries.sortedBy { it.key }) out += TextChange(at, at, text.toString())
        return out
    }

    /**
     * The imports of [rope] tidied, as IntelliJ's Optimize Imports does: duplicates and (in
     * Kotlin) the ones no name of the file uses taken out, the rest sorted; C and C++ keep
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
            ImportLanguage.Kotlin -> {
                val used = usedWords(rope, head)
                lines.distinctBy { it.target to it.alias }.filter { line ->
                    val name = line.alias ?: line.target.substringAfterLast('.')
                    name == "*" || name in used || name in KOTLIN_OPERATORS
                }.sortedWith(compareBy<ImportLine> { if (it.alias != null) 1 else 0 }.thenComparator { a, b -> order(language).compare(a.target, b.target) })
            }
            ImportLanguage.CSharp -> lines.distinctBy { rope.substring(it.start, it.end).trim() }.sortedWith { a, b ->
                order(language).compare(a.target, b.target)
            }
            else -> lines.distinctBy { it.target }
        }
        val text = StringBuilder()
        for (line in kept) text.append(rope.substring(line.start, line.end).trimEnd('\r', '\n')).append(br)
        // Everything gone: the blank line that followed the imports goes with them.
        var cut = end
        if (kept.isEmpty()) while (cut < rope.length && (rope[cut] == '\n' || rope[cut] == '\r')) cut++
        val replacement = text.toString()
        if (replacement == rope.substring(start, cut)) return null
        return TextChange(start, cut, replacement)
    }

    /**
     * The names [rope] uses but does not import, each with what would import it: [targets]
     * tells what imports a name (`File`, `std::vector`, `.Where`), [implicit] what every file
     * of the project has already (C#'s global and implicit usings). A name the file declares
     * itself, or that one of its imports already brings, is not missing.
     */
    fun missing(
        rope: Rope,
        language: ImportLanguage,
        targets: (String) -> List<String>,
        implicit: Set<String> = emptySet(),
    ): List<MissingImport> {
        val head = header(rope, language)
        val code = blanked(rope, language, head)
        val declared = declaredNames(code)
        val imported = head.imports
        val owner = head.owner
        val stdNamespace = (language == ImportLanguage.Cpp || language == ImportLanguage.C) && USING_STD.containsMatchIn(code)
        val keywords = language.tokenizer.keywords
        val seen = HashSet<String>()
        val out = ArrayList<MissingImport>()
        for (match in WORD.findAll(code)) {
            val word = match.value
            val at = match.range.first
            if (at > 0 && code[at - 1].isLetterOrDigit()) continue
            if (word in keywords || word in declared) continue
            val p = previousIndex(code, at)
            val before = if (p >= 0) code[p] else ' '
            val key = when {
                before == '.' || before == '>' && p >= 1 && code[p - 1] == '-' -> {
                    // A member: only C#'s extension methods need a using.
                    if (language != ImportLanguage.CSharp || nextChar(code, match.range.last + 1) !in "(<") continue
                    ".$word"
                }
                before == ':' && p >= 1 && code[p - 1] == ':' -> {
                    val qualifier = WORD_BEFORE.find(code.substring(maxOf(0, p - 64), p - 1))?.value?.trim()
                    if (qualifier != "std") continue
                    "std::$word"
                }
                stdNamespace && targets("std::$word").isNotEmpty() -> "std::$word"
                else -> word
            }
            if (key in seen) continue
            seen += key
            val found = targets(key)
            if (found.isEmpty()) continue
            if (found.any { resolved(language, key, it, imported, owner, implicit) }) continue
            // Another import under that name already (java.sql.Date for Date): it means that one.
            if (language == ImportLanguage.Kotlin && imported.any { (it.alias ?: it.target.substringAfterLast('.')) == key }) continue
            out += MissingImport(key, at, found.distinct())
        }
        return out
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
            ImportLanguage.Kotlin -> {
                val pkg = target.substringBeforeLast('.', "")
                pkg == (owner ?: "") || imported.any { it.target == target || it.target == "$pkg.*" } || pkg in KOTLIN_DEFAULT_PACKAGES
            }
            ImportLanguage.CSharp -> target in implicit || imported.any { it.target == target && it.alias == null } ||
                (owner != null && (owner == target || owner.startsWith("$target.")))
            ImportLanguage.C, ImportLanguage.Cpp -> imported.any { it.target == target || sameHeader(it.target, target) }
        }

    private fun sameHeader(a: String, b: String): Boolean =
        a.length > 2 && b.length > 2 && a.substring(1, a.length - 1).substringAfterLast('/') == b.substring(1, b.length - 1).substringAfterLast('/') && a[0] == b[0]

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
    // default layout does; C# puts System first, as Rider and Visual Studio do.
    private fun order(language: ImportLanguage): Comparator<String> = Comparator { a, b ->
        val ga = groupOf(language, a)
        val gb = groupOf(language, b)
        if (ga != gb) ga - gb else a.compareTo(b)
    }

    private fun groupOf(language: ImportLanguage, target: String): Int = when (language) {
        ImportLanguage.Kotlin -> when {
            target.startsWith("java.") -> 1
            target.startsWith("javax.") -> 2
            target.startsWith("kotlin.") -> 3
            else -> 0
        }
        ImportLanguage.CSharp -> if (target == "System" || target.startsWith("System.")) 0 else 1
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

    private var cached: Cached? = null

    private fun header(rope: Rope, language: ImportLanguage): Header {
        cached?.let { if (it.rope === rope && it.language == language) return it.header }
        val head = when (language) {
            ImportLanguage.Kotlin -> kotlinHeader(rope)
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

    private fun lineEndWithBreak(rope: Rope, line: Int): Int = if (line + 1 < rope.lineCount) rope.lineStart(line + 1) else rope.length

    // Kotlin: comments, `@file:` annotations, the package and the imports, up to the first
    // other line.
    private fun kotlinHeader(rope: Rope): Header {
        val code = CodeLines(rope, KotlinTokenizer)
        val imports = ArrayList<ImportLine>()
        var owner: String? = null
        var ownerLine: IntRange? = null
        var firstCode = -1
        for (line in 0 until rope.lineCount) {
            val start = rope.lineStart(line)
            val text = code.line(line).trim().removePrefix("\uFEFF")
            if (text.isEmpty() || text.startsWith("@file:")) continue
            val pkg = KOTLIN_PACKAGE.matchEntire(text)
            val imp = KOTLIN_IMPORT.matchEntire(text)
            when {
                pkg != null -> {
                    owner = pkg.groupValues[1].replace(" ", "")
                    ownerLine = start until lineEndWithBreak(rope, line)
                }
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
            val text = code.line(line).trim().removePrefix("\uFEFF")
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
    // `#pragma once`, else before the first line of code.
    private fun cHeader(rope: Rope): Header {
        val highlighter = Highlighter(rope, CTokenizer)
        val imports = ArrayList<ImportLine>()
        var guardEnd = -1
        var firstCode = -1
        var sawOther = false
        for (line in 0 until rope.lineCount) {
            if (highlighter.stateAt(line) != CTokenizer.NORMAL) continue
            val text = rope.line(line).trim().removePrefix("\uFEFF")
            val include = C_INCLUDE.matchEntire(text)
            when {
                include != null -> imports += ImportLine(include.groupValues[1], rope.lineStart(line), lineEndWithBreak(rope, line))
                !sawOther && (text.startsWith("#pragma once") || text.startsWith("#ifndef") || text.startsWith("#define")) ->
                    guardEnd = lineEndWithBreak(rope, line)
                text.isEmpty() || text.startsWith("//") || text.startsWith("/*") || text.startsWith("*") -> {}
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
            it == TokenKind.Comment || it == TokenKind.String || it == TokenKind.Template || it == TokenKind.Annotation && language != ImportLanguage.Kotlin
        }
        val chars = text.toCharArray()
        val skip = head.imports.map { it.start until it.end } + listOfNotNull(head.ownerLine)
        for (range in skip) for (i in range) if (i < chars.size && chars[i] != '\n' && chars[i] != '\r') chars[i] = ' '
        // An annotation's name is a name, in Kotlin (`@Test`) as in C# (`[Fact]`).
        if (language == ImportLanguage.Kotlin) for (i in chars.indices) if (chars[i] == '@') chars[i] = ' '
        return chars.concatToString()
    }

    internal fun blank(rope: Rope, tokenizer: Tokenizer, drop: (TokenKind) -> Boolean): String {
        val highlighter = Highlighter(rope, tokenizer)
        val tokens = Tokens()
        val out = StringBuilder(rope.length)
        for (line in 0 until rope.lineCount) {
            val content = highlighter.tokens(line, tokens)
            val chars = content.toCharArray()
            for (i in 0 until tokens.count) {
                if (drop(tokens.kind(i))) for (at in tokens.start(i) until tokens.end(i)) chars[at] = ' '
            }
            out.append(chars)
            val end = rope.lineEnd(line)
            if (line + 1 < rope.lineCount) out.append(rope.substring(end, rope.lineStart(line + 1)))
        }
        return out.toString()
    }

    // The names the file declares itself: its types, functions, properties and variables.
    private fun declaredNames(code: String): Set<String> {
        val out = HashSet<String>()
        for (m in DECLARATION.findAll(code)) out += m.groupValues[2]
        for (m in MEMBER.findAll(code)) out += m.groupValues[1]
        for (m in C_VARIABLE.findAll(code)) out += m.groupValues[1]
        for (m in TYPE_PARAMETERS.findAll(code)) m.groupValues[1].split(',').forEach { p ->
            WORD.findAll(p).lastOrNull()?.value?.let { out += it }
        }
        return out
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
    private val CSHARP_NAMESPACE = Regex("""namespace\s+([\w.]+)\s*[;{]?""")
    private val CSHARP_USING = Regex("""(global\s+)?using\s+(static\s+)?(?:(\w+)\s*=\s*)?([\w.<>,\s]+?)\s*;""")
    private val C_INCLUDE = Regex("""#\s*include\s*([<"][^>"]+[>"]).*""")
    private val USING_STD = Regex("""\busing\s+namespace\s+std\s*;""")
    private val DECLARATION = Regex(
        """\b(class|interface|object|struct|enum|record|typealias|typedef|fun|val|var|union|delegate|define)\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?([A-Za-z_]\w*)""",
    )
    // A C# field, property or method: modifiers, a type, the name.
    private val MEMBER = Regex(
        """\b(?:public|private|protected|internal|static|virtual|override|abstract|readonly|required|sealed|async|const)\s+(?:[\w<>\[\],.?]+\s+)?([A-Za-z_]\w*)\s*(?:\{|;|=|\()""",
    )

    // A C or C++ variable, parameter or function of a built-in type.
    private val C_VARIABLE = Regex("""\b(?:int|char|float|double|long|short|unsigned|signed|bool|void|size_t|auto|FILE)\s*[*&]*\s+([A-Za-z_]\w*)""")

    private val TYPE_PARAMETERS = Regex("""\b(?:class|interface|struct|record|fun)\s+(?:\w+\s*)?<([\w\s,:]+)>""")

    // Packages whose names every Kotlin file has without importing them.
    private val KOTLIN_DEFAULT_PACKAGES = setOf(
        "kotlin", "kotlin.annotation", "kotlin.collections", "kotlin.comparisons", "kotlin.io",
        "kotlin.ranges", "kotlin.sequences", "kotlin.text", "kotlin.jvm", "java.lang",
    )

    // Names Kotlin uses without writing them (`by`, `+`, destructuring), which an import may bring.
    private val KOTLIN_OPERATORS = setOf(
        "getValue", "setValue", "provideDelegate", "plus", "minus", "times", "div", "rem", "invoke",
        "get", "set", "contains", "iterator", "next", "hasNext", "compareTo", "rangeTo", "rangeUntil",
        "inc", "dec", "not", "unaryMinus", "unaryPlus", "plusAssign", "minusAssign", "timesAssign",
        "divAssign", "remAssign", "component1", "component2", "component3", "component4", "component5",
    )
}
