package dev.kpui.editor.model

import dev.kpui.editor.model.language.DiffTokenizer
import dev.kpui.editor.model.language.Languages
import dev.kpui.editor.model.language.MakeTokenizer
import dev.kpui.editor.model.language.PhpTokenizer
import dev.kpui.editor.model.language.TexTokenizer

/**
 * Turns one line into tokens. What a line hands on to the next (inside a comment, a string) is
 * an int; 0 is the state of the first line.
 */
interface Tokenizer {
    /** Tokenizes [line], which starts in [state], into [out]; returns the state it ends in. */
    fun tokenize(line: CharSequence, state: Int, out: Tokens): Int

    /** The state in which [line] of the text starts whatever is above it, or -1 where the line above says so. */
    fun startOf(line: Int): Int = -1

    /** Whether a line hands nothing on to the next, so that each one starts in state 0 and the lines before it need not be read. */
    val readsLinesAlone: Boolean get() = false

    /** The language's keywords, which completion without a server proposes as well. */
    val keywords: Set<String> get() = emptySet()

    /** What starts a comment that runs to the end of the line (`//`), or `null` if the language has none. */
    val lineComment: String? get() = null

    /** What opens and closes a comment inside a line (`/*`, `*/`), or `null` if the language has none. */
    val blockComment: Pair<String, String>? get() = null

    /**
     * The language of a line that starts in [state]: another one in the script of a page or
     * between the fences of a Markdown text, whose comments are written as that language's.
     */
    fun languageAt(state: Int): Tokenizer = this

    /** Whether a line that starts in [state] starts inside a comment or a string, whose lines are left as they are when the code is indented. */
    fun isInside(state: Int): Boolean = state != 0

    /** Whether brackets alone decide how far a line is indented, so that [Reformat] may do it; not where indentation has a meaning of its own. */
    val isIndentedByBrackets: Boolean get() = true

    /** One level of indentation in a new file, where the language has a usual one; `null` leaves it to the settings. */
    val indentation: String? get() = null

    /** Whether the names of the open files are proposed while typing; prose and lists of values would have a list open at every word. */
    val completes: Boolean get() = true

    /** Whether a `-` belongs to a name, as in `font-size`; elsewhere it takes away. */
    val hasDashedNames: Boolean get() = false

    /** Whether lines that stand further in than the one above them are its block, which then folds ([Blocks]). */
    val isFoldedByIndentation: Boolean get() = false

    /** Whether headings part the text into sections, which fold. */
    val hasSections: Boolean get() = false

    /** How far down the heading [line] is, 1 for the highest, or 0 for a line that is none. */
    fun headingLevel(line: CharSequence): Int = 0

    /** Whether the language has elements between tags, `<p>` and `</p>`, which [Tags] reads. */
    val hasTags: Boolean get() = false

    /** What the elements of the tag [name] are called in every spelling, or `null` for one without an end, as a page's `<br>`. */
    fun elementOf(name: String): String? = name

    /** Whether a new line behind [before], a line up to the caret, belongs one level deeper, beyond what an opening bracket says already (Python's `:`). */
    fun opensBlock(before: CharSequence): Boolean = false

    /** Whether [after], the line from the caret on, ends the block that [opensBlock] began, as `</p>` does. */
    fun closesBlock(after: CharSequence): Boolean = false

    companion object {
        /** The tokenizer for a file named [name], by the end of its name or, for some, all of it; [PlainTokenizer] where the language is not known. */
        fun forFile(name: String): Tokenizer {
            // What the user described comes first, also for a language the editor has itself.
            Languages.own.named(name.lowercase())?.let { return it }
            when (ImportLanguage.of(name)) {
                ImportLanguage.C, ImportLanguage.Cpp -> return CTokenizer
                else -> Unit
            }
            val lower = name.lowercase()
            if (lower == "dockerfile" || lower == "containerfile" || lower.startsWith("dockerfile.")) return DockerTokenizer
            // `.env.local` and the like are settings whatever comes behind.
            if (lower == ".env" || lower.startsWith(".env.")) return ConfigTokenizer.Lines
            return when (lower.substringAfterLast('.')) {
                "kt", "kts" -> KotlinTokenizer
                "java" -> JavaTokenizer
                "cs", "csx" -> CSharpTokenizer
                "js", "mjs", "cjs", "jsx" -> ScriptTokenizer.JavaScript
                "ts", "mts", "cts" -> ScriptTokenizer.TypeScript
                "tsx" -> ScriptTokenizer.TypeScriptTags
                "py", "pyw", "pyi", "bzl", "star", "sconstruct" -> PythonTokenizer
                "rs" -> RustTokenizer
                "go" -> GoTokenizer
                "sh", "bash", "zsh", "ksh", "bashrc", "bash_profile", "zshrc", "zshenv", "zprofile", "profile", "pkgbuild", "gradlew" -> ShellTokenizer.Posix
                "fish" -> ShellTokenizer.Fish
                "sql" -> SqlTokenizer
                "json", "jsonc", "json5", "gltf", "ipynb", "webmanifest", "geojson", "lottie" -> JsonTokenizer
                "yml", "yaml" -> YamlTokenizer
                "toml" -> ConfigTokenizer.Toml
                "properties" -> ConfigTokenizer.Properties
                "ini" -> ConfigTokenizer.Ini
                "env", "conf", "cfg", "desktop", "service", "timer", "socket", "editorconfig", "gitconfig", "gitignore", "gitattributes", "gitmodules",
                "dockerignore", "npmrc",
                -> ConfigTokenizer.Lines
                "html", "htm", "xhtml", "vue", "svelte", "astro" -> MarkupTokenizer.Html
                "xml", "svg", "xsd", "xsl", "xslt", "xaml", "axaml", "plist", "csproj", "fsproj", "vbproj", "vcxproj", "props", "targets", "nuspec", "resx",
                "iml", "rss", "wsdl",
                -> MarkupTokenizer.Xml
                "css" -> StyleTokenizer.Css
                "scss", "less" -> StyleTokenizer.Scss
                "md", "markdown", "mdown", "mkd" -> MarkdownTokenizer
                "adoc", "asciidoc", "asc" -> AsciiDocTokenizer
                // A page with code in it; the rest is what a description is enough for.
                in Languages.Php.endings -> PhpTokenizer
                "makefile", "gnumakefile", "mk", "mak", "make" -> MakeTokenizer
                "diff", "patch", "rej" -> DiffTokenizer
                "tex", "sty", "cls", "ltx", "latex" -> TexTokenizer
                "csv" -> ValuesTokenizer.Comma
                "tsv", "tab" -> ValuesTokenizer.Tab
                else -> Languages.named(lower) ?: Languages.ending(lower.substringAfterLast('.')) ?: PlainTokenizer
            }
        }

        /**
         * As [forFile] by the name alone, and for a script without an ending by [firstLine]: what
         * runs it stands there, as in `#!/usr/bin/env python3`.
         */
        fun forFile(name: String, firstLine: CharSequence): Tokenizer {
            val known = forFile(name)
            // The first row says what parts the values of a file that only says it has some.
            if (known === ValuesTokenizer.Comma) return ValuesTokenizer.of(TableText.delimiterOf(name, firstLine))
            if (known !== PlainTokenizer || !firstLine.startsWith("#!")) return known
            val words = firstLine.substring(2).trim().split(' ', '\t').filter { it.isNotEmpty() }
            val first = words.firstOrNull()?.substringAfterLast('/') ?: return known
            // `env -S deno run` and `env A=1 ruby` name it further on.
            val program = if (first != "env") first else words.drop(1).firstOrNull { !it.startsWith("-") && '=' !in it }?.substringAfterLast('/') ?: return known
            val plain = program.trimEnd('.', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9')
            Languages.own.program(plain.lowercase())?.let { return it }
            return when (plain) {
                "sh", "bash", "zsh", "ksh", "dash", "ash" -> ShellTokenizer.Posix
                "fish" -> ShellTokenizer.Fish
                "python", "pypy" -> PythonTokenizer
                "node", "nodejs" -> ScriptTokenizer.JavaScript
                "deno", "bun", "ts-node", "tsx" -> ScriptTokenizer.TypeScript
                "kotlin", "kotlinc" -> KotlinTokenizer
                "make", "gmake" -> MakeTokenizer
                else -> Languages.program(plain.lowercase()) ?: known
            }
        }
    }
}

