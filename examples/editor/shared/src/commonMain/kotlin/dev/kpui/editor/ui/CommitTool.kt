package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.ChangedLine
import dev.kpui.editor.model.EditorSettings
import dev.kpui.editor.model.FileDiff
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.GitCommitFile
import dev.kpui.editor.model.GitExchange
import dev.kpui.editor.model.GitStash
import dev.kpui.editor.model.GitStatus
import dev.kpui.editor.model.LeftOut
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.PictureFile
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.StateEnd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

/**
 * What goes into the next commit of the project at [root], in the place of its tree (Ctrl+K):
 * the files that changed, each with a tick, the message, and the button that commits. The file
 * that is selected shows what changed in it, beside the panel ([DiffView]). New files are not
 * ticked by themselves, as in IntelliJ; of a changed file single changes can stay out, each
 * with a tick of its own in the comparison; the message and the ticks stay while the panel is
 * closed. A push runs in the terminal ([inTerminal]), where Git can ask for a password; without
 * a terminal, as for a phone's project on a computer, Git does it here and says how it went.
 *
 * What is not ready for a commit can be put away ([stash]) and brought back from the list under the
 * files, which shows what is in each.
 */
class CommitTool internal constructor(private val fs: ProjectFs, private val git: Git, private val root: String) : View() {
    // What the comparison shows, and its buttons.
    private val compared: DiffSource = object : DiffSource {
        override val path: String? get() = shown ?: shownStashed?.path
        override val fontSize: Float get() = this@CommitTool.fontSize
        override val tabSize: Int get() = this@CommitTool.tabSize
        override fun close() = closeComparison()

        override val leftOut: LeftOut?
            get() {
                val path = shown ?: return null
                val now = status ?: return null
                // A file that is gone is so as a whole, and so is a merge.
                if (!git.splits || now.isWhole || now.changes[path] !in PARTED) return null
                if (!isTicked(path)) return comparison.diff?.let { LeftOut(it.changeStarts.toSet()) }
                return parted[path]?.out ?: LeftOut()
            }

        override fun choose(lines: List<ChangedLine>, go: Boolean) = tickLines(lines, go)

        override fun buttons(row: Div, height: Px) {
            if (shownStashed != null) row.text("put away") { textColor(theme.palette.textMuted); textSize(12.px); shrink0() }
            val path = shown ?: return
            val change = status?.changes?.get(path)
            if (change != null && change != GitChange.Untracked && status?.isWhole != true) row.button("Rollback…", ButtonVariant.Ghost) {
                id("rollbackFile"); h(height); shrink0(); onClick { asked = path }
            }
            if (change != GitChange.Deleted) row.button(if (path in unsolved) "Solve…" else "Open file", if (path in unsolved) ButtonVariant.Primary else ButtonVariant.Ghost) {
                id("openFile"); h(height); shrink0(); onClick { onOpen(path) }
            }
        }
    }

    /** What changed, with every new file on its own; `null` until Git has said it. */
    var status: GitStatus? by state(null)
        private set

    /** The message, as it is typed. */
    var message: String by state("")

    /** Whether the last commit is changed instead of making another. */
    var amend: Boolean by state(false)
        private set

    /** The file whose changes show, or `null`. */
    var shown: String? by state(null)
        private set

    /** What was put away in this repository, the last one first. */
    var stashes: List<GitStash> by state(emptyList())
        private set

    /** The one of [stashes] whose files show under it, or `null`. */
    var openStash: GitStash? by state(null)
        private set

    /** The files of [openStash], as far as Git has said them. */
    var stashedFiles: List<GitCommitFile> by state(emptyList())
        private set

    /** The one of [stashedFiles] whose changes show, or `null`. */
    var shownStashed: GitCommitFile? by state(null)
        private set

    /** Whether the changes of a file show, a changed one or one that was put away. */
    val isComparing: Boolean get() = shown != null || shownStashed != null

    /** Whether Git is at work on a command from here. */
    var busy: Boolean by state(false)
        private set

    /** Why the last command did not work, in Git's words mostly, or `null`. */
    var refused: String? by state(null)
        private set

    /** What the last command did, until the next one. */
    var done: String? by state(null)
        private set

    // The size of the code in the comparison, and how wide its tabs are.
    private var fontSize: Float by state(13f)
    private var tabSize: Int by state(4)

    /** Writes what is unsaved in the files about to be committed; says why one cannot be, or `null`. */
    internal var save: suspend (paths: List<String>) -> String? = { null }

    /** Called when the repository was changed from here. */
    internal var onChanged: () -> Unit = {}

    /** Called to show a file in the editor. */
    internal var onOpen: (path: String) -> Unit = {}

