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
import dev.kpui.editor.model.asOne
import dev.kpui.editor.model.isOneLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * The commits of the project at [root], in the tool window under the editors (Alt+9), or those of
 * one [file]: what each says and which files it changed. A file that is selected shows what the
 * commit changed in it, over the editors ([DiffView]); in a file's own history the commit alone
 * is enough for that. Several commits can be selected, as files are in a file manager: they show
 * what they changed together, or how two of them differ.
 */
class LogTool internal constructor(private val fs: ProjectFs, private val git: Git, private val root: String) : View() {
    private val compared = object : DiffSource {
        override val path: String? get() = shown?.path
        override val fontSize: Float get() = this@LogTool.fontSize
        override val tabSize: Int get() = this@LogTool.tabSize
        override fun close() = show(null)

        override fun buttons(row: Div, height: Px) {
            val file = shown ?: return
            row.text(if (chosen.size == 1 || chosen.isOneLine) "in ${ids()}" else "from ${chosen.last().shortId} to ${chosen.first().shortId}") { textColor(theme.palette.textMuted); textSize(12.px); shrink0() }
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

    /** Whether the current branch has what is [chosen], or `null` until that is known and where it has only some of them. */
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

    /** The commits that are selected, the last one first. */
    var chosen: List<GitCommit> by state(emptyList())
        private set

    /** The commit that is selected, or `null` without one and with several. */
    val selected: GitCommit? get() = chosen.singleOrNull()

    /** The files that differ by what is [chosen]. */
    var files: List<GitCommitFile> by state(emptyList())
        private set

    /** The file whose changes show over the editors, or `null`. */
    var shown: GitCommitFile? by state(null)
        private set

    /** What a commit changed in the file [shown]; lies over the editors. */
    internal val comparison = DiffView(compared)

    /** Called to show a file in the editor. */
    internal var onOpen: (path: String) -> Unit = {}

    /** Called to change the commits from the given one up to the last; those with the given ids are to go into the one before. */
    internal var onRewrite: (oldest: GitCommit, joined: Set<String>) -> Unit = { _, _ -> }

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
    private val listScroll = ScrollHandle()
    private val choice = TreeChoice { commits.map { it.id } }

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
        if (chosen.isNotEmpty()) place(chosen)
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
                val asked = wanted
                wanted = null
                if (asked != null) commits.firstOrNull { it.id == asked.id }?.let { select(it, asked.path) }
                else if (chosen.isNotEmpty()) {
                    val before = chosen.mapTo(HashSet()) { it.id }
                    keep(commits.filter { it.id in before })
                }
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
        choice.only(commit?.id)
        take(listOfNotNull(commit), path)
    }

    /** Selects every one of [some], in the order of the list. */
    fun select(some: List<GitCommit>) {
        if (some.size < 2) return select(some.firstOrNull())
        val ids = some.mapTo(HashSet()) { it.id }
        val shown = commits.filter { it.id in ids }
        choice.all(shown.map { it.id })
        take(shown)
    }

    // Leaves those selected that are there still, without another row in front while all are.
    private fun keep(some: List<GitCommit>) = if (some.size == chosen.size) take(some) else select(some)

    // After Ctrl or Shift chose others.
    private fun chose() {
        val ids = choice.paths.toSet()
        take(commits.filter { it.id in ids })
        showFront()
    }

    private fun take(now: List<GitCommit>, path: String? = if (file == null) null else now.firstOrNull()?.path) {
        val isSame = now.map { it.id } == chosen.map { it.id }
        chosen = now
        if (isSame) return
        files = emptyList()
        isHere = null
        refused = null
        if (now.isNotEmpty()) done = null
        looking?.cancel()
        placing?.cancel()
        // In a file's history its changes show for each commit; else they were another commit's.
        if (now.isEmpty() || file == null) show(null)
        if (now.isEmpty()) return
        place(now)
        val one = now.asOne() ?: return show(null)
        looking = launch {
            try {
                files = git.changes(root, one)
                if (path != null) show(files.firstOrNull { it.path == path })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.message ?: "Git could not be asked"
            }
        }
    }

    // Asks whether the current branch has [some], where the list does not say so.
    private fun place(some: List<GitCommit>) {
        placing?.cancel()
        val typed = query.trim()
        // One that is found by its id may be from anywhere.
        if (branch == null && !everywhere && (typed.isEmpty() || some.none { it.id.startsWith(typed, ignoreCase = true) })) isHere = true
        else placing = launch {
            try {
                val first = git.has(root, some.first())
                // One after the other, up to the first that differs.
                isHere = if (some.drop(1).all { git.has(root, it) == first }) first else null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.message ?: "Git could not be asked"
            }
        }
    }

    /**
     * Makes a commit on the current branch that does what the [chosen] one did, or takes it back,
     * as [how] says; of several one for each, in the order they need. One that does not fit goes
     * on where commits are made, and those after it stay selected.
     */
    fun apply(how: GitApply) {
        // The last one is the first to be taken back.
        val order = if (how == GitApply.Revert) chosen else chosen.reversed()
        if (busy || order.isEmpty()) return
        refused = null
        done = null
        busy = true
        launch {
            try {
                // Git would say the same in more words, and what waits is not this one.
                val waits = git.files(root)?.waitsFor
                refused = if (waits != null) "A $waits waits to be committed already" else save() ?: made(order, how)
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

    private suspend fun made(order: List<GitCommit>, how: GitApply): String? {
        var made = 0
        for ((at, commit) in order.withIndex()) {
            val against = git.apply(root, commit, how)
            if (against == null) made++
            // Of several one may be there already.
            if (against == null || order.size > 1 && against == how.isDone(commit)) continue
            val waits = git.files(root)?.applying != null
            val before = "$made of ${order.size} commits ${if (made == 1) "is" else "are"} done."
            // Those that are left can be gone on with.
            if (order.size > 1) select(order.drop(if (waits) at + 1 else at))
            if (!waits) return if (order.size == 1) against else "$before $against"
            if (order.size > 1) done = "$before ${commit.shortId} waits to be committed."
            onConflict()
            return null
        }
        val branch = git.files(root)?.branch
        val what = if (order.size == 1) order[0].shortId else if (made == 1) "1 commit" else "$made commits"
        done = when {
            made == 0 -> if (how == GitApply.Revert) "Nothing of them is left to take back" else "All that they changed is here already"
            how == GitApply.Revert -> if (made == 1) "Took back $what in a new commit" else "Took back $what, each in a new one"
            else -> "Brought $what to $branch"
        }
        return null
    }

    // What is selected, in a word or two.
    private fun ids(): String = selected?.shortId ?: "${chosen.size} commits"

    /** Shows what the [chosen] changed in [changed], over the editors; `null` shows the editors again. */
    fun show(changed: GitCommitFile?) {
        shown = changed
        comparing?.cancel()
        val commit = chosen.asOne()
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
    internal fun back() = if (shown != null) show(null) else if (chosen.isNotEmpty()) select(null) else onClose()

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
        val height = rowHeight(phone)
        val picked = choice.paths.toSet()
        val front = choice.front
        val rows = commits.map { TreeRow(it.id, "", 0) } + if (more) listOf(TreeRow(MORE, "", 0)) else emptyList()
        box.tree(
            rows, front,
            onSelect = { row ->
                if (row.key == MORE) read(commits.size) else {
                    select(byId[row.key])
                    showFront()
                }
            },
            onToggle = {},
            rowHeight = height,
            style = { id("commits"); flex1(); trackFocus(list); label("Commits"); listKeys(this) },
        ) { row ->
            val commit = byId[row.key]
            if (commit == null) {
                text(if (reading) "Asking Git…" else "Show more") { textColor(palette.accent) }
                return@tree
            }
            if (commit.id != front && commit.id in picked) {
                bg(palette.selection)
                hover { bg(palette.selection) }
                selected(true)
            }
            // Taken here, since it says whether Ctrl or Shift was held.
            onMouseDown { event ->
                choice.press(commit.id, event)
                chose()
                event.propagate()
            }
            onClick { event ->
                choice.release(commit.id)
                chose()
                event.propagate()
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

    private fun rowHeight(phone: Boolean): Px = if (phone) 56.px else 24.px

    // Shift with the arrows selects several; the arrows to the sides follow the lines.
    private fun listKeys(tree: Div) {
        tree.trackScroll(listScroll)
        fun extend(by: Int) {
            choice.extend(by)
            chose()
        }
        tree.onKey("shift-down") { extend(1) }
        tree.onKey("shift-up") { extend(-1) }
        tree.onKey("shift-end") { extend(commits.size) }
        tree.onKey("shift-home") { extend(-commits.size) }
        tree.onKey("primary-a") {
            choice.everything()
            chose()
        }
        fun go(to: GitCommit?) {
            if (to == null) return
            select(to)
            showFront()
        }
        tree.onKey("right") { go(at()?.let { now -> commits.firstOrNull { it.id == now.parents.firstOrNull() } }) }
        tree.onKey("left") { go(at()?.let { now -> commits.lastOrNull { now.id in it.parents } }) }
    }

    // The commit that the keys go on from.
    private fun at(): GitCommit? = commits.firstOrNull { it.id == choice.front }

    // Scrolls the list until the row in front shows.
    private fun showFront() {
        val height = rowHeight(windowSizeClass() == SizeClass.Compact).value
        val top = commits.indexOfFirst { it.id == choice.front } * height
        if (top < 0f) return
        // What the rows are longer than the list is what can be scrolled.
        val bottom = top + height - ((commits.size + if (more) 1 else 0) * height - listScroll.maxScrollY)
        if (top < listScroll.scrollY) listScroll.scrollToY(top) else if (bottom > listScroll.scrollY) listScroll.scrollToY(bottom)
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

    // What the selected commit says, or which ones are selected, over their files.
    private fun details(box: Div, phone: Boolean = false) {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val some = chosen
        val commit = selected
        val changed = files
        box.div {
            id("commitDetails")
            col(); minH(0.px)
            if (phone) flex1() else { w(400.px); shrink0() }
            val told = done?.takeIf { !phone }
            if (some.isEmpty()) {
                text(told ?: "Select a commit to see what it changed") { px(12.px); py(6.px); textColor(palette.textMuted) }
                return@div
            }
            div {
                col(); gap(4.px); px(12.px); pb(6.px); shrink0(); maxH(if (phone) 260.px else 130.px); overflowYScroll()
                selectableText(
                    if (commit == null) some.take(MOST_SUBJECTS).joinToString("\n") { it.subject } + if (some.size > MOST_SUBJECTS) "\n…" else ""
                    else if (commit.body.isEmpty()) commit.subject else commit.subject + "\n\n" + commit.body.replace("\t", "    "),
                ) { wFull() }
            }
            div {
                row(); itemsCenter(); gap(2.px); pl(12.px); pr(6.px); pb(6.px); shrink0()
                text(if (commit == null) ids() else "${commit.shortId}, ${commit.author}, ${commit.age}") { maxLines(1); ellipsis(); flex1(); minW(0.px); textColor(palette.textMuted) }
                fun command(key: String, name: String, says: String?, press: (ClickEvent) -> Unit) = button(name, ButtonVariant.Ghost) {
                    id(key); h(if (phone) 40.px else 22.px); px(6.px); textSize(12.px); shrink0(); keepFocus(); enabled(!busy)
                    if (says != null) tooltip(says)
                    onClick { press(it) }
                }
                // Not a merge, whose two sides Git would have to put together once more.
                val merges = some.any { it.parents.size > 1 }
                if (isHere == true && !merges && commit != null) {
                    command("editCommits", "Edit…", "Change the message, join, move or leave out the commits from this one to the last") { onRewrite(commit, emptySet()) }
                }
                if (isHere == true && !merges && commit == null && some.isOneLine) {
                    command("joinCommits", "Join…", "Make one commit of them") { onRewrite(some.last(), some.dropLast(1).mapTo(HashSet()) { it.id }) }
                }
                val each = if (commit == null) "in a new commit for each" else "in a new commit"
                if (isHere == true) command("revert", "Revert", "Take back what ${if (commit == null) "they" else "it"} changed, $each") { apply(GitApply.Revert) }
                if (isHere == false && !merges) command("cherryPick", "Cherry-pick", "Make the same change on ${here()}, $each") { apply(GitApply.CherryPick) }
                command("copyId", if (commit == null) "Copy ids" else "Copy id", null) { it.window.clipboardText = some.joinToString("\n") { one -> one.id } }
            }
            if (commit == null) {
                val says = when {
                    some.isOneLine -> "What they changed together:"
                    some.size == 2 -> "How the upper one differs from the lower one:"
                    else -> "They do not follow each other. Two of them can be compared."
                }
                text(says) { px(12.px); pb(6.px); shrink0(); textColor(palette.textMuted) }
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
        const val MOST_SUBJECTS = 50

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