/** Text without a language: words and the spaces between them. */
object PlainTokenizer : Tokenizer {
    override fun tokenize(line: CharSequence, state: Int, out: Tokens): Int {
        out.clear()
        var i = 0
        while (i < line.length) {
            val start = i
            val space = line[i] == ' ' || line[i] == '\t'
            while (i < line.length && (line[i] == ' ' || line[i] == '\t') == space) i++
            out.add(start, i, if (space) TokenKind.Whitespace else TokenKind.Identifier)
        }
        return 0
    }

    override val readsLinesAlone: Boolean get() = true

    override val isIndentedByBrackets: Boolean get() = false

    override val completes: Boolean get() = false
}

/**
 * The tokens of any line of a [Rope], incrementally. A line's tokens depend only on its text
 * and the state the line starts in, so this keeps the start states of the lines it has seen,
 * from the first line on: asking for line 50 000 of a file opened a moment ago tokenizes the
 * lines before it once, after that each line costs only itself. An edit forgets the states
 * from the edited line on ([edited]); they are worked out again when a line after it is asked
 * for, so a change only costs the lines in view.
 */
class Highlighter(rope: Rope, private val tokenizer: Tokenizer) {
    /** The text whose lines are tokenized; setting it keeps nothing. */
    var rope: Rope = rope
        set(value) {
            field = value
            known = 1
        }

