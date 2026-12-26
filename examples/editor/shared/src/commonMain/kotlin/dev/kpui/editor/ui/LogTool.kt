package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.EditorSettings
import dev.kpui.editor.model.Git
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
    private var looking: Job? = null
    private var comparing: Job? = null
    private val list = FocusHandle()

    /** Shows the history of the file at [path], or the whole project's. */
    fun open(path: String?, settings: EditorSettings) {
        fontSize = settings.fontSize
        tabSize = settings.tabSize
        wanted = null
        if (path != file || commits.isEmpty()) {
            file = path
            query = ""
            select(null)
            read(0)
        }
        list.focus()
    }

    /** Finds [commit] and shows it, with what it changed in the file its [GitCommit.path] names. */
    fun reveal(commit: GitCommit, settings: EditorSettings) {
        fontSize = settings.fontSize
        tabSize = settings.tabSize
        file = null
        query = commit.shortId
        select(null)
        wanted = commit
        read(0)
        list.focus()
    }

    /** Reads the commits again, after one was made or the branch is another. */
    internal fun refresh() = read(0, atLeast = commits.size)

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
                val found = git.log(root, count + 1, skip, query.trim(), file)
                problem = null
                commits = commits.take(skip) + found.take(count)
                more = found.size > count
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
        looking?.cancel()
        // In a file's history its changes show for each commit; else they were another commit's.
        if (commit == null || file == null) show(null)
        if (commit == null) return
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
                    textField(query, "Find in the messages, or a commit by its id", style = { id("logQuery"); w(300.px); h(26.px); textSize(12.px) }) { search(it) }
                    if (of != null) {
                        text("History of ${PathText.name(of)}") { maxLines(1); ellipsis(); minW(0.px) }
                        button("Show all", ButtonVariant.Ghost) { id("logAll"); h(24.px); shrink0(); onClick { file = null; select(null); read(0) } }
                    }
                    if (said != null) text(said) { textColor(palette.danger); maxLines(1); ellipsis(); minW(0.px) }
                }
                if (commits.isEmpty()) {
                    text(if (reading) "Asking Git…" else if (query.isBlank()) "No commits yet" else "No commit says that") { px(12.px); py(6.px); textColor(palette.textMuted) }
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
            if (commit != null) return@div details(this, phone = true)
            if (of != null) div {
                row(); itemsCenter(); gap(8.px); pl(12.px); pr(6.px); shrink0(); textSize(12.px)
                text("History of ${PathText.name(of)}") { maxLines(1); ellipsis(); flex1(); minW(0.px) }
                button("Show all", ButtonVariant.Ghost) { id("logAll"); h(40.px); shrink0(); onClick { file = null; read(0) } }
            }
            if (commits.isEmpty()) {
                text(if (reading) "Asking Git…" else if (query.isBlank()) "No commits yet" else "No commit says that") { px(12.px); py(6.px); textColor(palette.textMuted) }
            } else {
                commitList(this, phone = true)
            }
        }
    }

    private fun commitList(box: Div, phone: Boolean = false) {
        val palette = theme.palette
        val byId = commits.associateBy { it.id }
        val rows = commits.map { TreeRow(it.id, "", 0) } + if (more) listOf(TreeRow(MORE, "", 0)) else emptyList()
        box.tree(
            rows, selected?.id,
            onSelect = { row -> if (row.key == MORE) read(commits.size) else select(byId[row.key]) },
            onToggle = {},
            rowHeight = if (phone) 56.px else 24.px,
            style = { id("commits"); flex1(); trackFocus(list); label("Commits") },
        ) { row ->
            val commit = byId[row.key]
            if (commit == null) {
                text(if (reading) "Asking Git…" else "Show more") { textColor(palette.accent) }
                return@tree
            }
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
            if (phone) flex1() else { w(340.px); shrink0() }
            if (commit == null) {
                text("Select a commit to see what it changed") { px(12.px); py(6.px); textColor(palette.textMuted) }
                return@div
            }
            div {
                col(); gap(4.px); px(12.px); pb(6.px); shrink0(); maxH(if (phone) 260.px else 130.px); overflowYScroll()
                selectableText(if (commit.body.isEmpty()) commit.subject else commit.subject + "\n\n" + commit.body.replace("\t", "    ")) { wFull() }
                div {
                    row(); itemsCenter(); gap(6.px); textColor(palette.textMuted)
                    text("${commit.shortId}, ${commit.author}, ${commit.age}") { maxLines(1); ellipsis(); minW(0.px) }
                    // Not a merge, whose two sides Git would have to put together once more.
                    if (commit.parents.size < 2) button("Edit…", ButtonVariant.Ghost) {
                        id("editCommits"); h(if (phone) 40.px else 22.px); textSize(12.px); shrink0(); keepFocus()
                        tooltip("Change the message, join, move or leave out the commits from this one to the last"); onClick { onRewrite(commit) }
                    }
                    button("Copy id", ButtonVariant.Ghost) { id("copyId"); h(if (phone) 40.px else 22.px); textSize(12.px); shrink0(); keepFocus(); onClick { it.window.clipboardText = commit.id } }
                }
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

        // The key of the row under the commits, which is no commit's id.
        const val MORE = "more"
    }
}
