package dev.kpui.editor.model

/** What an arrow beside a line starts: a program, all tests of a class, or one test. */
enum class RunKind { Program, TestClass, Test }

/**
 * Something in a file that can be started: at [line] (from 0) begins the program, the class of
 * tests or the test called [name]. A class inside another one, and the test in it, name the
 * [classes] around, the outermost first; [inPackage] is the file's package or namespace.
 */
data class RunPlace(
    val line: Int,
    val kind: RunKind,
    val name: String,
    val classes: List<String> = emptyList(),
    val inPackage: String = "",
)

/**
 * Finds what a file has to run: a `main` function, tests, or a script as a whole. It reads
 * single lines and the few above them, not a syntax tree, so that the editor can ask for every
 * line it draws; code of an unusual shape costs an arrow, no more.
 */
object RunPlaces {
    private val WHOLE = setOf("py", "js", "mjs", "cjs", "ts", "mts", "cts")

    private enum class Language { Kotlin, Java, CSharp, C, Python, Shell }

    private fun languageOf(name: String): Language? = when (name.substringAfterLast('.', "").lowercase()) {
        "kt" -> Language.Kotlin
        "java" -> Language.Java
        "cs" -> Language.CSharp
        "c", "cpp", "cc", "cxx" -> Language.C
        "py" -> Language.Python
        "sh", "bash", "zsh", "fish" -> Language.Shell
        else -> null
    }

    // The words before a declaration are counted, here and below: a pattern goes one call deeper
    // with every repeat of a group, and a line of some thousand of them ends the stack.
    private val kotlinMain = Regex("""^(?:@[\w.]+(?:\([^)]*\))?\s+|suspend\s+|public\s+|internal\s+){0,16}fun main\s*\(""")
    private val javaMain = Regex("""^\s*(?:(?:public|static|final)\s+){0,16}void\s+main\s*\(""")
    private val csharpMain = Regex("""^\s*(?:(?:public|private|internal|protected|async|unsafe)\s+){0,16}static\s+(?:async\s+)?(?:void|int|Task(?:<int>)?)\s+Main\s*\(""")
    private val cMain = Regex("""^(?:extern\s+"C"\s+)?(?:int|void|auto|signed)\s+main\s*\(""")
    private val pythonMain = Regex("""^if\s+__name__\s*==\s*["']__main__["']\s*:""")

    // The types end within the line's start: without a limit each `fun <` of a line reads to its end.
    private val kotlinFunction = Regex("""\bfun\s+(?:<[^>]{0,400}>\s*)?(`[^`]+`|\w+)\s*\(""")
    private val javaMethod = Regex("""\bvoid\s+(\w+)\s*\(""")
    private val csharpMethod = Regex("""^\s*(?:(?:public|private|internal|protected|async|virtual|override|static|sealed|new)\s+){0,16}[\w.<>\[\]?]+\s+(\w+)\s*\(""")
    private val classLike = Regex("""^\s*(?:@[\w.]+(?:\([^)]*\))?\s+|(?:public|private|internal|protected|open|abstract|sealed|final|static|partial|inner|data|record|suspend)\s+){0,16}(?:class|object|record|struct|interface|enum)\s+(\w+)""")

    private val jvmTest = Regex("""@(?:[\w]+\.){0,16}(?:Test|ParameterizedTest|RepeatedTest|TestFactory)\b""")
    private val csharpTests = listOf("Fact", "Theory", "Test", "TestCase", "TestCaseSource", "TestMethod", "DataTestMethod")

    private val packageLine = Regex("""^\s*(?:package|namespace)\s+([\w.`]+)""")

    /** What [line] of [rope], the text of a file called [name], starts, or `null`; [lines] has its tokens. */
    fun at(name: String, rope: Rope, lines: Highlighter, line: Int): RunPlace? {
        val language = languageOf(name) ?: return null
        val text = rope.line(line)
        // Cheap first: most lines are none of these, and the editor asks for each it draws.
        val found = when (language) {
            Language.Shell -> if (line == 0) return if (rope.length == 0) null else RunPlace(0, RunKind.Program, name) else null
            Language.Python -> return if (text.startsWith("if") && pythonMain.containsMatchIn(text)) RunPlace(line, RunKind.Program, name) else null
            Language.Kotlin -> kotlinMain.takeIf { "main" in text }
            Language.Java -> javaMain.takeIf { "main" in text }
            Language.CSharp -> csharpMain.takeIf { "Main" in text }
            Language.C -> cMain.takeIf { "main" in text }
        }?.find(text)
        if (found != null) {
            if (!isCode(lines, line, text, found.range.last)) return null
            val classes = if (language == Language.Java || language == Language.CSharp) classesAround(rope, line, language) else emptyList()
            return RunPlace(line, RunKind.Program, name, classes, packageOf(rope))
        }
        return when (language) {
            Language.C -> null
            Language.CSharp -> statementsAt(name, rope, lines, line) ?: testAt(rope, lines, line, text, language)
            else -> testAt(rope, lines, line, text, language)
        }
    }

