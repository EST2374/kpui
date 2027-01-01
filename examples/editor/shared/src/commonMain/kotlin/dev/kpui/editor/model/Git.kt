package dev.kpui.editor.model

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * What Git knows about a project's files: the editor marks what changed since the last commit.
 * That is only read; the calls that change something ([commit], [rollback]) are there where
 * [commits] says so, and are made for nothing but the user's own command.
 */
interface Git {
    /** What changed in the project at [root], or `null` where it is in no repository. */
    suspend fun status(root: String): GitStatus?

    /**
     * The text of the file at [path] in the last commit, or `null` where it has none (a new
     * file, no commit yet). [status] knows the name it had there, when it was renamed since.
     */
    suspend fun committed(path: String, status: GitStatus): String?

    /**
     * The text that the file at [path], which is in conflict, had before the two sides went
     * apart; `null` where it is in none, where both sides made the file, and where Git is not asked.
     */
    suspend fun beforeConflict(path: String): String? = null

    /**
     * The file at [path], which is in conflict, as the branch has it that is checked out, and as what
     * comes in has it; `null` where one of them has no such file. In a rebase the second one is mine.
     */
    suspend fun sidesOfConflict(path: String): Pair<String, String>? = null

    /** As [committed], for what is no text: the file as it is, or `null`. Fails for one larger than [PictureFile.MAX_BYTES]. */
    suspend fun committedBytes(path: String, status: GitStatus): ByteArray? = null

    /** Whether [commit], [rollback], [switch], [merge] and the others that change something work here; `false` by default. */
    val commits: Boolean get() = false

    /**
     * As [status], for choosing what to commit: every new file on its own, also in a new folder,
     * and with what a push needs to know ([GitStatus.remote]).
     */
    suspend fun files(root: String): GitStatus? = status(root)

    /**
     * Commits the files at [paths] as they are on disk, and no others, with [message]: what
     * [status] calls new is added, what is gone is taken out. While a merge waits to be
     * committed Git allows no choice: everything that it knows goes in. [amend] puts them into
     * the last commit instead and gives that the message. Returns what Git, or a hook of the
     * repository, said against it, or `null` when it is done.
     *
     * Where [splits] says so, a file of [paths] can have another text in the commit than on
     * disk: the one that [parts] has for it, made from the text in the last commit of [status].
     * The file itself stays as it is.
     */
    suspend fun commit(
        root: String, paths: List<String>, status: GitStatus, message: String, amend: Boolean = false, parts: Map<String, String> = emptyMap(),
    ): String? = throw UnsupportedOperationException("Nothing can be committed here")

    /** Whether [commit] takes a part of what changed in a file. */
    val splits: Boolean get() = false

    /**
     * Gives the file at [path] back the text and the name it has in the last commit; one that
     * was added stays on disk as a new file. Returns what Git said against it, or `null`.
     */
    suspend fun rollback(root: String, path: String, status: GitStatus): String? =
        throw UnsupportedOperationException("Nothing can be rolled back here")

    /** The branches of the project at [root], those that were committed to last first. */
    suspend fun branches(root: String): List<GitBranch> = emptyList()

    /**
     * Goes to [branch]; one that only a remote has becomes a branch here that follows it.
     * Changes that were not committed come along; where the other branch has other text there
     * Git refuses. Returns what it said against it, or `null`.
     */
    suspend fun switch(root: String, branch: GitBranch): String? =
        throw UnsupportedOperationException("The branch cannot be changed here")

    /** Makes the branch [name] where the project is now and goes to it. Returns what Git said against it, or `null`. */
    suspend fun createBranch(root: String, name: String): String? =
        throw UnsupportedOperationException("Branches cannot be made here")

    /**
     * Merges [branch] into the current one, with a commit where that has something of its own.
     * Returns what Git said against it, or `null`. Where both changed the same lines the files
     * say so and the merge waits to be committed ([GitStatus.merging]), or to be given up
     * ([abortMerge]).
     */
    suspend fun merge(root: String, branch: GitBranch): String? =
        throw UnsupportedOperationException("Nothing can be merged here")

    /** Gives up the merge that waits: the files are as they were before it. Returns what Git said against it, or `null`. */
    suspend fun abortMerge(root: String): String? =
        throw UnsupportedOperationException("Nothing can be merged here")

    /**
     * Puts the commits that only the current branch has on top of [branch], one after another, as
     * if it had started there: the same changes in new commits. Nothing happens where it is on top
     * of it already. Returns what Git said against it, or `null`. Where a commit changed the same
     * lines as [branch] the files say so and the rest waits ([GitStatus.rebasing]) for
     * [continueRebase], or [abortRebase].
     */
    suspend fun rebase(root: String, branch: GitBranch): String? =
        throw UnsupportedOperationException("Nothing can be rebased here")

    /** How many commits of the current branch a [rebase] onto [branch] replaces that are pushed already. */
    suspend fun replacedBy(root: String, branch: GitBranch): Int = 0

    /**
     * Goes on with the rebase that waits, with the files as they are now: all that Git knows of
     * [status], and the new files among [paths]. A commit that has nothing left in it is left out.
     * Returns what Git said against it, or `null` when the rebase is done; where the next commit is
     * in conflict it waits again.
     */
    suspend fun continueRebase(root: String, paths: List<String>, status: GitStatus): String? =
        throw UnsupportedOperationException("Nothing can be rebased here")

    /** Gives up the rebase that waits: the branch and the files are as they were before it. Returns what Git said against it, or `null`. */
    suspend fun abortRebase(root: String): String? =
        throw UnsupportedOperationException("Nothing can be rebased here")

    /** Whether the current branch has [commit]. */
    suspend fun has(root: String, commit: GitCommit): Boolean = true

    /**
     * Makes a commit on the current branch that does what [commit] did, or takes it back, as [how]
     * says; of a merge, what it brought to the branch it went into. Returns what is against it, or
     * `null`. Where the branch has other text in the same lines the files say so and the commit
     * waits to be made ([GitStatus.applying]), or to be given up ([abortApply]).
     */
    suspend fun apply(root: String, commit: GitCommit, how: GitApply): String? =
        throw UnsupportedOperationException("Nothing can be committed here")

    /** Gives up the commit that waits as [how] says: the files are as they were before it. Returns what Git said against it, or `null`. */
    suspend fun abortApply(root: String, how: GitApply): String? =
        throw UnsupportedOperationException("Nothing can be committed here")

    /** How many of the last commits are on no remote yet, as far as was fetched. */
    suspend fun unpushed(root: String): Int = 0

    /**
     * Makes the commits after [onto] anew (after none, where that is `null`), as [steps] say it, the
     * first one first; a [RewritePlan] knows both. All of them have to be named, and none of them may
     * be a merge. Returns what Git said against it, or `null`; one that is in conflict in its new place
     * waits as in [rebase].
     */
    suspend fun rewrite(root: String, onto: String?, steps: List<RewriteStep>): String? =
        throw UnsupportedOperationException("Commits cannot be made anew here")

    /** Gives [branch], one that is here, the name [name]; what it is pushed to keeps its own. Returns what Git said against it, or `null`. */
    suspend fun renameBranch(root: String, branch: GitBranch, name: String): String? =
        throw UnsupportedOperationException("Branches cannot be renamed here")

    /** How many commits only [branch] has, and no other branch here or on a remote and no tag: they are lost with it. */
    suspend fun onlyOn(root: String, branch: GitBranch): Int = 0

    /**
     * Deletes [branch] with what is only on it ([onlyOn]); one that a remote has is deleted there,
     * for everyone, unless somebody pushed to it since it was fetched. Returns what Git said against
     * it, or `null`.
     */
    suspend fun deleteBranch(root: String, branch: GitBranch): String? =
        throw UnsupportedOperationException("Branches cannot be deleted here")

    /** Whether other branches can be checked out in folders of their own ([addWorktree]). */
    val hasWorktrees: Boolean get() = false

    /** The folders in which a branch of the repository of the project at [root] is checked out, the one with the repository first. */
    suspend fun worktrees(root: String): List<GitWorktree> = emptyList()

