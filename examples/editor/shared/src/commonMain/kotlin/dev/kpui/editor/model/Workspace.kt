package dev.kpui.editor.model

/**
 * A project's folders as the IDE's tree shows them (stage E2): which folders are unfolded, what
 * each one holds once it was listed, and the rows that show, in order. A folder is listed
 * through [fs] the first time it is unfolded and kept; [reload] lists it again. What version
 * control and file managers keep for themselves ([hidden]) is left out.
 */
class ProjectTree(private val fs: ProjectFs, val root: String) : AutoCloseable {
    /** A row of the tree: an [entry], how deep it is under the root, and whether it is unfolded. */
    data class Row(val entry: FsEntry, val depth: Int, val expanded: Boolean)

    private val listed = HashMap<String, List<FsEntry>>()
    private val expanded = HashSet<String>()
    private val watches = HashMap<String, AutoCloseable>()

    /**
     * Called with a listed folder when [ProjectFs.watch] reports a change in it, on the
     * watcher's thread; the owner lists it again with [reload] on its own thread.
     */
    var onFolderChange: ((folder: String) -> Unit)? = null

    private suspend fun list(folder: String) {
        listed[folder] = fs.list(folder).filter { it.name !in hidden }
        if (folder !in watches) fs.watch(folder) { onFolderChange?.invoke(folder) }?.let { watches[folder] = it }
    }

    /** Whether [folder] was listed, so that a change in it shows in the tree. */
    fun isListed(folder: String): Boolean = folder in listed

    /** Stops watching the folders. */
    override fun close() {
        for (watch in watches.values) watch.close()
        watches.clear()
    }

    /** The rows that show: the root's entries, and below each unfolded folder its own. */
    var rows: List<Row> = emptyList()
        private set

    /** Whether the folder at [path] is unfolded. */
    fun isExpanded(path: String): Boolean = path in expanded

    /** Lists the root, the first time; the tree shows nothing before. */
    suspend fun load() {
        if (root !in listed) list(root)
        flatten()
    }

    /** Unfolds the folder at [path], listing it the first time, or folds it. */
    suspend fun toggle(path: String) {
        if (path in expanded) {
            expanded.remove(path)
        } else {
            if (path !in listed) list(path)
            expanded.add(path)
        }
        flatten()
    }

    /** Lists the folder at [path] again, the root by default, for what changed on disk. */
    suspend fun reload(path: String = root) {
        list(path)
        flatten()
    }

    /** The entry at [path], where the folder it is in was listed. */
    fun entryAt(path: String): FsEntry? = listed.values.firstNotNullOfOrNull { entries -> entries.firstOrNull { it.path == path } }

    /**
     * Unfolds the folders that lead to [path] and lists each again, so that a file made there
     * just now shows; nothing for a path outside the project.
     */
    suspend fun reveal(path: String) {
        if (!PathText.isInside(path, root)) return
        val way = ArrayList<String>()
        var folder = PathText.parent(path)
        while (folder != null && PathText.isInside(folder, root)) {
            way.add(0, folder)
            folder = PathText.parent(folder)
        }
        list(root)
        for (one in way) {
            list(one)
            expanded.add(one)
        }
        flatten()
    }

    /** Follows a file or folder that was renamed or moved from [from] to [to]: what was unfolded in it stays unfolded. */
    suspend fun moved(from: String, to: String) {
        val open = expanded.mapNotNull { PathText.moved(it, from, to) }.sorted()
        forget(from)
        for (folder in open) {
            list(folder)
            expanded.add(folder)
        }
        // Where it was shows it no longer.
        val left = PathText.parent(from)
        if (left != null && left in listed && left != PathText.parent(to)) list(left)
        reveal(to)
    }

    /** Forgets the folder at [path] and those in it, which were deleted or renamed, and stops watching them. */
    fun forget(path: String) {
        fun isGone(folder: String) = folder == path || PathText.isInside(folder, path)
        listed.keys.removeAll(::isGone)
        expanded.removeAll(::isGone)
        for (folder in watches.keys.filter(::isGone)) watches.remove(folder)?.close()
    }

