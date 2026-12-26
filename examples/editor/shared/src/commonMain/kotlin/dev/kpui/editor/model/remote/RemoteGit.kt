package dev.kpui.editor.model.remote

import dev.kpui.editor.model.CommitFate
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitApply
import dev.kpui.editor.model.GitBranch
import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.GitCommit
import dev.kpui.editor.model.GitCommitFile
import dev.kpui.editor.model.GitExchange
import dev.kpui.editor.model.GitRebase
import dev.kpui.editor.model.GitStash
import dev.kpui.editor.model.GitStatus
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.RewriteStep
import dev.kpui.editor.model.lsp.LspException
import dev.kpui.editor.model.lsp.asBoolean
import dev.kpui.editor.model.lsp.asInt
import dev.kpui.editor.model.lsp.asList
import dev.kpui.editor.model.lsp.asObject
import dev.kpui.editor.model.lsp.asString
import dev.kpui.editor.model.lsp.get
import kotlin.io.encoding.Base64

/**
 * The host's side of Git in [RemoteProtocol]: answers the requests whose names start with "git"
 * for the project at [root], and for nothing else. What a client sends is only ever a path in
 * the project (which [RemoteHost] has looked at), a commit's id, a branch that exists, or text;
 * nothing of it can become an option of the `git` program.
 */
internal class GitHost(private val root: String, private val fs: ProjectFs, private val below: (path: String) -> String) {
    // What Git said last, to whichever client: it knows the old names of renamed files, which
    // no client is asked for, since they may lie outside the project.
    private var last: GitStatus? = null

    private suspend fun ask(git: Git, all: Boolean = false): GitStatus? = (if (all) git.files(root) else git.status(root)).also { last = it }

    /** Git's own folder, which is above a project that is only a part of its repository. */
    suspend fun folder(): String? = fs.git?.let { last ?: ask(it) }?.folder

