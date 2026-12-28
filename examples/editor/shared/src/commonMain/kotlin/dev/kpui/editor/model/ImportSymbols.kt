package dev.kpui.editor.model

/**
 * What a project offers for imports: the names its files declare ([symbols], from
 * [ImportSymbols.scan]) and, for C#, the namespaces every file has without a using
 * ([implicitNamespaces]: `global using` and the SDK's implicit usings).
 */
class ProjectImports(val symbols: List<ImportSymbol>, val implicitNamespaces: Set<String> = emptySet()) {
    private val byName: Map<String, List<ImportSymbol>> = symbols.groupBy { it.name }

    /**
     * What imports [key] into the file at [fromPath] of [language]: the project's own names
     * first (a header as a path from the file's folder), then the standard library's.
     */
    fun targets(language: ImportLanguage, key: String, fromPath: String): List<String> {
        val own = byName[key].orEmpty().mapNotNull { symbol ->
            when {
                language == ImportLanguage.C || language == ImportLanguage.Cpp ->
                    if (symbol.language == ImportLanguage.C || symbol.language == ImportLanguage.Cpp) {
                        if (symbol.target == fromPath) null else "\"${relativePath(fromPath, symbol.target)}\""
                    } else null
                symbol.language == language -> symbol.target
                else -> null
            }
        }
        return (own + StandardImports.targets(language, key)).distinct()
    }

    /**
     * The plain names [language] can import, the project's and the standard library's, for
     * completion; where an [attribute] of C# stands, the attributes.
     */
    fun names(language: ImportLanguage, attribute: Boolean = false): Set<String> {
        val out = HashSet<String>()
        for (s in symbols) {
            if (s.language != language && !(language == ImportLanguage.Cpp && s.language == ImportLanguage.C)) continue
            if (!attribute) out += s.name else if (s.name.endsWith("Attribute") && s.name.length > 9) out += s.name.removeSuffix("Attribute")
        }
        out += StandardImports.names(language, attribute)
        return out
    }

    /** Whether every name of the Kotlin or Java package [name] is known here: one of the project's, or a listed one of the libraries. */
    fun knowsPackage(name: String): Boolean = name in packages || StandardImports.knowsPackage(name)

    private val packages: Set<String> =
        symbols.mapNotNullTo(HashSet()) { if (it.language == ImportLanguage.Kotlin || it.language == ImportLanguage.Java) it.target.substringBeforeLast('.', "") else null }

    companion object {
        /** Nothing of a project: the standard library alone. */
        val None = ProjectImports(emptyList())

        // [to] as seen from the folder of [from], with `..` where it is above it.
        internal fun relativePath(from: String, to: String): String {
            val a = from.replace('\\', '/').split('/').dropLast(1)
            val b = to.replace('\\', '/').split('/')
            var common = 0
            while (common < a.size && common < b.size - 1 && a[common] == b[common]) common++
            return (List(a.size - common) { ".." } + b.drop(common)).joinToString("/")
        }
    }
}

/** Reads the names a file offers to other files, for [ProjectImports]. */
object ImportSymbols {
    /** The names the file at [path] declares for others: Kotlin's top-level ones, Java's public types, C#'s types, a header's types, functions and macros. */
    fun scan(path: String, rope: Rope): List<ImportSymbol> {
        val language = ImportLanguage.of(path.substringAfterLast('/'), rope.toString()) ?: return emptyList()
        return when (language) {
            ImportLanguage.Kotlin -> kotlin(rope)
            ImportLanguage.Java -> java(rope)
            ImportLanguage.CSharp -> csharp(rope)
            ImportLanguage.C, ImportLanguage.Cpp -> if (isHeader(path)) header(path, rope, language) else emptyList()
        }
    }

    /** A name declared at the top of a Kotlin or Java file; one that [isExtension] is used after a dot, one that [isInternal] in its module alone. */
    internal class TopName(val name: String, val isExtension: Boolean = false, val isInternal: Boolean = false)