    /** Where [path] is among [rows], or -1. */
    fun indexOf(path: String): Int = rows.indexOfFirst { it.entry.path == path }

    private fun flatten() {
        val out = ArrayList<Row>()
        fun add(folder: String, depth: Int) {
            for (entry in listed[folder].orEmpty()) {
                val open = entry.isDirectory && entry.path in expanded
                out.add(Row(entry, depth, open))
                if (open) add(entry.path, depth + 1)
            }
        }
        add(root, 0)
        rows = out
    }

    companion object {
        /**
         * Nobody edits these, and a slip in `.git` can cost the project's history. It is a file
         * in a second working tree of a repository.
         */
        val hidden = setOf(".git", ".hg", ".svn", ".DS_Store", "Thumbs.db")
    }
}

/**
 * The files open in the editor's tabs, in their order, and which one is in front. A file opens
 * once: opening it again brings its tab to the front. New tabs go right of the one in front,
 * as in IntelliJ; closing the one in front brings its right neighbour forward, or the left one
 * at the end.
 */
class OpenFiles {
    private val list = ArrayList<String>()

    /** The open files' paths, in tab order. */
    val paths: List<String> get() = list

    /** Where the tab in front is in [paths], or -1 when none is open. */
    var active: Int = -1
        private set

    /** The path of the file in front, or `null`. */
    val activePath: String? get() = list.getOrNull(active)

    /** Opens [path], or brings it to the front when it is open; returns its place. */
    fun open(path: String): Int {
        val existing = list.indexOf(path)
        if (existing >= 0) {
            active = existing
            return existing
        }
        val at = if (active < 0) list.size else active + 1
        list.add(at, path)
        active = at
        return at
    }

    /** Brings the tab at [index] to the front. */
    fun activate(index: Int) {
        if (index in list.indices) active = index
    }

    /** Brings the next tab to the front, or the one before with [forward] `false`, round the ends. */
    fun cycle(forward: Boolean = true) {
        if (list.isEmpty()) return
        active = (active + if (forward) 1 else -1).mod(list.size)
    }

    /** Keeps the tab of the file at [from] for the same file under its new path [to]. */
    fun rename(from: String, to: String) {
        val at = list.indexOf(from)
        if (at >= 0) list[at] = to
    }

    /** Closes the tab at [index]; returns the path it showed, or `null` when there is no such tab. */
    fun close(index: Int): String? {
        if (index !in list.indices) return null
        val path = list.removeAt(index)
        active = when {
            list.isEmpty() -> -1
            index < active -> active - 1
            index == active -> index.coerceAtMost(list.lastIndex)
            else -> active
        }
        return path
    }
}

/** Which look the editor has: the system's, or always light or dark. */
enum class Appearance { System, Light, Dark }

/** What shows of a file that can be read as a page (Markdown, AsciiDoc): its text, the page, or both beside each other where there is room. */
enum class PageSide { Text, Both, Page }

/**
 * How many pictures a second the editor draws at most while the system saves power ([rate], 0
 * for as many as the screen shows). Fewer pictures of a text that scrolls cost less battery;
 * a key or a click still shows at once (`Window.maxFrameRate`).
 */
enum class SavingFrames(val rate: Int) { Thirty(30), Sixty(60), All(0) }