    /** Called to close the panel. */
    internal var onClose: () -> Unit = {}

    /** Runs a command that pushes or pulls in the terminal; `null` where there is none. */
    internal var inTerminal: ((command: String) -> Unit)? by state(null)

    /** Writes what is unsaved in any file, before a pull changes them; says why one cannot be, or `null`. */
    internal var saveAll: suspend () -> String? = { null }

    /** Called when the files may be others than before. */
    internal var onPulled: () -> Unit = {}

    /** What changed in the file [shown]; lies over the editors. */
    internal val comparison = DiffView(compared)

    // The ticks the user set or took away, by path.
    private var chosen: Map<String, Boolean> by state(emptyMap())

    // What stays out of the ticked files that go in with a part of their changes only, by path.
    private var parted: Map<String, Parted> by state(emptyMap())
    private var selected: Any? by state(null)
    private var folded: Set<Boolean> by state(emptySet())
    private var asked: String? by state(null)

    // The files in conflict that still have Git's marks in them.
    private var unsolved: Set<String> by state(emptySet())
    private var looking: Job? = null
    private var aborting: Boolean by state(false)
    private var forcing: Boolean by state(false)
    private var dropping: GitStash? by state(null)
    private var listing: Job? = null
    private var opening: Job? = null

    // Git takes a merge or a commit of a rebase as a whole, and does nothing else before it has it.
    private val GitStatus.waits: Boolean get() = waitsFor != null

    // Whether what is ticked goes into one commit with all that changed: a merge, or a commit that was applied here.
    private val GitStatus.isWhole: Boolean get() = waits && rebasing == null
    private val field = FocusHandle()
    private val list = FocusHandle()

    // The message of the last commit, while [amend] put it into the field.
    private var amended: String? = null
    private var comparing: Job? = null

    /** Whether the file at [path] goes into the commit. */
    fun isTicked(path: String): Boolean {
        val now = status ?: return false
        // Git commits a merge as a whole; only what it does not know can stay out.
        if (now.waits && now.changes[path] != GitChange.Untracked) return true
        return chosen[path] ?: (now.changes[path] != GitChange.Untracked)
    }

    /** Puts the files at [paths] into the commit with all that changed in them, or leaves them out. */
    fun tick(paths: Collection<String>, on: Boolean) {
        chosen = chosen + paths.associateWith { on }
        parted = parted - paths.toSet()
    }

    /** Whether only a part of what changed in the file at [path] goes into the commit. */
    fun isParted(path: String): Boolean = isTicked(path) && path in parted

    /** Puts the change of the file [shown] that starts at the line [start] of the committed text into the commit, or leaves it out. */
    fun tickChange(start: Int) {
        val diff = comparison.diff ?: return
        val out = compared.leftOut ?: return
        tickLines(List(diff.lineCount(start)) { ChangedLine(start, it) }, on = start in out.changes || start in out.lines)
    }

    /** Puts [lines] of what changed in the file [shown] into the commit, or leaves them out. */
    fun tickLines(lines: List<ChangedLine>, on: Boolean) {
        val path = shown ?: return
        val diff = comparison.diff ?: return
        val out = compared.leftOut ?: return
        leaveOut(path, diff, diff.choose(out, lines, on))
    }

    private fun leaveOut(path: String, diff: FileDiff, out: LeftOut) {
        tick(listOf(path), on = out.changes.size < diff.changeStarts.size)
        if (!out.isNothing && isTicked(path)) parted = parted + (path to Parted(diff, out))
    }

    // The choice among the changes of [path] once more, for what the file and the last commit are now.
    private fun chooseAgain(path: String) {
        val diff = comparison.diff ?: return
        val choice = parted[path] ?: return
        // Where the last commit has another text the lines say nothing any more; nothing goes in unasked.
        if (diff.old.toString() != choice.old) tick(listOf(path), false)
        else {
            // What a line of a change is, nobody can say once the change is another one: then it stays out.
            val (same, others) = choice.out.lines.keys.filter { it in diff.changeStarts }.partition { diff.texts(it) == choice.texts[it] }
            leaveOut(path, diff, LeftOut(choice.out.changes.filterTo(HashSet()) { it in diff.changeStarts } + others, choice.out.lines.filterKeys { it in same }))
        }
    }

    /** The files that go into the commit. */
    val ticked: List<String> get() = status?.changes?.keys.orEmpty().filter { isTicked(it) }.sorted()

    /** Puts the focus into the message. */
    fun focus() = field.focus()

    /** Takes over the editors' settings. */
    internal fun follow(settings: EditorSettings) {
        fontSize = settings.fontSize
        tabSize = settings.tabSize
    }