    /**
     * Checks [branch] out in the new folder [folder], beside the one of the project at [root], whose
     * files stay as they are; with a [name] a new branch of that name, which starts at [branch]. One
     * of a remote gets a branch here that follows it. Returns what Git said against it, or `null`.
     */
    suspend fun addWorktree(root: String, folder: String, branch: GitBranch, name: String? = null): String? =
        throw UnsupportedOperationException("No other folder can be made here")

    /**
     * Deletes the folder of [tree]; its branch stays. Where files in it were changed since the last
     * commit nothing happens, but with [changesToo]. Returns what Git said against it, or `null`.
     */
    suspend fun removeWorktree(root: String, tree: GitWorktree, changesToo: Boolean = false): String? =
        throw UnsupportedOperationException("No folder can be deleted here")

    /**
     * Does [what] with the repository that the branch follows, without a terminal: a password
     * that no helper of Git's knows cannot be asked for, and is what Git then has against it.
     * Returns that, or `null` when it is done.
     */
    suspend fun exchange(root: String, what: GitExchange): String? =
        throw UnsupportedOperationException("Nothing can be exchanged here")

    /**
     * Puts the files at [paths] away as they are on disk, new ones too, with a [message] or without:
     * they are as in the last commit then, and what was changed in them waits in [stashes]. Returns
     * what Git said against it, or `null`.
     */
    suspend fun stash(root: String, paths: List<String>, status: GitStatus, message: String): String? =
        throw UnsupportedOperationException("Nothing can be put away here")

    /** What was put away in the repository of the project at [root], the last one first. */
    suspend fun stashes(root: String): List<GitStash> = emptyList()

    /**
     * Brings back what [stash] holds, and forgets it then. Nothing happens where one of its files
     * was changed since, or a new one is there again. Where a commit changed the same lines the files
     * say so as after a merge, and the stash stays. Returns what is against it, or `null`.
     */
    suspend fun unstash(root: String, stash: GitStash): String? =
        throw UnsupportedOperationException("Nothing can be brought back here")

    /** Deletes [stash] with what is in it. Returns what Git said against it, or `null`. */
    suspend fun dropStash(root: String, stash: GitStash): String? =
        throw UnsupportedOperationException("Nothing can be deleted here")

    /**
     * The commits that led to where the project at [root] is, the last one first: [count] of
     * them after the first [skip]. With a [search] only those with it in their message, and the
     * one whose id starts so; with a [path] only those that changed this file, under the names it
     * had before, too. With a [branch] they are those that led to that one, and with [onlyNew]
     * none of them that the current branch has, itself or its change in a commit of its own.
     * With [everywhere] they are those of all branches, here and of the remotes, and of the tags.
     */
    suspend fun log(
        root: String, count: Int, skip: Int = 0, search: String = "", path: String? = null, branch: GitBranch? = null, onlyNew: Boolean = false,
        everywhere: Boolean = false,
    ): List<GitCommit> = emptyList()

    /**
     * Who wrote the file at [path] as the last commit of [status] has it: the commit of each of
     * its lines, with its [GitCommit.date] and the name the file had then, but not what came
     * before it ([GitCommit.parents]). `null` where Git does not know the file.
     */
    suspend fun annotate(root: String, path: String, status: GitStatus): List<GitCommit>? = null

    /** The files of the project at [root] that [commit] changed; of a merge, what it brought to the branch it went into. */
    suspend fun changes(root: String, commit: GitCommit): List<GitCommitFile> = emptyList()

    /** The text of the file at [path] in the project at [root] as the commit [id] has it, or `null` when it has no such file. */
    suspend fun textAt(root: String, path: String, id: String): String? = null

    /** As [textAt], for what is no text: the file as it is, or `null`. Fails for one larger than [PictureFile.MAX_BYTES]. */
    suspend fun bytesAt(root: String, path: String, id: String): ByteArray? = null

    /** The message of the last commit of the project at [root], or `null` before the first. */
    suspend fun lastMessage(root: String): String? = null
}

/** What the current branch can do with a commit that is there already; [title] is what people call it. */
enum class GitApply(val title: String) {
    /** The same change once more, mostly from another branch, with its message and who wrote it. */
    CherryPick("cherry-pick"),

    /** The change taken back; the commit itself stays where it is. */
    Revert("revert");

    /** What [Git.apply] says where [commit] has nothing left to do, and no commit was made. */
    fun isDone(commit: GitCommit): String =
        if (this == Revert) "Nothing of ${commit.shortId} is left to take back" else "All that ${commit.shortId} changed is here already"
}

/** What a repository can do with the one it came from. */
enum class GitExchange {
    /** Sends the branch's commits there; a branch that is not there yet is made and followed. */
    Push,

    /**
     * Puts the branch in the place of what is there ([GitStatus.replaces]); refused where somebody
     * else pushed something that was never in this branch.
     */
    ForcePush,

    /** Takes over the commits that are there, merged with those that are only here. */
    Pull,

    /** Looks what is there, and changes nothing in the files. */
    Fetch,
}

/**
 * A [folder] in which a repository is checked out, which can have several of them, each with a
 * branch of its own (`git worktree`): the [branch] in it, or `null` where a [commit] is checked
 * out alone, whether it is the folder with the repository itself ([isMain]), the one of the
 * project ([isCurrent]) and whether its files [isGone]. The project is [project] there, the
 * same folder of the repository as here.
 */
data class GitWorktree(
    val folder: String,
    val branch: String?,
    val commit: String = "",
    val isMain: Boolean = false,
    val isCurrent: Boolean = false,
    val isGone: Boolean = false,
    val project: String = folder,
)

/**
 * A branch by its [name] ("main", or "origin/main" where it [isRemote], which is as it was
 * fetched last): whether it is the current one, the [upstream] it is pushed to, and how long
 * ago it was committed to, as Git writes it ("3 days ago").
 */
data class GitBranch(
    val name: String,
    val isCurrent: Boolean = false,
    val isRemote: Boolean = false,
    val upstream: String? = null,
    val age: String = "",
)

/**
 * A commit: its [id], those before it ([parents], two for a merge), who made it and how long ago
 * ([age], as Git writes it), what points to it ([names]: "main", "origin/main", "v1.0"), the
 * [subject] and the rest of its message. [path] is the file whose history was asked for, by the
 * name it had then. [date] is the day it was written, as "2026-12-24"; only [Git.annotate] says it.
 */
data class GitCommit(
    val id: String,
    val parents: List<String> = emptyList(),
    val author: String = "",
    val age: String = "",
    val names: List<String> = emptyList(),
    val subject: String = "",
    val body: String = "",
    val path: String? = null,
    val date: String = "",
) {
    /** The start of [id] that is enough to tell it from others. */
    val shortId: String get() = id.take(8)

    /** All that it says. */
    val message: String get() = if (body.isEmpty()) subject else subject + "\n\n" + body
}

/**
 * Changes that were put away (`git stash`): the commit [id] that Git keeps them in, its [parents]
 * (the commit they were made on, and as the third, where there are any, one with the new files), the
 * [branch] they were made on, how long ago as Git says it, and the [message], empty without one.
 */
data class GitStash(val id: String, val parents: List<String>, val branch: String = "", val age: String = "", val message: String = "") {
    // The commit that has the new files, and nothing else.
    private val untracked: String? get() = parents.getOrNull(2)

    /** The files of the project at [root] that are in it. */
    suspend fun files(git: Git, root: String): List<GitCommitFile> =
        git.changes(root, GitCommit(id, parents)) + untracked?.let { git.changes(root, GitCommit(it)) }.orEmpty().map { it.copy(change = GitChange.Untracked) }

    /** The text of [file], one of [files], before the change, empty for a new one. */
    suspend fun before(git: Git, root: String, file: GitCommitFile): String =
        if (isNew(file)) "" else git.textAt(root, file.was ?: file.path, parents.first()).orEmpty()

    /** The text of [file], one of [files], as it was put away, empty for one that was deleted. */
    suspend fun after(git: Git, root: String, file: GitCommitFile): String =
        if (file.change == GitChange.Deleted) "" else git.textAt(root, file.path, commitOf(file)).orEmpty()

