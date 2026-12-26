package dev.kpui.editor.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * How a file is to be written, as the project's `.editorconfig` files say (editorconfig.org);
 * `null` is what they leave open.
 */
data class FileStyle(
    /** Whether levels are indented with tabs, or with spaces. */
    val usesTabs: Boolean? = null,
    /** How many columns one level is wide. */
    val indentSize: Int? = null,
    /** How many columns a tab is wide. */
    val tabSize: Int? = null,
    /** What ends a line, in a file that has no line break yet; others keep theirs. */
    val lineBreak: String? = null,
    /** Whether spaces and tabs at the ends of lines go when the file is saved. */
    val trimsLines: Boolean = false,
    /** Whether a saved file ends with a line break. */
    val endsWithLineBreak: Boolean = false,
) {
    /**
     * One level of indentation, a tab or its spaces: what is said here comes before what the
     * file's own lines tell ([found], see [Indentation.of]), and that before what is [usual] in
     * its language. `null` where nobody knows.
     */
    fun indentation(found: String?, usual: String?): String? {
        val own = found ?: usual
        return when {
            usesTabs == true -> "\t"
            // The width of a level alone does not turn a file of tabs into one of spaces.
            indentSize != null && (usesTabs == false || own != "\t") -> " ".repeat(indentSize)
            usesTabs == false && own == "\t" -> null
            else -> own
        }
    }

    /** Whether saving a file changes it at all. */
    val tidies: Boolean get() = trimsLines || endsWithLineBreak

    /** What saving changes in [rope]; the lines in [spared] keep their ends, as somebody is typing there. */
    fun tidy(rope: Rope, spared: Set<Int> = emptySet()): List<Edit> {
        val edits = ArrayList<Edit>()
        if (trimsLines) {
            for (line in 0 until rope.lineCount) {
                val start = rope.lineStart(line)
                val end = rope.lineEnd(line)
                var at = end
                while (at > start && rope[at - 1].let { it == ' ' || it == '\t' }) at--
                if (at < end && line !in spared) edits += Edit(at, end, "")
            }
        }
        // An empty file stays empty, and a last line of spaces is one that somebody begins.
        if (endsWithLineBreak && (rope.lineStart(rope.lineCount - 1) until rope.length).any { rope[it] != ' ' && rope[it] != '\t' }) {
            val br = if (rope.lineCount == 1 && lineBreak != null) lineBreak else Generate.lineBreakOf(rope)
            edits += Edit(rope.length, rope.length, br)
        }
        return edits
    }
}

/**
 * Reads `.editorconfig` files. Each says in sections, whose names are patterns of paths below its
 * folder, how files are written; those further up count too, until one says `root = true`, and
 * the nearer one comes first.
 */
class EditorConfig private constructor(private val isRoot: Boolean, private val sections: List<Section>) {
    private class Section(val pattern: PathPattern) {
        val values = HashMap<String, String>()
    }

    // Adds what is said of the file at [path], from this file's folder on, to [values].
    private fun addTo(values: MutableMap<String, String>, path: String) {
        for (section in sections) if (section.pattern.matches(path)) values += section.values
    }

