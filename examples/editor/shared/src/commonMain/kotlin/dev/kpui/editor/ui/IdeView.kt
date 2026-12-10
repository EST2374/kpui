package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.OpenFiles
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.ProjectTree
import kotlinx.coroutines.CancellationException

/**
 * The IDE shell of stage E2: the project's files in a tree on the left, the open files in tabs
 * on the right, each in an [EditorView] of its own (its text, carets and undo history stay while
 * its tab is open), and a status bar. The divider between tree and editor drags.
 *
 * Keys: Ctrl+W closes the tab in front, Ctrl+Tab and Ctrl+Shift+Tab go through the tabs;
 * the tree takes Up, Down, Left, Right and Enter, the editor what [EditorView] takes.
 * A tab with changes is saved when it is closed, as IntelliJ saves without asking.
 */
class IdeView(private val fs: ProjectFs, val root: String) : View() {
    /** The project's folders and the rows the tree shows. */
    val tree = ProjectTree(fs, root)

    /** The files open in tabs. */
    val files = OpenFiles()

    /** How wide the project tree is, in logical pixels; the divider changes it. */
    var sidebarWidth: Float by state(260f)

    /** The path selected in the tree, or `null`. */
    var selected: String? by state(null)
        private set

    /** What went wrong listing the project, shown in place of the tree. */
    var problem: String? by state(null)
        private set

    // The model classes do not know about state: a change to them is followed by one of these.
    private var rows by state(emptyList<ProjectTree.Row>())
    private var tabsChanged by state(0)

    private val editors = HashMap<String, EditorView>()
    private val tabs = Tabs()
    private val status = StatusBar()

    /** The name the tree's header shows: the root folder's last part. */
    val rootName: String = root.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { root }

    private var loadStarted = false

    // Listed when the view is first rendered, on the window's UI dispatcher, not when it is made.
    private fun loadOnce() {
        if (loadStarted) return
        loadStarted = true
        launch {
            try {
                tree.load()
                rows = tree.rows
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.message ?: "Could not list $root"
            }
        }
    }

    /** The editor of the tab in front, or `null` when no file is open. */
    val activeEditor: EditorView?
        get() {
            tabsChanged
            return files.activePath?.let { editors[it] }
        }

    /** The editor of the open file at [path], or `null`. */
    fun editorOf(path: String): EditorView? = editors[path]

    /** Opens the file at [path] in a tab, or brings its tab to the front. */
    fun open(path: String) {
        files.open(path)
        editors.getOrPut(path) {
            EditorView(fs).also { editor ->
                editor.showsBar = false
                editor.open(path)
            }
        }
        selected = path
        tabsChanged++
    }

    /** Closes the tab at [index], saving its file first when it has changes. */
    fun close(index: Int) {
        val path = files.paths.getOrNull(index) ?: return
        val editor = editors[path]
        if (editor != null && editor.isModified) editor.save()
        files.close(index)
        editors.remove(path)
        tabsChanged++
    }

    /** Brings the tab at [index] to the front. */
    fun activate(index: Int) {
        files.activate(index)
        files.activePath?.let { selected = it }
        tabsChanged++
    }

    /** Unfolds or folds the folder at [path] of the tree. */
    fun toggle(path: String) {
        launch {
            try {
                tree.toggle(path)
                rows = tree.rows
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.message ?: "Could not list $path"
            }
        }
    }

    /** Selects [path] in the tree. */
    fun select(path: String?) {
        selected = path
    }

    override fun render(): Element {
        loadOnce()
        val palette = theme.palette
        val shown = rows
        val chosen = selected
        val listingProblem = problem
        val width = sidebarWidth
        val editor = activeEditor
        val root = surface()
        root.apply {
            col()
            onKeyDown { event ->
                val m = event.modifiers
                when {
                    m.primary && event.key == "w" && !m.shift -> close(files.active)
                    m.control && event.key == Keys.Tab -> {
                        files.cycle(forward = !m.shift)
                        activate(files.active)
                    }
                    else -> event.propagate()
                }
            }
            splitPane(width, { sidebarWidth = it }, minSize = 160f, maxSize = 640f, first = {
                bg(palette.window)
                div {
                    row(); itemsCenter(); h(32.px); px(12.px); shrink0()
                    text(rootName) { medium(); maxLines(1) }
                }
                if (listingProblem != null) {
                    div { p(12.px); text(listingProblem) { color(palette.danger) } }
                } else {
                    val treeRows = shown.map { TreeRow(it.entry.path, it.entry.name, it.depth, it.entry.isDirectory, it.expanded) }
                    tree(
                        treeRows, chosen,
                        onSelect = { select(it.key as String) },
                        onToggle = { toggle(it.key as String) },
                        onOpen = { open(it.key as String) },
                        style = { flex1(); textSize(12.px) },
                    )
                }
            }, second = {
                child(tabs)
                if (editor != null) {
                    child(editor)
                } else {
                    div {
                        col(); flex1(); center(); gap(6.px)
                        text("No file open") { color(palette.textMuted) }
                        text("Double-click a file in the project, or select it and press Enter") { color(palette.textMuted); textSize(12.px) }
                    }
                }
            })
            child(status)
        }
        return root
    }

    /** The tabs of the open files, a view of its own: typing changes only their dots. */
    private inner class Tabs : View() {
        override fun render(): Element {
            tabsChanged
            val paths = files.paths
            val active = files.active
            return tabBar {
                id("tabs")
                for ((index, path) in paths.withIndex()) {
                    val editor = editors[path]
                    val name = editor?.fileName ?: path.substringAfterLast('/').substringAfterLast('\\')
                    tab(name, selected = index == active, modified = editor?.isModified == true, onClose = { close(index) }) {
                        activate(index)
                    }.id("tab:$path")
                }
            }
        }
    }

    /** The bar at the bottom: the file in front, relative to the project, and where its caret is. */
    private inner class StatusBar : View() {
        override fun render(): Element {
            val palette = theme.palette
            val editor = activeEditor
            val path = files.activePath
            val relative = path?.removePrefix(root)?.trimStart('/', '\\')
            val failure = editor?.error
            return div {
                id("status")
                row(); itemsCenter(); gap(12.px); px(12.px); h(26.px); shrink0()
                bg(palette.window); borderT(1.px); borderColor(palette.border)
                textSize(12.px); textColor(palette.textMuted)
                text(relative ?: rootName) { maxLines(1) }
                if (failure != null) text(failure) { color(palette.danger); maxLines(1) }
                spacer()
                if (editor != null) text(editor.status()) { maxLines(1) }
            }
        }
    }
}
