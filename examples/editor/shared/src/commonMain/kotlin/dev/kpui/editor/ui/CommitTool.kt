package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.DiffRow
import dev.kpui.editor.model.EditorSettings
import dev.kpui.editor.model.FileDiff
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.GitStatus
import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/**
 * What goes into the next commit of the project at [root], in the place of its tree (Ctrl+K):
 * the files that changed, each with a tick, the message, and the button that commits. The file
 * that is selected shows what changed in it, beside the panel ([DiffView]). New files are not
 * ticked by themselves, as in IntelliJ; the message and the ticks stay while the panel is
 * closed. A push runs in the terminal ([onPush]), where Git can ask for a password.
 */
class CommitTool internal constructor(private val fs: ProjectFs, private val git: Git, private val root: String) : View() {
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
    internal var fontSize: Float by state(13f)
        private set
    internal var tabSize: Int by state(4)
        private set

    /** Writes what is unsaved in the files about to be committed; says why one cannot be, or `null`. */
    internal var save: suspend (paths: List<String>) -> String? = { null }

    /** Called when the repository was changed from here. */
    internal var onChanged: () -> Unit = {}

    /** Called to show a file in the editor. */
    internal var onOpen: (path: String) -> Unit = {}

    /** Called to close the panel. */
    internal var onClose: () -> Unit = {}

    /** Runs the command that pushes; `null` where there is no terminal. */
    internal var onPush: ((command: String) -> Unit)? by state(null)

    /** What changed in the file [shown]; lies over the editors. */
    internal val comparison = DiffView(this)

    // The ticks the user set or took away, by path.
    private var chosen: Map<String, Boolean> by state(emptyMap())
    private var selected: Any? by state(null)
    private var folded: Set<Boolean> by state(emptySet())
    private var asked: String? by state(null)
    private val field = FocusHandle()
    private val list = FocusHandle()

    // The message of the last commit, while [amend] put it into the field.
    private var amended: String? = null
    private var comparing: Job? = null

    /** Whether the file at [path] goes into the commit. */
    fun isTicked(path: String): Boolean {
        val now = status ?: return false
        // Git commits a merge as a whole; only what it does not know can stay out.
        if (now.merging && now.changes[path] != GitChange.Untracked) return true
        return chosen[path] ?: (now.changes[path] != GitChange.Untracked)
    }