    companion object {
        const val NAME = ".editorconfig"

        // Nobody has folders in each other as deep as this; a path that says so is none.
        private const val MOST_FOLDERS = 64

        /** What the `.editorconfig` files in the folders above the file at [path] say of it. */
        suspend fun styleOf(fs: ProjectFs, path: String): FileStyle {
            // Android's documents are addresses, whose folders cannot be told from them.
            if (!PathText.isAbsolute(path)) return FileStyle()
            val file = PathText.normalize(path)
            val folders = generateSequence(PathText.parent(file)) { PathText.parent(it) }.take(MOST_FOLDERS).toList()
            // All at once: through a network each one is a message there and back.
            val texts = coroutineScope { folders.map { async { readOrNull(fs, PathText.child(it, NAME)) } }.awaitAll() }
            val found = ArrayList<Pair<String, EditorConfig>>()
            for ((folder, text) in folders.zip(texts)) {
                val config = parse(text ?: continue)
                found += folder to config
                if (config.isRoot) break
            }
            val values = HashMap<String, String>()
            for ((folder, config) in found.asReversed()) config.addTo(values, file.substring(folder.trimEnd('/').length + 1))
            return styleOf(values)
        }

        private suspend fun readOrNull(fs: ProjectFs, path: String): String? = try {
            fs.read(path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (missing: Exception) {
            null
        }

        internal fun parse(text: String): EditorConfig {
            var isRoot = false
            val sections = ArrayList<Section>()
            for (raw in text.removePrefix("\uFEFF").lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line[0] == '#' || line[0] == ';') continue
                if (line[0] == '[') {
                    val end = line.lastIndexOf(']')
                    if (end < 0) continue
                    sections += Section(PathPattern.of(line.substring(1, end)))
                    continue
                }
                val equals = line.indexOf('=')
                if (equals < 0) continue
                val key = line.substring(0, equals).trim().lowercase()
                // Many write a comment behind the value, which older readers took for one.
                val value = line.substring(equals + 1).substringBefore(" #").substringBefore(" ;").trim().lowercase()
                // Taken from the list and not from a variable that is null before the first section: the
                // compiler of Kotlin/Native (2.4.20) lost what such a one holds in an optimized build, and
                // no file of a project with an .editorconfig could be opened there.
                val section = sections.lastOrNull()
                if (section != null) section.values[key] = value else if (key == "root") isRoot = value == "true"
            }
            return EditorConfig(isRoot, sections)
        }

        // What is `unset`, or no value that is known, is as if it was not there.
        private fun styleOf(values: Map<String, String>): FileStyle {
            fun columns(key: String) = values[key]?.toIntOrNull()?.takeIf { it in 1..16 }
            val usesTabs = when (values["indent_style"]) {
                "tab" -> true
                "space" -> false
                else -> null
            }
            val tab = columns("tab_width")
            val indent = if (values["indent_size"] == "tab") tab else columns("indent_size")
            return FileStyle(
                usesTabs = usesTabs,
                indentSize = indent,
                tabSize = tab ?: indent,
                lineBreak = when (values["end_of_line"]) {
                    "lf" -> "\n"
                    "crlf" -> "\r\n"
                    else -> null
                },
                trimsLines = values["trim_trailing_whitespace"] == "true",
                endsWithLineBreak = values["insert_final_newline"] == "true",
            )
        }
    }
}

/**
 * A pattern of paths as a section of an `.editorconfig` has it: `*` is any text without a `/`, `**`
 * any text, `?` one character, `[abc]` and `[!abc]` one of a set, `{a,b}` one of several texts and
 * `{1..9}` a number. One without a `/` is about names, in whatever folder.
 *
 * It keeps every place in the path it can be at, so that no pattern takes long, whoever wrote it.
 */
internal class PathPattern private constructor(private val parts: List<Part>) {
    fun matches(path: String): Boolean = follow(parts, path, BooleanArray(path.length + 1).also { it[0] = true })[path.length]

    private sealed interface Part {
        class One(val char: Char) : Part
        class AnyText(val crossesFolders: Boolean) : Part
        class OneOf(val chars: List<CharRange>, val isNot: Boolean) : Part
        class Either(val choices: List<List<Part>>) : Part
        class Number(val range: LongRange) : Part
    }

    // Where in [path] one can be after [parts], having been at the places [from].
    private fun follow(parts: List<Part>, path: String, from: BooleanArray): BooleanArray {
        var at = from
        for (part in parts) {
            val next = BooleanArray(at.size)
            when (part) {
                is Part.One -> for (i in path.indices) if (at[i] && path[i] == part.char) next[i + 1] = true
                is Part.OneOf -> for (i in path.indices) if (at[i] && path[i] != '/' && part.chars.any { path[i] in it } != part.isNot) next[i + 1] = true
                is Part.AnyText -> {
                    var going = false
                    for (i in at.indices) {
                        if (i > 0 && path[i - 1] == '/' && !part.crossesFolders) going = false
                        if (at[i]) going = true
                        next[i] = going
                    }
                }
                is Part.Either -> for (choice in part.choices) follow(choice, path, at).forEachIndexed { i, there -> if (there) next[i] = true }
                is Part.Number -> for (i in path.indices) if (at[i]) numbers(path, i, part.range, next)
            }
            at = next
        }
        return at
    }

