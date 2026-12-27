package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.DeletedFile
import dev.kpui.editor.model.EditorSettings
import dev.kpui.editor.model.FileHistory
import dev.kpui.editor.model.LocalHistory
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.StateEnd
import dev.kpui.editor.model.ago
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

/**
 * The texts that a file had before ([LocalHistory]), in the tool window under the editors, or the
 * files that were deleted. A state that is selected shows over the editors what became of it
 * until now ([DiffView]), and can be brought back.
 */
class HistoryTool internal constructor(private val fs: ProjectFs, private val history: LocalHistory, private val root: String) : View() {
    private val compared = object : DiffSource {
        override val path: String? get() = this@HistoryTool.path.takeIf { selected != null }
        override val fontSize: Float get() = this@HistoryTool.fontSize
        override val tabSize: Int get() = this@HistoryTool.tabSize
        override fun close() = select(null)

        override fun buttons(row: Div, height: Px) {
            val at = selected ?: return
            row.text(ago(at)) { textColor(theme.palette.textMuted); textSize(12.px); shrink0() }
            row.button("Bring back", ButtonVariant.Ghost) { id("bringBack"); h(height); shrink0(); enabled(!busy); tooltip("Give the file this text again"); onClick { bringBack() } }
        }
    }

    /** The file whose earlier texts show, or `null` for the files that were deleted. */
    var path: String? by state(null)
        private set

    /** The earlier texts of the file at [path], or `null` until they are read. */
    var states: FileHistory? by state(null)
        private set

    /** Which of [states] shows over the editors, or `null`. */
    var selected: Int? by state(null)
        private set

    /** The files of the project that were deleted and are not there again, or `null` until they are read. */
    var deleted: List<DeletedFile>? by state(null)
        private set

    /** Why a text could not be brought back, or `null`. */
    var problem: String? by state(null)
        private set

    private var busy: Boolean by state(false)

    /** What became of the selected state until now; lies over the editors. */
    internal val comparison = DiffView(compared)

    /** The text that the file at the path has in its editor, or `null` where none is open. */
    internal var onText: (path: String) -> String? = { null }

    /** Called to give the file at the path the text; says why it could not, or `null`. */
    internal var onBringBack: suspend (path: String, text: String) -> String? = { _, _ -> null }

    /** Called to close the tool window. */
    internal var onClose: () -> Unit = {}

    private var fontSize: Float by state(13f)
    private var tabSize: Int by state(4)
    private var time: Long by state(0)
    private var reading: Job? = null
    private var comparing: Job? = null
    private val list = FocusHandle()

    /** Shows the earlier texts of the file at [path], or for `null` the files that were deleted. */
    fun open(path: String?, settings: EditorSettings) {
        fontSize = settings.fontSize
        tabSize = settings.tabSize
        problem = null
        show(path)
    }

    private fun read() {
        val file = path
        reading?.cancel()
        reading = launch {
            time = history.time()
            if (file != null) states = history.of(file)
            else deleted = history.deletedBelow(root).filter { isGone(it.path) }
        }
    }

    private suspend fun isGone(file: String): Boolean = try {
        fs.isFolder(file) == null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        true
    }

    /** Shows over the editors what became of the state at [index] until now; `null` shows the editors again. */
    fun select(index: Int?) {
        val file = path
        val all = states
        comparing?.cancel()
        selected = index?.takeIf { file != null && all != null && it in 0 until all.size }
        val at = selected
        if (at == null || file == null || all == null) return comparison.clear()
        problem = null
        comparing = launch {
            comparison.compare(PathText.name(file), keepOpened = false, old = DiffSide({ all.text(at) }, { null }), new = DiffSide({ textNow(file) }, { null }))
        }
    }

    // Nothing for one that is not there any more.
    private suspend fun textNow(file: String): String = onText(file) ?: if (isGone(file)) "" else fs.readIfText(file) ?: "\u0000"

    /** Gives the file the text of the state that is [selected]. */
    fun bringBack() {
        val file = path ?: return
        val text = selected?.let { states?.text(it) } ?: return
        if (busy) return
        busy = true
        launch {
            try {
                problem = onBringBack(file, text)
            } finally {
                busy = false
            }
            if (problem == null) {
                select(null)
                read()
            }
        }
    }