    /** As [before], for what is no text; `null` for a new file. */
    suspend fun bytesBefore(git: Git, root: String, file: GitCommitFile): ByteArray? =
        if (isNew(file)) null else git.bytesAt(root, file.was ?: file.path, parents.first())

    /** As [after], for what is no text; `null` for a file that was deleted. */
    suspend fun bytesAfter(git: Git, root: String, file: GitCommitFile): ByteArray? =
        if (file.change == GitChange.Deleted) null else git.bytesAt(root, file.path, commitOf(file))

    private fun isNew(file: GitCommitFile): Boolean = file.change == GitChange.Added || file.change == GitChange.Untracked

    private fun commitOf(file: GitCommitFile): String = if (file.change == GitChange.Untracked) untracked ?: id else id
}

/** A file that a commit changed, and the path it had before when it was renamed. */
data class GitCommitFile(val path: String, val change: GitChange, val was: String? = null)

/** How a file differs from the last commit. */
enum class GitChange {
    /** Changed, or renamed. */
    Modified,

    /** New, and told to Git (`git add`). */
    Added,

    /** New, and Git was not told of it. */
    Untracked,

    /** Changed on both sides of a merge, and not solved yet. */
    Conflicted,

    /** In the last commit, and gone from the disk. */
    Deleted,
}

/**
 * What `git status` says about a project: the [branch] (the start of the commit's name when none
 * is checked out), the last [commit] (`null` before the first), Git's own [folder], and the
 * [changes] by path. A folder of new files stands there alone, not with every file in it.
 */
data class GitStatus(
    val branch: String,
    val commit: String?,
    val folder: String,
    val changes: Map<String, GitChange>,
    /** What renamed files are called in the last commit, from the repository's top. */
    val renamedFrom: Map<String, String> = emptyMap(),
    /** The branch that this one is pushed to, as "origin/main", or `null` when it was pushed nowhere yet. */
    val upstream: String? = null,
    /** How many commits [upstream] does not have, and how many it has that are not here. */
    val ahead: Int = 0,
    val behind: Int = 0,
    /** Where a branch without an [upstream] could be pushed ("origin"); only known from [Git.files]. */
    val remote: String? = null,
    /** Whether a merge waits to be committed; only known from [Git.files]. */
    val merging: Boolean = false,
    /** How far the rebase is that waits, or `null`; [branch] is then the one that is rebased. */
    val rebasing: GitRebase? = null,
    /**
     * Whether what [upstream] has and this branch has not was in it once, as after a rebase or
     * another text for the last commit: a pull would bring it all a second time. Only known from
     * [Git.files].
     */
    val replaces: Boolean = false,
    /** What was done with a commit that does not fit here, and waits to be committed; only known from [Git.files]. */
    val applying: GitApply? = null,
) {
    /** What waits for a commit that takes in all that changed, as "merge", or `null`: Git does nothing else before. */
    val waitsFor: String? get() = if (rebasing != null) "rebase" else if (merging) "merge" else applying?.title

    /** How the file or folder at [path] differs from the last commit, or `null` when it does not. */
    fun of(path: String): GitChange? {
        changes[path]?.let { return it }
        // Below a folder that is new as a whole.
        var above = PathText.parent(path)
        while (above != null && changes.isNotEmpty()) {
            if (changes[above] == GitChange.Untracked) return GitChange.Untracked
            above = PathText.parent(above)
        }
        return null
    }

    /**
     * What pushes this branch, from what [Git.files] said, or `null` when there is nothing to
     * push or nowhere to push it. A branch without an [upstream] gets one of its own name.
     */
    val push: GitPush?
        get() = when {
            commit == null || rebasing != null -> null
            replaces -> GitPush("Force push…", "git push --force-with-lease --force-if-includes", isForced = true)
            upstream != null -> if (ahead == 0) null else GitPush(if (ahead == 1) "Push 1 commit" else "Push $ahead commits", "git push")
            // A commit without a branch has no name to be pushed to.
            remote == null || branch == commit.take(8) -> null
            else -> GitPush("Push new branch", "git push -u ${RunCommands.quoted(remote)} HEAD")
        }

    companion object {
        /**
         * Reads what `git status --porcelain=v2 --branch -z` printed for the project at [root],
         * which is the folder [prefix] of its repository (`""` for all of it, else with a slash
         * at its end). `null` when the project as a whole is new to a repository around it, as a
         * folder in a home that is one itself.
         */
        internal fun parse(printed: String, root: String, prefix: String, folder: String): GitStatus? {
            var branch = ""
            var commit: String? = null
            var upstream: String? = null
            var ahead = 0
            var behind = 0
            val changes = HashMap<String, GitChange>()
            val renamed = HashMap<String, String>()
            fun pathOf(name: String): String? {
                val inside = name.trimEnd('/')
                return if (inside.startsWith(prefix)) PathText.child(root, inside.substring(prefix.length)) else null
            }
            val parts = printed.split('\u0000').iterator()
            while (parts.hasNext()) {
                val part = parts.next()
                when {
                    part.startsWith("# branch.oid ") -> commit = part.substring(13).takeIf { it != "(initial)" }
                    part.startsWith("# branch.head ") -> branch = part.substring(14)
                    part.startsWith("# branch.upstream ") -> upstream = part.substring(18)
                    // +ahead -behind; missing where the upstream branch is not there (any more).
                    part.startsWith("# branch.ab ") -> part.substring(12).split(' ').let { (more, less) ->
                        ahead = more.drop(1).toIntOrNull() ?: 0
                        behind = less.drop(1).toIntOrNull() ?: 0
                    }
                    // 1 XY sub mH mI mW hH hI path; 2 has a score more, and the old name after it.
                    part.startsWith("1 ") || part.startsWith("2 ") -> {
                        val isRename = part[0] == '2'
                        val name = part.split(' ', limit = if (isRename) 10 else 9).last()
                        val path = pathOf(name)
                        val old = if (isRename && parts.hasNext()) parts.next() else null
                        if (path == null) continue
                        changes[path] = when {
                            part[2] == 'D' || part[3] == 'D' -> GitChange.Deleted
                            part[2] == 'A' || part[3] == 'A' -> GitChange.Added
                            else -> GitChange.Modified
                        }
                        if (old != null) renamed[path] = old
                    }
                    part.startsWith("u ") -> pathOf(part.split(' ', limit = 11).last())?.let { changes[it] = GitChange.Conflicted }
                    part.startsWith("? ") -> {
                        val name = part.substring(2)
                        if (prefix.isNotEmpty() && name.endsWith('/') && prefix.startsWith(name)) return null
                        pathOf(name)?.let { changes[it] = GitChange.Untracked }
                    }
                }
            }
            if (branch == "(detached)") branch = commit.orEmpty().take(8)
            return GitStatus(branch, commit, folder, changes, renamed, upstream, ahead, behind)
        }
    }
}

/** A rebase that waits at the commit [step] of [count], [onto] a branch, or a commit where none is there any more. */
data class GitRebase(val onto: String, val step: Int, val count: Int)

/** A push: its [name] for a button, the [command] for a shell, and whether it [isForced], which replaces what is there. */
class GitPush(val name: String, val command: String, val isForced: Boolean = false)

/** How a run of `git` ended: whether it [succeeded], and the [bytes] it printed. */
class GitAnswer(val succeeded: Boolean, val bytes: ByteArray) {
    constructor(succeeded: Boolean, printed: String) : this(succeeded, printed.encodeToByteArray())

    /** What it printed, as text. */
    val printed: String by lazy { bytes.decodeToString() }
}

/**
 * A run of `git` with [arguments]: whether what it complains about stands between what it prints
 * ([complaints]) or goes nowhere, what it reads ([input]; nothing by default), and what its
 * [environment] has beside the editor's own.
 */
class GitCall(
    val arguments: List<String>, val complaints: Boolean = false, val input: String? = null, val environment: Map<String, String> = emptyMap(),
)