    private fun numbers(path: String, start: Int, range: LongRange, next: BooleanArray) {
        var i = start
        if (path[i] == '-' || path[i] == '+') i++
        val digits = i
        while (i < path.length && path[i] in '0'..'9' && i - digits < MOST_DIGITS) {
            i++
            // `{1..9}` is not about a file called `07`.
            if (path[digits] == '0' && i - digits > 1) return
            if (path.substring(start, i).toLong() in range) next[i] = true
        }
    }

    companion object {
        // What a name of a section may have; a longer one is none.
        private const val LONGEST = 1024
        private const val MOST_DIGITS = 17

        fun of(text: String): PathPattern {
            if (text.length > LONGEST) return PathPattern(listOf(Part.OneOf(emptyList(), isNot = false)))
            val parts = Reader(text).read()
            // About names: in any folder.
            if ('/' !in text) return PathPattern(listOf(Part.Either(listOf(emptyList(), listOf(Part.AnyText(true), Part.One('/'))))) + parts)
            return PathPattern(if (text[0] == '/') parts.drop(1) else parts)
        }
    }

    private class Reader(private val text: String) {
        private var i = 0

        fun read(): List<Part> = sequence(end = text.length, isChoice = false)

        // Up to [end], or up to the `,` that ends a choice.
        private fun sequence(end: Int, isChoice: Boolean): List<Part> {
            val parts = ArrayList<Part>()
            while (i < end) {
                val c = text[i]
                when {
                    c == '\\' && i + 1 < end -> {
                        parts += Part.One(text[i + 1])
                        i += 2
                    }
                    c == ',' && isChoice -> return parts
                    c == '*' -> {
                        val crosses = i + 1 < end && text[i + 1] == '*'
                        parts += Part.AnyText(crosses)
                        i += if (crosses) 2 else 1
                    }
                    c == '?' -> {
                        parts += Part.OneOf(emptyList(), isNot = true)
                        i++
                    }
                    c == '[' -> parts += set(end)
                    c == '{' -> braces(end, parts)
                    else -> {
                        parts += Part.One(c)
                        i++
                    }
                }
            }
            return parts
        }

        // A set, or the bracket itself where none closes it or a folder ends in it.
        private fun set(end: Int): Part {
            var at = i + 1
            val isNot = at < end && text[at] == '!'
            if (isNot) at++
            val chars = ArrayList<CharRange>()
            val first = at
            while (at < end && (text[at] != ']' || at == first)) {
                if (text[at] == '/') break
                if (text[at] == '\\' && at + 1 < end) at++
                if (at + 2 < end && text[at + 1] == '-' && text[at + 2] != ']') {
                    chars += text[at]..text[at + 2]
                    at += 3
                } else {
                    chars += text[at]..text[at]
                    at++
                }
            }
            if (at >= end || text[at] != ']') {
                i++
                return Part.One('[')
            }
            i = at + 1
            return Part.OneOf(chars, isNot)
        }

        private fun braces(end: Int, parts: MutableList<Part>) {
            val close = closing(end)
            if (close < 0) {
                parts += Part.One('{')
                i++
                return
            }
            NUMBERS.matchEntire(text.substring(i + 1, close))?.let { found ->
                val (a, b) = found.destructured
                parts += Part.Number(minOf(a.toLong(), b.toLong())..maxOf(a.toLong(), b.toLong()))
                i = close + 1
                return
            }
            i++
            val choices = ArrayList<List<Part>>()
            choices += sequence(close, isChoice = true)
            while (i < close) {
                i++
                choices += sequence(close, isChoice = true)
            }
            i = close + 1
            // One alone is no choice: the braces are part of the name.
            if (choices.size > 1) {
                parts += Part.Either(choices)
            } else {
                parts += Part.One('{')
                parts += choices[0]
                parts += Part.One('}')
            }
        }

        // Where the brace at [i] is closed, or -1.
        private fun closing(end: Int): Int {
            var depth = 0
            var at = i
            while (at < end) {
                when (text[at]) {
                    '\\' -> at++
                    '{' -> depth++
                    '}' -> if (--depth == 0) return at
                }
                at++
            }
            return -1
        }

        private companion object {
            val NUMBERS = Regex("""([+-]?\d{1,17})\.\.([+-]?\d{1,17})""")
        }
    }
}
