package dev.kpui.editor.model

/**
 * The files that a text is written into before they take the place of the one it belongs to: a
 * full disk or a crash in between then leaves the old text, not half of the new one. They are in
 * the same folder, since only there one file takes another's place in a single step.
 */
internal object WrittenBeside {
    const val START: String = ".kpui-"
    const val END: String = ".new"

    /** Whether the file at [path] is one of theirs, which nobody who watches the folder is told of: it is gone at once. */
    fun has(path: String): Boolean = PathText.name(path).let { it.startsWith(START) && it.endsWith(END) }
}