/** What the editor's settings dialog changes, for every open file. */
data class EditorSettings(
    val fontSize: Float = 13f,
    val tabSize: Int = 4,
    val appearance: Appearance = Appearance.System,
    /** Whether files are written back by themselves a moment after they changed, and when they are left. */
    val autoSave: Boolean = true,
    /** What shows of files that can be read as a page; the buttons over such a file change it. */
    val pageSide: PageSide = PageSide.Both,
    /** Whether what a language server adds for the reader shows in the code: names of parameters, types. */
    val hints: Boolean = true,
    /** Whether the lines that begin the class and the function in view stay at the top while the code scrolls. */
    val stickyLines: Boolean = true,
    /** Whether long lines go on below in files that are written to be read: Markdown, AsciiDoc, plain text. */
    val wrapText: Boolean = true,
    /** Whether they do in all other files. */
    val wrapCode: Boolean = false,
    /** How many pictures a second are drawn at most while the system saves power. */
    val savingFrames: SavingFrames = SavingFrames.Thirty,
) {
    init {
        require(fontSize in MIN_FONT..MAX_FONT) { "fontSize $fontSize outside $MIN_FONT..$MAX_FONT" }
        require(tabSize in 1..16) { "tabSize $tabSize outside 1..16" }
    }

    /** One step larger or smaller, within the limits. */
    fun zoom(steps: Int): EditorSettings = copy(fontSize = (fontSize + steps).coerceIn(MIN_FONT, MAX_FONT))

    /** Whether long lines go on below in the file [name]. */
    fun wraps(name: String): Boolean = if (name.substringAfterLast('.', "").lowercase() in TEXT_FILES) wrapText else wrapCode

    /** The settings as text, one `name=value` a line, for keeping them across starts. */
    fun encode(): String = "$FONT_SIZE=$fontSize\n$TAB_SIZE=$tabSize\n$APPEARANCE=${appearance.name}\n$AUTO_SAVE=$autoSave\n$PAGE_SIDE=${pageSide.name}\n$HINTS=$hints\n$STICKY_LINES=$stickyLines\n$WRAP_TEXT=$wrapText\n$WRAP_CODE=$wrapCode\n$SAVING_FRAMES=${savingFrames.name}\n"

    companion object {
        const val MIN_FONT = 8f
        const val MAX_FONT = 32f

        private const val FONT_SIZE = "fontSize"
        private const val TAB_SIZE = "tabSize"
        private const val APPEARANCE = "appearance"
        private const val AUTO_SAVE = "autoSave"
        private const val PAGE_SIDE = "pageSide"
        private const val HINTS = "hints"
        private const val STICKY_LINES = "stickyLines"
        private const val WRAP_TEXT = "wrapText"
        private const val WRAP_CODE = "wrapCode"
        private const val SAVING_FRAMES = "savingFrames"
        private val TEXT_FILES = setOf("md", "markdown", "txt", "rst", "adoc", "asciidoc")

        /**
         * Reads what [encode] wrote. A setting that is missing or that this version does not
         * understand has its default, and names it does not know are passed over: the text may
         * come from an older or a newer editor, or from a user who changed it by hand.
         */
        fun decode(text: String): EditorSettings {
            val values = text.lineSequence().filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
            val default = EditorSettings()
            return EditorSettings(
                fontSize = values[FONT_SIZE]?.toFloatOrNull()?.takeIf { it in MIN_FONT..MAX_FONT } ?: default.fontSize,
                tabSize = values[TAB_SIZE]?.toIntOrNull()?.takeIf { it in 1..16 } ?: default.tabSize,
                appearance = Appearance.entries.firstOrNull { it.name == values[APPEARANCE] } ?: default.appearance,
                autoSave = values[AUTO_SAVE]?.toBooleanStrictOrNull() ?: default.autoSave,
                pageSide = PageSide.entries.firstOrNull { it.name == values[PAGE_SIDE] } ?: default.pageSide,
                hints = values[HINTS]?.toBooleanStrictOrNull() ?: default.hints,
                stickyLines = values[STICKY_LINES]?.toBooleanStrictOrNull() ?: default.stickyLines,
                wrapText = values[WRAP_TEXT]?.toBooleanStrictOrNull() ?: default.wrapText,
                wrapCode = values[WRAP_CODE]?.toBooleanStrictOrNull() ?: default.wrapCode,
                savingFrames = SavingFrames.entries.firstOrNull { it.name == values[SAVING_FRAMES] } ?: default.savingFrames,
            )
        }
    }
}