    /** Answers the request [method] about the file or folder at [path]. */
    suspend fun answer(method: String, path: String, params: Any?): Any? {
        val git = fs.git ?: throw LspException(LspException.METHOD_NOT_FOUND, "No Git here")
        return when (method) {
            "gitStatus" -> ask(git, params["all"].asBoolean() == true)?.let { GitMessages.write(it) }
            "gitCommitted" -> (last ?: ask(git))?.let { git.committed(below(path), it) }
            "gitCommittedBytes" -> (last ?: ask(git))?.let { git.committedBytes(below(path), it) }?.let { Base64.encode(it) }
            "gitBeforeConflict" -> git.beforeConflict(below(path))
            "gitSidesOfConflict" -> git.sidesOfConflict(below(path))?.toList()
            "gitCommit" -> {
                val paths = params["paths"].asList().orEmpty().map { below(it.asString() ?: throw invalid("No path")) }
                val status = ask(git, all = true) ?: return NO_REPOSITORY
                // It takes in everything, which is not what was ticked if the phone does not know of it.
                if (status.merging != (params["merging"].asBoolean() == true)) return "A merge was started or ended on the computer meanwhile. Look at the files again."
                if (status.applying?.name != params["applying"].asString()) return "A ${(status.applying ?: GitApply.CherryPick).title} was started or ended on the computer meanwhile. Look at the files again."
                if (status.rebasing != null) return "A rebase was started on the computer meanwhile. Look at the files again."
                val parts = params["parts"].asObject().orEmpty().entries.associate { (file, text) -> below(file) to (text.asString() ?: throw invalid("No text")) }
                // The parts were made from this commit's text, which need not be the last one any more.
                val seen = if (parts.isEmpty()) status else status.copy(commit = id(params["commit"]))
                git.commit(root, paths, seen, text(params, "message"), params["amend"].asBoolean() == true, parts)
            }
            "gitRollback" -> {
                val status = ask(git) ?: return NO_REPOSITORY
                git.rollback(root, below(path), status)
            }
            "gitBranches" -> git.branches(root).map { GitMessages.write(it) }
            "gitSwitch", "gitMerge", "gitRebase", "gitRenameBranch", "gitDeleteBranch" -> {
                val branch = branch(git, params) ?: return "There is no branch ${text(params, "name")} any more"
                when (method) {
                    "gitSwitch" -> git.switch(root, branch)
                    "gitMerge" -> git.merge(root, branch)
                    "gitRebase" -> git.rebase(root, branch)
                    "gitRenameBranch" -> text(params, "to").let { refusedName(it) ?: git.renameBranch(root, branch, it) }
                    else -> git.deleteBranch(root, branch)
                }
            }
            "gitOnlyOn" -> branch(git, params)?.let { git.onlyOn(root, it) } ?: 0
            "gitReplacedBy" -> branch(git, params)?.let { git.replacedBy(root, it) } ?: 0
            "gitAbortMerge" -> git.abortMerge(root)
            "gitAbortRebase" -> git.abortRebase(root)
            "gitContinueRebase" -> {
                val paths = params["paths"].asList().orEmpty().map { below(it.asString() ?: throw invalid("No path")) }
                val status = ask(git, all = true) ?: return NO_REPOSITORY
                // The files that were looked at are those of one commit, and it takes all of them.
                if (status.rebasing?.step != params["step"].asInt()) return "The rebase went on or ended on the computer meanwhile. Look at the files again."
                git.continueRebase(root, paths, status)
            }
            "gitHas" -> git.has(root, commit(params))
            "gitApply" -> git.apply(root, commit(params), how(params))
            "gitAbortApply" -> git.abortApply(root, how(params))
            "gitUnpushed" -> git.unpushed(root)
            "gitRewrite" -> {
                val steps = params["steps"].asList().orEmpty().map { step ->
                    val fate = CommitFate.entries.firstOrNull { it.name == step["fate"].asString() } ?: throw invalid("Unknown fate")
                    RewriteStep(id(step["id"]), fate, step["message"].asString())
                }
                git.rewrite(root, params["onto"]?.let { id(it) }, steps)
            }
            "gitStash" -> {
                val paths = params["paths"].asList().orEmpty().map { below(it.asString() ?: throw invalid("No path")) }
                val status = ask(git, all = true) ?: return NO_REPOSITORY
                status.waitsFor?.let { return "A $it was started on the computer meanwhile. Look at the files again." }
                git.stash(root, paths, status, text(params, "message"))
            }
            "gitStashes" -> git.stashes(root).map { GitMessages.write(it) }
            "gitUnstash", "gitDropStash" -> {
                val id = id(params["id"])
                val stash = git.stashes(root).firstOrNull { it.id == id } ?: return "The stash is not there any more"
                if (method == "gitUnstash") git.unstash(root, stash) else git.dropStash(root, stash)
            }
            "gitCreateBranch" -> text(params, "name").let { refusedName(it) ?: git.createBranch(root, it) }
            "gitExchange" -> {
                val what = GitExchange.entries.firstOrNull { it.name == params["what"].asString() } ?: throw invalid("Unknown exchange")
                git.exchange(root, what)
            }
            "gitLog", "gitBranchLog" -> {
                val count = (params["count"].asInt() ?: 0).coerceIn(1, MOST_COMMITS)
                val skip = (params["skip"].asInt() ?: 0).coerceAtLeast(0)
                val file = path.takeIf { params["file"].asBoolean() == true }?.let(below)
                // One that was deleted meanwhile has no commits.
                val everywhere = params["everywhere"].asBoolean() == true
                val branch = if (method == "gitLog" || everywhere) null else branch(git, params) ?: return emptyList<Any?>()
                git.log(root, count, skip, params["search"].asString().orEmpty(), file, branch, params["onlyNew"].asBoolean() == true, everywhere).map { GitMessages.write(it) }
            }
            "gitAnnotate" -> (last ?: ask(git))?.let { git.annotate(root, below(path), it) }?.let { lines ->
                // A commit wrote many lines, and is sent once.
                val commits = lines.distinct()
                val numbers = HashMap<GitCommit, Int>()
                for ((number, commit) in commits.withIndex()) numbers[commit] = number
                mapOf("commits" to commits.map { GitMessages.write(it) }, "lines" to lines.map { numbers.getValue(it) })
            }
            "gitChanges" -> git.changes(root, commit(params)).map { GitMessages.write(it) }
            "gitTextAt" -> git.textAt(root, below(path), id(params["id"]))
            "gitBytesAt" -> git.bytesAt(root, below(path), id(params["id"]))?.let { Base64.encode(it) }
            "gitLastMessage" -> git.lastMessage(root)
            else -> throw LspException(LspException.METHOD_NOT_FOUND, "Unknown method $method")
        }
    }

    private fun commit(params: Any?): GitCommit = GitCommit(id(params["id"]), params["parents"].asList().orEmpty().map { id(it) })

    private fun how(params: Any?): GitApply = GitApply.entries.firstOrNull { it.name == params["how"].asString() } ?: throw invalid("Unknown command")