/**
 * [Git] through the `git` program: [run] starts it and gives its answer, or `null` when it is not
 * installed. [remove] deletes a file for good, if there is one: Git's work on a part of a file
 * leaves one behind. [read] is the text of a file, or `null` where there is none.
 *
 * A folder can come with a `.git` that somebody else wrote, out of an archive or from a shared
 * disk, and Git's settings name programs. So what the editor asks without being told to, above all
 * [status] and [files], starts none that the repository's own settings name; those of the user's
 * settings run, as Git LFS does. What people ask for by a click, as a commit, a push or a pull,
 * is done as `git` does it in a terminal, with the repository's filters, hooks and helpers.
 */
class GitProgram(private val remove: suspend (path: String) -> Unit, private val read: suspend (path: String) -> String? = { null }, private val run: suspend (GitCall) -> GitAnswer?) : Git {
    override suspend fun status(root: String): GitStatus? = status(root, "normal")

    private suspend fun status(root: String, newFiles: String): GitStatus? {
        val (prefix, folder) = git(root, "rev-parse", "--show-prefix", "--absolute-git-dir")?.split('\n') ?: return null
        // Of a submodule only whether another commit is checked out: for its files Git would start itself in
        // there, with the settings of that repository.
        val printed = git(root, *(withoutItsFilters(root) ?: return null), "status", "--porcelain=v2", "--branch", "--untracked-files=$newFiles", "--ignore-submodules=dirty", "-z", "--", ".") ?: return null
        val status = GitStatus.parse(printed, root, prefix, folder) ?: return null
        // Only without a branch checked out can one be in a rebase.
        return if (status.commit != null && status.branch == status.commit.take(8)) rebased(root, status) else status
    }

    // Git's options with which the commands that the repository's own settings name for a filter are not
    // run: a file whose time changed goes through its filter before it is compared. Where the user's settings
    // have a filter of the same name, that one runs. Asked each time, since the settings can change between
    // two calls; `null` where Git does not say. Reading settings starts nothing.
    private suspend fun withoutItsFilters(root: String): Array<String>? {
        val scoped = git(root, "config", "--list", "--show-scope", "-z")
        // Before 2.26 Git did not tell whose a setting is; then every filter counts as the repository's.
        val parts = (scoped ?: git(root, "config", "--list", "-z") ?: return null).split('\u0000')
        val each = if (scoped != null) 2 else 1
        val own = LinkedHashSet<String>()
        val users = HashMap<String, String>()
        for (at in 0..parts.size - each step each) {
            // The key, and after a line break the value, which one that is only switched on has not.
            val setting = parts[at + each - 1]
            val key = setting.substringBefore('\n')
            if (!key.startsWith("filter.")) continue
            // Also from a file that the repository's settings include, or those of one worktree.
            if (scoped != null && parts[at] in USERS_SCOPES) users[key] = setting.substringAfter('\n', "true") else own += key
        }
        // Only what the repository's settings name: a `process` with nothing in it would switch off the
        // user's `clean` beside it. With `-c` a key ends at the first "=", which a filter can have in its name,
        // and with the other at the last. A Git before 2.31 refuses that one and has no answer then, rather
        // than one for which it ran the filter.
        return own.flatMap { key -> if ('=' in key) listOf("--config-env=$key=$NOTHING") else listOf("-c", key + "=" + users[key].orEmpty()) }.toTypedArray()
    }

    // What `git status` tells people about a rebase, but no program: Git keeps it in files.
    private suspend fun rebased(root: String, status: GitStatus): GitStatus {
        // The second is where a pull was told to use `--apply`.
        for ((folder, step, count) in listOf(Triple("rebase-merge", "msgnum", "end"), Triple("rebase-apply", "next", "last"))) {
            suspend fun said(name: String): String? = read(PathText.child(PathText.child(status.folder, folder), name))?.trim()
            val head = said("head-name") ?: continue
            val onto = said("onto").orEmpty()
            // What gives a commit its new message is a step of its own to Git, but none to people.
            val list = said("done")?.let { done -> steps(done) to steps(done) + steps(said("git-rebase-todo").orEmpty()) }
            val name = git(root, "for-each-ref", "--points-at=$onto", "--format=%(refname)", "refs/heads", "refs/remotes")?.lines()?.firstOrNull { it.isNotEmpty() }
            return status.copy(
                // "detached HEAD" where it had no name before either.
                branch = if (head.startsWith(HEADS)) head.removePrefix(HEADS) else status.branch,
                rebasing = GitRebase(name?.removePrefix(HEADS)?.removePrefix(REMOTES) ?: onto.take(8), list?.first ?: said(step)?.toIntOrNull() ?: 1, list?.second ?: said(count)?.toIntOrNull() ?: 1),
            )
        }
        return status
    }

    private fun steps(list: String): Int = list.lines().count { it.isNotBlank() && !it.startsWith('#') && !it.startsWith("exec ") && !it.startsWith("drop ") }

    // The blob as it was committed: `git show` would run a filter that the repository names.
    override suspend fun committed(path: String, status: GitStatus): String? =
        git(PathText.parent(path) ?: return null, "cat-file", "blob", inLastCommit(path, status))

    override suspend fun committedBytes(path: String, status: GitStatus): ByteArray? =
        blob(PathText.parent(path) ?: return null, inLastCommit(path, status))

    private fun inLastCommit(path: String, status: GitStatus): String = "HEAD:" + (status.renamedFrom[path] ?: ("./" + PathText.name(path)))

    // Asks for the size first: a video that somebody called a picture is not read into memory.
    private suspend fun blob(folder: String, name: String, environment: Map<String, String> = UNASKED): ByteArray? {
        val size = git(folder, "cat-file", "-s", name, environment = environment)?.trim()?.toLongOrNull() ?: return null
        if (size > PictureFile.MAX_BYTES) throw IllegalStateException("Cannot read this: ${largerThan(PictureFile.MAX_BYTES)}")
        return answer(folder, "cat-file", "blob", name, environment = environment)?.bytes
    }

    // While a file is in conflict Git has three texts of it: this one, ours and theirs.
    override suspend fun beforeConflict(path: String): String? = inConflict(path, 1)

    override suspend fun sidesOfConflict(path: String): Pair<String, String>? = (inConflict(path, 2) ?: return null) to (inConflict(path, 3) ?: return null)

    private suspend fun inConflict(path: String, which: Int): String? =
        git(PathText.parent(path) ?: return null, "cat-file", "blob", ":$which:./" + PathText.name(path))

    override val commits: Boolean get() = true

    override val splits: Boolean get() = true

    override suspend fun files(root: String): GitStatus? {
        val status = status(root, "all") ?: return null
        val remotes = remotes(root)
        val waiting = waiting(root)
        return status.copy(
            remote = remotes.firstOrNull { it == "origin" } ?: remotes.firstOrNull(),
            merging = MERGE_HEAD in waiting,
            replaces = status.ahead > 0 && status.behind > 0 && wasHere(root, status.branch),
            // A rebase has one of its own at each commit.
            applying = if (status.rebasing != null) null else applying(waiting),
        )
    }

    // Which of the names there are that Git gives to what waits for a commit.
    private suspend fun waiting(root: String): Set<String> {
        val names = listOf(MERGE_HEAD, CHERRY_PICK_HEAD, REVERT_HEAD)
        val lines = git(root, "cat-file", "--batch-check=%(objecttype)", input = names.joinToString("\n", postfix = "\n")).orEmpty().lines()
        return names.filterIndexedTo(HashSet()) { index, _ -> lines.getOrNull(index) == "commit" }
    }

    private fun applying(waiting: Set<String>): GitApply? = if (CHERRY_PICK_HEAD in waiting) GitApply.CherryPick else if (REVERT_HEAD in waiting) GitApply.Revert else null

    // Whether the branch was once where the one it is pushed to is now.
    private suspend fun wasHere(root: String, branch: String): Boolean {
        val there = git(root, "rev-parse", "--quiet", "--verify", "@{upstream}")?.trim() ?: return false
        return git(root, "reflog", "show", "--format=%H", HEADS + branch, "--").orEmpty().lineSequence().any { it == there }
    }

