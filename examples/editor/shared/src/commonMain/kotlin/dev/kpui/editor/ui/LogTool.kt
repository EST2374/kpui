package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.CommitLines
import dev.kpui.editor.model.EditorSettings
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitApply
import dev.kpui.editor.model.GitBranch
import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.GitCommit
import dev.kpui.editor.model.GitCommitFile
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * The commits of the project at [root], in the tool window under the editors (Alt+9), or those of
 * one [file]: what each says and which files it changed. A file that is selected shows what the
 * commit changed in it, over the editors ([DiffView]); in a file's own history the commit alone
 * is enough for that.
 */
class LogTool internal constructor(private val fs: ProjectFs, private val git: Git, private val root: String) : View() {
    private val compared = object : DiffSource {
        override val path: String? get() = shown?.path
        override val fontSize: Float get() = this@LogTool.fontSize
        override val tabSize: Int get() = this@LogTool.tabSize
        override fun close() = show(null)

        override fun buttons(row: Div, height: Px) {
            val file = shown ?: return
            row.text("in ${selected?.shortId.orEmpty()}") { textColor(theme.palette.textMuted); textSize(12.px); shrink0() }
            row.button("Open file", ButtonVariant.Ghost) { id("openFile"); h(height); shrink0(); onClick { open(file.path) } }
        }
    }

    /** The commits, the last one first, as far as they were read. */
    var commits: List<GitCommit> by state(emptyList())
        private set

    /** The file whose history shows, or `null` for the whole project's. */
    var file: String? by state(null)
        private set

    /** The branches whose commits can show, the current one with them. */
    var branches: List<GitBranch> by state(emptyList())
        private set

    /** The branch whose commits show, or `null` for the current one. */
    var branch: GitBranch? by state(null)
        private set

    /** Whether the commits of all branches show, whatever [branch] is. */
    var everywhere: Boolean by state(false)
        private set

    /** The lines between [commits], one entry for each; none where not all of them show, as in a search. */
    var lines: List<CommitLines> by state(emptyList())
        private set

    /** Whether of [branch] only the commits show that the current branch does not have. */
    var onlyNew: Boolean by state(false)
        private set

    /** Whether the current branch has [selected], or `null` until that is known. */
    var isHere: Boolean? by state(null)
        private set

    /** What the last command did, until the next one. */
    var done: String? by state(null)
        private set

    /** Why the last command did not work, or `null`. */
    var refused: String? by state(null)
        private set

    /** Whether Git is at work on a command from here. */
    var busy: Boolean by state(false)
        private set

    /** What is looked for in the messages. */
    var query: String by state("")
        private set

    /** The commit whose files show, or `null`. */
    var selected: GitCommit? by state(null)
        private set

    /** The files that [selected] changed. */
    var files: List<GitCommitFile> by state(emptyList())
        private set

    /** The file whose changes show over the editors, or `null`. */
    var shown: GitCommitFile? by state(null)
        private set

    /** What a commit changed in the file [shown]; lies over the editors. */
    internal val comparison = DiffView(compared)

    /** Called to show a file in the editor. */
    internal var onOpen: (path: String) -> Unit = {}

    /** Called to change the commits from the given one up to the last. */
    internal var onRewrite: (GitCommit) -> Unit = {}

    /** Writes what is unsaved; says why it cannot, or `null`. */
    internal var save: suspend () -> String? = { null }

    /** Called when the branch has another commit, and with it maybe other files. */
    internal var onChanged: () -> Unit = {}

    /** Called when a commit stopped at lines that the branch has otherwise. */
    internal var onConflict: () -> Unit = {}

    /** Called to close the log. */
    internal var onClose: () -> Unit = {}

    private var fontSize: Float by state(13f)
    private var tabSize: Int by state(4)
    private var more: Boolean by state(false)
    private var reading: Boolean by state(false)
    private var problem: String? by state(null)
    // The one to select as soon as it is read.
    private var wanted: GitCommit? = null
    private var asking: Job? = null
    private var listing: Job? = null
    private var placing: Job? = null
    private var choosing: Boolean by state(false)
    private var looking: Job? = null
    private var comparing: Job? = null
    private val list = FocusHandle()

