package dev.kpui.editor.model

/**
 * Every file of a project, for go-to-file (stage E2): listed once through [ProjectFs], folder by
 * folder, leaving out what a build or a tool writes ([leavesOut]). Paths are kept with the part
 * below the root, which is what is matched and shown.
 */
class FileIndex(private val fs: ProjectFs, val root: String) {
    /** A file of the project: its [path] for [ProjectFs], and the part of it below the root. */
    data class File(val path: String, val relative: String) {
        /** The last part of the path, what a search looks at first. */
        val name: String get() = relative.substringAfterLast('/')
    }

    /** The files found by the last [scan], in the order folders were listed. */
    var files: List<File> = emptyList()
        private set

    /** The folders that the last [scan] went through, without the root itself. */
    var folders: List<File> = emptyList()
        private set

    /** Lists the whole project again, at most [limit] files. */
    suspend fun scan(limit: Int = 50_000) {
        val out = ArrayList<File>()
        val below = ArrayList<File>()
        val pending = ArrayDeque<Pair<String, String>>()
        pending.addLast(root to "")
        while (pending.isNotEmpty() && out.size < limit) {
            val (folder, prefix) = pending.removeFirst()
            val entries = fs.list(folder)
            for (entry in entries) {
                val relative = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                if (entry.isDirectory) {
                    if (!leavesOut(entry.name, entries)) {
                        pending.addLast(entry.path to relative)
                        below.add(File(entry.path, relative))
                    }
                } else {
                    out.add(File(entry.path, relative))
                    if (out.size >= limit) break
                }
            }
        }
        files = out
        folders = below
    }

    companion object {
        /** Folders a search leaves out: version control, build output and tools' caches. */
        val skipped = setOf(".git", ".gradle", ".idea", ".kotlin", "build", "out", "node_modules", ".cxx", "bin", "obj", ".vs", ".venv", "venv", "__pycache__", ".tox", ".next")

        /**
         * Whether a search leaves out the folder [name], which lies [beside] these. Cargo and Maven
         * build into `target`, which elsewhere is a name like any other.
         */
        fun leavesOut(name: String, beside: List<FsEntry>): Boolean =
            name in skipped || name == "target" && beside.any { it.name == "Cargo.toml" || it.name == "pom.xml" }
    }
}

/**
 * A match of a search for a file: the file, how good the match is (higher is better), and
 * which characters of its relative path matched, to mark them.
 */
class FileMatch(val file: FileIndex.File, val score: Int, val positions: IntArray)

/**
 * Fuzzy matching of file paths, as an IDE's go-to-file has it: the letters of the query appear
 * in the path in order, ignoring case. Matches in the file's name count most, then letters at
 * the start of a word ("AT" finds `AppTest.kt`) and letters that follow each other; a `/` in
 * the query asks for folders ("main/app" finds `src/main/App.kt`).
 */
object FileSearch {
    /** The best [limit] matches of [query] among [files], best first; for an empty query, the first files by path. */
    fun find(query: String, files: List<FileIndex.File>, limit: Int = 50): List<FileMatch> {
        val wanted = query.filterNot { it.isWhitespace() }
        if (wanted.isEmpty()) return files.sortedBy { it.relative.lowercase() }.take(limit).map { FileMatch(it, 0, IntArray(0)) }
        val scored = ArrayList<FileMatch>()
        for (file in files) {
            val match = match(wanted, file) ?: continue
            scored.add(match)
        }
        // Equal scores: the shorter path first, then by path.
        scored.sortWith(compareByDescending<FileMatch> { it.score }.thenBy { it.file.relative.length }.thenBy { it.file.relative })
        return if (scored.size > limit) scored.subList(0, limit) else scored
    }

    /** How [query] matches [file], or `null` when it does not. */
    fun match(query: String, file: FileIndex.File): FileMatch? {
        val path = file.relative
        val nameStart = path.lastIndexOf('/') + 1
        // Without a folder in the query, try the name alone first: what people type is a name.
        if ('/' !in query) {
            // A shorter name is closer to what was typed: "app" means App.kt before applying.md.
            score(query, path, nameStart)?.let { (score, positions) -> return FileMatch(file, score + 1000 - (path.length - nameStart), positions) }
        }
        val (score, positions) = score(query, path, 0) ?: return null
        return FileMatch(file, score, positions)
    }

    /**
     * How the letters of [query] are found in [text], a name without folders: the score (higher
     * is better) and where each letter was found, or `null` when they are not all there.
     */
    fun matchText(query: String, text: String): Pair<Int, IntArray>? = score(query, text, 0)

    /**
     * Scores [query] against [text] from [from] on: the positions taken greedily, but a later
     * place is taken over an earlier one when it starts a word or follows the letter before,
     * as long as the rest still fits.
     */
    private fun score(query: String, text: String, from: Int): Pair<Int, IntArray>? {
        if (!fits(query, 0, text, from)) return null
        val positions = IntArray(query.length)
        var score = 0
        var at = from
        var previous = -2
        for (k in query.indices) {
            val c = query[k].lowercaseChar()
            var found = -1
            var i = at
            while (i < text.length) {
                if (text[i].lowercaseChar() == c && fits(query, k + 1, text, i + 1)) {
                    if (found < 0) found = i
                    if (i == previous + 1 || isWordStart(text, i)) {
                        found = i
                        break
                    }
                }
                i++
            }
            positions[k] = found
            score += 1
            if (found == previous + 1) score += 5
            if (isWordStart(text, found)) score += 8
            // A capital typed asks for a capital.
            if (query[k].isUpperCase() && text[found] == query[k]) score += 2
            previous = found
            at = found + 1
        }
        // A match that ends the text, or that starts it, is what was meant more often.
        if (positions.first() == from) score += 10
        return score to positions
    }

    private fun fits(query: String, k: Int, text: String, from: Int): Boolean {
        var i = from
        for (j in k until query.length) {
            val c = query[j].lowercaseChar()
            while (i < text.length && text[i].lowercaseChar() != c) i++
            if (i == text.length) return false
            i++
        }
        return true
    }

    private fun isWordStart(text: String, i: Int): Boolean =
        i == 0 || (!text[i - 1].isLetterOrDigit() && text[i].isLetterOrDigit()) ||
            (text[i].isUpperCase() && text[i - 1].isLowerCase())
}