    /** Puts the files at [paths] into the commit, or leaves them out. */
    fun tick(paths: Collection<String>, on: Boolean) {
        chosen = chosen + paths.associateWith { on }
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
        val merges = now?.merging == true && status?.merging != true
        status = now
        val paths = now?.changes?.keys.orEmpty()
        chosen = chosen.filterKeys { it in paths }
        val path = shown
        if (path != null) show(path.takeIf { it in paths })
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
            try {
                val old = if (change == GitChange.Untracked || change == GitChange.Added) "" else git.committed(path, now).orEmpty()
                val new = if (change == GitChange.Deleted) "" else fs.read(path)
                if ('\u0000' in old || '\u0000' in new) return@launch comparison.say("Not a text")
                val diff = withContext(Dispatchers.Default) { FileDiff(old, new) }
                comparison.show(diff, PathText.name(path), keepOpened = same)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                comparison.say(failure.message ?: "Could not read ${PathText.name(path)}")
            }
        }
    }

    /** Changes the last commit instead of making another, or not; its message comes into an empty field and goes again. */
    fun changeAmend(on: Boolean) {
        amend = on
        if (!on) {
            if (message == amended) message = ""
            amended = null
            return
        }
        if (message.isBlank()) launch {
            val last = git.lastMessage(root) ?: return@launch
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
            paths.isEmpty() && !amend && !now.merging -> "Tick the files to commit"
            text.isEmpty() -> "Say in a message what you changed"
            else -> null
        }
        if (refused != null) {
            if (text.isEmpty()) field.focus()
            return
        }
        val again = amend
        work {
            (save(paths) ?: marked(paths, now) ?: git.commit(root, paths, now, text, again))?.let { return@work it }
            message = ""
            amend = false
            amended = null
            chosen = emptyMap()
            val files = if (paths.size == 1) "1 file" else "${paths.size} files"
            done = if (again) "Changed the last commit" else if (now.merging) "Committed the merge" else "Committed $files"
            null
        }
    }

    // The files whose conflicts are not solved: Git would take them with its marks in the text.
    private suspend fun marked(paths: List<String>, now: GitStatus): String? {
        val open = now.changes.filter { it.value == GitChange.Conflicted }.keys.filter { path ->
            (path in paths || now.merging) && fs.isFolder(path) == false && fs.read(path).lineSequence().any { it.startsWith("<<<<<<< ") }
        }
        return if (open.isEmpty()) null else "Still in conflict: " + open.joinToString { PathText.name(it) }
    }

    private fun rollback(path: String) {
        val now = status ?: return
        if (busy) return
        done = null
        work {
            // What is unsaved belongs to what is taken back; else it would be written over it later.
            save(listOf(path)) ?: git.rollback(root, path, now)
        }
    }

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
        val problem = refused
        val result = done
        return div {
            id("commitTool")
            col(); sizeFull(); minW(0.px); minH(0.px); bg(palette.window)
            onKeyDown { event -> if (event.key == Keys.Escape) onClose() else event.propagate() }
            div {
                row(); itemsCenter(); gap(8.px); h(32.px); pl(12.px); pr(6.px); shrink0()
                text(if (now?.merging == true) "Commit merge" else "Commit") { medium(); shrink0() }
                text(now?.let { "to ${it.branch}" }.orEmpty()) { textColor(palette.textMuted); textSize(12.px); maxLines(1); ellipsis(); flex1(); minW(0.px) }
                button("×", ButtonVariant.Ghost) { id("closeCommit"); label("Close"); h(24.px); onClick { onClose() } }
            }
            when {
                now == null -> div { flex1(); px(12.px); py(6.px); text("Asking Git…") { textColor(palette.textMuted) } }
                now.changes.isEmpty() -> div { flex1(); px(12.px); py(6.px); text("Nothing changed since the last commit") { textColor(palette.textMuted) } }
                else -> files(this, now)
            }
            div {
                col(); gap(8.px); p(10.px); shrink0(); borderT(1.px); borderColor(palette.border)
                textArea(message, "Commit message", minLines = 3, style = {
                    id("commitMessage"); trackFocus(field); wFull(); maxH(180.px); onSubmit { commit() }
                }) { message = it }
                if (now?.commit != null && !now.merging) {
                    checkbox(amend, "Change the last commit", style = { id("amend") }) { changeAmend(it) }
                    if (amend && now.upstream != null && now.ahead == 0) {
                        text("It is on ${now.upstream} already: a push would then be refused.") { textColor(CodeColors.forTheme(theme).warning); textSize(12.px) }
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
                    button(if (busy) "Working…" else if (count == 0 || now?.merging == true) "Commit" else "Commit $count", ButtonVariant.Primary) {
                        id("commit"); enabled(!busy && now != null)
                        label(if (count == 1) "Commit 1 file" else "Commit $count files")
                        tooltip("Commit (Ctrl+Enter in the message)")
                        onClick { commit() }
                    }
                    val push = now?.push
                    val run = onPush
                    if (push != null && run != null) button(push.name) {
                        id("push"); enabled(!busy)
                        tooltip("${push.command}, in the terminal")
                        onClick { run(push.command) }
                    }
                    if (now != null && now.behind > 0) {
                        text("${now.behind} behind ${now.upstream}") { textColor(palette.textMuted); textSize(12.px); maxLines(1) }
                    }
                }
            }
            rollbackDialog(this)
        }
    }

    // The changed files and the new ones, each kind under a row that ticks all of it.
    private fun files(box: Div, now: GitStatus) {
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
        fun toggle(paths: List<String>) = tick(paths, paths.any { !isTicked(it) })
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
                rowHeight = 26.px,
                style = { flex1(); trackFocus(list); label("Changed files") },
            ) { row ->
                val group = row.key as? Group
                val paths = group?.paths ?: listOf(row.key as String)
                val some = paths.any { isTicked(it) }
                val all = some && paths.all { isTicked(it) }
                val name = group?.name ?: relative(row.key as String)
                checkbox(all, enabled = !now.merging || group?.new ?: (now.changes[row.key] == GitChange.Untracked), style = {
                    id("tick"); label("Commit $name"); shrink0()
                }) { toggle(paths) }
                if (group != null) {
                    text(group.name) { medium(); shrink0() }
                    val count = paths.count { isTicked(it) }
                    text(if (some && !all) "$count of ${paths.size}" else "${paths.size}") { textColor(palette.textMuted); textSize(12.px); shrink0() }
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
                text(listOfNotNull(folder.ifEmpty { null }, was?.let { "was $it" }, "in conflict".takeIf { change == GitChange.Conflicted }).joinToString(", ")) {
                    textColor(palette.textMuted); textSize(12.px); maxLines(1); shrink0()
                }
            }
        }
    }

    private fun open(path: String) {
        if (status?.changes?.get(path) == GitChange.Deleted) return
        onOpen(path)
    }

    // The button above the comparison: what can be taken back, after a question.
    internal fun askRollback(path: String) {
        asked = path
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

    private data class Group(val new: Boolean, val paths: List<String>) {
        val name: String get() = if (new) "New files" else "Changes"

        // The same row whatever is in it: a selection stays through a change of the files.
        override fun equals(other: Any?): Boolean = other is Group && other.new == new
        override fun hashCode(): Int = new.hashCode()
    }
}

/**
 * What changed in a file since the last commit, over the editors: the lines that are gone and
 * those in their place one under the other, with the number of each in the old and the new text.
 * Lines far from a change are left out behind a row that shows them with a click.
 */
internal class DiffView(private val tool: CommitTool) : View() {
    private var diff: FileDiff? by state(null)
    private var said: String? by state(null)
    private var opened: Set<Int> by state(emptySet())
    private var rows: List<DiffRow> = emptyList()
    private var oldCode: Highlighter? = null
    private var newCode: Highlighter? = null
    private val tokens = Tokens()
    private val scratch = StringBuilder()