    /** Shows the history of the file at [path], or the whole project's. */
    fun open(path: String?, settings: EditorSettings) {
        fontSize = settings.fontSize
        tabSize = settings.tabSize
        wanted = null
        done = null
        readBranches()
        if (path != file || commits.isEmpty()) {
            file = path
            branch = null
            everywhere = false
            query = ""
            select(null)
            read(0)
        }
        list.focus()
    }

    /** Shows the commits of [other]. */
    fun open(other: GitBranch, settings: EditorSettings) {
        fontSize = settings.fontSize
        tabSize = settings.tabSize
        wanted = null
        done = null
        file = null
        query = ""
        readBranches()
        choose(other)
        list.focus()
    }

    /** Shows the commits of [other], the current branch for `null`; with [new] only those that the current branch does not have. */
    fun choose(other: GitBranch?, new: Boolean = false) {
        everywhere = false
        branch = other?.takeIf { !it.isCurrent }
        onlyNew = new && branch != null
        wanted = null
        select(null)
        read(0)
    }

    /** Shows the commits of all branches. */
    fun chooseAll() {
        everywhere = true
        branch = null
        onlyNew = false
        wanted = null
        select(null)
        read(0)
    }

    private fun readBranches() {
        listing?.cancel()
        listing = launch {
            try {
                val all = git.branches(root)
                // Those of the repository first, in Git's order: the last one that was committed to in front.
                branches = all.filter { !it.isRemote } + all.filter { it.isRemote }
                // One that is gone, or that the project is on by now.
                val now = branch
                if (now != null && all.none { it.isSame(now) && !it.isCurrent }) choose(null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.message ?: "Git could not be asked"
            }
        }
    }

    // How long ago it was committed to changes by itself.
    private fun GitBranch.isSame(other: GitBranch): Boolean = name == other.name && isRemote == other.isRemote

    /** Finds [commit] and shows it, with what it changed in the file its [GitCommit.path] names. */
    fun reveal(commit: GitCommit, settings: EditorSettings) {
        fontSize = settings.fontSize
        tabSize = settings.tabSize
        file = null
        branch = null
        everywhere = false
        done = null
        query = commit.shortId
        readBranches()
        select(null)
        wanted = commit
        read(0)
        list.focus()
    }

    /** Reads the commits again, after one was made or the branch is another. */
    internal fun refresh() {
        readBranches()
        read(0, atLeast = commits.size)
        selected?.let { place(it) }
    }

    /** Looks for [text] in the messages, once it is typed. */
    fun search(text: String) {
        query = text
        wanted = null
        read(0, wait = if (text.isEmpty()) 0 else TYPING_MILLIS)
    }

    // Reads the commits after the first [skip], which stay.
    private fun read(skip: Int, atLeast: Int = 0, wait: Long = 0) {
        asking?.cancel()
        reading = true
        asking = launch {
            if (wait > 0) delay(wait)
            try {
                val count = maxOf(PAGE, atLeast)
                // One more than shows says whether there are more.
                val typed = query.trim()
                val found = git.log(root, count + 1, skip, typed, file, branch, onlyNew, everywhere)
                problem = null
                commits = commits.take(skip) + found.take(count)
                more = found.size > count
                lines = if (typed.isEmpty() && file == null) CommitLines.of(commits, more) else emptyList()
                val now = selected
                val asked = wanted
                wanted = null
                if (asked != null) commits.firstOrNull { it.id == asked.id }?.let { select(it, asked.path) }
                else if (now != null) select(commits.firstOrNull { it.id == now.id })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.message ?: "Git could not be asked"
            }
            reading = false
        }
    }

    /** Shows what [commit] says and changed; over the editors what it changed in the file at [path], as in a file's history. */
    fun select(commit: GitCommit?, path: String? = if (file == null) null else commit?.path) {
        if (commit?.id == selected?.id) {
            selected = commit
            return
        }
        selected = commit
        files = emptyList()
        isHere = null
        refused = null
        if (commit != null) done = null
        looking?.cancel()
        placing?.cancel()
        // In a file's history its changes show for each commit; else they were another commit's.
        if (commit == null || file == null) show(null)
        if (commit == null) return
        place(commit)
        looking = launch {
            try {
                files = git.changes(root, commit)
                if (path != null) show(files.firstOrNull { it.path == path })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.message ?: "Git could not be asked"
            }
        }
    }

    // Asks whether the current branch has [commit], where the list does not say so.
    private fun place(commit: GitCommit) {
        placing?.cancel()
        val typed = query.trim()
        // One that is found by its id may be from anywhere.
        if (branch == null && !everywhere && (typed.isEmpty() || !commit.id.startsWith(typed, ignoreCase = true))) isHere = true
        else placing = launch {
            try {
                isHere = git.has(root, commit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.message ?: "Git could not be asked"
            }
        }
    }

    /**
     * Makes a commit on the current branch that does what [selected] did, or takes it back, as
     * [how] says. Where it does not fit it goes on where commits are made.
     */
    fun apply(how: GitApply) {
        val commit = selected
        if (busy || commit == null) return
        refused = null
        done = null
        busy = true
        launch {
            try {
                // Git would say the same in more words, and what waits is not this one.
                val waits = git.files(root)?.waitsFor
                refused = if (waits != null) "A $waits waits to be committed already" else save() ?: made(commit, how)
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

    private suspend fun made(commit: GitCommit, how: GitApply): String? {
        val against = git.apply(root, commit, how)
        val now = git.files(root)
        if (against != null && now?.applying == null) return against
        if (against != null) onConflict()
        else done = if (how == GitApply.Revert) "Took back ${commit.shortId} in a new commit" else "Brought ${commit.shortId} to ${now?.branch}"
        return null
    }

    /** Shows what [selected] changed in [changed], over the editors; `null` shows the editors again. */
    fun show(changed: GitCommitFile?) {
        shown = changed
        comparing?.cancel()
        val commit = selected
        if (changed == null || commit == null) return comparison.clear()
        comparing = launch {
            val before = commit.parents.firstOrNull()
            comparison.compare(
                PathText.name(changed.path), keepOpened = false,
                old = side(changed.was ?: changed.path, before.takeUnless { changed.change == GitChange.Added }),
                new = side(changed.path, commit.id.takeUnless { changed.change == GitChange.Deleted }),
            )
        }
    }

    // The file at [path] as the commit [id] has it; nothing without one.
    private fun side(path: String, id: String?) =
        DiffSide({ id?.let { git.textAt(root, path, it) }.orEmpty() }, { id?.let { git.bytesAt(root, path, it) } })

    /** Goes back by one step on a phone, where the changes, the commit and the list fill the screen in turn. */
    internal fun back() = if (shown != null) show(null) else if (selected != null) select(null) else onClose()

    // The file as it is now, which may have another name or be gone.
    private fun open(path: String) {
        launch {
            val there = listOfNotNull(path, file).firstOrNull { fs.isFolder(it) == false }
            if (there != null) onOpen(there) else problem = "${PathText.name(path)} is not there any more"
        }
    }

    private fun relative(path: String): String = path.substring(root.trimEnd('/', '\\').length + 1)

    override fun render(): Element {
        val palette = theme.palette
        val said = problem
        val of = file
        if (windowSizeClass() == SizeClass.Compact) return phonePage(said, of)
        return div {
            id("log")
            row(); flex1(); minW(0.px); minH(0.px); textSize(12.px)
            onKeyDown { event -> if (event.key == Keys.Escape && shown != null) show(null) else event.propagate() }
            div {
                col(); flex1(); minW(0.px); minH(0.px)
                div {
                    row(); itemsCenter(); gap(8.px); px(8.px); pb(6.px); shrink0()
                    textField(query, "Find in the messages, or a commit by its id", style = { id("logQuery"); flex1(); minW(120.px); maxW(300.px); h(26.px); textSize(12.px) }) { search(it) }
                    if (of == null) branchChoice(this)
                    if (of != null) {
                        text("History of ${PathText.name(of)}") { maxLines(1); ellipsis(); minW(0.px) }
                        button("Show all", ButtonVariant.Ghost) { id("logAll"); h(24.px); shrink0(); onClick { file = null; select(null); read(0) } }
                    }
                }
                if (said != null) text(said) { px(12.px); pb(6.px); shrink0(); maxLines(1); ellipsis(); textColor(palette.danger) }
                if (commits.isEmpty()) {
                    text(nothing()) { px(12.px); py(6.px); textColor(palette.textMuted) }
                } else {
                    commitList(this)
                }
            }
            div { w(1.px); bg(palette.border); shrink0() }
            details(this)
        }
    }

    // A phone shows the list, or the commit that was tapped.
    private fun phonePage(said: String?, of: String?): Element {
        val palette = theme.palette
        val commit = selected
        return div {
            id("log")
            col(); sizeFull(); minW(0.px); minH(0.px); bg(palette.window)
            div {
                row(); itemsCenter(); gap(8.px); h(52.px); pl(12.px); pr(6.px); shrink0()
                if (commit != null) {
                    text("Commit ${commit.shortId}") { medium(); textSize(16.px); maxLines(1); flex1(); minW(0.px) }
                } else {
                    textField(query, "Find in the messages", style = { id("logQuery"); flex1(); minW(0.px) }) { search(it) }
                }
                button("×", ButtonVariant.Ghost) { id("closeLog"); label(if (commit != null) "Back to the commits" else "Close"); size(44.px); textSize(20.px); shrink0(); onClick { back() } }
            }
            if (said != null) text(said) { px(12.px); pb(6.px); textSize(12.px); textColor(palette.danger) }
            val told = done
            if (told != null) text(told) { px(12.px); pb(6.px); textSize(12.px); textColor(palette.textMuted) }
            if (commit != null) return@div details(this, phone = true)
            if (of == null && branches.size > 1) div {
                row(); itemsCenter(); gap(8.px); px(12.px); pb(6.px); shrink0()
                branchChoice(this, phone = true)
            }
            if (of != null) div {
                row(); itemsCenter(); gap(8.px); pl(12.px); pr(6.px); shrink0(); textSize(12.px)
                text("History of ${PathText.name(of)}") { maxLines(1); ellipsis(); flex1(); minW(0.px) }
                button("Show all", ButtonVariant.Ghost) { id("logAll"); h(40.px); shrink0(); onClick { file = null; read(0) } }
            }
            if (commits.isEmpty()) {
                text(nothing()) { px(12.px); py(6.px); textColor(palette.textMuted) }
            } else {
                commitList(this, phone = true)
            }
        }
    }

    private fun nothing(): String =
        if (reading) "Asking Git…" else if (query.isNotBlank()) "No commit says that" else if (onlyNew) "All of them are in ${here()}" else "No commits yet"

    // What the project is on.
    private fun here(): String = branches.firstOrNull { it.isCurrent }?.name ?: "the current commit"

    // Whose commits show, and whether all of them.
    private fun branchChoice(box: Div, phone: Boolean = false) {
        val all = branches
        if (all.size < 2) return
        val now = branch
        val shown = if (everywhere) ALL else if (now == null) all.firstOrNull { it.isCurrent } else all.firstOrNull { it.isSame(now) } ?: now
        // Not every branch of a large project becomes elements; the list of the branches finds the others.
        val first = listOf(ALL) + all.take(MOST_BRANCHES).let { if (shown == null || shown === ALL || shown in it) it else it + shown }
        box.select(
            first, shown, choosing, { choosing = it }, label = { it.name }, placeholder = "The current commit", name = "Commits of",
            style = { id("logBranch"); if (phone) { flex1(); minW(0.px) } else { w(180.px); h(26.px); shrink0(); textSize(12.px) } },
        ) { if (it === ALL) chooseAll() else choose(it) }
        if (now != null) box.checkbox(onlyNew, "Not in ${here()}", style = { id("onlyNew"); shrink0(); maxW(240.px); if (phone) h(44.px) }) { choose(now, it) }
    }

    private fun commitList(box: Div, phone: Boolean = false) {
        val palette = theme.palette
        val byId = commits.associateBy { it.id }
        // Of another list while the next one is read.
        val beside = lines.takeIf { it.size == commits.size }
        val rowOf = HashMap<Any, Int>()
        if (beside != null) for ((number, commit) in commits.withIndex()) rowOf[commit.id] = number
        val colors = if (theme.isDark) DARK_LINES else LIGHT_LINES
        val height = if (phone) 56.px else 24.px
        val rows = commits.map { TreeRow(it.id, "", 0) } + if (more) listOf(TreeRow(MORE, "", 0)) else emptyList()
        box.tree(
            rows, selected?.id,
            onSelect = { row -> if (row.key == MORE) read(commits.size) else select(byId[row.key]) },
            onToggle = {},
            rowHeight = height,
            style = { id("commits"); flex1(); trackFocus(list); label("Commits") },
        ) { row ->
            val commit = byId[row.key]
            if (commit == null) {
                text(if (reading) "Asking Git…" else "Show more") { textColor(palette.accent) }
                return@tree
            }
            rowOf[row.key]?.let { beside?.get(it) }?.let { drawLines(this, it, height, colors) }
            if (phone) {
                div {
                    col(); gap(2.px); flex1(); minW(0.px)
                    text(commit.subject) { maxLines(1); ellipsis(); if (commit.parents.size > 1) textColor(palette.textMuted) }
                    div {
                        row(); itemsCenter(); gap(6.px); minW(0.px); textSize(12.px)
                        names(this, commit, 2)
                        text("${commit.author}, ${commit.age}") { textColor(palette.textMuted); maxLines(1); ellipsis(); minW(0.px) }
                    }
                }
                return@tree
            }
            names(this, commit, MOST_NAMES)
            // A merge says nothing of its own mostly: the commits it brought do.
            text(commit.subject) { maxLines(1); ellipsis(); flex1(); minW(0.px); if (commit.parents.size > 1) textColor(palette.textMuted) }
            text(commit.author) { textColor(palette.textMuted); maxLines(1); ellipsis(); w(120.px); shrink0() }
            text(commit.age) { textColor(palette.textMuted); maxLines(1); ellipsis(); w(100.px); shrink0() }
        }
    }

    // The commit as a dot, and the lines that lead to it and past it, from edge to edge of the row.
    private fun drawLines(row: Div, lines: CommitLines, height: Px, colors: List<Color>) {
        // The room that the tree keeps for an arrow holds the first of them.
        row.canvas({ ml((-24).px); w((minOf(lines.width, MOST_LINES) * LINE_STEP).px); h(height); shrink0() }) {
            // Those that find no room run in the last column.
            fun x(column: Int) = (minOf(column, MOST_LINES - 1) + 0.5f) * LINE_STEP
            val middle = this.height / 2f
            fun half(all: List<CommitLines.Line>, top: Float) {
                for (line in all) {
                    val from = x(line.from)
                    val to = x(line.to)
                    val color = colors[line.color % colors.size]
                    // Without the round ends of a stroke, which would show twice where two rows meet.
                    if (from == to) quad(Rect(from - LINE_WIDTH / 2f, top, LINE_WIDTH, middle), color)
                    else path(Path().moveTo(from, top).cubicTo(from, top + middle * 0.6f, to, top + middle * 0.4f, to, top + middle), stroke = color, strokeWidth = LINE_WIDTH)
                }
            }
            half(lines.upper, 0f)
            half(lines.lower, middle)
            circle(x(lines.column), middle, DOT, colors[lines.color % colors.size])
        }
    }

    private fun names(row: Div, commit: GitCommit, most: Int) {
        val palette = theme.palette
        for (name in commit.names.take(most)) row.div {
            shrink0(); maxW(160.px); px(5.px); rounded(4.px); border(1.px); borderColor(palette.border); bg(palette.surface)
            text(name) { textSize(11.px); textColor(palette.accent); maxLines(1); ellipsis() }
        }
    }

    // What the selected commit says, over its files.
    private fun details(box: Div, phone: Boolean = false) {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val commit = selected
        val changed = files
        box.div {
            id("commitDetails")
            col(); minH(0.px)
            if (phone) flex1() else { w(400.px); shrink0() }
            val told = done?.takeIf { !phone }
            if (commit == null) {
                text(told ?: "Select a commit to see what it changed") { px(12.px); py(6.px); textColor(palette.textMuted) }
                return@div
            }
            div {
                col(); gap(4.px); px(12.px); pb(6.px); shrink0(); maxH(if (phone) 260.px else 130.px); overflowYScroll()
                selectableText(if (commit.body.isEmpty()) commit.subject else commit.subject + "\n\n" + commit.body.replace("\t", "    ")) { wFull() }
            }
            div {
                row(); itemsCenter(); gap(2.px); pl(12.px); pr(6.px); pb(6.px); shrink0()
                text("${commit.shortId}, ${commit.author}, ${commit.age}") { maxLines(1); ellipsis(); flex1(); minW(0.px); textColor(palette.textMuted) }
                fun command(key: String, name: String, says: String?, press: (ClickEvent) -> Unit) = button(name, ButtonVariant.Ghost) {
                    id(key); h(if (phone) 40.px else 22.px); px(6.px); textSize(12.px); shrink0(); keepFocus(); enabled(!busy)
                    if (says != null) tooltip(says)
                    onClick { press(it) }
                }
                // Not a merge, whose two sides Git would have to put together once more.
                if (isHere == true && commit.parents.size < 2) {
                    command("editCommits", "Edit…", "Change the message, join, move or leave out the commits from this one to the last") { onRewrite(commit) }
                }
                if (isHere == true) command("revert", "Revert", "Take back what it changed, in a new commit") { apply(GitApply.Revert) }
                if (isHere == false && commit.parents.size < 2) command("cherryPick", "Cherry-pick", "Make the same change on ${here()}, in a new commit") { apply(GitApply.CherryPick) }
                command("copyId", "Copy id", null) { it.window.clipboardText = commit.id }
            }
            if (told != null) text(told) { px(12.px); pb(6.px); shrink0(); textColor(palette.textMuted) }
            val against = refused
            if (against != null) div {
                id("logProblem"); px(12.px); pb(6.px); maxH(if (phone) 160.px else 90.px); shrink0(); overflowYScroll()
                selectableText(against) { textColor(palette.danger); wFull() }
            }
            tree(
                changed.map { TreeRow(it, "", 0) }, shown,
                onSelect = { row -> show(row.key as GitCommitFile) },
                onToggle = {},
                onOpen = { row -> open((row.key as GitCommitFile).path) },
                rowHeight = if (phone) 44.px else 24.px,
                style = { id("commitChanges"); flex1(); label("Files of the commit") },
            ) { row ->
                val one = row.key as GitCommitFile
                text(PathText.name(one.path)) {
                    maxLines(1); shrink0(); textColor(colors.of(one.change))
                    if (one.change == GitChange.Deleted) lineThrough()
                }
                val was = one.was?.let { PathText.name(it) }?.takeIf { it != PathText.name(one.path) }
                text(listOfNotNull(relative(one.path).substringBeforeLast('/', "").ifEmpty { null }, was?.let { "was $it" }).joinToString(", ")) {
                    textColor(palette.textMuted); maxLines(1); shrink0()
                }
            }
        }
    }

    private companion object {
        const val PAGE = 200
        const val MOST_NAMES = 4
        const val TYPING_MILLIS = 250L
        const val MOST_BRANCHES = 200

        // So wide is a column of the lines between the commits, and so many of them show.
        const val LINE_STEP = 12f
        const val LINE_WIDTH = 2f
        const val DOT = 4f
        const val MOST_LINES = 12

        // Stands in the list for all of them; no branch has a space in its name.
        val ALL = GitBranch("All branches")

        // One after the other for the lines, so that those side by side differ.
        val LIGHT_LINES = listOf(rgb(0x2B65AD), rgb(0xB5521B), rgb(0x22764A), rgb(0x8A3FA0), rgb(0x9A7400), rgb(0xB8325F), rgb(0x157A86))
        val DARK_LINES = listOf(rgb(0x7FB0EE), rgb(0xF0A070), rgb(0x74C795), rgb(0xCB98DE), rgb(0xDDBB55), rgb(0xF08CAB), rgb(0x66C3CF))

        // The key of the row under the commits, which is no commit's id.
        const val MORE = "more"
    }
}