    /** Goes back by one step on a phone, where the comparison, the states and the deleted files fill the screen in turn. */
    internal fun back() = if (selected != null) select(null) else onClose()

    private fun ago(index: Int): String = states?.let { ago(time - it.until(index)) }.orEmpty()

    private fun relative(path: String): String = path.substring(root.trimEnd('/', '\\').length + 1)

    override fun render(): Element {
        val palette = theme.palette
        val phone = windowSizeClass() == SizeClass.Compact
        val file = path
        val said = problem
        return div {
            id("history")
            col(); flex1(); minW(0.px); minH(0.px); if (!phone) textSize(12.px)
            if (phone) { sizeFull(); bg(palette.window) }
            onKeyDown { event -> if (event.key == Keys.Escape && selected != null) select(null) else event.propagate() }
            div {
                row(); itemsCenter(); gap(8.px); px(12.px); shrink0(); minW(0.px); if (phone) { h(52.px); pr(6.px) } else pb(6.px)
                text(if (file == null) "Files deleted here" else "Earlier texts of ${PathText.name(file)}") { maxLines(1); ellipsis(); minW(0.px); if (phone) { flex1(); medium(); textSize(16.px) } }
                if (file != null) button("Deleted files", ButtonVariant.Ghost) { id("deletedFiles"); h(if (phone) 40.px else 24.px); shrink0(); onClick { show(null) } }
                if (phone) button("×", ButtonVariant.Ghost) { id("closeHistory"); label("Close"); size(44.px); textSize(20.px); shrink0(); onClick { back() } }
            }
            if (said != null) text(said) { px(12.px); pb(6.px); shrink0(); textColor(palette.danger) }
            if (file == null) deletedList(this, phone) else stateList(this, phone)
        }
    }

    private fun show(file: String?) {
        // What was read shows until it is read again.
        if (file != path) {
            states = null
            deleted = null
        }
        path = file
        select(null)
        read()
        list.focus()
    }

    private fun stateList(box: Div, phone: Boolean) {
        val palette = theme.palette
        val all = states ?: return box.wait()
        if (all.size == 0) {
            box.text("Nothing yet. Here is what the file had before each change, for thirty days.") { px(12.px); py(6.px); textColor(palette.textMuted) }
            return
        }
        box.tree(
            (0 until all.size).map { TreeRow(it, "", 0) }, selected,
            onSelect = { row -> select(row.key as Int) },
            onToggle = {},
            rowHeight = if (phone) 44.px else 24.px,
            style = { id("states"); flex1(); trackFocus(list); label("Earlier texts") },
        ) { row ->
            val at = row.key as Int
            text(ago(at)) { maxLines(1); w(130.px); shrink0() }
            val why = when (all.end(at)) {
                StateEnd.Changed -> "before it was changed here"
                StateEnd.Replaced -> "before another program changed it"
                StateEnd.Deleted -> "before it was deleted"
            }
            text(why) { textColor(palette.textMuted); maxLines(1); ellipsis(); minW(0.px) }
        }
    }

    private fun deletedList(box: Div, phone: Boolean) {
        val palette = theme.palette
        val all = deleted ?: return box.wait()
        if (all.isEmpty()) {
            box.text("None in the last thirty days.") { px(12.px); py(6.px); textColor(palette.textMuted) }
            return
        }
        box.tree(
            all.map { TreeRow(it.path, "", 0) }, null,
            onSelect = { row -> show(row.key as String) },
            onToggle = {},
            rowHeight = if (phone) 44.px else 24.px,
            style = { id("deleted"); flex1(); trackFocus(list); label("Deleted files") },
        ) { row ->
            val file = row.key as String
            text(PathText.name(file)) { maxLines(1); shrink0() }
            text(relative(file).substringBeforeLast('/', "")) { textColor(palette.textMuted); maxLines(1); ellipsis(); flex1(); minW(0.px) }
            text(all.firstOrNull { it.path == file }?.let { ago(time - it.at) }.orEmpty()) { textColor(palette.textMuted); maxLines(1); shrink0() }
        }
    }

    private fun Div.wait() {
        text("Reading…") { px(12.px); py(6.px); textColor(theme.palette.textMuted) }
    }
}