    // starts[i] is the state line i starts in, for i < known.
    private var starts = IntArray(1024)
    private var known = 1
    private val scratch = Tokens()

    /** The state line [line] starts in. */
    fun stateAt(line: Int): Int {
        require(line in 0 until rope.lineCount) { "Line $line outside 0..<${rope.lineCount}" }
        if (tokenizer.readsLinesAlone) return 0
        if (line == 0) return maxOf(0, tokenizer.startOf(0))
        while (known <= line) {
            val previous = known - 1
            val own = tokenizer.startOf(known)
            startNext(if (own >= 0) own else tokenizer.tokenize(rope.line(previous), if (previous == 0) stateAt(0) else starts[previous], scratch))
        }
        return starts[line]
    }

    private fun startNext(state: Int) {
        if (known == starts.size) starts = starts.copyOf(starts.size * 2)
        starts[known++] = state
    }

    /** Whether line [line] starts inside a comment or a string of the lines before it. */
    fun startsInside(line: Int): Boolean = tokenizer.isInside(stateAt(line))

    /** The language line [line] starts in, which is another one in a page's script. */
    fun languageAt(line: Int): Tokenizer = tokenizer.languageAt(stateAt(line))

    /** Tokenizes line [line] into [out] and returns its text. */
    fun tokens(line: Int, out: Tokens): String {
        val text = rope.line(line)
        val end = tokenizer.tokenize(text, stateAt(line), out)
        // Who reads line by line has each one tokenized once.
        if (known == line + 1 && known < rope.lineCount) startNext(tokenizer.startOf(known).let { if (it >= 0) it else end })
        return text
    }

    /** Tells that [newRope] replaced the text, which changed from line [fromLine] on. */
    fun edited(newRope: Rope, fromLine: Int) {
        val keep = minOf(known, fromLine + 1)
        rope = newRope
        known = maxOf(1, keep)
    }

    /** How many lines' start states are known; tests check that work stays incremental. */
    internal val knownLines: Int get() = known
}