    override suspend fun commit(
        root: String, paths: List<String>, status: GitStatus, message: String, amend: Boolean, parts: Map<String, String>,
    ): String? {
        if (parts.isNotEmpty()) return commitParts(root, paths, status, message, amend, parts)
        // One that is in a conflict counts as solved once it is added, as on the command line.
        val untold = paths.filter { status.changes[it] == GitChange.Untracked || status.changes[it] == GitChange.Conflicted }
        val whole = status.waitsFor != null
        if (whole) refusal(root, "add", "--update")?.let { return it }
        if (untold.isNotEmpty()) refusal(root, "add", "--", *untold.map { spec(root, it) }.toTypedArray())?.let { return it }
        val arguments = ArrayList<String>()
        arguments += listOf("commit", "--quiet", "--message=$message")
        if (amend) arguments += "--amend"
        if (!whole) {
            // Not what else was added to the index, on the command line or by an attempt that failed.
            arguments += "--only"
            arguments += "--"
            for (path in paths) {
                arguments += spec(root, path)
                // The old name goes with the new one, or the file would be there twice.
                status.renamedFrom[path]?.let { arguments += TOP + it }
            }
        }
        return refusal(root, *arguments.toTypedArray())
    }

    // As `git commit --only`, which takes files from the disk alone: the commit is put together in an
    // index of its own, so that the one of the repository keeps what else was added to it.
    private suspend fun commitParts(
        root: String, paths: List<String>, status: GitStatus, message: String, amend: Boolean, parts: Map<String, String>,
    ): String? {
        status.waitsFor?.let { return "A $it can only be committed as a whole" }
        // The parts would take back what another commit did to the same files.
        if (git(root, "rev-parse", "--verify", "HEAD")?.trim() != status.commit) return "There is another commit since. Look at the files again."
        val (up, prefix) = git(root, "rev-parse", "--show-cdup", "--show-prefix")?.split('\n') ?: return "The project is in no Git repository"
        val file = PathText.child(status.folder, "kpui-commit-" + Random.nextLong().toULong().toString(16))
        val index = mapOf("GIT_INDEX_FILE" to file)
        try {
            refusal(root, "read-tree", "HEAD", environment = index)?.let { return it }
            suspend fun mode(spec: String): String? = git(root, "ls-files", "--stage", "-z", "--", spec, environment = index)?.substringBefore(' ')?.ifEmpty { null }
            // Whether a file can be run stays as it was; that change is none of its text.
            val was = parts.keys.associateWith { path -> mode(status.renamedFrom[path]?.let { TOP + it } ?: spec(root, path)) }
            // Whether a file is there or gone, new or known: each as it is on the disk.
            val names = paths.flatMap { path -> listOfNotNull(relative(root, path), status.renamedFrom[path]?.let { up + it }) }
            refusal(root, "update-index", "--add", "--remove", "--", *names.toTypedArray(), environment = index)?.let { return it }
            for ((path, text) in parts) {
                val name = relative(root, path)
                // A new file is there only now, as it is on the disk.
                val mode = was[path] ?: mode(spec(root, path))
                // A link's text is where it leads, and a repository in this one has none.
                if (mode != "100644" && mode != "100755") return "${PathText.name(path)} can only be committed as a whole"
                val blob = git(root, "hash-object", "-w", "--stdin", "--path=$name", input = text)?.trim() ?: return "Git could not keep the text of ${PathText.name(path)}"
                // Of all of Git's names this one counts from the repository's top, wherever it runs.
                refusal(root, "update-index", "--add", "--cacheinfo", mode, blob, prefix + name, environment = index)?.let { return it }
            }
            val arguments = listOfNotNull("commit", "--quiet", "--message=$message", if (amend) "--amend" else null)
            refusal(root, *arguments.toTypedArray(), environment = index)?.let { return it }
        } finally {
            withContext(NonCancellable) { remove(file) }
        }
        val specs = paths.flatMap { path -> listOfNotNull(spec(root, path), status.renamedFrom[path]?.let { TOP + it }) }
        return refusal(root, "reset", "--quiet", "HEAD", "--", *specs.toTypedArray())?.let { "The commit is made, but Git could not note it in its index:\n$it" }
    }

    override suspend fun rollback(root: String, path: String, status: GitStatus): String? {
        val old = status.renamedFrom[path]
        return when {
            status.changes[path] == GitChange.Added -> refusal(root, "rm", "--quiet", "--cached", "--force", "--", spec(root, path))
            old != null -> refusal(root, "rm", "--quiet", "--force", "--", spec(root, path)) ?: refusal(root, "checkout", "--quiet", "HEAD", "--", TOP + old)
            else -> refusal(root, "checkout", "--quiet", "HEAD", "--", spec(root, path))
        }
    }

    override suspend fun branches(root: String): List<GitBranch> {
        // No name has a line break or a NUL in it.
        val printed = git(
            root, "for-each-ref", "--sort=-committerdate",
            "--format=%(HEAD)%00%(refname)%00%(upstream)%00%(symref)%00%(committerdate:relative)", "refs/heads", "refs/remotes",
        ).orEmpty()
        return printed.lines().mapNotNull { line ->
            val (head, ref, upstream, points, age) = line.split('\u0000').takeIf { it.size == 5 } ?: return@mapNotNull null
            // "origin/HEAD" only says which branch a clone starts with.
            if (points.isNotEmpty()) return@mapNotNull null
            GitBranch(
                ref.removePrefix(HEADS).removePrefix(REMOTES), head == "*", ref.startsWith(REMOTES),
                upstream.removePrefix(REMOTES).removePrefix(HEADS).ifEmpty { null }, age,
            )
        }
    }

    // The dashes at the end say that the name before them is a branch and no file.
    override suspend fun switch(root: String, branch: GitBranch): String? =
        if (branch.isRemote) refusal(root, "checkout", "--quiet", "--track", branch.name, "--")
        else refusal(root, "checkout", "--quiet", branch.name, "--")

    override suspend fun createBranch(root: String, name: String): String? = refusal(root, "checkout", "--quiet", "-b", name)

    // By the whole name, which no tag and no commit has as well; the message then has to be told the short one.
    override suspend fun merge(root: String, branch: GitBranch): String? {
        val into = git(root, "symbolic-ref", "--quiet", "--short", "HEAD")?.trim()
        val message = (if (branch.isRemote) "Merge remote-tracking branch '" else "Merge branch '") + branch.name + "'" +
            // As Git writes it itself: where else would it go.
            if (into == null || into == "main" || into == "master") "" else " into $into"
        return refusal(root, "merge", "--quiet", "--message=$message", full(branch))
    }

    private fun full(branch: GitBranch): String = (if (branch.isRemote) REMOTES else HEADS) + branch.name

    override suspend fun abortMerge(root: String): String? = refusal(root, "merge", "--abort")

    override suspend fun rebase(root: String, branch: GitBranch): String? {
        // Git would still take the merges out of a branch that is where it should be.
        if (isBelow(root, branch)) return null
        return refusal(root, "rebase", "--quiet", "--merge", "--no-autostash", full(branch), environment = NO_EDITOR)
    }

    override suspend fun replacedBy(root: String, branch: GitBranch): Int {
        if (isBelow(root, branch)) return 0
        suspend fun without(vararg others: String): Int? = git(root, "rev-list", "--count", "HEAD", "--not", *others)?.trim()?.toIntOrNull()
        val moved = without(full(branch)) ?: return 0
        // Nothing where the branch is pushed nowhere.
        return moved - (without(full(branch), "@{upstream}") ?: return 0)
    }

    private suspend fun isBelow(root: String, branch: GitBranch): Boolean = git(root, "merge-base", "--is-ancestor", full(branch), "HEAD") != null

    override suspend fun continueRebase(root: String, paths: List<String>, status: GitStatus): String? {
        refusal(root, "add", "--update")?.let { return it }
        val untold = paths.filter { status.changes[it] == GitChange.Untracked || status.changes[it] == GitChange.Conflicted }
        if (untold.isNotEmpty()) refusal(root, "add", "--", *untold.map { spec(root, it) }.toTypedArray())?.let { return it }
        return refusal(root, "rebase", "--continue", environment = NO_EDITOR)
    }