    /**
     * What to start in the file with the caret in [line]: the test it is in, else the class of
     * tests, else the file's program.
     */
    fun around(name: String, rope: Rope, lines: Highlighter, line: Int): RunPlace? {
        val last = line.coerceIn(0, rope.lineCount - 1)
        // The caret may be on an attribute, above the line that has the arrow.
        for (below in last..minOf(last + HEADER_LINES, rope.lineCount - 1)) {
            at(name, rope, lines, below)?.takeIf { below == last || it.kind != RunKind.Program }?.let { return it }
            val text = rope.line(below).trimStart()
            if (!text.startsWith("@") && !text.startsWith("[")) break
        }
        var limit = Int.MAX_VALUE
        for (above in last downTo 0) {
            val text = rope.line(above)
            if (text.isBlank()) continue
            val indent = indentOf(text)
            if (indent >= limit && above != last) continue
            // A closing brace belongs to a block before, whose lines are deeper.
            if (above == last || !text.trimStart().startsWith("}")) {
                if (above != last) at(name, rope, lines, above)?.takeIf { it.kind != RunKind.Program }?.let { return it }
                // The line that opened the block which ends here is as far in as its end.
                limit = if (above == last && text.trimStart().startsWith("}")) indent + 1 else indent
            }
        }
        for (each in 0 until rope.lineCount) at(name, rope, lines, each)?.takeIf { it.kind == RunKind.Program }?.let { return it }
        // Without a `main` a script still runs, from its first line on.
        return if (name.substringAfterLast('.', "").lowercase() in WHOLE) RunPlace(0, RunKind.Program, name) else null
    }

    private fun testAt(rope: Rope, lines: Highlighter, line: Int, text: String, language: Language): RunPlace? {
        val method = when (language) {
            Language.Kotlin -> kotlinFunction.takeIf { "fun " in text }
            Language.Java -> javaMethod.takeIf { "void " in text }
            else -> csharpMethod.takeIf { '(' in text }
        }?.find(text)
        if (method != null && isTest(rope, line, language) && isCode(lines, line, text, method.groups[1]!!.range.first)) {
            return RunPlace(line, RunKind.Test, method.groupValues[1].trim('`'), classesAround(rope, line, language), packageOf(rope))
        }
        if ("class " !in text && "object " !in text && "record " !in text) return null
        val declared = classLike.find(text) ?: return null
        if (!isCode(lines, line, text, declared.groups[1]!!.range.first) || !hasTests(rope, line, language)) return null
        return RunPlace(line, RunKind.TestClass, declared.groupValues[1], classesAround(rope, line, language), packageOf(rope))
    }

    // Whether the character at [column] is code, and not part of a comment or a string.
    private fun isCode(lines: Highlighter, line: Int, text: String, column: Int): Boolean {
        val tokens = Tokens()
        lines.tokens(line, tokens)
        for (i in 0 until tokens.count) if (column in tokens.start(i) until tokens.end(i)) {
            return when (tokens.kind(i)) {
                TokenKind.Comment, TokenKind.String -> text.getOrNull(column) == '`'
                else -> true
            }
        }
        return true
    }

    private fun marks(text: String, language: Language): Boolean =
        if (language == Language.CSharp) hasTestAttribute(text) else '@' in text && jvmTest.containsMatchIn(text)

    // Whether a list of attributes in [text] has one of a test: `[Fact]`, `[Trait("a", "b"), Theory]`.
    // By hand, as a pattern tries every bracket that could end an attribute's arguments with every
    // other one: a line of some thousand attributes held the editor up for minutes.
    private fun hasTestAttribute(text: String): Boolean {
        var open = text.indexOf('[')
        while (open >= 0) {
            if (hasTestIn(text, open)) return true
            open = text.indexOf('[', open + 1)
        }
        return false
    }

    // The same for the list that opens at [open]. An attribute is its name, arguments perhaps and
    // a comma; where the arguments end the text does not say (a `)` may be in a string), so every
    // `),` behind the first `(` may be followed by the next attribute.
    private fun hasTestIn(text: String, open: Int): Boolean {
        val until = minOf(text.length, open + ATTRIBUTES)
        var next = afterSpace(text, open + 1)
        var arguments = -1
        var closed = -1
        var comma = false
        var i = open + 1
        while (i < until) {
            val c = text[i]
            if (c == ']') return false
            val space = isSpace(c)
            if (i == next || comma && !space && arguments in 0 until closed) {
                if (isTestName(text, i)) return true
                var end = i
                while (end < text.length && (isWord(text[end]) || text[end] == '.')) end++
                if (end > i) {
                    if (arguments < 0 && end < text.length && text[end] == '(') arguments = end
                    val behind = afterSpace(text, end)
                    if (behind < text.length && text[behind] == ',') next = afterSpace(text, behind + 1)
                }
            }
            when {
                c == ')' -> { closed = i; comma = false }
                space -> {}
                c == ',' && closed >= 0 && !comma -> comma = true
                else -> { closed = -1; comma = false }
            }
            // Nothing that could be followed by an attribute is left.
            if (arguments < 0 && next <= i) return false
            i++
        }
        return false
    }

