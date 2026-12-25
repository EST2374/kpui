package dev.kpui.editor.model

/**
 * What Git knows about a project's files, only ever read: the editor marks what changed since
 * the last commit, and commits nothing.
 */
interface Git {
    /** What changed in the project at [root], or `null` where it is in no repository. */
    suspend fun status(root: String): GitStatus?

    /**
     * The text of the file at [path] in the last commit, or `null` where it has none (a new
     * file, no commit yet). [status] knows the name it had there, when it was renamed since.
     */
    suspend fun committed(path: String, status: GitStatus): String?
}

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
) {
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
                    // 1 XY sub mH mI mW hH hI path; 2 has a score more, and the old name after it.
                    part.startsWith("1 ") || part.startsWith("2 ") -> {
                        val isRename = part[0] == '2'
                        val name = part.split(' ', limit = if (isRename) 10 else 9).last()
                        val path = pathOf(name)
                        val old = if (isRename && parts.hasNext()) parts.next() else null
                        if (path == null) continue
                        val isNew = part[2] == 'A' || part[3] == 'A'
                        changes[path] = if (isNew) GitChange.Added else GitChange.Modified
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
            return GitStatus(branch, commit, folder, changes, renamed)
        }
    }
}

/**
 * [Git] through the `git` program: [run] starts it with the given arguments and gives what it
 * printed, or `null` when it failed or is not installed.
 */
class GitProgram(private val run: suspend (arguments: List<String>) -> String?) : Git {
    override suspend fun status(root: String): GitStatus? {
        val (prefix, folder) = git(root, "rev-parse", "--show-prefix", "--absolute-git-dir")?.split('\n') ?: return null
        val printed = git(root, "status", "--porcelain=v2", "--branch", "-z", "--", ".") ?: return null
        return GitStatus.parse(printed, root, prefix, folder)
    }

    override suspend fun committed(path: String, status: GitStatus): String? {
        val name = status.renamedFrom[path] ?: ("./" + PathText.name(path))
        // The blob as it was committed: `git show` would run a filter that the repository names.
        return git(PathText.parent(path) ?: return null, "cat-file", "blob", "HEAD:$name")
    }

    // Takes no lock, so that a commit made at the same moment does not fail on the editor, and
    // starts no file watcher that the repository's settings name.
    private suspend fun git(folder: String, vararg arguments: String): String? =
        run(listOf("-C", folder, "--no-optional-locks", "-c", "core.fsmonitor=false") + arguments)
}
