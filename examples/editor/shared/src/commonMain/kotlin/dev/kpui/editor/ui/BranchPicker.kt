package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.FileIndex
import dev.kpui.editor.model.FileSearch
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitBranch
import dev.kpui.editor.model.GitStatus
import dev.kpui.editor.model.GitWorktree
import dev.kpui.editor.model.PathText
import kotlinx.coroutines.CancellationException

/**
 * The branches of the project at [root], to go to one by a few letters of its name or to make
 * one with the name that was typed, as the list behind IntelliJ's branch widget does
 * (Ctrl+Shift+B). What else can be done with a branch (merge it into the current one, rebase the
 * current one onto it, check it out in a folder of its own, rename it, delete it, here or on its remote) stands behind the dots of its line, or the right arrow key. What Git has
 * against it is said in the list, which stays open then.
 */
class BranchPicker internal constructor(private val git: Git, private val root: String) : View() {
    /** Whether the list shows. */
    var isOpen: Boolean by state(false)
        private set

    /** The branches, those here before those that only a remote has; empty until Git has said them. */
    var branches: List<GitBranch> by state(emptyList())
        private set

    /** The folders in which a branch is checked out, this project's among them. */
    var folders: List<GitWorktree> by state(emptyList())
        private set

    /** What is looked for, or the name for a new branch. */
    var query: String by state("")

    /** Why the last choice did not work, or `null`. */
    var refused: String? by state(null)
        private set

    /** What the last command did, until the next one. */
    var done: String? by state(null)
        private set

    /** The branch whose commands show in place of the list, or `null`. */
    var chosen: GitBranch? by state(null)
        private set

    /** Whether Git is at work on a command from here. */
    var busy: Boolean by state(false)
        private set

    /** Writes what is unsaved, which belongs to the branch that is left; says why it cannot, or `null`. */
    internal var save: suspend () -> String? = { null }

    /** Called when the project is on another branch, or its files are others. */
    internal var onChanged: () -> Unit = {}

    /** Called when a merge or a rebase stopped at files that both branches changed. */
    internal var onConflict: () -> Unit = {}

    /** Called to show the commits of a branch. */
    internal var onLog: (GitBranch) -> Unit = {}

    /** Called to open the project that is in the folder of another branch; `null` where only this one can be shown. */
    internal var onOpen: ((project: String) -> Unit)? = null

    // The new name for [chosen] while it is typed, and what has to be answered before a command is done.
    private var newBranchName: String? by state(null)
    private var question: Question? by state(null)

    // The folder for [chosen] while it is typed, and the new branch in it, which the current one needs; empty for none.
    private var newFolder: String? by state(null)
    private var branchInFolder by state("")
    private val field = FocusHandle()

    // Said yes to, [act] does it; [key] names the command that asks.
    private class Question(val key: String, val text: String, val yes: String, val act: () -> Unit)

    private class Match(val branch: GitBranch, val positions: IntArray)

    /** Shows the list and reads the branches again. */
    fun open() {
        query = ""
        refused = null
        done = null
        leave()
        isOpen = true
        read()
    }