    /** Takes over what Git says now. */
    internal fun refresh(now: GitStatus?) {
        val merges = now?.isWhole == true && status?.waitsFor != now.waitsFor
        status = now
        val paths = now?.changes?.keys.orEmpty()
        chosen = chosen.filterKeys { it in paths }
        parted = if (now?.waits == true) emptyMap() else parted.filterKeys { now?.changes?.get(it) in PARTED }
        val path = shown
        if (path != null) show(path.takeIf { it in paths })
        if (now != null) readStashes()
        looking?.cancel()
        if (now == null || GitChange.Conflicted !in now.changes.values) unsolved = emptySet()
        else looking = launch {
            try {
                unsolved = unsolved(now)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Looked at again before the commit, which then says what is wrong.
            }
        }
        if (now != null && merges && message.isBlank()) launch {
            val text = try {
                fs.read(PathText.child(now.folder, "MERGE_MSG"))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ""
            }
            // The rest is comments that say what to do.
            if (message.isBlank()) message = text.lines().filterNot { it.startsWith('#') }.joinToString("\n").trim()
        }
    }

    /** Shows what changed in the file at [path]; `null` shows the editors again. */
    fun show(path: String?) {
        val same = path == shown
        if (path != null) shownStashed = null else if (shownStashed != null) return
        shown = path
        comparing?.cancel()
        val now = status
        if (path == null || now == null) {
            comparison.clear()
            return
        }
        selected = path
        // What it showed stays until the new text is there, so that a save does not flash.
        if (!same) comparison.clear()
        comparing = launch {
            val change = now.changes[path]
            comparison.compare(
                PathText.name(path), keepOpened = same,
                old = DiffSide({ committed(path, now) }, { if (isNew(path, now)) null else git.committedBytes(path, now) }),
                new = DiffSide(
                    { if (change == GitChange.Deleted) "" else fs.read(path) },
                    { if (change == GitChange.Deleted) null else fs.readBytes(path, PictureFile.MAX_BYTES) },
                ),
            )
            if (shown == path) chooseAgain(path)
        }
    }

    private suspend fun committed(path: String, now: GitStatus): String = if (isNew(path, now)) "" else git.committed(path, now).orEmpty()

    // The last commit has nothing of a new file, also where another of its name was there.
    private fun isNew(path: String, now: GitStatus): Boolean = now.changes[path] == GitChange.Untracked || now.changes[path] == GitChange.Added

    /** Shows the editors again in the place of what changed in a file. */
    fun closeComparison() {
        show(null)
        showStashed(null)
    }

    // Beside the status, which nobody waits for longer because of it.
    private fun readStashes() {
        listing?.cancel()
        listing = launch {
            try {
                stashes = git.stashes(root)
                // The same one says another age after a while.
                val still = stashes.firstOrNull { it.id == openStash?.id }
                if (still == null) open(null) else openStash = still
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A computer with an older editor knows of none.
                stashes = emptyList()
                open(null)
            }
        }
    }