    // Only one that there is.
    private suspend fun branch(git: Git, params: Any?): GitBranch? {
        val name = text(params, "name")
        val remote = params["remote"].asBoolean() == true
        return git.branches(root).firstOrNull { it.name == name && it.isRemote == remote }
    }

    private fun refusedName(name: String): String? = if (name.startsWith("-")) "'$name' is not a valid branch name" else null

    private fun text(params: Any?, name: String): String = params[name].asString() ?: throw invalid("No $name")

    private fun id(value: Any?): String = value.asString()?.takeIf { ID.matches(it) } ?: throw invalid("Not a commit")

    private fun invalid(why: String) = LspException(-32602, why)

    private companion object {
        val ID = Regex("[0-9a-fA-F]{4,64}")
        const val MOST_COMMITS = 5000
        const val NO_REPOSITORY = "The project is in no Git repository any more"
    }
}

/**
 * The client's side: a [Git] whose answers come through [request], which may ask twice when the
 * connection is lost, and [once], for what must not happen twice. Unlike a Git on this machine it
 * throws when the host cannot be reached: that says nothing about the project.
 */
internal class RemoteGit(
    override val commits: Boolean,
    override val splits: Boolean,
    private val request: suspend (method: String, params: Map<String, Any?>) -> Any?,
    private val once: suspend (method: String, params: Map<String, Any?>) -> Any?,
) : Git {
    override suspend fun status(root: String): GitStatus? = GitMessages.status(request("gitStatus", mapOf("path" to root)))

    override suspend fun files(root: String): GitStatus? = GitMessages.status(request("gitStatus", mapOf("path" to root, "all" to true)))

    override suspend fun committed(path: String, status: GitStatus): String? = request("gitCommitted", mapOf("path" to path)).asString()

    override suspend fun committedBytes(path: String, status: GitStatus): ByteArray? = bytes("gitCommittedBytes", mapOf("path" to path))

    override suspend fun beforeConflict(path: String): String? = ofConflict("gitBeforeConflict", path).asString()

    override suspend fun sidesOfConflict(path: String): Pair<String, String>? {
        val sides = ofConflict("gitSidesOfConflict", path).asList() ?: return null
        return (sides.getOrNull(0).asString() ?: return null) to (sides.getOrNull(1).asString() ?: return null)
    }

    private suspend fun ofConflict(method: String, path: String): Any? = try {
        request(method, mapOf("path" to path))
    } catch (unknown: LspException) {
        // A computer with an older editor does not know the question.
        if (unknown.code == LspException.METHOD_NOT_FOUND) null else throw unknown
    }

    override suspend fun commit(
        root: String, paths: List<String>, status: GitStatus, message: String, amend: Boolean, parts: Map<String, String>,
    ): String? = change(
        "gitCommit",
        mapOf("path" to root, "paths" to paths, "message" to message, "amend" to amend, "merging" to status.merging, "applying" to status.applying?.name, "parts" to parts, "commit" to status.commit),
    )

    override suspend fun rollback(root: String, path: String, status: GitStatus): String? = change("gitRollback", mapOf("path" to path))

    override suspend fun branches(root: String): List<GitBranch> =
        request("gitBranches", mapOf("path" to root)).asList().orEmpty().mapNotNull { GitMessages.branch(it) }

    override suspend fun switch(root: String, branch: GitBranch): String? = change("gitSwitch", named(root, branch))

    override suspend fun merge(root: String, branch: GitBranch): String? = change("gitMerge", named(root, branch))

    override suspend fun abortMerge(root: String): String? = change("gitAbortMerge", mapOf("path" to root))

    override suspend fun rebase(root: String, branch: GitBranch): String? = change("gitRebase", named(root, branch))

    override suspend fun replacedBy(root: String, branch: GitBranch): Int = request("gitReplacedBy", named(root, branch)).asInt() ?: 0

    override suspend fun continueRebase(root: String, paths: List<String>, status: GitStatus): String? =
        change("gitContinueRebase", mapOf("path" to root, "paths" to paths, "step" to status.rebasing?.step))

    override suspend fun abortRebase(root: String): String? = change("gitAbortRebase", mapOf("path" to root))

    override suspend fun has(root: String, commit: GitCommit): Boolean = try {
        request("gitHas", named(root, commit)).asBoolean() == true
    } catch (unknown: LspException) {
        // An older editor on the computer shows no other branch's commits.
        if (unknown.code == LspException.METHOD_NOT_FOUND) true else throw unknown
    }

    override suspend fun apply(root: String, commit: GitCommit, how: GitApply): String? = change("gitApply", named(root, commit) + ("how" to how.name))

    override suspend fun abortApply(root: String, how: GitApply): String? = change("gitAbortApply", mapOf("path" to root, "how" to how.name))

    private fun named(root: String, commit: GitCommit): Map<String, Any?> = mapOf("path" to root, "id" to commit.id, "parents" to commit.parents)

    override suspend fun unpushed(root: String): Int = request("gitUnpushed", mapOf("path" to root)).asInt() ?: 0

    override suspend fun rewrite(root: String, onto: String?, steps: List<RewriteStep>): String? = change(
        "gitRewrite", mapOf("path" to root, "onto" to onto, "steps" to steps.map { mapOf("id" to it.id, "fate" to it.fate.name, "message" to it.message) }),
    )

    override suspend fun renameBranch(root: String, branch: GitBranch, name: String): String? =
        change("gitRenameBranch", named(root, branch) + ("to" to name))

    override suspend fun onlyOn(root: String, branch: GitBranch): Int = request("gitOnlyOn", named(root, branch)).asInt() ?: 0

    override suspend fun deleteBranch(root: String, branch: GitBranch): String? = change("gitDeleteBranch", named(root, branch))

    private fun named(root: String, branch: GitBranch): Map<String, Any?> =
        mapOf("path" to root, "name" to branch.name, "remote" to branch.isRemote)

    override suspend fun createBranch(root: String, name: String): String? = change("gitCreateBranch", mapOf("path" to root, "name" to name))

    override suspend fun stash(root: String, paths: List<String>, status: GitStatus, message: String): String? =
        change("gitStash", mapOf("path" to root, "paths" to paths, "message" to message))

    override suspend fun stashes(root: String): List<GitStash> =
        request("gitStashes", mapOf("path" to root)).asList().orEmpty().mapNotNull { GitMessages.stash(it) }

    override suspend fun unstash(root: String, stash: GitStash): String? = change("gitUnstash", mapOf("path" to root, "id" to stash.id))

    override suspend fun dropStash(root: String, stash: GitStash): String? = change("gitDropStash", mapOf("path" to root, "id" to stash.id))

    override suspend fun exchange(root: String, what: GitExchange): String? = change("gitExchange", mapOf("path" to root, "what" to what.name))

    override suspend fun log(
        root: String, count: Int, skip: Int, search: String, path: String?, branch: GitBranch?, onlyNew: Boolean, everywhere: Boolean,
    ): List<GitCommit> {
        val asked = mapOf("path" to (path ?: root), "file" to (path != null), "count" to count, "skip" to skip, "search" to search, "onlyNew" to onlyNew, "everywhere" to everywhere)
        // By another name, since an older editor would answer with the commits of the branch it is on.
        val answer = if (branch == null && !everywhere) request("gitLog", asked) else known("gitBranchLog", asked + mapOf("name" to branch?.name, "remote" to (branch?.isRemote == true)))
        return answer.asList().orEmpty().mapNotNull { GitMessages.commit(it) }
    }

    override suspend fun annotate(root: String, path: String, status: GitStatus): List<GitCommit>? {
        val answer = request("gitAnnotate", mapOf("path" to path)).asObject() ?: return null
        val commits = answer["commits"].asList().orEmpty().map { GitMessages.commit(it) ?: return null }
        return answer["lines"].asList().orEmpty().map { commits.getOrNull(it.asInt() ?: -1) ?: return null }
    }

    override suspend fun changes(root: String, commit: GitCommit): List<GitCommitFile> =
        request("gitChanges", named(root, commit)).asList().orEmpty().mapNotNull { GitMessages.file(it) }

    override suspend fun textAt(root: String, path: String, id: String): String? = request("gitTextAt", mapOf("path" to path, "id" to id)).asString()

    override suspend fun bytesAt(root: String, path: String, id: String): ByteArray? = bytes("gitBytesAt", mapOf("path" to path, "id" to id))

    private suspend fun bytes(method: String, params: Map<String, Any?>): ByteArray? = known(method, params).asString()?.let { Base64.decode(it) }

    // The answer to a question that an older editor does not know.
    private suspend fun known(method: String, params: Map<String, Any?>): Any? = try {
        request(method, params)
    } catch (failure: LspException) {
        throw if (failure.code == LspException.METHOD_NOT_FOUND) RemoteException(OLDER_HOST) else failure
    }

    override suspend fun lastMessage(root: String): String? = request("gitLastMessage", mapOf("path" to root)).asString()

    // The answer is what Git has against it. Without one nobody knows whether it was done.
    private suspend fun change(method: String, params: Map<String, Any?>): String? = try {
        once(method, params).asString()
    } catch (failure: LspException) {
        when (failure.code) {
            LspException.CONNECTION_CLOSED -> "The connection to the computer was lost before it answered. Look whether it was done."
            LspException.METHOD_NOT_FOUND -> OLDER_HOST
            else -> throw failure
        }
    }
}

