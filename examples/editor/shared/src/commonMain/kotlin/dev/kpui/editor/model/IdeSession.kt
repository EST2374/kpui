package dev.kpui.editor.model

/**
 * What the IDE keeps across a restart: the project's [root], its open [files] in order, the one
 * in [front], and where each file's caret was. A phone kills an app in the background without
 * asking, so the Android editor writes this when it pauses and opens the same files again.
 */
data class IdeSession(
    val root: String,
    val files: List<String>,
    val front: String?,
    val carets: Map<String, Caret> = emptyMap(),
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
    }

    companion object {
        /** Reads what [encode] wrote; `null` for text that names no root. */
        fun decode(text: String): IdeSession? {
            var root: String? = null
            var front: String? = null
            val files = ArrayList<String>()
            val carets = HashMap<String, Caret>()
            for (line in text.lineSequence()) {
                val parts = line.split('\t')
                when (parts[0]) {
                    "root" -> root = parts.getOrNull(1)
                    "front" -> front = parts.getOrNull(1)
                    "file" -> {
                        val path = parts.getOrNull(1) ?: continue
                        files += path
                        val caretLine = parts.getOrNull(2)?.toIntOrNull()
                        val column = parts.getOrNull(3)?.toIntOrNull()
                        if (caretLine != null && column != null) carets[path] = Caret(caretLine, column)
                    }
                }
            }
            return IdeSession(root ?: return null, files, front?.takeIf { it in files }, carets)
        }
    }
}