    override suspend fun abortRebase(root: String): String? = refusal(root, "rebase", "--abort")

    override suspend fun has(root: String, commit: GitCommit): Boolean = git(root, "merge-base", "--is-ancestor", commit.id, "HEAD") != null

    override suspend fun apply(root: String, commit: GitCommit, how: GitApply): String? {
        val arguments = ArrayList<String>()
        arguments += listOf(if (how == GitApply.Revert) "revert" else "cherry-pick", "--no-edit")
        // The side of a merge that stays: the branch it went into.
        if (commit.parents.size > 1) arguments += "--mainline=1"
        // In words that are known here, whatever language Git speaks otherwise.
        val against = refusal(root, *arguments.toTypedArray(), commit.id, environment = NO_EDITOR + ("LC_ALL" to "C")) ?: return null
        val waits = applying(waiting(root))
        // Git stops too where nothing is left to change, and says so with all it has to say about the files.
        val isDone = if (waits != null) waits == how else against.lineSequence().none { it.startsWith("error:") || it.startsWith("fatal:") }
        if (!isDone || git(root, "diff", "--cached", "--name-only") != "") return against
        if (waits != null) refusal(root, arguments[0], "--quit")?.let { return it }
        return how.isDone(commit)
    }

    override suspend fun abortApply(root: String, how: GitApply): String? = refusal(root, if (how == GitApply.Revert) "revert" else "cherry-pick", "--abort")

    override suspend fun unpushed(root: String): Int = git(root, "rev-list", "--count", "HEAD", "--not", "--remotes")?.trim()?.toIntOrNull() ?: 0

    override suspend fun rewrite(root: String, onto: String?, steps: List<RewriteStep>): String? {
        // Each commit with its parents. What was chosen is from a moment ago, and what is not named in the
        // list that Git gets would be lost.
        val there = git(root, "rev-list", "--parents", if (onto == null) "HEAD" else "$onto..HEAD", "--").orEmpty().lines().filter { it.isNotEmpty() }.map { it.split(' ') }
        if (there.size != steps.size || there.mapTo(HashSet()) { it[0] } != steps.mapTo(HashSet()) { it.id }) return "There are other commits now. Look at them again."
        if (there.any { it.size > 2 }) return "A merge cannot be made anew"
        if (there.last().getOrNull(1) != onto) return "These commits do not follow each other"
        val todo = StringBuilder()
        // The message for the commit that the list is at: it comes when all that goes into it is there.
        var wording: String? = null
        var begun = false
        for (step in steps) {
            if (step.fate == CommitFate.Keep) {
                wording?.let { todo.append(it) }
                val lines = step.message?.let { reworded(root, it, isFirst = onto == null && !begun) ?: return "The new message could not be kept" }
                lines?.let { todo.append(it.first) }
                wording = lines?.second
            }
            todo.append(if (step.fate == CommitFate.LeaveOut) "drop " else if (step.fate == CommitFate.Join && begun) "fixup " else "pick ").append(step.id).append('\n')
            if (step.fate != CommitFate.LeaveOut) begun = true
        }
        wording?.let { todo.append(it) }
        return refusal(
            root, "rebase", "--interactive", "--quiet", "--no-autostash", "--no-autosquash", "--no-rebase-merges", "--empty=keep", onto ?: "--root",
            // Git runs an "editor" on its list, with a shell; this one writes ours in its place.
            environment = NO_EDITOR + mapOf("GIT_SEQUENCE_EDITOR" to "write() { printf %s \"\$KPUI_REBASE\" > \"\$1\"; }; write", "KPUI_REBASE" to todo.toString()),
        )
    }

    // The lines of Git's list around a commit that gets the message [text]. They have to be right also when the
    // rebase stops between them and goes on from a terminal, so the text waits in the repository. Where the
    // commit was solved away meanwhile, the one before it is the last, and is to keep its own.
    private suspend fun reworded(root: String, text: String, isFirst: Boolean): Pair<String, String>? {
        val said = git(root, "hash-object", "-w", "--stdin", input = text.trim() + "\n")?.trim() ?: return null
        val change = "git cat-file blob $said | git commit --amend --quiet --no-verify --cleanup=whitespace --file=-"
        // Nothing is before the first commit of all.
        if (isFirst) return "" to "exec $change\n"
        val place = "\"\$(git rev-parse --git-path rebase-merge/kpui-before)\""
        return "exec git rev-parse HEAD > $place\n" to "exec if test \"\$(git rev-parse HEAD^)\" = \"\$(cat $place)\"; then $change; fi\n"
    }

    override suspend fun renameBranch(root: String, branch: GitBranch, name: String): String? =
        refusal(root, "branch", "--move", "--", branch.name, name)

    override suspend fun onlyOn(root: String, branch: GitBranch): Int {
        // What is left out is left out of the next kind alone.
        val others = if (branch.isRemote) arrayOf("--branches", "--exclude=" + branch.name, "--remotes") else arrayOf("--exclude=" + branch.name, "--branches", "--remotes")
        return git(root, "rev-list", "--count", full(branch), "--not", *others, "--tags")?.trim()?.toIntOrNull() ?: 0
    }

    override suspend fun deleteBranch(root: String, branch: GitBranch): String? {
        if (!branch.isRemote) return refusal(root, "branch", "--quiet", "--delete", "--force", "--", branch.name)
        // A remote's name may have a slash in it as well.
        val remote = remotes(root).filter { branch.name.startsWith("$it/") }.maxByOrNull { it.length } ?: return "There is no remote for ${branch.name}"
        val there = HEADS + branch.name.substring(remote.length + 1)
        val seen = git(root, "rev-parse", "--quiet", "--verify", full(branch))?.trim() ?: return null
        val silent = silent(root)
        val said = refusal(root, *silent, "push", "--quiet", "--force-with-lease=$there:$seen", remote, ":$there") ?: return null
        // Deleted there already: then only what is known of it here is left.
        val left = git(root, *silent, "ls-remote", "--heads", remote, there)
        return if (left != null && left.isBlank()) refusal(root, "branch", "--quiet", "--delete", "--remotes", "--", branch.name) else lockedOut(said)
    }

    override val hasWorktrees: Boolean get() = true

    override suspend fun worktrees(root: String): List<GitWorktree> {
        val (top, prefix) = git(root, "rev-parse", "--show-toplevel", "--show-prefix")?.split('\n') ?: return emptyList()
        val here = PathText.normalize(top)
        // An empty line after each; the first is the one with the repository.
        return git(root, "worktree", "list", "--porcelain").orEmpty().split("\n\n").mapIndexedNotNull { index, part ->
            val lines = part.lines()
            fun said(name: String): String? = lines.firstOrNull { it.startsWith("$name ") }?.substring(name.length + 1)
            val folder = PathText.normalize(said("worktree") ?: return@mapIndexedNotNull null)
            // One without files is only a repository.
            if ("bare" in lines) return@mapIndexedNotNull null
            GitWorktree(
                folder, said("branch")?.removePrefix(HEADS), said("HEAD").orEmpty(), isMain = index == 0, isCurrent = folder == here,
                isGone = lines.any { it == "prunable" || it.startsWith("prunable ") },
                project = if (prefix.isEmpty()) folder else PathText.normalize(PathText.child(folder, prefix)),
            )
        }
    }

    override suspend fun addWorktree(root: String, folder: String, branch: GitBranch, name: String?): String? {
        val how = when {
            name != null -> arrayOf("--no-track", "-b", name)
            // Only now has it a name here.
            branch.isRemote -> arrayOf("--track", "-b", localName(root, branch))
            else -> emptyArray()
        }
        // By its short name: given in full, Git would check out its commit alone.
        return refusal(root, "worktree", "add", "--quiet", *how, "--", folder, if (branch.isRemote || name != null) full(branch) else branch.name)
    }

    private suspend fun localName(root: String, branch: GitBranch): String {
        // A remote's name may have a slash in it as well.
        val remote = remotes(root).filter { branch.name.startsWith("$it/") }.maxByOrNull { it.length }
        return if (remote == null) branch.name.substringAfter('/') else branch.name.substring(remote.length + 1)
    }

