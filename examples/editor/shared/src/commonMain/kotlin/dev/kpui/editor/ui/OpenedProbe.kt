package dev.kpui.editor.ui

import dev.kpui.*

/**
 * Shows [ide] and calls [done] once, after the first frame that has the file at [path] in it,
 * read and coloured, or with what kept it from being read; without a [path], after the first
 * frame at all. The editor's programs end there with `--startup`, so that the time from
 * starting the program to the file on screen can be measured from outside, on the JVM and
 * natively alike (roadmap E4).
 */
class OpenedProbe(private val ide: IdeView, private val path: String?, private val done: () -> Unit) : View() {
    private var reported = false

    override fun render(): Element {
        // Reading the IDE's tabs and the editor's state here renders this view again when they change.
        val editor = ide.activeEditor
        val shown = path == null || (editor != null && !editor.loading && (editor.path == path || editor.error != null))
        if (shown && !reported) {
            reported = true
            // Runs after this frame is drawn: the UI thread draws before it takes the next task.
            launch { done() }
        }
        return div { sizeFull(); child(ide) }
    }
}
