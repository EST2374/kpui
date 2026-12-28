package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.CommitFate
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitCommit
import dev.kpui.editor.model.RewritePlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

/**
 * The last commits of the branch in a dialog, to give one another message, to put several into one,
 * to move one or to leave one out, before they are pushed. Nothing is done until the button says
 * so, and then Git makes them anew in one go ([Git.rewrite]).
 */
class CommitRewriter internal constructor(private val git: Git, private val root: String) : View() {
    /** What is to become of the commits, or `null` until they are read. */
    var plan: RewritePlan? by state(null)
        private set

    /** Which of [RewritePlan.commits] the buttons and the message mean. */
    var selected: Int by state(0)
        private set

    /** Whether the dialog shows. */
    var isOpen: Boolean by state(false)
        private set

    /** Why it did not work, or `null`. */
    var refused: String? by state(null)
        private set

    /** Whether Git is at work. */
    var busy: Boolean by state(false)
        private set

    /** Writes what is unsaved; says why it cannot, or `null`. */
    internal var save: suspend () -> String? = { null }

    /** Called when the commits are others, and with them maybe the files. */
    internal var onChanged: () -> Unit = {}

    /** Called when it stopped at a commit whose changes do not fit in its new place. */
    internal var onConflict: () -> Unit = {}

    // How many of the commits are pushed nowhere yet.
    private var own: Int by state(0)
    private var asking: Job? = null

    /** Shows the commits from the last one down to [oldest], which is selected; those with an id of [joined] go into the one before. */
    fun open(oldest: GitCommit, joined: Set<String> = emptySet()) {
        if (busy) return
        plan = null
        refused = null
        isOpen = true
        work {
            val status = git.files(root)
            status?.waitsFor?.let { return@work if (status.rebasing != null) "A rebase waits for its next commit" else "A $it waits to be committed" }
            val all = git.log(root, MOST).associateBy { it.id }
            own = git.unpushed(root)
            val line = ArrayList<GitCommit>()
            // Each one's parent is the next, which the log does not promise after a merge.
            var next = status?.commit?.let { all[it] }
            while (next != null && next.parents.size < 2) {
                line += next
                if (next.id == oldest.id) break
                next = next.parents.firstOrNull()?.let { all[it] }
            }
            if (line.lastOrNull()?.id != oldest.id) {
                return@work if (next != null) "A merge was made after this commit. Only what came after that can be changed."
                else if (all.size < MOST) "The commit is not in this branch" else "The commit is too far back"
            }
            plan = line.indices.fold(RewritePlan(line)) { plan, at -> if (line[at].id in joined) plan.decide(at, CommitFate.Join) else plan }
            selected = line.size - 1
            null
        }
    }

    /** Hides the dialog and forgets what was to be done. */
    fun close() {
        if (busy && plan != null) return
        // Git may take its time to say what there is.
        asking?.cancel()
        busy = false
        isOpen = false
    }

    /** Selects the commit at [index]. */
    fun select(index: Int) {
        selected = index.coerceIn(0, (plan?.commits?.size ?: 1) - 1)
    }

    /** Puts the selected commit [by] places down, or up. */
    fun move(by: Int) {
        val now = plan ?: return
        if (selected + by !in now.commits.indices) return
        plan = now.move(selected, by)
        selected += by
    }

    /** Lets [fate] become of the selected commit, or lets it be again where that was said already. */
    fun toggle(fate: CommitFate) {
        val now = plan ?: return
        if (fate == CommitFate.Join && !now.canJoin(selected)) return
        plan = now.decide(selected, if (now.fateOf(selected) == fate) CommitFate.Keep else fate)
    }

    /** Gives the selected commit, or the one it goes into, the message [text]. */
    fun say(text: String) {
        plan = plan?.say(selected, text)
    }

    /** Lets Git do it. Where a commit does not fit in its new place it goes on where commits are made. */
    fun rewrite() {
        val now = plan ?: return
        val steps = now.steps
        if (steps.isEmpty() || now.problem != null) return
        work {
            val unsaved = save()
            if (unsaved != null) return@work unsaved
            val against = try {
                git.rewrite(root, now.onto, steps)
            } finally {
                onChanged()
            }
            if (against != null && git.files(root)?.rebasing != null) {
                isOpen = false
                onConflict()
                return@work null
            }
            if (against == null) isOpen = false
            against
        }
    }

    private fun work(command: suspend () -> String?) {
        if (busy) return
        refused = null
        busy = true
        asking = launch {
            try {
                refused = command()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refused = failure.message ?: "Git could not be asked"
            }
            busy = false
        }
    }

