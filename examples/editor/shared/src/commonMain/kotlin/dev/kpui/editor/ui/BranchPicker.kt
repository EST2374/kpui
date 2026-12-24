package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.FileIndex
import dev.kpui.editor.model.FileSearch
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitBranch
import kotlinx.coroutines.CancellationException

/**
 * The branches of the project at [root], to go to one by a few letters of its name or to make
 * one with the name that was typed, as the list behind IntelliJ's branch widget does
 * (Ctrl+Shift+B). What Git has against it is said in the list, which stays open then.
 */
class BranchPicker internal constructor(private val git: Git, private val root: String) : View() {
    /** Whether the list shows. */
    var isOpen: Boolean by state(false)
        private set

    /** The branches, those here before those that only a remote has; empty until Git has said them. */
    var branches: List<GitBranch> by state(emptyList())
        private set

    /** What is looked for, or the name for a new branch. */
    var query: String by state("")

    /** Why the last choice did not work, or `null`. */
    var refused: String? by state(null)
        private set

    /** Whether Git is on its way to another branch. */
    var busy: Boolean by state(false)
        private set

    /** Writes what is unsaved, which belongs to the branch that is left; says why it cannot, or `null`. */
    internal var save: suspend () -> String? = { null }

    /** Called when the project is on another branch. */
    internal var onChanged: () -> Unit = {}

    private class Match(val branch: GitBranch, val positions: IntArray)

    /** Shows the list and reads the branches again. */
    fun open() {
        query = ""
        refused = null
        isOpen = true
        launch {
            try {
                val all = git.branches(root)
                val followed = all.mapNotNullTo(HashSet()) { it.upstream }
                // One that a branch here follows is the same line of work a second time.
                branches = all.filter { !it.isRemote } + all.filter { it.isRemote && it.name !in followed }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refused = failure.message ?: "Git could not be asked"
            }
        }
    }

    /** Hides the list. */
    fun close() {
        isOpen = false
    }

    // The branches that match what was typed: all of them in Git's order, or the best first.
    private fun matches(): List<Match> {
        val typed = query.trim()
        if (typed.isEmpty()) return branches.map { Match(it, IntArray(0)) }
        return branches.mapNotNull { branch -> FileSearch.match(typed, FileIndex.File(branch.name, branch.name))?.let { it to branch } }
            .sortedByDescending { it.first.score }.map { (match, branch) -> Match(branch, match.positions) }
    }

    /** The name that what was typed would give a new branch, or `null` where there is such a branch. */
    val newName: String?
        get() = query.trim().replace(' ', '-').takeIf { name -> name.isNotEmpty() && branches.none { it.name == name } }

    /** Goes to [branch]. */
    fun choose(branch: GitBranch) {
        if (branch.isCurrent) close() else go { git.switch(root, branch) }
    }

    /** Makes the branch [name] and goes to it. */
    fun create(name: String) = go { git.createBranch(root, name) }

    private fun go(command: suspend () -> String?) {
        if (busy) return
        refused = null
        busy = true
        launch {
            try {
                refused = save() ?: command()
                if (refused == null) close()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refused = failure.message ?: "Git could not be asked"
            } finally {
                busy = false
            }
            onChanged()
        }
    }

    override fun render(): Element {
        val shown = isOpen
        val typed = query
        val phone = windowSizeClass() == SizeClass.Compact
        val against = refused
        val working = busy
        return div {
            popover(shown, onClose = { close() }, Placement.Top) {
                val palette = theme.palette
                val found = if (shown) matches() else emptyList()
                val name = newName
                id("branches")
                val size = windowSize()
                col(); gap(4.px); p(6.px); w(minOf(560f, size.width - 16f).coerceAtLeast(0f).px)
                bg(palette.surface); border(1.px); borderColor(palette.border); rounded(8.px); shadowMd()
                role(Role.Dialog); label("Git branches")
                onKeyDown { event ->
                    when (event.key) {
                        Keys.Down -> event.window.focusNext()
                        Keys.Up -> event.window.focusPrevious()
                        else -> event.propagate()
                    }
                }
                text(if (working) "Working…" else "Git branches") { px(6.px); pt(2.px); textSize(12.px); medium(); textColor(palette.textMuted) }
                textField(typed, "Branch to go to, or a name for a new one", style = {
                    id("branchQuery")
                    onSubmit {
                        // Read here and not above: Enter can come before the next frame.
                        val first = matches().firstOrNull()?.branch
                        val new = newName
                        if (first != null) choose(first) else if (new != null) create(new)
                    }
                }) {
                    query = it
                    refused = null
                }
                if (against != null) div {
                    id("branchProblem"); px(6.px); py(4.px); maxH(160.px); overflowYScroll()
                    selectableText(against) { textColor(palette.danger); textSize(12.px); wFull() }
                }
                div {
                    id("branchList"); col(); overflowYScroll(); maxH(400.px)
                    for ((i, match) in found.take(MOST).withIndex()) {
                        val branch = match.branch
                        line(this, "branch:" + branch.name, "Go to ${branch.name}", first = i == 0, phone, enabled = !working, press = { choose(branch) }) {
                            div {
                                size(14.px); shrink0()
                                if (branch.isCurrent) icon(Icons.Check) { size(14.px); stroke(2.5f); color(palette.accent) }
                            }
                            div {
                                row(); shrink0()
                                if (branch.isCurrent) medium()
                                marked(this, branch.name, match.positions, 0, palette)
                            }
                            spacer()
                            text(branch.age) { textColor(palette.textMuted); textSize(12.px); maxLines(1); shrink0() }
                        }
                    }
                    if (name != null) line(this, "newBranch", "New branch $name", first = found.isEmpty(), phone, enabled = !working, press = { create(name) }) {
                        div { size(14.px); shrink0(); center(); text("+") { textColor(palette.textMuted) } }
                        text("New branch") { shrink0() }
                        text(name) { medium(); maxLines(1); ellipsis(); minW(0.px) }
                    }
                }
            }.motion(theme.motion.dialog)
        }
    }

    private fun line(list: Div, key: String, name: String, first: Boolean, phone: Boolean, enabled: Boolean, press: () -> Unit, cells: Div.() -> Unit) {
        val palette = theme.palette
        list.div {
            id(key)
            row(); itemsCenter(); gap(10.px); h(if (phone) 44.px else 30.px); shrink0(); px(10.px); rounded(4.px); minW(0.px)
            cursorPointer(); focusable(); enabled(enabled); role(Role.MenuItem); label(name)
            // What Enter in the field takes.
            if (first) bg(palette.surfaceHover)
            hover { bg(palette.surfaceHover) }
            focusVisible { bg(palette.surfaceHover) }
            cells()
            onClick { press() }
        }
    }

    private companion object {
        // Not every branch of a large project becomes elements: whoever has more types a letter.
        const val MOST = 200
    }
}