    /** Shows the files of [stash] under it; `null` shows none. */
    fun open(stash: GitStash?) {
        if (stash == openStash) return
        openStash = stash
        stashedFiles = emptyList()
        showStashed(null)
        opening?.cancel()
        if (stash == null) return
        opening = launch {
            try {
                stashedFiles = stash.files(git, root).sortedBy { relative(it.path).lowercase() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refused = failure.message ?: "Git could not be asked"
            }
        }
    }

    /** Shows what was changed in [file], one of [stashedFiles]; `null` shows the editors again. */
    fun showStashed(file: GitCommitFile?) {
        val stash = openStash
        if (file == null || stash == null) {
            if (shownStashed == null) return
            shownStashed = null
            comparing?.cancel()
            return comparison.clear()
        }
        show(null)
        selected = null
        shownStashed = file
        comparison.clear()
        comparing?.cancel()
        comparing = launch {
            comparison.compare(
                PathText.name(file.path), keepOpened = false,
                old = DiffSide({ stash.before(git, root, file) }, { stash.bytesBefore(git, root, file) }),
                new = DiffSide({ stash.after(git, root, file) }, { stash.bytesAfter(git, root, file) }),
            )
        }
    }

    /** Puts the ticked files away as a whole, with what stands in the message as their name. */
    fun stash() {
        val now = status
        if (busy || now == null) return
        val paths = ticked
        done = null
        if (paths.isEmpty()) {
            refused = "Tick the files to put away"
            return
        }
        val text = if (message == amended) "" else message
        work {
            (save(paths) ?: git.stash(root, paths, now, text).also { onPulled() })?.let { return@work it }
            if (text.isNotEmpty() && message == text) message = ""
            chosen = chosen - paths.toSet()
            parted = parted - paths.toSet()
            done = "Put away " + files(paths.size)
            null
        }
    }

    /** Brings back what [stash] holds, its message too where none was typed. */
    fun unstash(stash: GitStash) {
        if (busy) return
        done = null
        work {
            val against = saveAll() ?: git.unstash(root, stash).also { onPulled() }
            if (against == null || GitChange.Conflicted in git.files(root)?.changes?.values.orEmpty()) {
                if (message.isBlank()) message = stash.message
                done = if (against == null) "Brought it back" else "Some of it is in conflict. It stays in the list until you delete it."
                return@work null
            }
            against
        }
    }

    /** Deletes [stash] with what is in it. */
    fun dropStash(stash: GitStash) {
        if (busy) return
        done = null
        work { git.dropStash(root, stash) }
    }

    private fun files(count: Int): String = if (count == 1) "1 file" else "$count files"

    /** Changes the last commit instead of making another, or not; its message comes into an empty field and goes again. */
    fun changeAmend(on: Boolean) {
        amend = on
        if (!on) {
            if (message == amended) message = ""
            amended = null
            return
        }
        if (message.isBlank()) launch {
            val last = try {
                git.lastMessage(root)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refused = failure.message ?: "Git could not be asked"
                null
            } ?: return@launch
            if (amend && message.isBlank()) {
                message = last
                amended = last
            }
        }
    }

    /** Commits what is ticked. */
    fun commit() {
        val now = status
        if (busy || now == null) return
        val paths = ticked
        val text = message.trim()
        done = null
        refused = when {
            paths.isEmpty() && !amend && !now.isWhole -> "Tick the files to commit"
            text.isEmpty() -> "Say in a message what you changed"
            else -> null
        }
        if (refused != null) {
            if (text.isEmpty()) field.focus()
            return
        }
        val again = amend
        work {
            (save(paths) ?: marked(paths, now))?.let { return@work it }
            val parts = HashMap<String, String>()
            for (path in paths) {
                val choice = parted[path] ?: continue
                val diff = FileDiff(committed(path, now), fs.read(path))
                if (!choice.fits(diff)) {
                    show(path)
                    return@work "${PathText.name(path)} changed since you chose what goes in. Look at its ticks again."
                }
                parts[path] = diff.part(choice.out)
            }
            git.commit(root, paths, now, text, again, parts)?.let { return@work it }
            message = ""
            amend = false
            amended = null
            chosen = emptyMap()
            parted = emptyMap()
            done = if (again) "Changed the last commit" else if (now.isWhole) "Committed the ${now.waitsFor}" else "Committed ${files(paths.size)}"
            null
        }
    }

    // The files with marks of a conflict in the text, which Git would take as they are.
    private suspend fun unsolved(now: GitStatus): Set<String> = now.changes.filter { it.value == GitChange.Conflicted }.keys.filterTo(HashSet()) { path ->
        fs.isFolder(path) == false && fs.read(path).lineSequence().any { it.startsWith("<<<<<<< ") }
    }

    /** Goes on with the rebase that waits, with the files as they are now. */
    fun continueRebase() {
        val now = status
        if (busy || now?.rebasing == null) return
        done = null
        work {
            val paths = ticked
            (saveAll() ?: marked(paths, now) ?: git.continueRebase(root, paths, now).also { onPulled() })?.let { against ->
                val then = git.files(root)
                // The files of the next commit say where it is in conflict; everything of this one is in.
                if (then?.rebasing == null || GitChange.Conflicted !in then.changes.values || then.commit == now.commit && then.rebasing == now.rebasing) return@work against
                done = "The next commit is in conflict"
                return@work null
            }
            val then = git.files(root)
            done = if (then?.rebasing == null) "Rebased ${then?.branch}" else null
            null
        }
    }

    private suspend fun marked(paths: List<String>, now: GitStatus): String? {
        val open = unsolved(now).filter { it in paths || now.waits }
        return if (open.isEmpty()) null else "Still in conflict: " + open.joinToString { PathText.name(it) }
    }

    private fun rollback(path: String) {
        val now = status ?: return
        if (busy) return
        done = null
        work {
            // What is unsaved belongs to what is taken back; else it would be written over it later.
            save(listOf(path))?.let { return@work it }
            fs.history?.keep(path, StateEnd.Replaced) { fs.readIfText(path) }
            git.rollback(root, path, now)
        }
    }

    /** Asks whether the push may replace what is on the remote, which is this branch as it was once. */
    internal fun askToReplace() {
        forcing = true
    }

    /** Pushes, pulls or fetches without a terminal. */
    fun exchange(what: GitExchange) {
        if (busy) return
        done = null
        work {
            val before = git.files(root)
            if (what == GitExchange.Push && before != null && before.push == null) {
                done = "Nothing to push"
                return@work null
            }
            if (what == GitExchange.Push && before?.push?.isForced == true) {
                askToReplace()
                return@work null
            }
            val unsaved = if (what == GitExchange.Pull) saveAll() else null
            if (unsaved != null) return@work unsaved
            val against = git.exchange(root, what)
            // Also one that ended in a conflict changed the files.
            if (what == GitExchange.Pull) onPulled()
            val now = git.files(root)
            // What to do about it stands over the files.
            if (against != null) return@work against.takeIf { now?.waits != true || before?.waits == true }
            done = when (what) {
                GitExchange.ForcePush -> "Replaced what was on ${now?.upstream}"
                GitExchange.Push -> "Pushed to ${now?.upstream ?: before?.remote.orEmpty()}"
                GitExchange.Pull -> if (now?.commit == before?.commit) "Nothing new on ${now?.upstream}" else "Pulled from ${now?.upstream}"
                GitExchange.Fetch -> if (now == null || now.behind == 0) "Nothing new" else commits(now.behind) + " to pull"
            }
            null
        }
    }

    /** Gives up the merge, the rebase or the commit that waits, with what was solved of it. */
    fun abort() {
        val now = status
        if (busy || now == null) return
        val rebases = now.rebasing != null
        val applied = now.applying
        done = null
        work {
            (saveAll() ?: if (rebases) git.abortRebase(root) else if (applied != null) git.abortApply(root, applied) else git.abortMerge(root))?.let { return@work it }
            if (!rebases) message = ""
            done = "Gave up the ${now.waitsFor}"
            onPulled()
            null
        }
    }

    private fun commits(count: Int): String = if (count == 1) "1 commit" else "$count commits"

    // Runs a command of Git's that says what it has against it, and asks what changed after it.
    private fun work(command: suspend () -> String?) {
        refused = null
        busy = true
        launch {
            try {
                refused = command()
                git.files(root)?.let { refresh(it) }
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

    private fun relative(path: String): String = path.substring(root.trimEnd('/', '\\').length + 1)

    override fun render(): Element {
        val palette = theme.palette
        val now = status
        val rebase = now?.rebasing
        val problem = refused
        val result = done
        // On a phone it fills the screen, and a finger needs more room than a pointer.
        val phone = windowSizeClass() == SizeClass.Compact
        return div {
            id("commitTool")
            col(); sizeFull(); minW(0.px); minH(0.px); bg(palette.window)
            onKeyDown { event -> if (event.key == Keys.Escape) onClose() else event.propagate() }
            div {
                row(); itemsCenter(); gap(8.px); h(if (phone) 52.px else 32.px); pl(12.px); pr(6.px); shrink0()
                text(if (rebase != null) "Rebase, commit ${rebase.step} of ${rebase.count}" else if (now?.isWhole == true) "Commit ${now.waitsFor}" else "Commit") { medium(); shrink0(); if (phone) textSize(16.px) }
                text(if (rebase != null) "onto ${rebase.onto}" else now?.let { "to ${it.branch}" }.orEmpty()) { textColor(palette.textMuted); textSize(12.px); maxLines(1); ellipsis(); flex1(); minW(0.px) }
                button("×", ButtonVariant.Ghost) { id("closeCommit"); label("Close"); if (phone) { size(44.px); textSize(20.px) } else h(24.px); onClick { onClose() } }
            }
            val conflicts = unsolved.size
            if (conflicts > 0) text("${if (conflicts == 1) "1 file is" else "$conflicts files are"} in conflict. Open ${if (conflicts == 1) "it" else "each"} and keep what is right, then ${if (rebase != null) "continue" else "commit"}.") {
                px(12.px); pb(6.px); shrink0(); textColor(CodeColors.forTheme(theme).warning); textSize(12.px)
            }
            when {
                now == null -> div { flex1(); px(12.px); py(6.px); text("Asking Git…") { textColor(palette.textMuted) } }
                now.changes.isEmpty() -> div { flex1(); px(12.px); py(6.px); text("Nothing changed since the last commit") { textColor(palette.textMuted) } }
                else -> files(this, now, phone)
            }
            // Git brings nothing back into a merge.
            if (stashes.isNotEmpty() && now?.waits != true) stashList(this, phone)
            div {
                col(); gap(8.px); p(10.px); shrink0(); borderT(1.px); borderColor(palette.border)
                // The commits of a rebase keep their messages.
                if (rebase == null) textArea(message, "Commit message", minLines = 3, style = {
                    id("commitMessage"); trackFocus(field); wFull(); maxH(if (phone) 120.px else 180.px); onSubmit { commit() }
                }) { message = it }
                if (now?.commit != null && !now.waits) {
                    checkbox(amend, "Change the last commit", style = { id("amend") }) { changeAmend(it) }
                    if (amend && now.upstream != null && now.ahead == 0) {
                        text("It is on ${now.upstream} already: the next push then has to replace it there.") { textColor(CodeColors.forTheme(theme).warning); textSize(12.px) }
                    }
                }
                if (problem != null) div {
                    id("commitProblem"); maxH(140.px); overflowYScroll()
                    selectableText(problem) { textColor(palette.danger); textSize(12.px); wFull() }
                }
                if (problem == null && result != null) text(result) { textColor(palette.textMuted); textSize(12.px) }
                div {
                    row(); itemsCenter(); gap(8.px); wrap()
                    val count = ticked.size
                    if (rebase != null) button(if (busy) "Working…" else "Continue", ButtonVariant.Primary) {
                        id("continueRebase"); enabled(!busy); if (phone) h(44.px)
                        tooltip("Make this commit with the files as they are, and go on with the next one")
                        onClick { continueRebase() }
                    } else button(if (busy) "Working…" else if (count == 0 || now?.isWhole == true) "Commit" else "Commit $count", ButtonVariant.Primary) {
                        id("commit"); enabled(!busy && now != null); if (phone) h(44.px)
                        label(if (count == 1) "Commit 1 file" else "Commit $count files")
                        tooltip("Commit (Ctrl+Enter in the message)")
                        onClick { commit() }
                    }
                    if (now?.commit != null && !now.waits && count > 0) button("Stash") {
                        id("stash"); enabled(!busy); if (phone) h(44.px)
                        label("Stash ${files(count)}")
                        tooltip("Put the ticked files away as a whole, to bring them back later")
                        onClick { stash() }
                    }
                    if (now?.waits == true) button("Abort ${now.waitsFor}…") {
                        id("abortMerge"); enabled(!busy); if (phone) h(44.px); onClick { aborting = true }
                    }
                    val push = now?.push
                    val run = inTerminal
                    if (push != null) button(push.name) {
                        id("push"); enabled(!busy); if (phone) h(44.px)
                        tooltip(if (run == null) push.command else "${push.command}, in the terminal")
                        onClick { if (push.isForced) askToReplace() else if (run == null) exchange(GitExchange.Push) else run(push.command) }
                    }
                    // Git takes in nothing more before the merge that waits is committed; and what this
                    // branch had before it was rebased is nothing to take in at all.
                    if (now != null && now.behind > 0 && !now.waits && !now.replaces) button("Pull ${commits(now.behind)}") {
                        id("pull"); enabled(!busy); if (phone) h(44.px)
                        tooltip("What ${now.upstream} has and this branch does not")
                        onClick { if (run == null) exchange(GitExchange.Pull) else run("git pull") }
                    }
                }
            }
            rollbackDialog(this)
            abortDialog(this)
            forceDialog(this)
            dropDialog(this)
        }
    }

    // What was put away, each with its files under it once it is opened.
    private fun stashList(box: Div, phone: Boolean) {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val opened = openStash
        val height = if (phone) 44.px else 28.px
        box.div {
            id("stashes")
            col(); shrink0(); maxH(if (phone) 260.px else 200.px); overflowYScroll(); borderT(1.px); borderColor(palette.border); py(4.px); label("Stashes")
            text("Stashes") { medium(); px(12.px); py(4.px); shrink0() }
            for (stash in stashes) {
                val name = nameOf(stash)
                div {
                    id("stash:" + stash.id)
                    row(); itemsCenter(); gap(6.px); h(height); shrink0(); pl(12.px); pr(6.px); minW(0.px); cursorPointer()
                    focusable(); role(Role.Button); label("$name, ${stash.age}"); expanded(stash == opened)
                    tooltip("On ${stash.branch}, ${stash.age}")
                    hover { bg(palette.surfaceHover) }
                    focusVisible { bg(palette.surfaceHover) }
                    onClick { open(stash.takeIf { it != openStash }) }
                    text(name) { flex1(); minW(0.px); maxLines(1); ellipsis(); if (stash.message.isEmpty()) textColor(palette.textMuted) }
                    button("Bring back", ButtonVariant.Ghost) {
                        id("unstash"); h(if (phone) 40.px else 24.px); shrink0(); enabled(!busy); label("Bring back $name"); onClick { unstash(stash) }
                    }
                    button("×", ButtonVariant.Ghost) {
                        id("dropStash"); shrink0(); enabled(!busy); label("Delete $name"); if (phone) { size(40.px); textSize(20.px) } else { w(24.px); h(24.px) }
                        onClick { dropping = stash }
                    }
                }
                if (stash != opened) continue
                for (file in stashedFiles) div {
                    id("stashed:" + file.path)
                    row(); itemsCenter(); gap(6.px); h(if (phone) 40.px else 24.px); shrink0(); pl(26.px); pr(6.px); minW(0.px); cursorPointer()
                    focusable(); role(Role.Button); label(relative(file.path)); selected(file == shownStashed)
                    if (file == shownStashed) bg(palette.selection) else hover { bg(palette.surfaceHover) }
                    focusVisible { bg(palette.surfaceHover) }
                    onClick { showStashed(file) }
                    text(PathText.name(file.path)) { maxLines(1); shrink0(); textColor(colors.of(file.change)); if (file.change == GitChange.Deleted) lineThrough() }
                    text(relative(file.path).substringBeforeLast('/', "")) { textColor(palette.textMuted); textSize(12.px); maxLines(1); ellipsis(); minW(0.px) }
                }
            }
        }
    }

    private fun nameOf(stash: GitStash): String = stash.message.lineSequence().first().ifEmpty { "${stash.age} on ${stash.branch}" }

    private fun dropDialog(box: Div) {
        val stash = dropping
        box.dialog(stash != null, onClose = { dropping = null }, title = "Delete “${stash?.let { nameOf(it) }.orEmpty()}”?") {
            if (stash == null) return@dialog
            id("drop"); w(420.px); maxW(90.percent)
            text("The changes that were put away in it are lost.") { textColor(theme.palette.textMuted) }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { id("dropCancel"); onClick { dropping = null } }
                button("Delete", ButtonVariant.Danger) {
                    id("dropYes"); autoFocus()
                    onClick {
                        dropping = null
                        dropStash(stash)
                    }
                }
            }
        }
    }

    // The changed files and the new ones, each kind under a row that ticks all of it.
    private fun files(box: Div, now: GitStatus, phone: Boolean) {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val closed = folded
        val rows = ArrayList<TreeRow>()
        val groups = now.changes.keys.sortedBy { relative(it).lowercase() }.groupBy { now.changes[it] == GitChange.Untracked }
        for (new in listOf(false, true)) {
            val paths = groups[new] ?: continue
            rows += TreeRow(Group(new, paths), "", 0, expandable = true, expanded = new !in closed)
            if (new !in closed) for (path in paths) rows += TreeRow(path, "", 1)
        }
        fun toggle(paths: List<String>) = tick(paths, paths.any { !isTicked(it) || isParted(it) })
        box.div {
            id("commitFiles")
            col(); flex1(); minH(0.px)
            // The tree has its keys; this one is a tick, as in every list of ticks.
            onKeyDown { event ->
                val row = rows.firstOrNull { it.key == selected }
                if (event.key != Keys.Space || row == null) return@onKeyDown event.propagate()
                toggle((row.key as? Group)?.paths ?: listOf(row.key as String))
            }
            tree(
                rows, selected,
                onSelect = { row ->
                    selected = row.key
                    (row.key as? String)?.let { if (it != shown) show(it) }
                },
                onToggle = { row -> (row.key as? Group)?.let { folded = if (it.new in closed) closed - it.new else closed + it.new } },
                onOpen = { row -> (row.key as? String)?.let { open(it) } },
                rowHeight = if (phone) 44.px else 26.px,
                style = { flex1(); trackFocus(list); label("Changed files") },
            ) { row ->
                val group = row.key as? Group
                val paths = group?.paths ?: listOf(row.key as String)
                val some = paths.any { isTicked(it) }
                val all = some && paths.all { isTicked(it) && !isParted(it) }
                val name = group?.name ?: relative(row.key as String)
                val part = if (group == null) parted[row.key]?.said else null
                checkbox(all, enabled = !now.waits || group?.new ?: (now.changes[row.key] == GitChange.Untracked), style = {
                    id("tick"); label("Commit $name" + if (part == null) "" else ", $part"); shrink0()
                    // Neither all nor nothing.
                    if (some && !all) div { absolute(); left(4.px); top(50.percent); mt((-1).px); w(8.px); h(2.px); bg(palette.accent) }
                }) { toggle(paths) }
                if (group != null) {
                    text(group.name) { medium(); shrink0() }
                    val count = paths.count { isTicked(it) }
                    text(if (some && count < paths.size) "$count of ${paths.size}" else "${paths.size}") { textColor(palette.textMuted); textSize(12.px); shrink0() }
                    return@tree
                }
                val path = row.key as String
                val change = now.changes[path] ?: return@tree
                text(PathText.name(path)) {
                    maxLines(1); shrink0(); textColor(colors.of(change))
                    if (change == GitChange.Deleted) lineThrough()
                }
                val folder = relative(path).substringBeforeLast('/', "")
                val was = now.renamedFrom[path]?.let { PathText.name(it) }?.takeIf { it != PathText.name(path) }
                text(listOfNotNull(part, folder.ifEmpty { null }, was?.let { "was $it" }, if (change != GitChange.Conflicted) null else if (path in unsolved) "in conflict" else "solved").joinToString(", ")) {
                    textColor(palette.textMuted); textSize(12.px); maxLines(1); shrink0()
                }
            }
        }
    }

    private fun open(path: String) {
        if (status?.changes?.get(path) == GitChange.Deleted) return
        onOpen(path)
    }

    private fun rollbackDialog(box: Div) {
        val path = asked
        val change = path?.let { status?.changes?.get(it) }
        box.dialog(path != null, onClose = { asked = null }, title = "Roll back ${path?.let { PathText.name(it) }.orEmpty()}?") {
            if (path == null) return@dialog
            id("rollback"); w(420.px); maxW(90.percent)
            text(when {
                change == GitChange.Deleted -> "The file comes back as it is in the last commit."
                change == GitChange.Added -> "Git forgets the file again. It stays on the disk."
                status?.renamedFrom?.get(path) != null -> "The file gets its old name and the text of the last commit back. What changed since is lost."
                else -> "The file gets the text of the last commit back. What changed since is lost."
            }) { textColor(theme.palette.textMuted) }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { id("rollbackCancel"); onClick { asked = null } }
                button("Roll back", ButtonVariant.Danger) {
                    id("rollbackYes"); autoFocus()
                    onClick {
                        asked = null
                        rollback(path)
                    }
                }
            }
        }
    }

    private fun abortDialog(box: Div) {
        val what = status?.waitsFor ?: return
        box.dialog(aborting, onClose = { aborting = false }, title = "Give up the $what?") {
            id("abort"); w(420.px); maxW(90.percent)
            text("The files are again as they were before it. What you solved of its conflicts is lost.") { textColor(theme.palette.textMuted) }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { id("abortCancel"); onClick { aborting = false } }
                button("Abort $what", ButtonVariant.Danger) {
                    id("abortYes"); autoFocus()
                    onClick {
                        aborting = false
                        abort()
                    }
                }
            }
        }
    }

    // What a push does that replaces something, and only to commits that were in this branch.
    private fun forceDialog(box: Div) {
        val now = status
        val push = now?.push?.takeIf { it.isForced }
        box.dialog(forcing && push != null, onClose = { forcing = false }, title = "Replace ${now?.upstream}?") {
            if (push == null) return@dialog
            val run = inTerminal
            id("force"); w(420.px); maxW(90.percent)
            text(
                "It has this branch as it was before you rebased it or changed its last commit. The push puts ${commits(now.ahead)} from here in the place of ${commits(now.behind)} there. " +
                    "If somebody else pushed to it since, Git refuses.",
            ) { textColor(theme.palette.textMuted) }
            div {
                row(); gap(8.px); justifyEnd()
                button("Cancel") { id("forceCancel"); autoFocus(); onClick { forcing = false } }
                button("Force push", ButtonVariant.Danger) {
                    id("forceYes")
                    onClick {
                        forcing = false
                        if (run == null) exchange(GitExchange.ForcePush) else run(push.command)
                    }
                }
            }
        }
    }

    // A choice among the changes of a file, made in [diff]: what stays [out].
    private class Parted(diff: FileDiff, val out: LeftOut) {
        val old: String = diff.old.toString()
        val texts: Map<Int, Pair<String, String>> = out.lines.keys.associateWith { diff.texts(it) }
        private val all = diff.changeStarts

        // How much goes in, for the list of the files: in lines where a change is cut.
        val said: String = if (out.lines.isEmpty()) "${all.size - out.changes.size} of ${all.size} changes" else {
            val lines = diff.added + diff.removed
            "${lines - out.changes.sumOf { diff.lineCount(it) } - out.lines.values.sumOf { it.size }} of $lines lines"
        }

        fun fits(diff: FileDiff): Boolean =
            diff.splits && diff.changeStarts == all && diff.old.toString() == old && texts.all { (start, both) -> diff.texts(start) == both }
    }

    private data class Group(val new: Boolean, val paths: List<String>) {
        val name: String get() = if (new) "New files" else "Changes"

        // The same row whatever is in it: a selection stays through a change of the files.
        override fun equals(other: Any?): Boolean = other is Group && other.new == new
        override fun hashCode(): Int = new.hashCode()
    }

    private companion object {
        // Of these a part can go into a commit: there is a text of the file to put it into, or none yet.
        val PARTED = setOf(GitChange.Modified, GitChange.Added, GitChange.Untracked)
    }
}
