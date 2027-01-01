package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.Edit
import dev.kpui.editor.model.Excerpts
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.SourceEdits
import dev.kpui.editor.model.lineEdits
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The places a search found in several files, edited in one text ([Excerpts]). What is changed
 * here goes to the files' own editors, which save it, keep the file's history and tell its
 * language server; what is changed in one of those, or by another program, comes in here.
 *
 * [editorOf] gives the editor of a file that has one, [borrow] makes one for a file that is not
 * open, without a tab, and [giveBack] tells that these files are no longer needed here.
 */
internal class PlacesEditor(
    private val editorOf: (path: String) -> EditorView?,
    private val borrow: (path: String) -> EditorView,
    private val giveBack: (paths: Set<String>) -> Unit,
    private val say: (String) -> Unit,
) : View() {
    /** The text of the places. */
    val code = CodeView()

    /** The places shown, or `null` for none. */
    var places: Excerpts? by state(null)
        private set

    // The files that were changed here before their editor had read them, each with its text up to then.
    private val waiting = HashMap<String, Rope>()
    private val borrowed = HashSet<String>()

    // Who follows is told of every change; not of those that it makes itself.
    private var giving = false

    init {
        code.accessibilityName = "Places found"
        code.document.alsoOnEdit = { before, edits ->
            places?.takeIf { it === code.document.fixed }?.changed(before, code.document.rope, edits)?.forEach { give(it) }
        }
    }

    /** Shows [shown], which was read a moment ago, or nothing. */
    fun show(shown: Excerpts?) {
        val before = borrowed.toSet()
        borrowed.clear()
        waiting.clear()
        places = shown
        code.showExcerpts(shown)
        // Typing went on in the files while they were read.
        shown?.paths?.forEach { path -> editorOf(path)?.takeIf { !it.loading }?.let { follow(path, it.code.document.rope) } }
        if (before.isNotEmpty()) giveBack(before)
    }

    private fun give(change: SourceEdits) {
        val path = change.path
        if (path in waiting) return
        val editor = editorOf(path) ?: borrow(path).also { borrowed += path }
        if (!editor.loading) return give(path, editor, change.edits)
        waiting[path] = change.before
        val shown = places
        launch {
            while (editor.loading) delay(READING_MILLIS)
            if (places !== shown) return@launch
            val base = waiting.remove(path) ?: return@launch
            val here = shown?.textOf(path) ?: return@launch
            val there = editor.code.document.rope
            if (there == base) return@launch give(path, editor, lineEdits(there.toString(), here.toString()))
            follow(path, there)
            say(editor.error ?: "${editor.fileName} was changed by another program: what was typed into it here is gone")
        }
    }

    private fun give(path: String, editor: EditorView, edits: List<Edit>) {
        if (edits.isEmpty()) return
        giving = true
        try {
            editor.code.editFromElsewhere(edits)
        } finally {
            giving = false
        }
        places?.share(path, editor.code.document.rope)
    }

    /** Where the carets are that stand in a place of the file [path], in its offsets. */
    fun caretsIn(path: String): List<Int> {
        val shown = places ?: return emptyList()
        return code.document.selections.mapNotNull { selection -> shown.sourceAt(selection.head)?.takeIf { it.first == path }?.second }
    }

    /** Tells that the text of the file [path] was [before] and is [now], by [edits] or, where these are `null`, in some way. */
    fun changed(path: String, before: Rope, now: Rope, edits: List<Edit>?) {
        val shown = places ?: return
        if (giving || path in waiting) return
        val here = shown.textOf(path) ?: return
        if (edits != null && here === before) take(shown.follow(path, edits, now)) else follow(path, now)
    }

    /** Tells that the file [path] has the text [now]. */
    fun follow(path: String, now: Rope) {
        val shown = places ?: return
        val here = shown.textOf(path) ?: return
        if (here === now || path in waiting) return
        val edits = lineEdits(here.toString(), now.toString())
        if (edits.isEmpty()) shown.share(path, now) else take(shown.follow(path, edits, now))
    }

    private fun take(edits: List<Edit>) {
        // Without any the numbers of the lines may be others all the same.
        if (edits.isEmpty()) code.notify() else code.takeOver(edits)
    }

    override fun render(): Element = div {
        col(); flex1(); minH(0.px)
        child(code)
    }

    private companion object {
        /** How often it is looked whether a file has been read, in milliseconds. */
        const val READING_MILLIS = 10L
    }
}
