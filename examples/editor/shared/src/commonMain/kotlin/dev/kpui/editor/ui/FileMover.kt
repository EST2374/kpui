package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.FileIndex
import dev.kpui.editor.model.FileMatch
import dev.kpui.editor.model.FileNames
import dev.kpui.editor.model.FileSearch
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectTree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Where a file or folder of the project in [index] is to go: the project's folders, to find one
 * by a few letters of its name or to make one with the path that was typed, as IntelliJ's Move
 * (F6) asks for it. What the mouse let go over a folder of the tree is asked about first
 * ([ask]), since a hand slips more easily than it types.
 */
class FileMover internal constructor(
    private val index: FileIndex,
    private val nameOf: () -> String,
    private val called: (paths: List<String>) -> String,
) : View() {
    /** The files and folders that are to move; none while nothing is asked. */
    var moving: List<String> by state(emptyList())
        private set

    /** The folder that the question is about where the folder is known already, else `null`. */
    var into: String? by state(null)
        private set

    /** What is looked for, or the path of a new folder in the project. */
    var query: String by state("")

    /** Why it did not move, or `null`. */
    var refused: String? by state(null)
        private set

    /** Lists the project's folders again where that is needed. */
    internal var list: suspend () -> Unit = {}

    /** Moves what is at some paths into a folder, which is made first where it is not there. */
    internal var move: suspend (paths: List<String>, folder: String, make: Boolean) -> Unit = { _, _, _ -> }

    /** Whether what moves is code that other files name, so that [follows] is asked. */
    internal var hasCode: (paths: List<String>) -> Boolean = { false }

    /** Whether packages, imports and includes change with it. */
    var follows: Boolean by state(true)

    private var listing by state(false)
    private var busy = false

    /** Asks for the folder that [paths] are to go to. */
    fun open(paths: List<String>) {
        query = ""
        refused = null
        into = null
        moving = paths
        listing = true
        launch {
            try {
                list()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refused = failure.message ?: "The project could not be listed"
            } finally {
                listing = false
            }
        }
    }

    /** Asks whether [paths] are to go to [folder]; nothing where they [cannot][canGo]. */
    fun ask(paths: List<String>, folder: String) {
        if (!canGo(paths, folder)) return
        refused = null
        into = folder
        moving = paths
    }

    /** The others have moved: the question is about [paths] now. */
    internal fun only(paths: List<String>) {
        if (moving.isNotEmpty()) moving = paths
    }

    /** Leaves everything where it is. */
    fun close() {
        moving = emptyList()
        into = null
    }

    /** The folders that what is asked about can go to and that match what was typed, the best first. */
    fun folders(): List<FileMatch> {
        val paths = moving.ifEmpty { return emptyList() }
        val top = FileIndex.File(index.root, nameOf())
        return FileSearch.find(query.trim(), (listOf(top) + index.folders).filter { canGo(paths, it.path) }, MOST)
    }

    /** The folder that what was typed would make in the project, by its path there, or `null` where it names none that is new. */
    val newFolder: String?
        get() {
            val typed = query.trim()
            if (listing || FileNames.problem(typed, nested = true) != null) return null
            val path = FileNames.path(index.root, typed)
            // A folder cannot go into one that would be made in itself.
            if (moving.isEmpty() || moving.any { path == it || PathText.isInside(path, it) }) return null
            return if (index.folders.any { it.path == path }) null else path.substring(index.root.trimEnd('/', '\\').length + 1)
        }

    /** Moves what is asked about to [folder], which is made first with [make]; what is against it stays in the question. */
    fun choose(folder: String, make: Boolean = false) {
        // What is there already stays.
        val paths = moving.filter { PathText.parent(it) != PathText.normalize(folder) }
        if (busy || paths.isEmpty()) return
        busy = true
        refused = null
        launch {
            try {
                move(paths, folder, make)
                close()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refused = failure.message ?: "The disk refused"
            } finally {
                busy = false
            }
        }
    }

    // The first of the list, or the new folder where nothing has that name.
    private fun chooseFirst() {
        val first = folders().firstOrNull()
        val new = newFolder
        if (first != null) choose(first.file.path) else if (new != null) choose(FileNames.path(index.root, new), make = true)
    }

    override fun render(): Element {
        val paths = moving
        val target = into
        val typed = query
        val against = refused
        val waits = listing
        val asks = paths.isNotEmpty()
        val code = asks && !waits && hasCode(paths)
        val along = follows
        val phone = windowSizeClass() == SizeClass.Compact
        val name = called(paths)
        val they = if (paths.size > 1) "They" else "It"
        return div {
            popover(asks && target == null, onClose = { close() }, Placement.Top) {
                val palette = theme.palette
                val found = folders()
                val new = newFolder
                id("moveTo")
                val size = windowSize()
                col(); gap(4.px); p(6.px); w(minOf(560f, size.width - 16f).coerceAtLeast(0f).px)
                bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
                role(Role.Dialog); label("Move $name")
                onKeyDown { event ->
                    when (event.key) {
                        Keys.Down -> event.window.focusNext()
                        Keys.Up -> event.window.focusPrevious()
                        else -> event.propagate()
                    }
                }
                text("Move $name") { px(6.px); pt(2.px); textSize(12.px); medium(); textColor(palette.textMuted); maxLines(1); ellipsis() }
                textField(typed, "Folder to move to, or a path for a new one", style = { includeComposition(); id("moveQuery"); onSubmit { chooseFirst() } }) {
                    query = it
                    refused = null
                }
                if (against != null) text(against) { px(6.px); py(4.px); textSize(12.px); textColor(palette.danger) }
                div {
                    id("moveList"); col(); overflowYScroll(); maxH(400.px)
                    if (found.isEmpty() && new == null) text(if (waits) "Listing the project…" else "No matching folder") { px(10.px); py(8.px); textColor(palette.textMuted) }
                    for ((i, match) in found.withIndex()) {
                        line(this, match.file.path, "Move to ${match.file.relative}", i == 0, phone, { choose(match.file.path) }) {
                            div { row(); minW(0.px); overflowHidden(); marked(this, match.file.relative, match.positions, 0, palette) }
                        }
                    }
                    if (new != null) line(this, "newFolder", "Move to the new folder $new", found.isEmpty(), phone, { choose(FileNames.path(index.root, new), make = true) }) {
                        text("New folder") { shrink0() }
                        text(new) { medium(); maxLines(1); ellipsis(); minW(0.px) }
                    }
                }
                if (code) followsBox(this, along) { px(6.px); py(4.px); minH(if (phone) 44.px else 0.px) }
            }.motion(theme.motion.dialog)
            dialog(asks && target != null, onClose = { close() }, title = "Move $name?") {
                if (target == null) return@dialog
                val palette = theme.palette
                id("moveFile")
                text(if (target == index.root) "$they will go to ${nameOf()} itself." else "$they will go to ${target.substring(index.root.trimEnd('/', '\\').length + 1)}.")
                if (code) followsBox(this, along) {}
                if (against != null) text(against) { textColor(palette.danger) }
                div {
                    row(); gap(8.px); justifyEnd(); wrap()
                    button("Cancel") { id("moveCancel"); onClick { close() } }
                    button("Move", ButtonVariant.Primary) { id("moveConfirm"); autoFocus(); onClick { choose(target) } }
                }
            }
        }
    }

    private fun followsBox(box: Div, on: Boolean, style: Div.() -> Unit) {
        // A click leaves the focus where Enter moves the file.
        box.checkbox(on, "Change packages and imports to match", style = { id("moveFollows"); keepFocus(); style() }) { follows = it }
    }

    private fun line(list: Div, key: String, name: String, first: Boolean, phone: Boolean, press: () -> Unit, cells: Div.() -> Unit) {
        val palette = theme.palette
        list.div {
            id(key)
            row(); itemsCenter(); gap(10.px); h(if (phone) 44.px else 30.px); shrink0(); px(10.px); rounded(4.px); minW(0.px)
            cursorPointer(); focusable(); role(Role.MenuItem); label(name)
            // What Enter in the field takes.
            if (first) bg(palette.surfaceHover)
            hover { bg(palette.surfaceHover) }
            focusVisible { bg(palette.surfaceHover) }
            cells()
            onClick { press() }
        }
    }

    companion object {
        // Not every folder of a large project becomes elements: whoever has more types a letter.
        private const val MOST = 200

        /** Whether [paths] can go to [folder]: not where all of them are already, and not into one of themselves. */
        fun canGo(paths: List<String>, folder: String): Boolean =
            paths.none { folder == it || PathText.isInside(folder, it) } && PathText.normalize(folder).let { to -> paths.any { PathText.parent(it) != to } }
    }
}