    fun clear() {
        diff = null
        said = null
    }

    fun say(text: String) {
        diff = null
        said = text
    }

    fun show(found: FileDiff, name: String, keepOpened: Boolean) {
        val tokenizer = Tokenizer.forFile(name)
        oldCode = Highlighter(found.old, tokenizer)
        newCode = Highlighter(found.new, tokenizer)
        if (!keepOpened) opened = emptySet()
        rows = found.rows(opened = opened)
        said = if (rows.isEmpty()) "The text is the same" else null
        diff = found
    }

    private fun open(gap: DiffRow.Gap) {
        opened = opened + gap.new
        rows = diff?.rows(opened = opened).orEmpty()
    }

    override fun render(): Element {
        val palette = theme.palette
        val path = tool.shown
        val found = diff
        val note = said
        val change = path?.let { tool.status?.changes?.get(it) }
        opened
        return div {
            id("comparison")
            col(); sizeFull(); minW(0.px); minH(0.px); bg(palette.surface)
            label("Changes in ${path?.let { PathText.name(it) }.orEmpty()}")
            if (path == null) return@div
            div {
                row(); itemsCenter(); gap(8.px); h(32.px); pl(12.px); pr(6.px); shrink0(); borderB(1.px); borderColor(palette.border)
                text(PathText.name(path)) { medium(); maxLines(1); minW(0.px); ellipsis() }
                if (found != null) {
                    val colors = CodeColors.forTheme(theme)
                    if (found.added > 0) text("+${found.added}") { textColor(colors.addedName); shrink0(); textSize(12.px) }
                    if (found.removed > 0) text("−${found.removed}") { textColor(palette.danger); shrink0(); textSize(12.px) }
                }
                spacer()
                if (change != null && change != GitChange.Untracked && tool.status?.merging != true) button("Rollback…", ButtonVariant.Ghost) {
                    id("rollbackFile"); h(26.px); shrink0(); onClick { tool.askRollback(path) }
                }
                if (change != GitChange.Deleted) button("Open file", ButtonVariant.Ghost) {
                    id("openFile"); h(26.px); shrink0(); onClick { tool.onOpen(path) }
                }
                button("×", ButtonVariant.Ghost) { id("closeComparison"); label("Back to the editor"); h(26.px); shrink0(); onClick { tool.show(null) } }
            }
            if (found != null && rows.isNotEmpty()) lines(this, found)
            else if (note != null) div { flex1(); center(); text(note) { textColor(palette.textMuted) } }
        }
    }

    private fun lines(box: Div, found: FileDiff) {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val size = tool.fontSize
        val tab = tool.tabSize
        val shownRows = rows
        val lineHeight = size * 1.5f
        val digits = maxOf(found.old.lineCount, found.new.lineCount).toString().length
        val numberWidth = (digits * size * 0.62f + 14f).px
        val newBack = colors.added.withAlpha(if (theme.isDark) 0.16f else 0.2f)
        val goneBack = palette.danger.withAlpha(if (theme.isDark) 0.16f else 0.1f)
        box.uniformList(shownRows.size, lineHeight.px, block = {
            // The keys stay with the list of files, whose next file they show.
            id("diffLines"); keepFocus(); flex1(); minH(0.px); overflowXScroll(); py(4.px)
            fontFamily("monospace"); textSize(size.px)
        }) { index ->
            row(); itemsCenter(); h(lineHeight.px); minW(100.percent)
            when (val line = shownRows[index]) {
                is DiffRow.Gap -> {
                    id("gap-${line.new}")
                    px(12.px); bg(palette.window); cursorPointer(); keepFocus()
                    role(Role.Button); label("Show ${line.count} lines")
                    hover { bg(palette.surfaceHover) }
                    text("⋯ ${line.count} lines") { textColor(palette.textMuted); singleLine() }
                    onClick { open(line) }
                }
                is DiffRow.Line -> {
                    if (line.isAdded) bg(newBack) else if (line.isRemoved) bg(goneBack)
                    number(this, line.old, numberWidth, colors)
                    number(this, line.new, numberWidth, colors)
                    // The sign says it as well, for whoever does not tell the colours apart.
                    text(if (line.isAdded) "+" else if (line.isRemoved) "−" else " ") {
                        w((size * 1.4f).px); shrink0(); textCenter(); textColor(if (line.isAdded) colors.addedName else palette.danger)
                    }
                    val code = if (line.isRemoved) oldCode else newCode
                    if (code != null) addPieces(this, code.tokens(if (line.isRemoved) line.old else line.new, tokens), tokens, colors, tab, scratch)
                    div { w(12.px); shrink0() }
                }
            }
        }
    }

    private fun number(row: Div, line: Int, width: Px, colors: CodeColors) {
        row.div {
            row(); justifyEnd(); w(width); shrink0()
            if (line >= 0) text("${line + 1}") { textColor(colors.gutter); singleLine() }
        }
    }
}
