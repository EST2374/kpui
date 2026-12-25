package dev.kpui.editor.model

/** A file of the project as it is read for [MovedCode]: where it is, and its text. */
class CodeFile(val path: String, val rope: Rope)

/**
 * What a move or a new name of a file or folder means for the code of the project, as IntelliJ
 * works it out: the package that a Kotlin or Java file says it is in follows its folder, and
 * with it the imports and the full names in every other file; the `#include`s of C and C++
 * follow the file they name. Made by [of] from the project as it was; [changes] then says what
 * is to change in one file.
 *
 * Names are looked at, not types, so where a name is declared twice both are imported rather
 * than one guessed. Text in quotes stays as it is: nobody can tell a class there from a word.
 */
class MovedCode private constructor(
    // The files that moved, by their path before.
    private val moved: Map<String, String>,
    // The package of each Kotlin and Java file before and after, by its path before.
    private val packages: Map<String, Places>,
    // What the packages declared that something left or came to, and which packages that is in now.
    private val declared: Map<String, Map<String, Declared>>,
    // Every C and C++ file, by its path before.
    private val includes: Set<String>,
) {
    private class Places(val before: String, val after: String)

    private class Declared(val name: String) {
        // More than one where several files declare the name.
        val packages = LinkedHashSet<String>()
        var isExtension = false

        // The modules it is declared in where nothing but `internal` ones have the name, else null.
        var modules: HashSet<String>? = HashSet()

        fun seenFrom(path: String): Boolean = modules?.contains(moduleOf(path)) ?: true
    }

    // The packages from which something went.
    private val left: Set<String> = declared.filter { (name, names) -> names.values.any { d -> d.packages.any { it != name } } }.keys

    /** Whether no file has to change. */
    val isEmpty: Boolean get() = packages.values.all { it.before == it.after } && moved.keys.none { it in includes }

    /** What changes in the file that was at [path] before and holds [rope]: apart from each other and in the order of the text. */
    fun changes(path: String, rope: Rope): List<TextChange> {
        val language = ImportLanguage.of(PathText.name(path), rope.toString()) ?: return emptyList()
        return when (language) {
            ImportLanguage.Kotlin, ImportLanguage.Java -> jvm(path, rope, language)
            ImportLanguage.C, ImportLanguage.Cpp -> included(path, rope, language)
            ImportLanguage.CSharp -> emptyList()
        }
    }

    // ---------------------------------------------------------------- Kotlin and Java

    private fun jvm(path: String, rope: Rope, language: ImportLanguage): List<TextChange> {
        val own = packages[path] ?: return emptyList()
        val text = rope.toString()
        // Most files of a project have nothing to do with it.
        if (own.before == own.after && own.before !in left && left.none { it.isEmpty() || it in text }) return emptyList()
        val imports = Imports.read(rope, language)
        val taken = ArrayList<TextChange>()
        val wanted = LinkedHashSet<String>()
        // An import is taken out and added again where it sorts now. Where none stays that the
        // others could be sorted among, each changes in its line.
        val inPlace = imports.all { movedTo(it.target.removePrefix("static "))?.let { (names, stays) -> names.size == 1 && !stays } == true }
        for (line in imports) {
            val static = line.target.startsWith("static ")
            val target = line.target.removePrefix("static ")
            val now = movedTo(target)
            val isOwn = line.alias == null && !static
            if (now != null) {
                val (names, stays) = now
                // What is in the file's own package now needs no import, unless it is a name inside another.
                val still = names.filter { !(isOwn && it.substringBeforeLast('.', "") == own.after && !target.endsWith(".*")) }
                if (line.alias != null || inPlace && still.isNotEmpty()) {
                    if (!stays && still.size == 1) taken += within(rope, line, target, still[0])
                } else {
                    if (!stays) taken += TextChange(line.start, line.end, "")
                    for (name in still) wanted += if (static) "static $name" else name
                }
            } else if (isOwn && own.before != own.after && target.substringBeforeLast('.', "") == own.after && (target.endsWith(".*") || target.substringAfterLast('.') in declared[own.after].orEmpty())) {
                taken += TextChange(line.start, line.end, "")
            }
        }
        // What the file saw without naming its package: all of its own, and of one it imports with a star.
        val open = listOf(own.before) + imports.mapNotNull { it.target.takeIf { t -> t.endsWith(".*") }?.removeSuffix(".*") }.filter { it in left }
        val used by lazy { Imports.uses(rope, language) }
        val named = imports.filter { it.alias == null }.mapTo(HashSet()) { it.target.substringAfterLast('.') }
        // A type at the top of the file is meant before any other of its name.
        val here by lazy { ImportSymbols.declaredAtTop(path, rope).mapNotNullTo(HashSet()) { d -> d.name.takeIf { it[0].isUpperCase() } } }
        for (seen in open.distinct()) {
            if (seen == own.before && own.before == own.after && seen !in left) continue
            for (d in declared[seen].orEmpty().values) {
                // Seen as before: in the file's own package, or through the star that stays.
                val away = d.packages.filter { it != own.after && (it != seen || seen == own.before) }
                if (away.isEmpty() || d.name in named || !used.has(d.name, member = d.isExtension) || d.name in here || !d.seenFrom(path)) continue
                for (now in away) if (now.isNotEmpty() || language == ImportLanguage.Kotlin) wanted += join(now, d.name)
            }
        }
        // A star that brings them already; with a second one an import of its own may say which is meant.
        val star = imports.mapNotNull { it.target.takeIf { t -> t.endsWith(".*") } }.singleOrNull()?.removeSuffix(".*")
        if (star != null && movedTo("$star.*") == null) wanted.removeAll { it.substringBeforeLast('.', "") == star }
        val head = header(rope, language, own, imports, taken, wanted)
        val body = fullNames(text, rope, language, head.end)
        return (listOfNotNull(head.takeIf { it.text != rope.substring(it.start, it.end) }) + body)
    }

    // Where the declaration that [target] names is now, and whether one of that name stayed
    // where it was; null for one that did not move. What is inside a class goes with it.
    private fun movedTo(target: String): Pair<List<String>, Boolean>? {
        val star = target.endsWith(".*")
        val parts = target.removeSuffix(".*").split('.')
        // A whole package that went to one other.
        if (star) {
            val name = target.removeSuffix(".*")
            val names = declared[name]
            if (names != null && name in left) {
                val now = names.values.flatMapTo(LinkedHashSet()) { it.packages }
                return if (now.size == 1 && now.first().isNotEmpty()) listOf(now.first() + ".*") to false else null
            }
        }
        for (i in parts.lastIndex downTo 0) {
            val name = parts.subList(0, i).joinToString(".")
            if (name !in left) continue
            val d = declared[name]?.get(parts[i]) ?: continue
            if (d.packages.all { it == name }) return null
            val rest = parts.subList(i, parts.size).joinToString(".") + if (star) ".*" else ""
            return d.packages.filter { it != name }.map { join(it, rest) } to (name in d.packages)
        }
        return null
    }

    // [line] with [now] in the place of [target], for one whose other words count: an alias.
    private fun within(rope: Rope, line: ImportLine, target: String, now: String): TextChange {
        val text = rope.substring(line.start, line.end)
        val at = text.indexOf(target)
        return if (at < 0) TextChange(line.end, line.end, "") else TextChange(line.start + at, line.start + at + target.length, now)
    }

    // The top of the file as one change: the package's line, the imports without those [taken] and with those [wanted].
    private fun header(rope: Rope, language: ImportLanguage, own: Places, imports: List<ImportLine>, taken: List<TextChange>, wanted: Set<String>): TextChange {
        val owner = Imports.ownerLine(rope, language)
        val edits = ArrayList(taken)
        if (own.before != own.after) {
            val br = Generate.lineBreakOf(rope)
            when {
                owner == null -> Imports.top(rope, language).let { edits += TextChange(it, it, Imports.packageLine(language, own.after) + br + br) }
                own.after.isEmpty() -> edits += TextChange(owner.first, blankAfter(rope, owner.last + 1), "")
                else -> {
                    val at = rope.substring(owner.first, owner.last + 1).indexOf(own.before)
                    if (at >= 0) edits += TextChange(owner.first + at, owner.first + at + own.before.length, own.after)
                }
            }
        }
        var end = maxOf(owner?.last?.plus(1) ?: 0, imports.lastOrNull()?.end ?: 0, Imports.top(rope, language))
        // Without an import left the blank line under them goes, too.
        if (imports.isNotEmpty() && wanted.isEmpty() && taken.count { it.text.isEmpty() && it.end > it.start } == imports.size) {
            end = blankAfter(rope, end)
            edits += TextChange(imports.last().end, end, "")
        }
        val rest = rope.length - end
        var now = rope
        for (edit in edits.sortedByDescending { it.start }) now = now.replace(edit.start, edit.end, edit.text)
        for (edit in Imports.add(now, language, wanted).sortedByDescending { it.start }) now = now.replace(edit.start, edit.end, edit.text)
        // Only what became another text, so that a caret in the lines around it stays.
        val before = rope.substring(0, end)
        val after = now.substring(0, now.length - rest)
        var from = 0
        while (from < before.length && from < after.length && before[from] == after[from]) from++
        var same = 0
        while (same < before.length - from && same < after.length - from && before[before.length - 1 - same] == after[after.length - 1 - same]) same++
        return TextChange(from, before.length - same, after.substring(from, after.length - same))
    }

    private fun blankAfter(rope: Rope, at: Int): Int {
        var end = at
        while (end < rope.length && (rope[end] == '\n' || rope[end] == '\r')) end++
        return end
    }

    // The names written with their package, in code and in comments ("[dev.kpui.Div]"), after the header.
    private fun fullNames(text: String, rope: Rope, language: ImportLanguage, from: Int): List<TextChange> {
        val packages = left.filter { it.isNotEmpty() && "$it." in text }
        if (packages.isEmpty()) return emptyList()
        val header = Imports.read(rope, language).lastOrNull()?.end ?: from
        val code = Imports.blank(rope, language.tokenizer) { it == TokenKind.String }
        val out = ArrayList<TextChange>()
        for (name in packages) {
            var at = code.indexOf("$name.", maxOf(from, header))
            while (at >= 0) {
                val end = at + name.length
                var stop = end + 1
                while (stop < code.length && isWord(code[stop])) stop++
                val now = declared[name]?.get(code.substring(end + 1, stop))?.packages?.singleOrNull()
                if (now != null && now != name && now.isNotEmpty() && (at == 0 || !isWord(code[at - 1]) && code[at - 1] != '.')) out += TextChange(at, end, now)
                at = code.indexOf("$name.", stop)
            }
        }
        return out.sortedBy { it.start }
    }

    // ---------------------------------------------------------------- C and C++

    private fun included(path: String, rope: Rope, language: ImportLanguage): List<TextChange> {
        val here = moved[path] ?: path
        val out = ArrayList<TextChange>()
        for (line in Imports.read(rope, language)) {
            val written = line.target.substring(1, line.target.length - 1)
            val quoted = line.target[0] == '"'
            val beside = PathText.normalize(PathText.child(PathText.parent(path) ?: continue, written)).takeIf { quoted && it in includes }
            // Not beside the file: from a folder that the compiler was told of, if only one file fits.
            val file = beside ?: includes.filter { it.endsWith("/$written") }.singleOrNull() ?: continue
            val now = moved[file] ?: file
            val target = if (beside != null) {
                if (PathText.normalize(PathText.child(PathText.parent(here) ?: continue, written)) == now) continue
                ProjectImports.relativePath(here, now)
            } else {
                val base = file.removeSuffix(written).trimEnd('/')
                val baseNow = moved.entries.firstOrNull { it.key == base }?.value ?: base
                if (now == PathText.child(baseNow, written)) continue
                if (PathText.isInside(now, baseNow)) now.substring(baseNow.length + 1) else continue
            }
            val at = rope.substring(line.start, line.end).indexOf(line.target)
            out += TextChange(line.start + at + 1, line.start + at + 1 + written.length, target)
        }
        return out
    }

    companion object {
        /** Whether a file named [name] can hold what a move changes. */
        fun reads(name: String): Boolean = when (ImportLanguage.of(name)) {
            null, ImportLanguage.CSharp -> false
            else -> true
        }

        /** What [moves], each from a path to another, mean for the [files] of the project, which are given as they were before them. */
        fun of(files: List<CodeFile>, moves: List<Pair<String, String>>): MovedCode {
            fun moveOf(path: String): Pair<String, String>? = moves.firstOrNull { (from, _) -> path == from || PathText.isInside(path, from) }
            fun after(path: String): String? = moveOf(path)?.let { (from, to) -> PathText.moved(path, from, to) }
            val jvm = files.filter { ImportLanguage.of(PathText.name(it.path)).let { l -> l == ImportLanguage.Kotlin || l == ImportLanguage.Java } }
            val c = files.filter { f -> ImportLanguage.of(PathText.name(f.path)).let { it == ImportLanguage.C || it == ImportLanguage.Cpp } }
            val before = jvm.associate { it.path to Imports.ownerOf(it.rope, languageOf(it.path)).orEmpty() }
            val stays = before.filterKeys { moveOf(it) == null }
            val packages = HashMap<String, Places>()
            for (file in jvm) {
                val was = before.getValue(file.path)
                val move = moveOf(file.path)
                val isScript = file.path.endsWith(".kts")
                packages[file.path] = Places(was, if (move == null || isScript) was else packageAt(file, was, after(file.path)!!, move.first, stays) ?: was)
            }
            // Only the packages that something leaves or comes to: what is in the others does not matter.
            val touched = packages.values.filter { it.before != it.after }.flatMapTo(HashSet()) { listOf(it.before, it.after) }
            val declared = HashMap<String, HashMap<String, Declared>>()
            for (file in jvm) {
                val places = packages.getValue(file.path)
                if (places.before !in touched) continue
                for (name in ImportSymbols.declaredAtTop(file.path, file.rope)) {
                    val d = declared.getOrPut(places.before) { HashMap() }.getOrPut(name.name) { Declared(name.name) }
                    d.packages += places.after
                    if (name.isExtension) d.isExtension = true
                    if (name.isInternal) d.modules?.add(moduleOf(file.path)) else d.modules = null
                }
            }
            val moved = files.mapNotNull { file -> after(file.path)?.let { file.path to it } }.toMap(HashMap())
            moved.putAll(moves)
            // The folders on the way as well: one that headers are named from can have moved itself.
            for (file in c) {
                var folder = PathText.parent(file.path)
                while (folder != null) {
                    moved[folder] = after(folder) ?: break
                    folder = PathText.parent(folder)
                }
            }
            return MovedCode(moved, packages, declared, c.mapTo(HashSet()) { it.path })
        }

        // The package that a file is in at [now], beside those that [stays] has; null where its folder does not say one, and it keeps its own.
        private fun packageAt(file: CodeFile, was: String, now: String, from: String, stays: Map<String, String>): String? {
            val old = partsOf(PathText.parent(file.path).orEmpty())
            val new = partsOf(PathText.parent(now).orEmpty())
            if (old == new) return was
            val names = if (was.isEmpty()) emptyList() else was.split('.')
            // As many folders as the package has names of: what is above them is where the sources start.
            var same = 0
            while (same < names.size && same < old.size && names[names.size - 1 - same] == old[old.size - 1 - same]) same++
            val root = old.dropLast(same)
            val lead = names.dropLast(same)
            // The sources moved as a whole: what is in them is where it was.
            val top = partsOf(from)
            if (root.size >= top.size && root.subList(0, top.size) == top && file.path != from) return was
            // What is there already knows best: not every project has a folder for each part.
            val folder = PathText.parent(now)
            val there = stays.entries.filter { (path, _) -> PathText.parent(path) == folder && !path.endsWith(".kts") }
            if (there.isNotEmpty()) return there.groupingBy { it.value }.eachCount().maxBy { it.value }.key
            val below = when {
                new.size >= root.size && new.subList(0, root.size) == root && names.isNotEmpty() -> new.drop(root.size)
                else -> {
                    val start = new.indexOfLast { it == "kotlin" || it == "java" }
                    if (start < 0) return null
                    new.drop(start + 1)
                }
            }
            val parts = lead + below
            val reserved = if (languageOf(file.path) == ImportLanguage.Java) JAVA_RESERVED else KOTLIN_RESERVED
            // "my-app" or "in" is a folder, but no part of a package.
            if (below.any { part -> part in reserved || !isWord(part[0]) || part[0].isDigit() || part.any { !isWord(it) } }) return null
            return parts.joinToString(".")
        }

        // What no part of a package can be called. "data" and "open" are only words of the
        // language where one of them can stand, so the tokenizers' lists would be too long.
        private val KOTLIN_RESERVED = setOf(
            "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null", "object",
            "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while",
        )
        private val JAVA_RESERVED = setOf(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue", "default", "do",
            "double", "else", "enum", "extends", "false", "final", "finally", "float", "for", "goto", "if", "implements", "import",
            "instanceof", "int", "interface", "long", "native", "new", "null", "package", "private", "protected", "public", "return",
            "short", "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "true", "try",
            "void", "volatile", "while",
        )

        private fun languageOf(path: String): ImportLanguage = ImportLanguage.of(PathText.name(path)) ?: ImportLanguage.Kotlin

        // What builds together, as far as folders say: what is beside `src`.
        private fun moduleOf(path: String): String = path.replace('\\', '/').substringBefore("/src/")

        private fun partsOf(path: String): List<String> = path.split('/', '\\').filter { it.isNotEmpty() }

        private fun join(owner: String, name: String): String = if (owner.isEmpty()) name else "$owner.$name"

        private fun isWord(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_'
    }
}