/**
 * What the mouse pulls through the project's [tree] to another folder: the name beside the
 * pointer, and [into], the folder that would get it. A view of its own, so that a move of the
 * mouse draws nothing else again. A finger scrolls the tree instead; it has the menu's "Move…".
 *
 * A press on a row pulls what it [carries], which is called [called]. [drop] gets what was let
 * go and the folder under it, [unfold] a folder that the mouse rests on.
 */
internal class TreePull(
    private val tree: ProjectTree,
    private val called: (paths: List<String>) -> String,
    private val carries: (path: String) -> List<String>,
    private val unfold: (folder: String) -> Unit,
    private val drop: (paths: List<String>, folder: String) -> Unit,
) : View() {
    /** The folder that would get what is pulled if the mouse let go now, or `null`. */
    var into: String? by state(null)
        private set

    private var name: String? by state(null)
    private var at: Point by state(Point.Zero)

    // The row under the mouse, what a press on one carries and where that was, and whether the mouse is over the tree.
    private var under: String? = null
    private var pressed: List<String> = emptyList()
    private var pressedAt = Point.Zero
    private var inside = false
    private var resting: String? = null
    private var unfolding: Job? = null

    /** The mouse came over the row of [path] or left it, also because the rows moved under it. */
    fun over(path: String, isOver: Boolean) {
        if (isOver) under = path else if (under == path) under = null
        if (name != null) aim()
    }

    /** Follows the mouse from a press on a row of the tree in [box], which gets the colour [ground] where the project's own folder is the one meant. */
    fun follow(box: Div, ground: Color) {
        if (into == tree.root) box.bg(ground)
        box.onMouseDown { event ->
            pressed = under?.takeIf { event.button == MouseButton.Left && event.pointer != PointerKind.Touch }?.let(carries).orEmpty()
            pressedAt = event.position
            event.propagate()
        }
        box.onMouseMove { event ->
            if (!event.isDragging || pressed.isEmpty()) return@onMouseMove event.propagate()
            val far = maxOf(abs(event.position.x - pressedAt.x), abs(event.position.y - pressedAt.y))
            // A hand that clicks moves a little, too.
            if (name == null && far < SLOP) return@onMouseMove
            name = called(pressed)
            at = event.position
            inside = event.bounds.contains(event.position)
            aim()
        }
        box.onMouseUp { event ->
            val paths = pressed
            val folder = into
            end()
            if (folder != null) drop(paths, folder) else event.propagate()
        }
        box.onPressCancel { end() }
        box.onKeyDown { event -> if (event.key == Keys.Escape && name != null) end() else event.propagate() }
    }

    private fun end() {
        pressed = emptyList()
        name = null
        into = null
        rest(null)
    }

    // The folder under the mouse, or the one of the file there; past the last row the project itself.
    private fun aim() {
        val paths = pressed.ifEmpty { return }
        val row = under
        val isFolder = row != null && tree.entryAt(row)?.isDirectory == true
        // On one of themselves they are where they were taken from.
        val folder = if (!inside || row in paths) null else if (row == null) tree.root else if (isFolder) row else PathText.parent(row) ?: tree.root
        into = folder?.takeIf { FileMover.canGo(paths, it) }
        rest(row.takeIf { inside && isFolder && row !in paths && !tree.isExpanded(row) })
    }

    // A folded folder opens when the mouse rests on it, to reach what is in it.
    private fun rest(folder: String?) {
        if (folder == resting) return
        resting = folder
        unfolding?.cancel()
        unfolding = if (folder == null) null else launch {
            delay(UNFOLD_MILLIS)
            if (!tree.isExpanded(folder)) unfold(folder)
        }
    }

    override fun render(): Element {
        val shown = name
        val place = at
        return div {
            // The window's corner, from which the pointer's place is counted, and its width: in
            // a box of none a name breaks at its first space.
            absolute(); left(0.px); top(0.px); right(0.px)
            if (shown != null) div {
                val palette = theme.palette
                // Right of the pointer and under it, where it hides neither the arrow nor the row.
                absolute(); left((place.x + 14f).px); top((place.y + 10f).px)
                px(8.px); py(3.px); bg(palette.surface); border(1.px); borderColor(palette.border); rounded(4.px); shadowMd()
                text(shown) { textSize(12.px); maxLines(1) }
            }
        }
    }

    private companion object {
        const val SLOP = 5f
        const val UNFOLD_MILLIS = 700L
    }
}
