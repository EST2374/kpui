package dev.kpui.editor.model

import dev.kpui.editor.model.debug.Breakpoint

/**
 * What the IDE keeps across a restart: the project's [root], its open [files] in order, the one
 * in [front], where each file's caret was, what was run, the latest first, and by file, open
 * or not, the [bookmarks] and the [breakpoints] of the debugger. A phone kills an app in the background without asking, so the Android
 * editor writes this when it pauses and opens the same files again.
 */
data class IdeSession(
    val root: String,
    val files: List<String>,
    val front: String?,
    val carets: Map<String, Caret> = emptyMap(),
    val runs: List<RunTarget> = emptyList(),
    val bookmarks: Map<String, List<Bookmark>> = emptyMap(),
    val breakpoints: Map<String, List<Breakpoint>> = emptyMap(),
) {
    /** A caret's line and column, both from 0, the column in UTF-16 units as in an LSP position. */
    data class Caret(val line: Int, val column: Int)

    /** The session as text, one line per item; [decode] reads it back. Paths hold no tab or line break. */
    fun encode(): String = buildString {
        append("root\t").append(root).append('\n')
        for (path in files) {
            val caret = carets[path]
            append("file\t").append(path)
            if (caret != null) append('\t').append(caret.line).append('\t').append(caret.column)
            append('\n')
        }
        if (front != null) append("front\t").append(front).append('\n')
        for (run in runs) {
            val tests = run.tests
            val parts = listOf(run.name, run.folder, run.file, run.command, run.made) +
                if (tests == null) emptyList() else listOf(tests.tool.name, tests.base, tests.reports)
            // A file may be called so, and is then run without being kept.
            if (parts.none { '\t' in it || '\n' in it }) append("run\t").append(parts.joinToString("\t")).append('\n')
        }
        fun mark(kind: String, path: String, mark: Bookmark) = append(kind).append('\t').append(path).append('\t').append(mark.line).append('\t').append(mark.text)
        for ((path, marks) in bookmarks) for (mark in marks) mark("mark", path, mark).append('\n')
        for ((path, stops) in breakpoints) for (stop in stops) {
            mark("stop", path, stop.mark)
            if (stop.condition.isNotEmpty()) append('\t').append(stop.condition)
            append('\n')
        }
    }

    /** This session with every path as [path] names it now, in the project at [root]; files without one are left out. */
    fun relocated(root: String, path: (String) -> String?): IdeSession = IdeSession(
        root,
        files.mapNotNull(path),
        front?.let(path),
        carets.entries.mapNotNull { (file, caret) -> path(file)?.let { it to caret } }.toMap(),
        bookmarks = bookmarks.entries.mapNotNull { (file, marks) -> path(file)?.let { it to marks } }.toMap(),
        breakpoints = breakpoints.entries.mapNotNull { (file, marks) -> path(file)?.let { it to marks } }.toMap(),
    )

    companion object {
        /** Reads what [encode] wrote; `null` for text that names no root. */
        fun decode(text: String): IdeSession? {
            var root: String? = null
            var front: String? = null
            val files = ArrayList<String>()
            val carets = HashMap<String, Caret>()
            val runs = ArrayList<RunTarget>()
            val bookmarks = LinkedHashMap<String, ArrayList<Bookmark>>()
            val breakpoints = LinkedHashMap<String, ArrayList<Breakpoint>>()
            for (line in text.lineSequence()) {
                val parts = line.split('\t')
                when (parts[0]) {
                    "root" -> root = parts.getOrNull(1)
                    "front" -> front = parts.getOrNull(1)
                    "run" -> if (parts.size == 6 || parts.size == 9) {
                        val tool = TestTool.entries.firstOrNull { it.name == parts.getOrNull(6) }
                        val tests = if (tool == null) null else TestTask(tool, parts[7], parts[8])
                        runs += RunTarget(parts[1], parts[4], parts[2], parts[3], tests, parts[5])
                    }
                    "mark", "stop" -> {
                        val at = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it >= 0 } ?: continue
                        val mark = Bookmark(at, parts.getOrNull(3).orEmpty())
                        if (parts[0] == "mark") bookmarks.getOrPut(parts[1]) { ArrayList() } += mark
                        else breakpoints.getOrPut(parts[1]) { ArrayList() } += Breakpoint(mark, parts.getOrNull(4).orEmpty())
                    }
                    "file" -> {
                        val path = parts.getOrNull(1) ?: continue
                        files += path
                        val caretLine = parts.getOrNull(2)?.toIntOrNull()
                        val column = parts.getOrNull(3)?.toIntOrNull()
                        if (caretLine != null && column != null) carets[path] = Caret(caretLine, column)
                    }
                }
            }
            return IdeSession(root ?: return null, files, front?.takeIf { it in files }, carets, runs, bookmarks, breakpoints)
        }

        /**
         * Undo histories by path (see `IdeView.histories`) as one text, each part preceded by
         * its length, since a history holds any character; [decodeHistories] reads it back.
         */
        fun encodeHistories(histories: Map<String, String>): String = buildString {
            for ((path, history) in histories) {
                append(path.length).append(':').append(path)
                append(history.length).append(':').append(history)
            }
        }

        /** Reads what [encodeHistories] wrote; what cannot be read is left out. */
        fun decodeHistories(text: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            var at = 0
            fun part(): String? {
                val colon = text.indexOf(':', at)
                val length = if (colon > at) text.substring(at, colon).toIntOrNull() else null
                if (length == null || length < 0 || colon + 1 + length > text.length) return null
                return text.substring(colon + 1, colon + 1 + length).also { at = colon + 1 + length }
            }
            while (at < text.length) {
                val path = part() ?: break
                val history = part() ?: break
                out[path] = history
            }
            return out
        }
    }
}
