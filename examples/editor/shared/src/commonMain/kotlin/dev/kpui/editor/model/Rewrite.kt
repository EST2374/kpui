package dev.kpui.editor.model

/** What becomes of a commit when the last ones are made anew. */
enum class CommitFate {
    /** It stays one of its own. */
    Keep,

    /** What it changed goes into the commit before it. */
    Join,

    /** What it changed is taken back, and the commit is gone. */
    LeaveOut,
}

/** A commit by its [id] on the way through [Git.rewrite], and the [message] that it gets; `null` leaves it the one it has. */
data class RewriteStep(val id: String, val fate: CommitFate = CommitFate.Keep, val message: String? = null)

/**
 * The last commits of a branch and what is to become of them, the last one first as in the log:
 * they can change places, get another message, go into the one before or be left out. Every
 * change gives another plan; Git does nothing until its [steps] go to [Git.rewrite].
 */
class RewritePlan private constructor(private val before: List<GitCommit>, private val entries: List<Entry>) {
    /** The plan that leaves [commits] as they are: the last one first, each the parent of the one before it in the list. */
    constructor(commits: List<GitCommit>) : this(commits, commits.map { Entry(it) })

    private data class Entry(val commit: GitCommit, val fate: CommitFate = CommitFate.Keep, val message: String? = null)

    /** The commits in the order they are to have, the last one first. */
    val commits: List<GitCommit> get() = entries.map { it.commit }

    // Where what the commit at index changed goes in the end: to itself, or to one further down.
    private fun head(index: Int): Int {
        var at = index
        while (entries[at].fate == CommitFate.Join) at = below(at) ?: return at
        return at
    }

    // The next one down that stays in some way.
    private fun below(index: Int): Int? = (index + 1 until entries.size).firstOrNull { entries[it].fate != CommitFate.LeaveOut }

    /** What becomes of the commit at [index]. One that has nothing under it to go into stays one of its own. */
    fun fateOf(index: Int): CommitFate = entries[index].fate.let { if (it == CommitFate.Join && below(index) == null) CommitFate.Keep else it }

    /** Whether there is a commit under the one at [index] that it can go into. */
    fun canJoin(index: Int): Boolean = below(index) != null

    /** The commit that has what the one at [index] changed: itself, or the one it goes into. */
    fun intoWhich(index: Int): GitCommit = entries[head(index)].commit

    /** How many of the commits go into the one at [index], itself among them. */
    fun joined(index: Int): Int = entries.indices.count { entries[it].fate != CommitFate.LeaveOut && head(it) == index }

    /** The message of the commit that the one at [index] is or goes into: of several that go together all of them, the first one first, until it is written anew. */
    fun messageOf(index: Int): String {
        val head = head(index)
        return entries[head].message ?: madeOf(head)
    }

    private fun madeOf(head: Int): String =
        entries.indices.reversed().filter { it == head || entries[it].fate != CommitFate.LeaveOut && head(it) == head }
            .joinToString("\n\n") { at -> entries[at].message?.takeIf { at != head } ?: entries[at].commit.message }

    /** Gives the commit that the one at [index] is or goes into the message [text]. */
    fun say(index: Int, text: String): RewritePlan {
        val head = head(index)
        return with(head, entries[head].copy(message = text.takeIf { it != madeOf(head) }))
    }

    /** Puts the commit at [index] by [by] places down, or up where it is negative. */
    fun move(index: Int, by: Int): RewritePlan {
        val to = index + by
        if (to !in entries.indices) return this
        return RewritePlan(before, entries.toMutableList().apply { add(to, removeAt(index)) })
    }

    /** Makes [fate] what becomes of the commit at [index]. */
    fun decide(index: Int, fate: CommitFate): RewritePlan {
        val now = with(index, entries[index].copy(fate = fate))
        if (fate != CommitFate.Join || now.head(index) == index) return now
        // A message that was written for the others does not know this one yet.
        val head = now.head(index)
        val written = now.entries[head].message ?: return now
        return now.with(head, now.entries[head].copy(message = written.trimEnd() + "\n\n" + messageOf(index)))
    }

    private fun with(index: Int, entry: Entry) = RewritePlan(before, entries.toMutableList().apply { set(index, entry) })

    // How many of the oldest are as they were, and with nothing under them that is not.
    private val untouched: Int
        get() {
            var count = 0
            while (count < entries.size) {
                val index = entries.size - 1 - count
                if (entries[index].commit.id != before[index].id || fateOf(index) != CommitFate.Keep || joined(index) > 1 || isReworded(index)) break
                count++
            }
            return count
        }

    private fun isReworded(head: Int): Boolean = messageOf(head).trim() != entries[head].commit.message.trim()

    /** What Git is to do, the first commit first: from the first one that changes on, since all after it are made anew. */
    val steps: List<RewriteStep>
        get() = (entries.size - untouched - 1 downTo 0).map { index ->
            val fate = fateOf(index)
            RewriteStep(entries[index].commit.id, fate, if (fate == CommitFate.Keep && isReworded(index)) messageOf(index) else null)
        }

    /** The commit that the first of the [steps] comes after, or `null` where it is the first one of all. */
    val onto: String? get() = before[entries.size - 1 - untouched.coerceAtMost(entries.size - 1)].parents.firstOrNull()

    /** Why Git should not be asked to do it, or `null`. */
    val problem: String?
        get() = when {
            steps.any { it.message?.isBlank() == true } -> "A commit needs a message"
            onto == null && steps.isNotEmpty() && steps.all { it.fate == CommitFate.LeaveOut } -> "One commit has to stay"
            else -> null
        }
}