    override fun render(): Element {
        val shown = isOpen
        val now = plan
        val against = refused
        val working = busy
        val at = selected
        val palette = theme.palette
        val phone = windowSizeClass() == SizeClass.Compact
        val size = windowSize()
        return div {
            dialog(shown, onClose = { close() }, title = "Edit commits", style = {
                id("rewrite"); w(minOf(640f, size.width - 16f).coerceAtLeast(0f).px); maxW(640.px); minW(0.px); maxH((size.height - 32f).coerceAtLeast(0f).px)
                if (phone) p(14.px)
            }) {
                if (now != null) {
                    commits(this, now, at, phone)
                    commands(this, now, at, phone)
                    val fate = now.fateOf(at)
                    if (fate == CommitFate.LeaveOut) {
                        text("What the commit changed is taken back.") { textSize(12.px); textColor(palette.textMuted) }
                    } else {
                        if (now.joined(at) > 1 || fate == CommitFate.Join) text("The message of the ${now.joined(now.commits.indexOf(now.intoWhich(at)))} commits together") { textSize(12.px); textColor(palette.textMuted) }
                        textArea(now.messageOf(at), "Message", minLines = if (phone) 3 else 4, style = { id("rewriteMessage"); label("Message"); wFull(); maxH(if (phone) 120.px else 180.px); shrink0() }) { say(it) }
                    }
                    val pushed = (now.steps.size - own).coerceAtLeast(0)
                    if (pushed > 0) text(
                        (if (pushed == 1) "1 of these commits is pushed already." else "$pushed of these commits are pushed already.") + " The next push has to replace what is there.",
                    ) { textSize(12.px); textColor(CodeColors.forTheme(theme).warning) }
                } else if (working) {
                    text("Asking Git…") { textColor(palette.textMuted) }
                }
                val said = against ?: now?.problem
                if (said != null) div {
                    id("rewriteProblem"); maxH(120.px); overflowYScroll()
                    selectableText(said) { textColor(palette.danger); textSize(12.px); wFull() }
                }
                div {
                    row(); itemsCenter(); gap(8.px); justifyEnd(); shrink0()
                    if (now != null && working) text("Working…") { textSize(12.px); textColor(palette.textMuted) }
                    button(if (now == null) "Close" else "Cancel") { id("rewriteCancel"); if (phone) h(44.px); onClick { close() } }
                    if (now != null) button("Apply", ButtonVariant.Primary) {
                        id("rewriteYes"); if (phone) h(44.px)
                        enabled(!working && now.steps.isNotEmpty() && now.problem == null); onClick { rewrite() }
                    }
                }
            }
        }
    }

    private fun commits(box: Div, now: RewritePlan, at: Int, phone: Boolean) {
        val palette = theme.palette
        val all = now.commits
        val rows = all.map { TreeRow(it.id, "", 0) }
        val high = if (phone) 44f else 26f
        box.div {
            col(); shrink0(); h((high * minOf(all.size, if (phone) 5 else 8) + 2f).px); border(1.px); borderColor(palette.border); rounded(6.px); overflowHidden()
            tree(
                rows, all[at].id,
                onSelect = { row -> select(all.indexOfFirst { it.id == row.key }) },
                onToggle = {},
                rowHeight = high.px,
                style = {
                    id("rewriteList"); flex1(); autoFocus(); label("Commits, the last one first")
                    onKey("alt-up") { move(-1) }; onKey("alt-down") { move(1) }
                },
            ) { row ->
                val index = all.indexOfFirst { it.id == row.key }
                val commit = all.getOrNull(index) ?: return@tree
                val fate = now.fateOf(index)
                // Under what it goes into in the end, whatever is left out in between.
                if (fate == CommitFate.Join) text("↓") { textColor(palette.accent); shrink0() }
                text(if (fate == CommitFate.Keep) now.messageOf(index).lineSequence().first().ifBlank { "No message" } else commit.subject) {
                    maxLines(1); ellipsis(); flex1(); minW(0.px)
                    if (fate != CommitFate.Keep) textColor(palette.textMuted)
                    if (fate == CommitFate.LeaveOut) lineThrough()
                }
                val said = when (fate) {
                    CommitFate.LeaveOut -> "left out"
                    CommitFate.Join -> "joined"
                    CommitFate.Keep -> null
                }
                if (said != null) text(said) { textColor(palette.textMuted); textSize(12.px); shrink0() }
                if (!phone) text(commit.shortId) { textColor(palette.textMuted); textSize(12.px); fontFamily("monospace"); shrink0() }
            }
        }
    }

    private fun commands(box: Div, now: RewritePlan, at: Int, phone: Boolean) {
        val palette = theme.palette
        val fate = now.fateOf(at)
        box.div {
            id("rewriteCommands"); row(); itemsCenter(); gap(4.px); shrink0()
            fun act(key: String, name: String, says: String, enabled: Boolean = true, on: Boolean? = null, press: () -> Unit) = button(name, ButtonVariant.Ghost) {
                id(key); h(if (phone) 44.px else 26.px); shrink0(); label(says); tooltip(says); enabled(enabled && !busy); keepFocus()
                if (phone) px(10.px)
                if (on == true) bg(palette.selection)
                onClick { press() }
            }
            act("rewriteUp", "↑", "Move up, to a later place (Alt+Up)", enabled = at > 0) { move(-1) }
            act("rewriteDown", "↓", "Move down, to an earlier place (Alt+Down)", enabled = at < now.commits.size - 1) { move(1) }
            act("rewriteJoin", if (phone) "Join" else "Join with the one below", "Put what it changed into the commit below", enabled = now.canJoin(at), on = fate == CommitFate.Join) { toggle(CommitFate.Join) }
            act("rewriteLeaveOut", "Leave out", "Take back what it changed", on = fate == CommitFate.LeaveOut) { toggle(CommitFate.LeaveOut) }
        }
    }

    private companion object {
        // Nobody sorts more by hand, and everything after the oldest is made anew.
        const val MOST = 300
    }
}