    /**
     * What the Kotlin or Java file at [path] declares at its top and its package can see: unlike
     * [scan] with the extensions and without asking for a package, and with the class that
     * Java sees a Kotlin file's functions in.
     */
    internal fun declaredAtTop(path: String, rope: Rope): List<TopName> {
        if (path.endsWith(".java")) return java(rope).map { TopName(it.name) }
        val code = Imports.blank(rope, KotlinTokenizer) { it == TokenKind.Comment || it == TokenKind.String || it == TokenKind.Template }
        val out = ArrayList<TopName>()
        forTopLevelLines(code) { line ->
            val m = KOTLIN_DECLARATION.find(line) ?: return@forTopLevelLines
            val modifiers = m.groupValues[1].split(Regex("\\s+"))
            if ("private" !in modifiers) out += TopName(m.groupValues[4], m.groupValues[3].isNotEmpty(), "internal" in modifiers)
        }
        if (path.endsWith(".kt")) out += TopName(PathText.name(path).removeSuffix(".kt").replaceFirstChar { it.uppercaseChar() } + "Kt")
        return out
    }

    /** The namespaces of the `global using` lines of a C# file. */
    fun globalUsings(rope: Rope): Set<String> =
        GLOBAL_USING.findAll(Imports.blank(rope, CSharpTokenizer) { it == TokenKind.Comment }).map { it.groupValues[1] }.toSet()

    /**
     * The namespaces a C# project file gives every file when it turns `ImplicitUsings` on,
     * as the .NET SDK does for a console or library project and for a web project.
     */
    fun implicitUsings(csproj: String): Set<String> {
        if (!IMPLICIT_ON.containsMatchIn(csproj)) return emptySet()
        val out = HashSet(listOf("System", "System.IO", "System.Collections.Generic", "System.Linq", "System.Net.Http", "System.Threading", "System.Threading.Tasks"))
        if (csproj.contains("Microsoft.NET.Sdk.Web")) {
            out += listOf(
                "System.Net.Http.Json", "Microsoft.AspNetCore.Builder", "Microsoft.AspNetCore.Hosting", "Microsoft.AspNetCore.Http",
                "Microsoft.AspNetCore.Routing", "Microsoft.Extensions.Configuration", "Microsoft.Extensions.DependencyInjection",
                "Microsoft.Extensions.Hosting", "Microsoft.Extensions.Logging",
            )
        }
        for (m in USING_ITEM.findAll(csproj)) out += m.groupValues[1]
        return out
    }

