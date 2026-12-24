package dev.kpui.editor.model

/**
 * A file that a program's output names, as compilers, stack traces, `grep` and `git status` do:
 * the characters [start] up to [end] of the line say [path], and with it a [line] and a
 * [column] where they are given (counted from 1, as they are printed; 0 for none).
 */
data class OutputPlace(val start: Int, val end: Int, val path: String, val line: Int = 0, val column: Int = 0)

/**
 * Finds the files a line of output names. Whether there is such a file is for the caller to
 * see ([candidates] says where to look): this only knows what a path looks like.
 */
object OutputPlaces {
    // A stretch without spaces and the marks that stand around a path, or one in quotes, which
    // may have spaces; then where in the file, in the ways tools say it:
    //   File.kt:12:5   File.kt:12   Kotlin, Gradle, C, grep, a JVM's stack trace
    //   File.kt: (12, 5)            Kotlin before 1.8
    //   File.cs(12,5)               C#, MSBuild
    //   File.cs:line 12             .NET's stack trace
    //   "File.py", line 12          Python's
    private const val MARKS = """\s"'`()\[\]{}<>|,;:=*?"""
    private val pattern = Regex(
        """(?:"([^":]{1,400})"|(file:/{1,3}[^$MARKS]+|[^$MARKS]+))""" +
            """(?::(\d+)(?::(\d+))?|: \((\d+), (\d+)\)|\((\d+),(\d+)[^)]*\)|:line (\d+)|, line (\d+))?""",
    )

    /** The files [line] names, in its order, at most [limit]. */
    fun find(line: String, limit: Int = 40): List<OutputPlace> {
        val out = ArrayList<OutputPlace>()
        for (match in pattern.findAll(line)) {
            val quoted = match.groups[1]?.value
            var text = quoted ?: match.groups[2]!!.value
            val numbers = (3..10).mapNotNull { match.groups[it]?.value?.toIntOrNull() }
            var end = match.range.last + 1
            // The full stop behind a path ends the sentence.
            if (quoted == null && numbers.isEmpty()) {
                val bare = text.trimEnd('.')
                end -= text.length - bare.length
                text = bare
            }
            val path = if (text.startsWith("file:")) decoded("/" + text.removePrefix("file:").trimStart('/')) else text
            if (!looksLikeFile(path)) continue
            // The quotes are not part of what is underlined, unless a place stands behind them.
            val start = match.range.first + if (quoted != null && numbers.isEmpty()) 1 else 0
            if (quoted != null && numbers.isEmpty()) end--
            out += OutputPlace(start, end, path, numbers.getOrElse(0) { 0 }, numbers.getOrElse(1) { 0 })
            if (out.size == limit) break
        }
        return out
    }

    // A name with an ending, or one in a folder. Numbers (1.8, 12/40) and web addresses are none.
    private fun looksLikeFile(path: String): Boolean {
        if (path.startsWith("//") || path.length > 1000) return false
        val name = path.substringAfterLast('/')
        if (name.isEmpty() || name == "." || name == "..") return false
        val dot = name.lastIndexOf('.')
        val ending = dot >= 0 && dot < name.length - 1 && name.substring(dot + 1).any { it.isLetter() }
        return ending || '/' in path && path.any { it.isLetter() }
    }

    // A file URI's percent signs, each a byte of UTF-8.
    private fun decoded(path: String): String {
        if ('%' !in path) return path
        val out = ArrayList<Byte>(path.length)
        var i = 0
        while (i < path.length) {
            val code = if (path[i] == '%' && i + 2 < path.length) path.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (code != null) {
                out += code.toByte()
                i += 3
            } else {
                val next = if (path[i].isHighSurrogate() && i + 1 < path.length) i + 2 else i + 1
                path.substring(i, next).encodeToByteArray().forEach { out += it }
                i = next
            }
        }
        return out.toByteArray().decodeToString()
    }

    /**
     * Where the file named [path] by a program running in one of [folders] may be, best first.
     * `git diff` puts `a/` and `b/` before the paths it names.
     */
    fun candidates(path: String, folders: List<String>): List<String> {
        if (PathText.isAbsolute(path)) return listOf(PathText.normalize(path))
        val names = if (path.startsWith("a/") || path.startsWith("b/")) listOf(path, path.substring(2)) else listOf(path)
        return names.flatMap { name -> folders.map { PathText.normalize(PathText.child(it, name)) } }.distinct()
    }

    /**
     * The files of the project whose path ends in [path]: a stack trace gives only a file's
     * name, and a program started in a folder below names its files from there.
     */
    fun ending(path: String, files: List<FileIndex.File>): List<FileIndex.File> {
        val name = path.removePrefix("./")
        if (name.isEmpty() || ".." in name.split('/')) return emptyList()
        return files.filter { it.relative == name || it.relative.endsWith("/$name") }
    }
}