    override suspend fun removeWorktree(root: String, tree: GitWorktree, changesToo: Boolean): String? {
        // Without its folder there is only Git's note about it.
        if (tree.isGone) return refusal(root, "worktree", "prune")
        // Twice also deletes one that is locked, which nobody asked for.
        val force = if (changesToo) arrayOf("--force") else emptyArray()
        return refusal(root, "worktree", "remove", *force, "--", tree.folder)
    }

    override suspend fun stash(root: String, paths: List<String>, status: GitStatus, message: String): String? {
        if (paths.isEmpty()) return "There is nothing to put away"
        // The old name goes with the new one, as in a commit.
        val names = paths.flatMap { path -> listOfNotNull(spec(root, path), status.renamedFrom[path]?.let { TOP + it }) }.joinToString("\u0000")
        val from = arrayOf("--pathspec-from-file=-", "--pathspec-file-nul")
        // Git stops half-way at a file that is gone from its index: the stash is there and the files are
        // still changed. Without what was added, a file is only changed, gone or new.
        refusal(root, "reset", "--quiet", *from, input = names)?.let { return it }
        val said = if (message.isBlank()) emptyArray() else arrayOf("--message=" + message.trim())
        return refusal(root, "stash", "push", "--quiet", "--include-untracked", *said, *from, input = names)
    }

    override suspend fun stashes(root: String): List<GitStash> {
        val parts = git(root, "stash", "list", "--no-show-signature", "--format=%H%x00%P%x00%cr%x00%B%x00").orEmpty().split('\u0000')
        return parts.chunked(4).filter { it.size == 4 }.map { (id, parents, age, said) ->
            // "On main: what was typed", or "WIP on main: 1a2b3c4 the last commit"; no branch has a colon in its name.
            val named = said.startsWith("On ")
            GitStash(
                id.trim(), parents.split(' ').filter { it.isNotEmpty() }, said.removePrefix("WIP on ").removePrefix("On ").substringBefore(':'), age,
                if (named) said.substringAfter(": ", "").trim() else "",
            )
        }
    }

    override suspend fun unstash(root: String, stash: GitStash): String? {
        // Git looks at the new files on their own, after or before the others: what it has against the
        // one kind comes when the other is there already, and a second try fails on that.
        val base = stash.parents.firstOrNull() ?: return GONE
        val inIt = names(git(root, "diff-tree", "-r", "-z", "--name-only", "--no-renames", base, stash.id))
        val changed = names(git(root, "diff", "-z", "--name-only", "--no-renames", "HEAD"))
        val new = stash.parents.getOrNull(2)?.let { names(git(root, "ls-tree", "-r", "-z", "--name-only", "--full-tree", it)) }.orEmpty()
        val there = if (new.isEmpty()) emptySet() else names(git(root, "ls-files", "-z", "--cached", "--others", "--full-name", "--", *new.map { TOP + it }.toTypedArray()))
        val inTheWay = inIt.filter { it in changed }
        if (inTheWay.isNotEmpty()) return "Changed since, commit or stash first: " + inTheWay.sorted().joinToString()
        if (there.isNotEmpty()) return "Already there, rename or delete first: " + there.sorted().joinToString()
        return refusal(root, "stash", "apply", "--quiet", stash.id) ?: dropStash(root, stash)
    }

    private fun names(printed: String?): Set<String> = printed.orEmpty().split('\u0000').filterTo(HashSet()) { it.isNotEmpty() }

    // Git deletes by the number in the list, which another stash can have moved since.
    override suspend fun dropStash(root: String, stash: GitStash): String? {
        val number = stashes(root).indexOfFirst { it.id == stash.id }
        return if (number < 0) GONE else refusal(root, "stash", "drop", "--quiet", "stash@{$number}")
    }

    private suspend fun remotes(root: String): List<String> = git(root, "remote").orEmpty().lines().filter { it.isNotEmpty() }

    // Nobody could answer: neither where ssh asks nor where Git does itself. A helper that
    // keeps the passwords comes before the program that is named here to give an empty one.
    private suspend fun silent(root: String): Array<String> {
        val ssh = git(root, "config", "core.sshCommand")?.trim().orEmpty().ifEmpty { "ssh" }
        return arrayOf("-c", "core.askPass=true", "-c", "core.sshCommand=$ssh -o BatchMode=yes")
    }

    private fun lockedOut(said: String): String =
        if (LOCKED_OUT.any { it in said }) "$said\n\nGit may want a password, which only a terminal on that computer can ask for." else said

    override suspend fun exchange(root: String, what: GitExchange): String? {
        val status = files(root) ?: return "The project is in no Git repository"
        val silent = silent(root)
        val said = when (what) {
            GitExchange.Push -> {
                val remote = status.remote
                if (status.upstream != null) refusal(root, *silent, "push", "--quiet")
                else if (remote == null) "The repository has no remote to push to"
                else refusal(root, *silent, "push", "--quiet", "--set-upstream", remote, "HEAD")
            }
            GitExchange.ForcePush -> refusal(root, *silent, "push", "--quiet", "--force-with-lease", "--force-if-includes")
            GitExchange.Pull -> refusal(root, *silent, "pull", "--quiet", "--no-edit")
            GitExchange.Fetch -> refusal(root, *silent, "fetch", "--quiet")
        }
        return said?.let { lockedOut(it) }
    }

