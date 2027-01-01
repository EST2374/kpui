package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.FileIndex
import dev.kpui.editor.model.ProjectFileHits
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.ProjectHit
import dev.kpui.editor.model.ProjectSearch
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.Todos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What is marked with `TODO` and `FIXME` in the files of the project ([Todos]), in the tool window under the editors. */
class TodoTool internal constructor(private val fs: ProjectFs) : View() {
    private data class Row(val path: String, val offset: Int)

    /** The files that have some, or `null` until they are read. */
    var found: List<ProjectFileHits>? by state(null)
        private set

    /** Whether there are more than are listed. */
    var isTruncated: Boolean by state(false)
        private set

    /** How many are listed. */
    val count: Int get() = found.orEmpty().sumOf { it.hits.size }

    /** The files of the project as they are now. */
    internal var files: suspend () -> List<FileIndex.File> = { emptyList() }

    /** The texts of the open files as they are in their editors, by their paths. */
    internal var onOpenTexts: () -> Map<String, Rope> = { emptyMap() }

    /** Called to go to one. */
    internal var onOpen: (path: String, hit: ProjectHit) -> Unit = { _, _ -> }

    /** Called to close the tool window. */
    internal var onClose: () -> Unit = {}

    private var folded: Set<String> by state(emptySet())
    private var selected: Any? by state(null)
    private var looking: Job? = null

    // The folders in which something changed since, by their paths.
    private val changed = HashSet<String>()
    private var following: Job? = null
    private val list = FocusHandle()

    /** Reads the project's files, and takes the keys. */
    fun open() {
        list.focus()
        look()
    }

    /** Reads the project's files again; what was found shows until then. */
    fun look() {
        changed.clear()
        following?.cancel()
        looking?.cancel()
        looking = launch {
            val all = files()
            val (hits, truncated) = hitsIn(all)
            found = hits
            isTruncated = truncated
        }
    }

    /** Reads the files of [folder] again, in which one changed. */
    fun follow(folder: String) {
        if (found == null) return
        changed += folder
        following?.cancel()
        following = launch {
            // A file that is written tells so more than once.
            delay(FOLLOW_MILLIS)
            val folders = HashSet(changed)
            changed.clear()
            val (again, _) = hitsIn(files().filter { folderOf(it.path) in folders })
            val others = found.orEmpty().filter { folderOf(it.file.path) !in folders }
            found = (others + again).sortedBy { it.file.relative.lowercase() }
        }
    }

    private suspend fun hitsIn(files: List<FileIndex.File>): Pair<List<ProjectFileHits>, Boolean> {
        val open = onOpenTexts()
        return withContext(Dispatchers.Default) {
            ProjectSearch.find(files, { path -> open[path]?.toString() ?: fs.readIfText(path) }, MOST) { file, text, limit -> Todos.of(file.name, text, limit) }
        }
    }

    private fun folderOf(path: String): String = path.substring(0, maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\'), 0))

    override fun render(): Element {
        val palette = theme.palette
        val phone = windowSizeClass() == SizeClass.Compact
        val all = found
        return div {
            id("todos")
            col(); flex1(); minW(0.px); minH(0.px); if (!phone) textSize(12.px)
            if (phone) {
                sizeFull(); bg(palette.window)
                div {
                    row(); itemsCenter(); gap(8.px); h(52.px); pl(12.px); pr(6.px); shrink0()
                    text("TODO") { flex1(); medium(); textSize(16.px) }
                    text(summary()) { textColor(palette.textMuted); textSize(12.px); shrink0() }
                    button("×", ButtonVariant.Ghost) { id("closeTodos"); label("Close"); size(44.px); textSize(20.px); shrink0(); onClick { onClose() } }
                }
            }
            when {
                all == null -> text("Reading…") { px(12.px); py(6.px); textColor(palette.textMuted) }
                all.isEmpty() -> text("No comment says TODO or FIXME") { px(12.px); py(6.px); textColor(palette.textMuted) }
                else -> rows(this, all, phone)
            }
        }
    }

    /** What the tool window says of the list beside its name. */
    internal fun summary(): String =
        found.orEmpty().size.let { files -> if (files == 0) "" else "$count${if (isTruncated) " or more" else ""} in $files ${if (files == 1) "file" else "files"}" }

    private fun rows(box: Div, all: List<ProjectFileHits>, phone: Boolean) {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val rows = ArrayList<TreeRow>()
        for (file in all) {
            val isOpen = file.file.path !in folded
            rows += TreeRow(file.file.path, "", 0, expandable = true, expanded = isOpen)
            if (isOpen) for (hit in file.hits) rows += TreeRow(Row(file.file.path, hit.offset), "", 1)
        }
        val files = all.associateBy { it.file.path }
        fun go(key: Any) {
            if (key is Row) files[key.path]?.hits?.firstOrNull { it.offset == key.offset }?.let { onOpen(key.path, it) }
        }
        box.tree(
            rows, selected,
            onSelect = { row ->
                selected = row.key
                if (phone) go(row.key)
            },
            onToggle = { row -> (row.key as? String)?.let { folded = if (it in folded) folded - it else folded + it } },
            onOpen = { row -> go(row.key) },
            rowHeight = if (phone) 44.px else 24.px,
            style = { id("todoList"); flex1(); trackFocus(list); label("What is to be done") },
        ) { row ->
            val key = row.key
            if (key is Row) {
                val hit = files[key.path]?.hits?.firstOrNull { it.offset == key.offset } ?: return@tree
                text("${hit.line + 1}") { textColor(palette.textMuted); w(if (phone) 40.px else 30.px); shrink0() }
                text(hit.preview) { fontFamily("monospace"); maxLines(1); ellipsis(); minW(0.px); textColor(colors.todo) }
            } else {
                val file = files[key] ?: return@tree
                text(file.file.name) { medium(); shrink0() }
                val folder = file.file.relative.dropLast(file.file.name.length).trimEnd('/')
                if (folder.isNotEmpty()) text(folder) { textColor(palette.textMuted); maxLines(1); ellipsis(); minW(0.px) }
                text("${file.hits.size}") { textColor(palette.textMuted); shrink0() }
            }
        }
    }

    private companion object {
        const val MOST = 2_000
        const val FOLLOW_MILLIS = 300L
    }
}