    /** Whether [path] is a C or C++ header. */
    fun isHeader(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in HEADER_EXTENSIONS

    // Kotlin: what is declared at the top of the file, not private and not an extension.
    private fun kotlin(rope: Rope): List<ImportSymbol> {
        val pkg = Imports.ownerOf(rope, ImportLanguage.Kotlin) ?: return emptyList()
        val code = Imports.blank(rope, KotlinTokenizer) { it == TokenKind.Comment || it == TokenKind.String || it == TokenKind.Template }
        val out = ArrayList<ImportSymbol>()
        forTopLevelLines(code) { line ->
            val m = KOTLIN_DECLARATION.find(line) ?: return@forTopLevelLines
            if ("private" in m.groupValues[1].split(Regex("\\s+")) || m.groupValues[3].isNotEmpty()) return@forTopLevelLines
            out += ImportSymbol(m.groupValues[4], "$pkg.${m.groupValues[4]}", ImportLanguage.Kotlin)
        }
        return out
    }

    // Java: the types at the top of the file. One without `public` is seen in its own package
    // alone, but there it says that the name needs no import; the same goes for a file without a package.
    private fun java(rope: Rope): List<ImportSymbol> {
        val pkg = Imports.ownerOf(rope, ImportLanguage.Java)
        val code = Imports.blank(rope, JavaTokenizer) { it == TokenKind.Comment || it == TokenKind.String || it == TokenKind.Template }
        val out = ArrayList<ImportSymbol>()
        forTopLevelLines(code) { line ->
            JAVA_TYPE.find(line)?.let { out += ImportSymbol(it.groupValues[1], if (pkg == null) it.groupValues[1] else "$pkg.${it.groupValues[1]}", ImportLanguage.Java) }
        }
        return out
    }

    // C#: the types of the file, in its namespace.
    private fun csharp(rope: Rope): List<ImportSymbol> {
        val namespace = Imports.ownerOf(rope, ImportLanguage.CSharp) ?: return emptyList()
        val code = Imports.blank(rope, CSharpTokenizer) { it == TokenKind.Comment || it == TokenKind.String || it == TokenKind.Template }
        return CSHARP_TYPE.findAll(code).map { ImportSymbol(it.groupValues[2], namespace, ImportLanguage.CSharp) }.distinct().toList()
    }

    // A header: its types, typedefs, functions and macros at the top level, the include
    // guard's macro left out.
    private fun header(path: String, rope: Rope, language: ImportLanguage): List<ImportSymbol> {
        val code = Imports.blank(rope, CTokenizer) { it == TokenKind.Comment || it == TokenKind.String }
        val out = LinkedHashSet<String>()
        for (m in C_TYPE.findAll(code)) out += m.groupValues[2]
        for (m in C_TYPEDEF.findAll(code)) out += m.groupValues[1]
        forTopLevelLines(code) { line ->
            if (line.trimStart().startsWith("#")) return@forTopLevelLines
            C_FUNCTION.find(line)?.let { out += it.groupValues[1] }
        }
        val guards = GUARD.findAll(code).map { it.groupValues[1] }.toSet()
        for (m in C_DEFINE.findAll(code)) if (m.groupValues[1] !in guards) out += m.groupValues[1]
        out.removeAll(CTokenizer.keywords)
        return out.map { ImportSymbol(it, path, language) }
    }

    // Calls [each] with every line that starts outside any braces and parentheses, blank ones left
    // out, as comments are by now: a class may have its properties in lines of their own there.
    private fun forTopLevelLines(code: String, each: (String) -> Unit) {
        var depth = 0
        var lineStart = 0
        var startDepth = 0
        var isBlank = true
        for (i in 0..code.length) {
            if (i == code.length || code[i] == '\n') {
                if (startDepth == 0 && !isBlank) each(code.substring(lineStart, i))
                lineStart = i + 1
                isBlank = true
                startDepth = depth
                continue
            }
            if (isBlank && !code[i].isWhitespace()) isBlank = false
            when (code[i]) {
                '{', '(' -> depth++
                '}', ')' -> depth = maxOf(0, depth - 1)
            }
        }
    }

    private val HEADER_EXTENSIONS = setOf("h", "hpp", "hh", "hxx", "h++", "inl")
    private val KOTLIN_DECLARATION = Regex(
        """^\s*((?:(?:public|internal|private|protected|data|sealed|abstract|open|enum|annotation|value|inline|expect|actual|const|suspend|operator|infix|tailrec|external)\s+){0,16})(fun\s+interface|class|interface|object|typealias|fun|val|var)\s+(?:<[^>]*>\s*)?((?:[\w.]+(?:<[^>]*>)?\??)\.)?([A-Za-z_]\w*)""",
    )
    private val JAVA_TYPE = Regex("""(?:^|\s|@)(?:class|interface|enum|record)\s+([A-Za-z_$][\w$]*)""")
    private val CSHARP_TYPE = Regex("""\b(record\s+struct|record\s+class|class|interface|struct|record|enum|delegate\s+[\w<>\[\],.?]+)\s+([A-Za-z_]\w*)""")
    private val GLOBAL_USING = Regex("""\bglobal\s+using\s+(?!static\b)([\w.]+)\s*;""")
    private val IMPLICIT_ON = Regex("""<ImplicitUsings>\s*(enable|true)\s*</ImplicitUsings>""", RegexOption.IGNORE_CASE)
    private val USING_ITEM = Regex("""<Using\s+Include="([\w.]+)"\s*/>""")
    private val C_TYPE = Regex("""\b(class|struct|enum(?:\s+class)?|union)\s+([A-Za-z_]\w*)\s*(?:[:{;]|final)""")
    private val C_TYPEDEF = Regex("""\btypedef\b[^;{]*(?:\{[^}]*\}\s*)?([A-Za-z_]\w*)\s*;""")
    private val C_FUNCTION = Regex("""^[\w:<>,*&\s]*?[\w>*&]\s+[*&]*([A-Za-z_]\w*)\s*\([^;{]*\)\s*(?:const\s*)?;""")
    // Blanks and tabs before the sign, not any space: that takes the empty lines too, all that
    // follow, from the start of each of them (18 seconds for a header of 40,000 empty lines).
    private val C_DEFINE = Regex("""^[ \t]*#[ \t]*define[ \t]+([A-Za-z_]\w*)""", RegexOption.MULTILINE)
    private val GUARD = Regex("""^[ \t]*#[ \t]*ifndef[ \t]+([A-Za-z_]\w*)""", RegexOption.MULTILINE)
}