    override suspend fun log(
        root: String, count: Int, skip: Int, search: String, path: String?, branch: GitBranch?, onlyNew: Boolean, everywhere: Boolean,
    ): List<GitCommit> {
        val arguments = ArrayList<String>()
        // A signature is printed in between where the user's settings ask for it.
        arguments += listOf("log", "-z", "--no-show-signature", "--max-count=$count", "--skip=$skip", LOG_FORMAT)
        if (search.isNotEmpty()) arguments += listOf("--regexp-ignore-case", "--fixed-strings", "--grep=$search")
        if (path != null) arguments += listOf("--follow", "--name-only", "--relative")
        val from = if (branch == null) "HEAD" else full(branch)
        // Nor one whose change was brought over, which is another commit there.
        arguments += if (onlyNew) listOf("--cherry-pick", "--right-only", "HEAD...$from") else listOf(from)
        if (everywhere) arguments += listOf("--branches", "--remotes", "--tags")
        arguments += "--"
        if (path != null) arguments += spec(root, path)
        val found = logged(root, git(root, *arguments.toTypedArray(), environment = ASKED).orEmpty())
        val byId = search.length >= SHORTEST_ID && search.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } && skip == 0 && path == null
        if (!byId) return found
        val one = logged(root, git(root, "log", "-z", "--no-show-signature", "--max-count=1", LOG_FORMAT, search, "--", environment = ASKED).orEmpty())
        return one.filter { it.id.startsWith(search, ignoreCase = true) } + found
    }

    // Eight fields for each commit, an empty one, and after a line break the file's name where one was asked for.
    private fun logged(root: String, printed: String): List<GitCommit> {
        val parts = printed.split('\u0000')
        val out = ArrayList<GitCommit>()
        var at = 0
        while (at + FIELDS < parts.size) {
            val (id, parents, author, age, names) = parts.subList(at, at + 5)
            val subject = parts[at + 5]
            val body = parts[at + 6]
            at += FIELDS + 1
            val name = parts.getOrNull(at)?.takeIf { it.startsWith('\n') }
            if (name != null) at++
            out += GitCommit(
                id, parents.split(' ').filter { it.isNotEmpty() }, author, age,
                names.split(", ").map { it.removePrefix("HEAD -> ").removePrefix("tag: ") }.filter { it.isNotEmpty() && it != "HEAD" && !it.endsWith("/HEAD") },
                subject, body.trim(), name?.let { PathText.child(root, it.drop(1)) },
            )
        }
        return out
    }

    override suspend fun annotate(root: String, path: String, status: GitStatus): List<GitCommit>? {
        val commit = status.commit ?: return null
        val (up, prefix) = git(root, "rev-parse", "--show-cdup", "--show-prefix")?.split('\n') ?: return null
        val name = status.renamedFrom[path]?.let { up + it } ?: relative(root, path)
        // Of the commit, not of the disk: what changed since then the editor knows itself. And as it was
        // committed: else a filter that the repository names could run.
        return git(root, "blame", "--porcelain", "--no-textconv", commit, "--", name, environment = ASKED)?.let { annotated(root, prefix, it) }
    }

    // For each line "id line-then line-now", what Git has to say of a commit that it names for the
    // first time, and the line itself behind a tab.
    private fun annotated(root: String, prefix: String, printed: String): List<GitCommit> {
        val out = ArrayList<GitCommit>()
        val known = HashMap<String, GitCommit>()
        var id = ""
        val said = HashMap<String, String>()
        for (line in printed.splitToSequence('\n')) {
            when {
                line.startsWith('\t') -> {
                    out += known.getOrPut(id) {
                        // One with a quotation mark in its name is written in another way, and stays unnamed.
                        val then = said["filename"]?.takeIf { it.startsWith(prefix) }?.let { PathText.child(root, it.substring(prefix.length)) }
                        GitCommit(
                            id, author = said["author"].orEmpty(), subject = said["summary"].orEmpty(), path = then,
                            date = said["author-time"]?.toLongOrNull()?.let { dayOf(it, said["author-tz"].orEmpty()) }.orEmpty(),
                        )
                    }
                    id = ""
                    said.clear()
                }
                id.isEmpty() -> id = line.substringBefore(' ')
                else -> said[line.substringBefore(' ')] = line.substringAfter(' ', "")
            }
        }
        return out
    }

    override suspend fun changes(root: String, commit: GitCommit): List<GitCommitFile> {
        val what = commit.parents.firstOrNull()?.let { listOf(it, commit.id) } ?: listOf("--root", "--no-commit-id", commit.id)
        val parts = git(root, "diff-tree", "-r", "-z", "-M", "--name-status", "--relative", *what.toTypedArray(), environment = ASKED).orEmpty().split('\u0000').iterator()
        val out = ArrayList<GitCommitFile>()
        while (parts.hasNext()) {
            // R094 old new; the others have one name.
            val kind = parts.next().ifEmpty { return out }
            // An answer that was cut off has a change without its name.
            if (!parts.hasNext()) return out
            val first = PathText.child(root, parts.next())
            out += when (kind[0]) {
                'R', 'C' -> GitCommitFile(PathText.child(root, if (parts.hasNext()) parts.next() else return out), GitChange.Modified, first)
                'A' -> GitCommitFile(first, GitChange.Added)
                'D' -> GitCommitFile(first, GitChange.Deleted)
                else -> GitCommitFile(first, GitChange.Modified)
            }
        }
        return out
    }

    override suspend fun textAt(root: String, path: String, id: String): String? =
        git(root, "cat-file", "blob", id + ":./" + relative(root, path), environment = ASKED)

    override suspend fun bytesAt(root: String, path: String, id: String): ByteArray? = blob(root, id + ":./" + relative(root, path), environment = ASKED)

    override suspend fun lastMessage(root: String): String? = git(root, "log", "-1", "--format=%B")?.trimEnd()

    // A file as Git's commands take it: by its name, in which a star is a star.
    private fun spec(root: String, path: String): String = ":(literal)" + relative(root, path)

    private fun relative(root: String, path: String): String = path.substring(root.trimEnd('/', '\\').length + 1)

    private suspend fun git(folder: String, vararg arguments: String, input: String? = null, environment: Map<String, String> = UNASKED): String? =
        answer(folder, *arguments, input = input, environment = environment)?.printed

    private suspend fun answer(folder: String, vararg arguments: String, input: String? = null, environment: Map<String, String> = UNASKED): GitAnswer? =
        run(GitCall(listOf("-C", folder) + CAREFUL + arguments, input = input, environment = environment))?.takeIf { it.succeeded }

    // Runs a command that changes something, which only happens when somebody asked for it: with the hooks,
    // filters and helpers of the repository, as in a terminal. What it says when it fails, else null.
    private suspend fun refusal(folder: String, vararg arguments: String, input: String? = null, environment: Map<String, String> = emptyMap()): String? {
        val answer = run(GitCall(listOf("-C", folder) + CAREFUL + arguments, complaints = true, input = input, environment = environment)) ?: return "The git program could not be started"
        return if (answer.succeeded) null else answer.printed.lineSequence().filterNot { OWN_STEP in it }.joinToString("\n").trim()
            // Git sets the files it lists in with a tab, which a text on the screen has no glyph for.
            .replace("\t", "    ").ifEmpty { "Git failed and did not say why" }
    }

    internal companion object {
        // Takes no lock to read, so that a commit made at the same moment does not fail on the
        // editor, and that no hook runs which waits for a changed index; and starts no file watcher
        // and nothing to check signatures with, which the repository's settings could name.
        private val CAREFUL = listOf("--no-optional-locks", "-c", "core.fsmonitor=false", "-c", "log.showSignature=false", "-c", "core.quotePath=false")

        // Whose settings `git config --show-scope` calls the user's: those of the computer, the user's
        // own, and what the editor was started with. The others came with the repository.
        private val USERS_SCOPES = setOf("system", "global", "command")

        // A variable of the environment with nothing in it, which as a filter's command switches it off.
        private const val NOTHING = "KPUI_NOTHING"

        // For what nobody asked for. A repository that was cloned in part gets what it lacks from where its
        // settings say, with the programs they name for that; here Git answers without it instead
        // (since 2.45, one before does not know the variable).
        private val UNASKED = mapOf("GIT_NO_LAZY_FETCH" to "1", NOTHING to "")

        // For a look at another commit, which such a repository may have to fetch first.
        private val ASKED = emptyMap<String, String>()

        // The messages of the commits stay as they are: nobody could write in an editor that Git opens.
        private val NO_EDITOR = mapOf("GIT_EDITOR" to "true", "GIT_SEQUENCE_EDITOR" to "true")

        // What Git says before it runs a line of [reworded], which nobody has asked about.
        private const val OWN_STEP = "Executing: "

        // Id, parents, author, age, names, subject, body.
        private const val LOG_FORMAT = "--format=%H%x00%P%x00%an%x00%ar%x00%D%x00%s%x00%b%x00"
        private const val FIELDS = 7

        // Fewer letters are more likely a word than a commit's id.
        private const val SHORTEST_ID = 5

        // How Git and ssh say that they were not let in.
        private val LOCKED_OUT = listOf("Authentication failed", "Permission denied", "could not read Username", "could not read Password", "Host key verification failed")

        private const val GONE = "The stash is not there any more"

        private const val MERGE_HEAD = "MERGE_HEAD"
        private const val CHERRY_PICK_HEAD = "CHERRY_PICK_HEAD"
        private const val REVERT_HEAD = "REVERT_HEAD"

        private const val HEADS = "refs/heads/"
        private const val REMOTES = "refs/remotes/"

        // In front of a name that counts from the repository's top.
        private const val TOP = ":(top,literal)"

        /**
         * The day at [seconds] since 1970, as "2026-12-24", where the clocks stand [zone] ("+0130")
         * ahead of UTC: the author's own day, as Git prints it.
         */
        internal fun dayOf(seconds: Long, zone: String): String {
            val hours = zone.toIntOrNull() ?: 0
            val days = (seconds + (hours / 100 * 60 + hours % 100) * 60).floorDiv(86_400L)
            // Years that start in March have the odd day at their end, and 400 of them are always as long.
            val since = days + 719_468
            val era = since.floorDiv(146_097L)
            val day = since.mod(146_097L)
            val year = (day - day / 1_460 + day / 36_524 - day / 146_096) / 365
            val ofYear = day - (365 * year + year / 4 - year / 100)
            val march = (5 * ofYear + 2) / 153
            val month = if (march < 10) march + 3 else march - 9
            fun two(number: Long) = number.toString().padStart(2, '0')
            return "${year + era * 400 + if (month <= 2) 1 else 0}-${two(month)}-${two(ofYear - (153 * march + 2) / 5 + 1)}"
        }
    }
}