/** What Git says, as JSON and back. */
internal object GitMessages {
    fun write(status: GitStatus): Map<String, Any?> = mapOf(
        "branch" to status.branch, "commit" to status.commit, "folder" to status.folder,
        "changes" to status.changes.mapValues { it.value.name }, "renamedFrom" to status.renamedFrom,
        "upstream" to status.upstream, "ahead" to status.ahead, "behind" to status.behind,
        "remote" to status.remote, "merging" to status.merging,
        "rebasing" to status.rebasing?.let { mapOf("onto" to it.onto, "step" to it.step, "count" to it.count) }, "replaces" to status.replaces,
        "applying" to status.applying?.name,
    )

    fun status(message: Any?): GitStatus? {
        val status = message.asObject() ?: return null
        val changes = HashMap<String, GitChange>()
        for ((path, name) in status["changes"].asObject().orEmpty()) changes[path] = change(name) ?: continue
        val renamed = HashMap<String, String>()
        for ((path, old) in status["renamedFrom"].asObject().orEmpty()) renamed[path] = old.asString() ?: continue
        return GitStatus(
            status["branch"].asString().orEmpty(), status["commit"].asString(), status["folder"].asString().orEmpty(), changes, renamed,
            status["upstream"].asString(), status["ahead"].asInt() ?: 0, status["behind"].asInt() ?: 0,
            status["remote"].asString(), status["merging"].asBoolean() == true,
            status["rebasing"].asObject()?.let { GitRebase(it["onto"].asString().orEmpty(), it["step"].asInt() ?: 1, it["count"].asInt() ?: 1) },
            status["replaces"].asBoolean() == true, GitApply.entries.firstOrNull { it.name == status["applying"].asString() },
        )
    }

