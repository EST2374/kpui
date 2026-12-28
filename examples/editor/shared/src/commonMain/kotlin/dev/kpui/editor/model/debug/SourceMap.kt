package dev.kpui.editor.model.debug

/**
 * Which source each line number of a compiled class stands for, where the class says so itself
 * (JSR 45): the Kotlin compiler copies the body of an inline function to where it is called, and
 * gives the copy numbers beyond the end of the file.
 */
internal class SourceMap private constructor(private val runs: List<Run>) {
    /** A line, from 1, of the file called [name] whose class is in the package [folder] (`a/b`, or empty). */
    data class Place(val name: String, val folder: String, val line: Int)

    private class Run(val name: String, val folder: String, val input: Int, val count: Int, val output: Int, val step: Int, val isOwn: Boolean)

    /** What the class's [line] stands for; `null` when it is not in the map. */
    fun of(line: Int): Place? = runOf(line)?.let { Place(it.name, it.folder, it.input + (line - it.output) / it.step) }

    /** Whether the class's [line] is the copy of an inline function's. */
    fun isCopied(line: Int): Boolean = runOf(line)?.isOwn == false

    private fun runOf(line: Int): Run? = runs.firstOrNull { line >= it.output && line < it.output + it.count * it.step }

    companion object {
        /** Reads what a class says; `null` where it says nothing about Kotlin. */
        fun parse(text: String): SourceMap? {
            val lines = text.lines()
            val begin = lines.indexOf("*S Kotlin")
            if (begin < 0) return null
            val names = HashMap<Int, Pair<String, String>>()
            val runs = ArrayList<Run>()
            var part = ' '
            var file = 1
            var at = begin + 1
            while (at < lines.size) {
                val line = lines[at++]
                if (line.startsWith("*")) {
                    if (line != "*F" && line != "*L") break
                    part = line[1]
                    continue
                }
                if (part == 'F') {
                    // `+ 2 Util.kt` has the class on the line below, `2 Util.kt` has none.
                    val hasPath = line.startsWith("+ ")
                    val words = line.removePrefix("+ ").split(' ', limit = 2)
                    val id = words[0].toIntOrNull() ?: continue
                    val path = if (hasPath && at < lines.size) lines[at++] else ""
                    names[id] = words.getOrElse(1) { "" } to path.substringBeforeLast('/', "")
                } else if (part == 'L') {
                    val found = RUN.matchEntire(line) ?: continue
                    val (input, id, count, output, step) = found.destructured
                    if (id.isNotEmpty()) file = id.toIntOrNull() ?: continue
                    val (name, folder) = names[file] ?: continue
                    runs += Run(
                        name, folder, input.toIntOrNull() ?: continue, count.ifEmpty { "1" }.toIntOrNull() ?: continue,
                        output.toIntOrNull() ?: continue, maxOf(1, step.ifEmpty { "1" }.toIntOrNull() ?: continue),
                        // The first run is the file itself, line for line; inline functions of the same file come later.
                        isOwn = runs.isEmpty(),
                    )
                }
            }
            return if (runs.isEmpty()) null else SourceMap(runs)
        }

        private val RUN = Regex("""(\d+)(?:#(\d+))?(?:,(\d+))?:(\d+)(?:,(\d+))?""")
    }
}