    private fun isTestName(text: String, at: Int): Boolean {
        for (name in csharpTests) {
            if (!text.startsWith(name, at)) continue
            val end = at + name.length
            if (text.startsWith("Attribute", end) && endsName(text, end + 9) || endsName(text, end)) return true
        }
        return false
    }

    private fun endsName(text: String, at: Int): Boolean {
        val end = afterSpace(text, at)
        return end < text.length && (text[end] == ']' || text[end] == '(' || text[end] == ',')
    }

    private fun afterSpace(text: String, from: Int): Int {
        var at = from
        while (at < text.length && isSpace(text[at])) at++
        return at
    }

    // As a pattern's `\s` and `\w` have them.
    private fun isSpace(c: Char): Boolean = c == ' ' || c in '\t'..'\r'

    private fun isWord(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'

    // A test has its annotation on its line or above it, among others and comments.
    private fun isTest(rope: Rope, line: Int, language: Language): Boolean {
        val head = rope.line(line)
        val declaration = head.indexOf(if (language == Language.Kotlin) "fun " else "(")
        if (marks(if (declaration >= 0) head.substring(0, declaration + 1) else head, language)) return true
        for (above in line - 1 downTo maxOf(0, line - HEADER_LINES)) {
            val text = rope.line(above).trim()
            val header = text.startsWith("@") || text.startsWith("[") || text.startsWith("//") || text.startsWith("*") || text.startsWith("/*")
            if (!header) return false
            if (!text.startsWith("/") && !text.startsWith("*") && marks(text, language)) return true
        }
        return false
    }

    // Whether the class declared at [line] has a test: a line with its annotation, further in than the class.
    private fun hasTests(rope: Rope, line: Int, language: Language): Boolean {
        val indent = indentOf(rope.line(line))
        var inside = false
        for (below in line + 1 until minOf(rope.lineCount, line + CLASS_LINES)) {
            val text = rope.line(below)
            if (text.isBlank()) continue
            if (indentOf(text) <= indent) {
                // The brace on a line of its own, and what goes on with the header.
                val start = text.trimStart().first()
                if (start == ')' || !inside && start in "{:,w") continue
                return false
            }
            inside = true
            val trimmed = text.trimStart()
            if ((trimmed.startsWith("@") || trimmed.startsWith("[")) && marks(trimmed, language)) return true
        }
        return false
    }

    // The classes that [line] is in, by their indentation, the outermost first.
    private fun classesAround(rope: Rope, line: Int, language: Language): List<String> {
        val out = ArrayList<String>()
        var indent = indentOf(rope.line(line))
        if (language == Language.Kotlin && indent == 0) return out
        for (above in line - 1 downTo 0) {
            if (indent == 0) break
            val text = rope.line(above)
            if (text.isBlank()) continue
            val here = indentOf(text)
            if (here >= indent) continue
            val trimmed = text.trimStart()
            // The rest of a header, whose first line comes further up, or the end of a block before.
            if (trimmed[0] in "}#{:)") continue
            classLike.find(text)?.let { out.add(0, it.groupValues[1]) }
            indent = here
        }
        return out
    }

    /** The package or namespace that a file with the text [rope] says it is in, or an empty text. */
    internal fun packageOf(rope: Rope): String {
        for (line in 0 until minOf(rope.lineCount, PACKAGE_LINES)) {
            packageLine.find(rope.line(line))?.let { return it.groupValues[1].replace("`", "") }
        }
        return ""
    }

    // C#'s program without a Main: statements at the top of Program.cs, the first of them.
    private fun statementsAt(name: String, rope: Rope, lines: Highlighter, line: Int): RunPlace? {
        if (name != "Program.cs" || line > PACKAGE_LINES) return null
        for (each in 0..line) {
            val text = rope.line(each)
            val trimmed = text.trim()
            val none = trimmed.isEmpty() || trimmed.startsWith("//") || trimmed.startsWith("#") || trimmed.startsWith("[") ||
                trimmed.startsWith("using ") && '=' !in trimmed && '(' !in trimmed || trimmed.startsWith("global using ") ||
                !isCode(lines, each, text, text.length - text.trimStart().length)
            if (none) continue
            if (each < line || declaration.containsMatchIn(trimmed)) return null
            return RunPlace(line, RunKind.Program, name)
        }
        return null
    }

    private val declaration = Regex("""^(?:(?:public|internal|static|sealed|abstract|partial|file|readonly)\s+){0,16}(?:namespace|class|record|struct|interface|enum|delegate)\b""")

    private fun indentOf(text: String): Int {
        var column = 0
        for (c in text) when (c) {
            ' ' -> column++
            '\t' -> column += 4
            else -> return column
        }
        return column
    }

    private const val HEADER_LINES = 12
    private const val ATTRIBUTES = 4000
    private const val CLASS_LINES = 3000
    private const val PACKAGE_LINES = 200
}