    private fun read() {
        launch {
            try {
                val all = git.branches(root)
                val followed = all.mapNotNullTo(HashSet()) { it.upstream }
                // One that a branch here follows is the same line of work a second time.
                branches = all.filter { !it.isRemote } + all.filter { it.isRemote && it.name !in followed }
                folders = if (git.hasWorktrees) git.worktrees(root) else emptyList()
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

    /** The other folder in which [branch] is checked out, where Git lets nobody check it out here; or `null`. */
    fun folderOf(branch: GitBranch): GitWorktree? = if (branch.isRemote) null else folders.firstOrNull { it.branch == branch.name && !it.isCurrent && !it.isGone }

    /** Goes to [branch]: where it is checked out in a folder of its own, to that. */
    fun choose(branch: GitBranch) {
        val folder = folderOf(branch)
        if (branch.isCurrent) close() else if (folder != null) open(folder) else work {
            (save() ?: git.switch(root, branch)).also { if (it == null) close() }
        }
    }

    /** Makes the branch [name] and goes to it. */
    fun create(name: String) = work { (save() ?: git.createBranch(root, name)).also { if (it == null) close() } }

    /** Opens the project in the folder [tree]. */
    fun open(tree: GitWorktree) {
        val open = onOpen ?: run {
            refused = "${tree.branch ?: tree.commit.take(8)} is checked out in ${tree.folder}"
            return
        }
        close()
        open(tree.project)
    }

    // Beside the repository's own folder and named after it, so that the two are found together.
    private fun folderFor(name: String): String {
        val main = folders.firstOrNull { it.isMain }?.folder ?: folders.firstOrNull { it.isCurrent }?.folder ?: root
        val last = name.replace(Regex("[^\\p{L}\\p{N}._-]+"), "-").trim('-')
        return PathText.child(PathText.parent(main) ?: main, PathText.name(main) + if (last.isEmpty()) "" else "-$last")
    }

    // Asks for the folder in which [branch] is to be checked out.
    private fun askForFolder(branch: GitBranch) {
        branchInFolder = ""
        newFolder = folderFor(if (branch.isCurrent) "" else if (branch.isRemote) branch.name.substringAfter('/') else branch.name)
    }

    /**
     * Checks [branch] out in the new folder [folder] and opens the project there; with a [name] a
     * new branch that starts at it. What is changed here and in no commit stays here.
     */
    fun checkOutBeside(branch: GitBranch, folder: String, name: String? = null) = work {
        val path = PathText.normalize(folder.trim())
        if (branch.isCurrent && name == null) return@work "The new folder needs a branch of its own"
        git.addWorktree(root, path, branch, name)?.let { return@work it }
        val tree = git.worktrees(root).also { folders = it }.firstOrNull { it.folder == path || it.branch == (name ?: branch.name) && !it.isCurrent }
        if (tree != null && onOpen != null) open(tree) else listAgain("Checked ${name ?: branch.name} out in $path")
        null
    }

    /** Deletes the folder of [tree], whose branch stays; asks first where files in it are in no commit, and does it then when [sure]. */
    fun deleteFolder(tree: GitWorktree, sure: Boolean = false): Unit = work {
        val changed = if (sure || tree.isGone) 0 else git.files(tree.folder)?.changes?.size ?: 0
        if (changed > 0) {
            val files = if (changed == 1) "1 file in it is" else "$changed files in it are"
            question = Question("deleteFolder", "$files changed or new, in no commit, and lost with ${tree.folder}.", "Delete anyway") { deleteFolder(tree, sure = true) }
            return@work null
        }
        git.removeWorktree(root, tree, changesToo = sure) ?: listAgain("Deleted ${tree.folder}")
    }

    /** Shows what can be done with [branch] in place of the list. */
    fun commands(branch: GitBranch) {
        if (busy) return
        leave()
        refused = null
        done = null
        chosen = branch
    }

    /** Shows the list again. */
    fun back() {
        leave()
        refused = null
        field.focus()
    }

    private fun leave() {
        chosen = null
        newBranchName = null
        newFolder = null
        question = null
    }

    /** Merges [branch] into the current one; one that stops at a conflict goes on where the commit is made. */
    fun merge(branch: GitBranch) = work {
        val before = git.files(root)
        // Git would say the same in more words, and the merge that waits is not this one.
        waiting(before)?.let { return@work it }
        val against = save() ?: git.merge(root, branch)
        val now = git.files(root)
        if (against != null && now?.merging == true) {
            close()
            onConflict()
            return@work null
        }
        if (against != null) return@work against
        listAgain(if (now?.commit == before?.commit) "${branch.name} has nothing new" else "Merged ${branch.name} into ${now?.branch}")
    }

    private fun waiting(status: GitStatus?): String? = status?.waitsFor?.let { if (status.rebasing != null) "A rebase waits for its next commit already" else "A $it waits to be committed already" }

    /**
     * Puts the commits of the current branch on top of [branch]; asks first where some of them are
     * pushed already, and does it then when [sure]. One that stops at a conflict goes on where the
     * commits are made.
     */
    fun rebase(branch: GitBranch, sure: Boolean = false): Unit = work {
        val before = git.files(root)
        waiting(before)?.let { return@work it }
        val pushed = if (sure) 0 else git.replacedBy(root, branch)
        if (pushed > 0) {
            val (are, they) = if (pushed == 1) "1 commit of ${before?.branch} is" to "It" else "$pushed commits of ${before?.branch} are" to "They"
            question = Question("rebase", "$are on ${before?.upstream} already. $they will be replaced by new ones, and the next push has to replace them there, too.", "Rebase anyway") { rebase(branch, sure = true) }
            return@work null
        }
        val against = save() ?: git.rebase(root, branch)
        val now = git.files(root)
        if (against != null && now?.rebasing != null) {
            close()
            onConflict()
            return@work null
        }
        if (against != null) return@work against
        listAgain(if (now?.commit == before?.commit) "${now?.branch} is on top of ${branch.name} already" else "Put ${now?.branch} on top of ${branch.name}")
    }

    /** Gives [branch] the name [name]. */
    fun rename(branch: GitBranch, name: String) = work {
        val now = name.trim().replace(' ', '-')
        if (now.isEmpty() || now == branch.name) return@work listAgain(null)
        git.renameBranch(root, branch, now) ?: listAgain("${branch.name} is $now now")
    }

    /**
     * Deletes [branch]; asks first where commits would be lost with it, and always for one that a
     * remote has, which others may work with. Does it then when [sure].
     */
    fun delete(branch: GitBranch, sure: Boolean = false): Unit = work {
        val lost = if (sure) 0 else git.onlyOn(root, branch)
        if (!sure && (branch.isRemote || lost > 0)) {
            val gone = if (lost == 0) null else "${if (lost == 1) "1 commit is" else "$lost commits are"} on no other branch, and lost with this one."
            val all = if (branch.isRemote) "${branch.name} goes away for everybody who works with it." else null
            question = Question("delete", listOfNotNull(all, gone).joinToString(" "), if (gone == null) "Delete" else "Delete anyway") { delete(branch, sure = true) }
            return@work null
        }
        git.deleteBranch(root, branch) ?: listAgain("Deleted ${branch.name}")
    }

    // Back to the list, which Git reads once more; says nothing against it.
    private fun listAgain(said: String?): String? {
        back()
        done = said
        read()
        return null
    }

    private fun work(command: suspend () -> String?) {
        if (busy) return
        refused = null
        done = null
        busy = true
        launch {
            try {
                refused = command()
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
        val result = done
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
                val branch = chosen
                onKeyDown { event ->
                    when (event.key) {
                        Keys.Down -> event.window.focusNext()
                        Keys.Up -> event.window.focusPrevious()
                        Keys.Escape -> if (chosen != null) back() else event.propagate()
                        else -> event.propagate()
                    }
                }
                if (branch == null) {
                    text(if (working) "Working…" else "Git branches") { px(6.px); pt(2.px); textSize(12.px); medium(); textColor(palette.textMuted) }
                    textField(typed, "Branch to go to, or a name for a new one", style = {
                        id("branchQuery"); trackFocus(field)
                        onSubmit {
                            // Read here and not above: Enter can come before the next frame.
                            val first = matches().firstOrNull()?.branch
                            val new = newName
                            if (first != null) choose(first) else if (new != null) create(new)
                        }
                    }) {
                        query = it
                        refused = null
                        done = null
                    }
                } else div {
                    row(); itemsCenter(); gap(4.px)
                    button("‹", ButtonVariant.Ghost) {
                        id("branchBack"); label("All branches"); size(if (phone) 44.px else 26.px); textSize(18.px); shrink0(); onClick { back() }
                    }
                    text(branch.name) { medium(); maxLines(1); ellipsis(); flex1(); minW(0.px) }
                    if (working) text("Working…") { px(6.px); textSize(12.px); textColor(palette.textMuted); shrink0() }
                }
                if (against != null) div {
                    id("branchProblem"); px(6.px); py(4.px); maxH(160.px); overflowYScroll()
                    selectableText(against) { textColor(palette.danger); textSize(12.px); wFull() }
                }
                if (against == null && result != null) text(result) { px(6.px); py(4.px); textSize(12.px); textColor(palette.textMuted) }
                if (branch == null) list(this, found, name, phone) else commandsOf(this, branch, phone)
            }.motion(theme.motion.dialog)
        }
    }

    private fun list(box: Div, found: List<Match>, name: String?, phone: Boolean) {
        val palette = theme.palette
        val working = busy
        box.div {
            id("branchList"); col(); overflowYScroll(); maxH(400.px)
            for ((i, match) in found.take(MOST).withIndex()) {
                val branch = match.branch
                line(this, "branch:" + branch.name, "Go to ${branch.name}", first = i == 0, phone, enabled = !working, press = { choose(branch) }, more = { commands(branch) }) {
                    div {
                        size(14.px); shrink0()
                        if (branch.isCurrent) icon(Icons.Check) { size(14.px); stroke(2.5f); color(palette.accent) }
                    }
                    div {
                        row(); minW(0.px); overflowHidden()
                        if (branch.isCurrent) medium()
                        marked(this, branch.name, match.positions, 0, palette)
                    }
                    spacer()
                    folderOf(branch)?.let { tree -> text("in " + PathText.name(tree.folder)) { textColor(palette.textMuted); textSize(12.px); maxLines(1); ellipsis(); minW(0.px) } }
                    text(branch.age) { textColor(palette.textMuted); textSize(12.px); maxLines(1); shrink0() }
                }
            }
            // One that a commit is checked out in has no line of a branch.
            if (query.isBlank()) for (tree in folders) if (tree.branch == null && !tree.isCurrent && !tree.isGone) {
                line(this, "folder:" + tree.folder, "Open ${tree.folder}", first = false, phone, enabled = !working, press = { open(tree) }) {
                    div { size(14.px); shrink0() }
                    text(tree.commit.take(8)) { maxLines(1) }
                    spacer()
                    text("in " + PathText.name(tree.folder)) { textColor(palette.textMuted); textSize(12.px); maxLines(1); ellipsis(); minW(0.px) }
                }
            }
            if (name != null) line(this, "newBranch", "New branch $name", first = found.isEmpty(), phone, enabled = !working, press = { create(name) }) {
                div { size(14.px); shrink0(); center(); text("+") { textColor(palette.textMuted) } }
                text("New branch") { shrink0() }
                text(name) { medium(); maxLines(1); ellipsis(); minW(0.px) }
            }
        }
    }

    // What can be done with one branch; a new name and the question about lost commits come in its place.
    private fun commandsOf(box: Div, branch: GitBranch, phone: Boolean) {
        val palette = theme.palette
        val working = busy
        val typed = newBranchName
        val asked = question
        val high = if (phone) 44.px else 30.px
        if (typed != null) {
            box.textField(typed, "New name", style = { id("branchName"); autoFocus(); onSubmit { rename(branch, newBranchName.orEmpty()) } }) { newBranchName = it }
            if (branch.upstream != null) box.text("${branch.upstream} keeps its name.") { px(6.px); textSize(12.px); textColor(palette.textMuted) }
            box.div {
                row(); gap(8.px); justifyEnd(); p(4.px)
                button("Cancel") { id("renameCancel"); h(high); onClick { newBranchName = null } }
                button("Rename", ButtonVariant.Primary) { id("renameYes"); h(high); enabled(!working); onClick { rename(branch, newBranchName.orEmpty()) } }
            }
            return
        }
        if (asked != null) {
            // Enter on "Delete" that is held a little long must not answer this too.
            box.text(asked.text) { px(6.px); py(4.px) }
            box.div {
                row(); gap(8.px); justifyEnd(); p(4.px)
                button("Cancel") { id("${asked.key}Cancel"); h(high); autoFocus(); onClick { question = null } }
                button(asked.yes, ButtonVariant.Danger) { id("${asked.key}Yes"); h(high); enabled(!working); onClick { asked.act() } }
            }
            return
        }
        val folder = newFolder
        if (folder != null) {
            val isNew = branch.isCurrent
            fun go() = checkOutBeside(branch, newFolder.orEmpty(), branchInFolder.trim().replace(' ', '-').ifEmpty { null })
            if (isNew) {
                box.text("Name of the new branch") { px(6.px); pt(4.px); textSize(12.px); textColor(palette.textMuted) }
                box.textField(branchInFolder, "Starts at ${branch.name}", style = { id("folderBranch"); autoFocus(); onSubmit { go() } }) {
                    // The folder follows the name until somebody writes another.
                    if (newFolder == folderFor(branchInFolder)) newFolder = folderFor(it)
                    branchInFolder = it
                }
            }
            box.text("Folder") { px(6.px); pt(4.px); textSize(12.px); textColor(palette.textMuted) }
            box.textField(folder, "Folder that is not there yet", style = { id("folderPath"); if (!isNew) autoFocus(); onSubmit { go() } }) { newFolder = it }
            box.div {
                row(); gap(8.px); justifyEnd(); p(4.px)
                button("Cancel") { id("folderCancel"); h(high); onClick { newFolder = null } }
                button("Check out", ButtonVariant.Primary) { id("folderYes"); h(high); enabled(!working && folder.isNotBlank() && (!isNew || branchInFolder.isNotBlank())); onClick { go() } }
            }
            return
        }
        val current = branches.firstOrNull { it.isCurrent }?.name
        val tree = folderOf(branch)
        fun command(key: String, name: String, first: Boolean = false, press: () -> Unit) =
            line(box, key, name, first, phone, enabled = !working, press = press, focused = first) { text(name) { maxLines(1); ellipsis(); minW(0.px) } }
        if (!branch.isCurrent) {
            command("goTo", if (tree == null) "Go to this branch" else "Open ${tree.folder}", first = true) { choose(branch) }
            // A commit without a branch can take one in as well, and has no name.
            command("merge", "Merge into ${current ?: "the current commit"}") { merge(branch) }
            if (current != null) command("rebase", "Rebase $current onto ${branch.name}") { rebase(branch) }
        }
        if (git.hasWorktrees && tree == null) command("beside", if (branch.isCurrent) "New branch in a folder of its own…" else "Check out in a folder of its own…") { askForFolder(branch) }
        command("log", "Show its commits", first = branch.isCurrent) {
            close()
            onLog(branch)
        }
        if (!branch.isRemote) command("rename", "Rename…") { newBranchName = branch.name }
        if (tree != null && !tree.isMain) command("deleteFolder", "Delete the folder ${PathText.name(tree.folder)}…") { deleteFolder(tree) }
        // Git keeps a branch that is checked out somewhere.
        if (!branch.isRemote && !branch.isCurrent && tree == null) command("delete", "Delete") { delete(branch) }
        // The list has no line for a branch of a remote that one here follows. A new branch that was
        // started at "origin/main" follows that one too, but it is not its own.
        val there = if (branch.isRemote) branch else branch.upstream?.takeIf { it.endsWith("/" + branch.name) }?.let { GitBranch(it, isRemote = true) }
        if (there != null) command("deleteThere", "Delete ${there.name}…") { delete(there) }
    }

    private fun line(list: Div, key: String, name: String, first: Boolean, phone: Boolean, enabled: Boolean, press: () -> Unit, more: (() -> Unit)? = null, focused: Boolean = false, cells: Div.() -> Unit) {
        val palette = theme.palette
        list.div {
            id(key)
            row(); itemsCenter(); gap(10.px); h(if (phone) 44.px else 30.px); shrink0(); px(10.px); rounded(4.px); minW(0.px)
            cursorPointer(); focusable(); enabled(enabled); role(Role.MenuItem); label(name)
            // What Enter in the field takes.
            if (first) bg(palette.surfaceHover)
            hover { bg(palette.surfaceHover) }
            focusVisible { bg(palette.surfaceHover) }
            if (focused) autoFocus()
            cells()
            onClick { press() }
            if (more != null) {
                pr(if (phone) 0.px else 4.px)
                onKeyDown { event -> if (event.key == Keys.Right) more() else event.propagate() }
                button("⋯", ButtonVariant.Ghost) {
                    id("more"); label("More for " + key.substringAfter(':')); tooltip("Merge, rebase, another folder, commits, rename, delete")
                    if (phone) size(44.px) else { w(28.px); h(24.px) }
                    shrink0(); enabled(enabled); onClick { more() }
                    // The arrow keys go from branch to branch; the one to the right does the same as this.
                    focusable(false)
                }
            }
        }
    }

    private companion object {
        // Not every branch of a large project becomes elements: whoever has more types a letter.
        const val MOST = 200
    }
}