    fun write(branch: GitBranch): Map<String, Any?> = mapOf(
        "name" to branch.name, "current" to branch.isCurrent, "remote" to branch.isRemote, "upstream" to branch.upstream, "age" to branch.age,
    )

    fun branch(message: Any?): GitBranch? = GitBranch(
        message["name"].asString() ?: return null, message["current"].asBoolean() == true, message["remote"].asBoolean() == true,
        message["upstream"].asString(), message["age"].asString().orEmpty(),
    )

    fun write(commit: GitCommit): Map<String, Any?> = mapOf(
        "id" to commit.id, "parents" to commit.parents, "author" to commit.author, "age" to commit.age, "names" to commit.names,
        "subject" to commit.subject, "body" to commit.body, "path" to commit.path, "date" to commit.date,
    )

    fun commit(message: Any?): GitCommit? = GitCommit(
        message["id"].asString() ?: return null, message["parents"].asList().orEmpty().mapNotNull { it.asString() },
        message["author"].asString().orEmpty(), message["age"].asString().orEmpty(), message["names"].asList().orEmpty().mapNotNull { it.asString() },
        message["subject"].asString().orEmpty(), message["body"].asString().orEmpty(), message["path"].asString(), message["date"].asString().orEmpty(),
    )

    fun write(stash: GitStash): Map<String, Any?> = mapOf(
        "id" to stash.id, "parents" to stash.parents, "branch" to stash.branch, "age" to stash.age, "message" to stash.message,
    )

    fun stash(message: Any?): GitStash? = GitStash(
        message["id"].asString() ?: return null, message["parents"].asList().orEmpty().mapNotNull { it.asString() },
        message["branch"].asString().orEmpty(), message["age"].asString().orEmpty(), message["message"].asString().orEmpty(),
    )

    fun write(file: GitCommitFile): Map<String, Any?> = mapOf("path" to file.path, "change" to file.change.name, "was" to file.was)

    fun file(message: Any?): GitCommitFile? =
        GitCommitFile(message["path"].asString() ?: return null, change(message["change"]) ?: return null, message["was"].asString())

    private fun change(name: Any?): GitChange? = GitChange.entries.firstOrNull { it.name == name.asString() }
}
