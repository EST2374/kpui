package dev.kpui.editor.model

import kotlin.coroutines.cancellation.CancellationException

/**
 * What the editor's Open Folder and Open File ask with: a path that is typed, and the entries
 * of the folder it is in, narrowed by what follows the last slash. `~/Work/kp` lists `~/Work`
 * and shows what has "kp" in its name, the names that start with it first. It is the path
 * prompt of Zed rather than a system's file dialog: one field takes a typed or a pasted path,
 * and the list under it is there to be walked with the keys or clicked.
 *
 * Only the folder in the field is listed, once, when it is first shown: nothing walks the tree
 * below it, so a home folder with thousands of entries costs one listing.
 *
 * The model does not draw and knows no window. [type] and [move] answer at once; whatever
 * lists a folder suspends ([settle], [complete], [up], [goTo], [confirm]) and is meant to be
 * called on one thread, the UI's.
 */
class PathPicker(
    private val fs: ProjectFs,
    /** Whether a folder is asked for or a file. */
    val mode: Mode,
    private val home: String,
    start: String,
) {
    /** What is picked. */
    enum class Mode { Folder, File }

    /** What Enter does with the row marked, or with the folder shown. */
    sealed interface Choice {
        /** The path concerned. */
        val path: String

        /** Opens the folder at [path] as the project. */
        data class OpenFolder(override val path: String) : Choice

        /** Opens the file at [path]. */
        data class OpenFile(override val path: String) : Choice

        /** Goes into the folder at [path], where a file is asked for. */
        data class GoInto(override val path: String) : Choice
    }

    // Where a path that does not start at the top is counted from.
    private val base = PathText.normalize(start)

    /** What the field shows: the folder listed, a slash, and what narrows its entries. */
    var text: String = shown(base)
        private set

    /** The folder whose entries are listed, absolute. */
    var folder: String = base
        private set

    /** What follows the last slash of [text]: the entries shown have it in their names. */
    var filter: String = ""
        private set

    /** Whether entries whose names start with a dot show; one typed with its dot always does. */
    var showHidden: Boolean = false
        private set

    /** Whether [folder] is being listed. */
    var loading: Boolean = false
        private set

    /** What went wrong listing [folder] or opening what was typed, or `null`. */
    var problem: String? = null
        private set

    /** The entries of [folder] that show, for [filter]: folders first, and files only where a file is asked for. */
    var matches: List<FsEntry> = emptyList()
        private set

    /** Which of [matches] Enter and Tab act on, or -1 for none: then Enter means [folder] itself. */
    var selected: Int = -1
        private set

    private var listed: String? = null
    private var entries: List<FsEntry> = emptyList()
    private var listProblem: String? = null
    private var generation = 0

    // The folder that was left by going up, to mark it in its parent's list.
    private var cameFrom: String? = null

    /** [path] as the field and the hints show it, with `~` for the home folder. */
    fun display(path: String): String = PathText.abbreviate(path, home)

    private fun shown(folder: String): String = display(folder).let { if (it.endsWith('/')) it else "$it/" }

    /**
     * Lists the folder the picker starts in. One that is not there any more (a project that
     * was moved) gives way to the nearest folder above it that is.
     */
    suspend fun open() {
        settle()
        var at = folder
        while (listProblem != null) {
            at = PathText.parent(at) ?: break
            text = shown(at)
            parse()
            settle()
        }
        if (at != base && listProblem == null) problem = "${display(base)} is not there any more"
    }

    /**
     * Takes [typed] as the field's text. Deleting the slash at the end goes up a folder, with
     * the folder that was left marked, as Backspace does in a file dialog. The list follows at
     * once where the folder is the one listed; otherwise after [settle].
     */
    fun type(typed: String) {
        if (filter.isEmpty() && text.endsWith('/') && typed == text.dropLast(1)) {
            val above = PathText.parent(folder)
            if (above != null) {
                cameFrom = PathText.name(folder)
                text = shown(above)
                parse()
                return
            }
        }
        text = typed
        parse()
    }

    private fun parse() {
        val expanded = PathText.expandHome(text.replace('\\', '/'), home)
        val absolute = if (PathText.isAbsolute(expanded)) expanded else PathText.child(base, expanded)
        val cut = absolute.lastIndexOf('/')
        folder = PathText.normalize(absolute.substring(0, cut + 1))
        filter = absolute.substring(cut + 1)
        problem = null
        if (folder == listed) narrow() else {
            matches = emptyList()
            selected = -1
        }
    }

    /** Lists [folder] if it is not the one listed; the list is right when this returns. */
    suspend fun settle() {
        val wanted = folder
        if (wanted == listed) return
        val mine = ++generation
        loading = true
        var found = emptyList<FsEntry>()
        var failure: String? = null
        try {
            found = fs.list(wanted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            failure = failed.message ?: "Cannot list ${display(wanted)}"
        }
        // Typing went on while the disk answered: the later call lists what is wanted now.
        if (mine != generation) return
        loading = false
        listed = wanted
        entries = found
        listProblem = failure
        if (folder == wanted) narrow()
    }

    private fun narrow() {
        problem = listProblem
        val wanted = filter
        val visible = entries.filter {
            (mode == Mode.File || it.isDirectory) && (showHidden || !it.name.startsWith('.') || wanted.startsWith('.'))
        }
        matches = if (wanted.isEmpty()) visible else {
            // Stable: within each rank the listing's order stays, folders first.
            visible.filter { it.name.contains(wanted, ignoreCase = true) }.sortedBy {
                when {
                    it.name == wanted -> 0
                    it.name.equals(wanted, ignoreCase = true) -> 1
                    it.name.startsWith(wanted, ignoreCase = true) -> 2
                    else -> 3
                }
            }
        }
        val from = cameFrom
        cameFrom = null
        selected = when {
            from != null -> matches.indexOfFirst { it.name == from }
            wanted.isNotEmpty() && matches.isNotEmpty() -> 0
            else -> -1
        }
    }

    /** Shows or hides the entries whose names start with a dot. */
    fun showHidden(show: Boolean) {
        if (showHidden == show) return
        val marked = matches.getOrNull(selected)?.name
        showHidden = show
        if (folder == listed) {
            narrow()
            if (marked != null) selected = matches.indexOfFirst { it.name == marked }.let { if (it < 0) selected else it }
        }
    }

    /** Moves the mark by [delta] rows, stopping at the first and the last. */
    fun move(delta: Int) {
        if (matches.isEmpty()) return
        selected = if (selected < 0) {
            if (delta > 0) 0 else matches.lastIndex
        } else {
            (selected + delta).coerceIn(0, matches.lastIndex)
        }
    }

    /** Marks the row of the entry at [path], as the project that is open is marked among its neighbours. */
    fun mark(path: String) {
        val index = matches.indexOfFirst { it.path == path }
        if (index >= 0) selected = index
    }

    /** Marks the row at [index]. */
    fun select(index: Int) {
        if (index in matches.indices) selected = index
    }

    /**
     * Writes the marked entry (the first, where none is marked) into the field, as Tab does:
     * a folder with its slash, so its entries are listed next. False when there is no entry.
     */
    suspend fun complete(): Boolean {
        settle()
        val entry = matches.getOrNull(selected) ?: matches.firstOrNull() ?: return false
        if (entry.isDirectory) {
            goTo(entry.path)
        } else {
            text = shown(folder) + entry.name
            parse()
        }
        return true
    }

    /** Lists the folder above [folder], with the one that was left marked; nothing at the top. */
    suspend fun up() {
        val above = PathText.parent(folder) ?: return
        cameFrom = PathText.name(folder)
        text = shown(above)
        parse()
        settle()
    }

    /** Lists the folder at [path], as a click on a place or on a folder's row does. */
    suspend fun goTo(path: String) {
        text = shown(PathText.normalize(path))
        parse()
        settle()
    }

    /** What Enter would do now, for the hint under the list and the button; `null` when nothing. */
    fun target(): Choice? {
        val entry = matches.getOrNull(selected)
        return when {
            entry != null && mode == Mode.Folder -> Choice.OpenFolder(entry.path)
            entry != null && entry.isDirectory -> Choice.GoInto(entry.path)
            entry != null -> Choice.OpenFile(entry.path)
            // The folder shown itself, where a folder is asked for and nothing narrows it.
            mode == Mode.Folder && filter.isEmpty() && folder == listed && listProblem == null -> Choice.OpenFolder(folder)
            else -> null
        }
    }

    /**
     * What Enter does: the path to open, or `null` after going into a folder (where a file is
     * asked for) or when what was typed names nothing, which [problem] then says. It waits for
     * the folder's listing, so a pasted path can be opened with Enter right away.
     */
    suspend fun confirm(): Choice? {
        settle()
        when (val choice = target()) {
            is Choice.GoInto -> goTo(choice.path)
            null -> if (problem == null && filter.isNotEmpty()) {
                problem = "No ${if (mode == Mode.Folder) "folder" else "file or folder"} named \"$filter\" in ${display(folder)}"
            }
            else -> return choice
        }
        return null
    }

    /** What a click on the row at [index] does: goes into a folder, or opens a file. */
    suspend fun click(index: Int): Choice? {
        val entry = matches.getOrNull(index) ?: return null
        if (!entry.isDirectory) return Choice.OpenFile(entry.path)
        goTo(entry.path)
        return null
    }
}
