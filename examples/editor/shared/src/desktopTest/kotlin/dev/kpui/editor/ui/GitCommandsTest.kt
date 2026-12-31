package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.ChangedLine
import dev.kpui.editor.model.CommitFate
import dev.kpui.editor.model.Conflict
import dev.kpui.editor.model.ConflictSide
import dev.kpui.editor.model.FileDiff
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
import dev.kpui.editor.model.GitWorktree
import dev.kpui.editor.model.LeftOut
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.RewriteStep
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.TestDisk
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Git's commands in the editor: the commit (Ctrl+K) with its files and their ticks, what
 * changed in them, the message, the push; the branches; and the log.
 */
class GitCommandsTest {
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val root = "/work/shop"
    private val cart = "$root/src/Cart.kt"
    private val gone = "$root/src/Old.kt"
    private val notes = "$root/notes/todo.md"
    private val filler = (1..12).joinToString("") { "// line $it\n" }
    private val before = "package shop\n\nclass Cart {\n    val items = ArrayList<Item>()\n\n    fun total() = items.sumOf { it.price }\n}\n$filler"
    private val now = "package shop\n\nclass Cart {\n    private val items = ArrayList<Item>()\n\n    fun total(discount: Int = 0) = items.sumOf { it.price } - discount\n\n    fun isEmpty() = items.isEmpty()\n}\n$filler"
    private val disk = TestDisk(cart to now, notes to "- ship it\n", "$root/src/Item.kt" to "class Item\n")

    private class Commit(val paths: List<String>, val message: String, val amend: Boolean, val parts: Map<String, String>)

    // Keeps what it is told, and has no changes in what was committed.
    private inner class FakeGit : Git {
        var status = GitStatus(
            "feat/discount", "c1", "$root/.git",
            mapOf(cart to GitChange.Modified, gone to GitChange.Deleted, notes to GitChange.Untracked),
            upstream = "origin/feat/discount",
        )
        val made = ArrayList<Commit>()
        val rolledBack = ArrayList<String>()
        var baseText: String? = "package shop\n\nclass Cart {\n    val items = ArrayList<Item>()\n\n    fun isEmpty() = items.isEmpty()\n\n    fun total() = items.sumOf { it.price }\n}\n"
        var against: String? = null

        override suspend fun status(root: String): GitStatus = status
        override suspend fun committed(path: String, status: GitStatus): String? = mapOf(cart to before, gone to "class Old\n")[path]
        override val commits: Boolean get() = true
        override suspend fun lastMessage(root: String): String = "Last one"

        override val splits: Boolean get() = true

        override suspend fun commit(root: String, paths: List<String>, status: GitStatus, message: String, amend: Boolean, parts: Map<String, String>): String? {
            against?.let { return it }
            made += Commit(paths, message, amend, parts)
            this.status = this.status.copy(changes = this.status.changes - (paths - parts.keys).toSet(), ahead = this.status.ahead + if (amend) 0 else 1)
            return null
        }

        val asked = ArrayList<String>()

        // More than one page of them.
        var story = listOf(
            GitCommit("a1b2c3d4e5", listOf("b1c2d3e4f5", "d2"), "Mina", "2 hours ago", listOf("feat/discount"), "Merge the coupons"),
            GitCommit("b1c2d3e4f5", listOf("c1d2e3f4a5"), "Mina", "5 hours ago", listOf("origin/feat/discount"), "Take the discount off the total", "The price in the list stays as it is.\n\nCloses #12"),
            GitCommit("c1d2e3f4a5", listOf("d1"), "Jon", "3 days ago", listOf("main", "v1.2"), "Name the items of the cart"),
        ) + (1..220).map { GitCommit("d$it", listOf("d${it + 1}"), "Jon", "$it weeks ago", subject = "Step $it") }

        // Only the coupons' branch has commits of its own, until one of them is brought over.
        var coupons = listOf(GitCommit("e1f2a3b4c5", listOf("e2f3a4b5c6"), "Mina", "6 days ago", subject = "Print the coupon"), GitCommit("e2f3a4b5c6", listOf("d1"), "Mina", "7 days ago", subject = "Add the coupon"))

        // The one of them that does not fit.
        var misfit = "e1f2a3b4c5"

        override suspend fun has(root: String, commit: GitCommit): Boolean = !commit.id.startsWith("e")

        override suspend fun apply(root: String, commit: GitCommit, how: GitApply): String? {
            against?.let { return it }
            if (commit.id == done) return how.isDone(commit)
            asked += "${how.title} ${commit.id}"
            if (commit.id == misfit) {
                beforeMerge = disk.contents.getValue(cart)
                disk.contents[cart] = "class Cart {\n<<<<<<< HEAD\n    val a = 1\n=======\n    val a = 2\n>>>>>>> e1f2a3b (Print the coupon)\n}\n"
                disk.contents["$root/.git/MERGE_MSG"] = "Print the coupon\n"
                status = status.copy(applying = how, changes = status.changes + (cart to GitChange.Conflicted))
                return "error: could not apply e1f2a3b"
            }
            story = listOf(GitCommit("f${asked.size}", listOf(story.first().id), "Mina", "now", subject = if (how == GitApply.Revert) "Revert \"${commit.subject}\"" else commit.subject)) + story
            coupons = coupons - commit
            status = status.copy(commit = story.first().id)
            return null
        }

        override suspend fun abortApply(root: String, how: GitApply): String? {
            asked += "abort the ${how.title}"
            disk.contents[cart] = beforeMerge
            status = status.copy(applying = null, changes = status.changes + (cart to GitChange.Modified))
            return null
        }

        override suspend fun log(root: String, count: Int, skip: Int, search: String, path: String?, branch: GitBranch?, onlyNew: Boolean, everywhere: Boolean): List<GitCommit> =
            (if (everywhere) story.take(2) + coupons + story.drop(2) else if (branch?.name == "origin/feat/coupons") if (onlyNew) coupons else coupons + story.drop(2) else if (onlyNew) emptyList() else story).filter { (search.lowercase() in it.subject.lowercase() || it.id.startsWith(search)) && (path == null || !it.id.startsWith("a")) }
                .map { if (path == null) it else it.copy(path = path) }.drop(skip).take(count)

        var own = 2
        var rewritten: Pair<String?, List<RewriteStep>>? = null

        override suspend fun unpushed(root: String): Int = own

        // The commit that is moved does not fit in its new place.
        override suspend fun rewrite(root: String, onto: String?, steps: List<RewriteStep>): String? {
            against?.let { return it }
            rewritten = onto to steps
            if (steps.first().id == "e2") {
                beforeMerge = disk.contents.getValue(cart)
                stopAt(1)
                return "error: could not apply e2"
            }
            status = status.copy(commit = "f1")
            story = listOf(GitCommit("f1", story.last().parents, "Mina", "now", subject = "Made anew"))
            return null
        }

        // The method that the open file changed is Mina's, the rest Jon's.
        override suspend fun annotate(root: String, path: String, status: GitStatus): List<GitCommit>? {
            if (path != cart) return null
            asked += "who at ${status.commit}"
            val jon = GitCommit("c1d2e3f4a5", author = "Jon", subject = "Name the items of the cart", path = "$root/src/Basket.kt", date = "2026-12-21")
            val mina = GitCommit("b1c2d3e4f5", author = "Mina Lindqvist-Oberhauser", subject = "Take the discount off the total", path = cart, date = "2026-12-24")
            return List(before.lines().size - 1) { if (it in 4..6) mina else jon }
        }

        // A commit that has nothing left to do.
        var done: String? = null
        var lookedAt: GitCommit? = null

        override suspend fun changes(root: String, commit: GitCommit): List<GitCommitFile> = if (commit.also { lookedAt = it }.id == "u1") listOf(GitCommitFile(notes, GitChange.Added)) else if (commit.id.startsWith("5")) {
            held.getValue(commit.id).filter { it.value != GitChange.Untracked }.map { GitCommitFile(it.key, it.value) }
        } else listOf(
            GitCommitFile("$root/src/Cart.kt", GitChange.Modified), GitCommitFile("$root/src/Coupon.kt", GitChange.Added),
            GitCommitFile(notes, GitChange.Modified, "$root/ideas.md"),
        )

        override suspend fun textAt(root: String, path: String, id: String): String? = if (id == "i1" || id == "u1" || id.startsWith("5")) texts[path] else if (path == cart && id == "base") before else
            "package shop\n\nclass Cart(val items: List<Item>) {\n    val total = items.sumOf { it.price }${if (id == "b1c2d3e4f5") " - discount" else ""}\n}\n"

        var all = listOf(
            GitBranch("feat/discount", isCurrent = true, upstream = "origin/feat/discount", age = "2 hours ago"),
            GitBranch("main", upstream = "origin/main", age = "3 days ago"), GitBranch("fix/cart-total", age = "5 weeks ago"),
            GitBranch("origin/feat/discount", isRemote = true, age = "2 days ago"), GitBranch("origin/main", isRemote = true, age = "3 days ago"),
            GitBranch("origin/feat/coupons", isRemote = true, age = "6 days ago"),
        )

        override suspend fun branches(root: String): List<GitBranch> = all

        override val hasWorktrees: Boolean get() = true
        var trees = listOf(GitWorktree(root, "feat/discount", isMain = true, isCurrent = true))

        // Something was changed in the folder of "main".
        override suspend fun files(root: String): GitStatus = if (root == "/work/shop-main") GitStatus("main", "c3", "", mapOf("$root/a" to GitChange.Modified)) else status

        override suspend fun worktrees(root: String): List<GitWorktree> = trees

        override suspend fun addWorktree(root: String, folder: String, branch: GitBranch, name: String?): String? {
            against?.let { return it }
            asked += "folder $folder ${branch.name} $name"
            trees = trees + GitWorktree(folder, name ?: branch.name)
            return null
        }

        override suspend fun removeWorktree(root: String, tree: GitWorktree, changesToo: Boolean): String? {
            asked += "no folder ${tree.folder} $changesToo"
            trees = trees - tree
            return null
        }

        // One of them is changed in the same lines, one has nothing new.
        override suspend fun merge(root: String, branch: GitBranch): String? {
            against?.let { return it }
            asked += "merge ${branch.name}"
            if (branch.name == "main") status = status.copy(commit = "c9")
            if (branch.name != "fix/cart-total") return null
            beforeMerge = disk.contents.getValue(cart)
            disk.contents[cart] = "package shop\n\nclass Cart {\n" +
                "<<<<<<< HEAD\n    val items = ArrayList<Item>()\n    val coupons = ArrayList<Coupon>()\n=======\n    val items = LinkedHashSet<Item>()\n>>>>>>> fix/cart-total\n" +
                "\n    fun isEmpty() = items.isEmpty()\n\n" +
                "<<<<<<< HEAD\n    fun total(discount: Int) = items.sumOf { it.price } - discount\n=======\n    fun total() = max(0, items.sumOf { it.price })\n>>>>>>> fix/cart-total\n}\n"
            status = status.copy(merging = true, changes = status.changes + (cart to GitChange.Conflicted))
            return "Automatic merge failed"
        }

        private var beforeMerge = ""

        override suspend fun beforeConflict(path: String): String? = baseText

        // What comes in has one line more at the end, which the merge took over.
        override suspend fun sidesOfConflict(path: String): Pair<String, String>? {
            if (baseText == null || status.changes[path] != GitChange.Conflicted) return null
            val text = disk.contents.getValue(path)
            fun side(side: ConflictSide) = Conflict.allIn(text).foldRight(text) { conflict, all -> all.replaceRange(conflict.start, conflict.end, conflict.keep(side)) }
            return side(ConflictSide.Mine).removeSuffix("}\n") + "    // mine\n}\n" to side(ConflictSide.Theirs)
        }

        override suspend fun abortMerge(root: String): String? {
            asked += "abort"
            disk.contents[cart] = beforeMerge
            status = status.copy(merging = false, changes = status.changes + (cart to GitChange.Modified))
            return null
        }

        // Onto one branch it goes through, onto the other two of three commits are in conflict.
        override suspend fun rebase(root: String, branch: GitBranch): String? {
            against?.let { return it }
            asked += "rebase ${branch.name}"
            if (branch.name != "fix/cart-total") {
                status = status.copy(commit = "c9", ahead = 3, behind = 2, replaces = true)
                return null
            }
            beforeMerge = disk.contents.getValue(cart)
            stopAt(1)
            return "error: could not apply c1"
        }

        private fun stopAt(step: Int) {
            disk.contents[cart] = "package shop\n\nclass Cart {\n<<<<<<< HEAD\n    val items = LinkedHashSet<Item>()\n=======\n    val items = ArrayList<Item>($step)\n>>>>>>> c1d2e3f (Step $step)\n}\n"
            status = status.copy(commit = "r$step", rebasing = GitRebase("fix/cart-total", step, 3), changes = mapOf(cart to GitChange.Conflicted, notes to GitChange.Untracked))
        }

        override suspend fun replacedBy(root: String, branch: GitBranch): Int = if (branch.name == "main") 2 else 0

        override suspend fun continueRebase(root: String, paths: List<String>, status: GitStatus): String? {
            against?.let { return it }
            asked += "continue with ${paths.map { it.substringAfterLast('/') }}"
            if (status.rebasing!!.step == 1) {
                stopAt(3)
                return "error: could not apply c3"
            }
            this.status = status.copy(commit = "r4", rebasing = null, changes = mapOf(notes to GitChange.Untracked))
            return null
        }

        override suspend fun abortRebase(root: String): String? {
            asked += "abort the rebase"
            disk.contents[cart] = beforeMerge
            status = status.copy(commit = "c1", rebasing = null, changes = mapOf(cart to GitChange.Modified))
            return null
        }

        var away = emptyList<GitStash>()
        private val texts = HashMap<String, String>()

        override suspend fun stash(root: String, paths: List<String>, status: GitStatus, message: String): String? {
            against?.let { return it }
            for (path in paths) texts[path] = disk.contents[path].orEmpty()
            if (cart in paths) disk.contents[cart] = before
            away = listOf(GitStash("5${away.size}", listOf("base", "i1", "u1"), status.branch, "2 minutes ago", message)) + away
            held[away.first().id] = status.changes.filterKeys { it in paths }
            this.status = status.copy(changes = status.changes - paths.toSet())
            return null
        }

        private val held = HashMap<String, Map<String, GitChange>>()

        override suspend fun stashes(root: String): List<GitStash> = away

        override suspend fun unstash(root: String, stash: GitStash): String? {
            against?.let { return it }
            for (path in held.getValue(stash.id).keys) disk.contents[path] = texts.getValue(path)
            status = status.copy(changes = status.changes + held.getValue(stash.id))
            return dropStash(root, stash)
        }

        override suspend fun dropStash(root: String, stash: GitStash): String? {
            away = away - stash
            return null
        }

        override suspend fun renameBranch(root: String, branch: GitBranch, name: String): String? {
            against?.let { return it }
            all = all.map { if (it == branch) it.copy(name = name) else it }
            if (branch.isCurrent) status = status.copy(branch = name)
            return null
        }

        override suspend fun onlyOn(root: String, branch: GitBranch): Int = if (branch.name == "main") 0 else 3

        override suspend fun deleteBranch(root: String, branch: GitBranch): String? {
            all = all - branch
            return null
        }

        override suspend fun switch(root: String, branch: GitBranch): String? {
            against?.let { return it }
            asked += "to ${branch.name}"
            status = status.copy(branch = branch.name)
            return null
        }

        override suspend fun createBranch(root: String, name: String): String? {
            asked += "new $name"
            status = status.copy(branch = name)
            return null
        }

        override suspend fun exchange(root: String, what: GitExchange): String? {
            against?.let { return it }
            asked += what.name
            status = when (what) {
                GitExchange.ForcePush -> status.copy(ahead = 0, behind = 0, replaces = false)
                GitExchange.Push -> status.copy(ahead = 0, upstream = status.upstream ?: "${status.remote}/${status.branch}")
                GitExchange.Pull -> status.copy(behind = 0, commit = "c2")
                GitExchange.Fetch -> status.copy(behind = 2)
            }
            return null
        }

        override suspend fun rollback(root: String, path: String, status: GitStatus): String? {
            rolledBack += path
            this.status = this.status.copy(changes = this.status.changes - path)
            return null
        }
    }

    private val git = FakeGit()

    private inner class GitDisk : ProjectFs by disk {
        override val git: Git get() = this@GitCommandsTest.git
    }

    // Shells that only note what they were to run.
    private class FakeShells : Shells {
        val commands = ArrayList<String?>()
        override val name: String get() = "sh"
        override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell {
            commands += command
            throw IllegalStateException("no shell here")
        }
    }

    private fun open(theme: Theme = Theme.light(), scale: Float = 1f, fs: ProjectFs = GitDisk(), at: String = root, shells: Shells? = null, commit: Boolean = true): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(fs, at)
        ide.mainMenu = true
        ide.shells = shells
        val window = HeadlessWindow(1200, 760, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        until(window, "Git") { ide.gitStatus != null }
        if (!commit) return ide to window
        window.window.keyDown("k", Modifiers(control = true))
        until(window, "the files") { ide.commits?.status != null }
        return ide to window
    }

    private fun pass(window: HeadlessWindow, millis: Long) {
        clock.advance(millis)
        repeat(10) {
            window.renderFrame()
            clock.advance(1)
            Thread.sleep(3)
        }
        window.renderFrame()
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            pass(window, 50)
        }
        window.renderFrame()
    }

    // A key and the frame after it, which the next key is for.
    private fun HeadlessWindow.press(key: String) {
        window.keyDown(key)
        renderFrame()
    }

    @Test
    fun commitsWhatIsTicked() {
        val (ide, window) = open()
        val tool = ide.commits!!
        assertEquals(listOf(cart, gone), tool.ticked, "a new file is not ticked by itself")
        assertTrue(window.shows("Cart.kt") && window.shows("Old.kt") && window.shows("todo.md"))
        // The message has the focus: Ctrl+K, type, Ctrl+Enter.
        window.window.textInput("Add a discount")
        assertEquals("Add a discount", tool.message)
        tool.tick(listOf(gone), false)
        tool.tick(listOf(notes), true)
        window.renderFrame()
        assertTrue(window.shows("Commit 2"))
        window.window.keyDown(Keys.Enter, Modifiers(control = true))
        until(window, "the commit") { git.made.size == 1 && !tool.busy }
        val commit = git.made.single()
        assertEquals(listOf(notes, cart), commit.paths)
        assertEquals("Add a discount" to false, commit.message to commit.amend)
        assertEquals("", tool.message)
        assertTrue(window.shows("Committed 2 files"))
        assertEquals(listOf(gone), tool.ticked, "what was left out is there for the next one")
        until(window, "the tree's colours") { ide.gitStatus!!.changes.keys == setOf(gone) }
    }

    @Test
    fun saysWhatIsMissingAndWhatGitHasAgainstIt() {
        val (ide, window) = open()
        val tool = ide.commits!!
        window.click("commit")
        window.renderFrame()
        assertTrue(window.shows("Say in a message what you changed"))
        tool.message = "x"
        tool.tick(listOf(cart, gone), false)
        window.renderFrame()
        window.click("commit")
        window.renderFrame()
        assertTrue(window.shows("Tick the files to commit"))
        tool.tick(listOf(cart), true)
        git.against = "ktlint: no wildcard imports"
        window.renderFrame()
        window.click("commit")
        until(window, "the hook") { tool.refused != null && !tool.busy }
        assertTrue(window.shows("ktlint: no wildcard imports"))
        assertEquals("x", tool.message, "nothing typed is lost")
        assertTrue(git.made.isEmpty())
        // The panel closed and opened again has it all.
        window.window.keyDown(Keys.Escape)
        assertFalse(ide.commitOpen)
        ide.openCommit()
        pass(window, 100)
        assertEquals("x" to listOf(cart), tool.message to tool.ticked)
    }

    @Test
    fun showsWhatChangedInAFile() {
        val (ide, window) = open()
        val tool = ide.commits!!
        window.clickText("Cart.kt")
        until(window, "the comparison") { window.shows("+4") }
        assertTrue(window.shows("−2"))
        assertTrue(window.shows("⋯ 10 lines"))
        assertFalse(window.shows("// line 9"))
        window.clickText("⋯ 10 lines")
        window.renderFrame()
        assertTrue(window.shows("// line 9"))
        // Down goes to the next file, Space ticks it, Enter opens one that is there.
        window.press(Keys.Down)
        assertEquals(gone, tool.shown)
        window.press(Keys.Space)
        assertFalse(tool.isTicked(gone))
        window.press(Keys.Enter)
        assertNull(ide.files.activePath, "a file that is gone")
        window.press(Keys.Up)
        window.press(Keys.Enter)
        until(window, "the file") { ide.files.activePath == cart }
        assertNull(tool.shown)
        assertTrue(ide.commitOpen, "the message can go on")
        // On a group it ticks all of it, or none.
        window.clickText("Changes")
        window.press(Keys.Space)
        assertEquals(listOf(cart, gone), tool.ticked)
        window.press(Keys.Space)
        assertEquals(emptyList(), tool.ticked)
    }

    @Test
    fun commitsSingleChangesOfAFile() {
        val (ide, window) = open()
        val tool = ide.commits!!
        tool.show(cart)
        until(window, "the comparison") { window.shows("+4") }
        fun ticks() = window.find { it.key == "tick" && it.bounds.x > window.boundsOf("comparison").x }
        assertEquals(2, ticks().size, "one for each change, however many lines it has")
        // The items' line stays out; the new method and the changed one over it are one change.
        tool.tickChange(3)
        window.renderFrame()
        assertTrue(tool.isTicked(cart) && tool.isParted(cart))
        assertTrue(window.shows("1 of 2 changes"))
        assertFalse(tool.isParted(gone))
        tool.message = "Only some"
        window.renderFrame()
        window.click("commit")
        until(window, "the commit") { git.made.size == 1 && !tool.busy }
        val commit = git.made.single()
        assertEquals(listOf(gone, cart), commit.paths.sortedDescending())
        assertEquals(mapOf(cart to now.replace("private val", "val")), commit.parts)
        assertFalse(tool.isParted(cart), "the rest is for the next one")

        // Without its last change the file stays out; one more puts it in again.
        tool.show(cart)
        until(window, "the comparison") { window.shows("+4") }
        for (start in listOf(3, 5)) tool.tickChange(start)
        assertFalse(tool.isTicked(cart))
        tool.tickChange(5)
        window.renderFrame()
        assertTrue(window.shows("1 of 2 changes"))
        // The file's own tick takes all of it, then nothing.
        window.clickText("todo.md")
        window.press(Keys.Up)
        window.press(Keys.Up)
        assertEquals(cart, tool.shown)
        window.press(Keys.Space)
        assertTrue(tool.isTicked(cart) && !tool.isParted(cart))
        window.press(Keys.Space)
        assertFalse(tool.isTicked(cart))
    }

    @Test
    fun commitsSingleLinesOfAChange() {
        val (ide, window) = open()
        val tool = ide.commits!!
        tool.show(cart)
        until(window, "the comparison") { window.shows("+4") }
        fun lines() = window.find { it.key == "line" }.sortedBy { it.bounds.y }
        val texts = tool.comparison.diff!!.let { diff -> diff.changeStarts.flatMap { start -> List(diff.lineCount(start)) { ChangedLine(start, it) } } }
        assertEquals(texts.size, lines().size)
        // The numbers of a line leave out this one.
        val last = lines().last()
        window.click(last)
        window.renderFrame()
        assertTrue(tool.isParted(cart) && window.shows("${texts.size - 1} of ${texts.size} lines"), "one is out")
        // With Shift all up to there do the same.
        val third = lines()[2]
        window.window.mouseDown(third.center.x, third.center.y, modifiers = Modifiers(shift = true))
        window.window.mouseUp(third.center.x, third.center.y, modifiers = Modifiers(shift = true))
        window.renderFrame()
        assertTrue(window.shows("1 of 2 changes"), "all of the second change is out")
        tool.tickLines(listOf(texts.last()), on = true)
        window.renderFrame()
        assertTrue(window.shows("3 of ${texts.size} lines"))
        tool.message = "One line"
        // The change itself is another one now: what its lines are nobody knows, so that it stays out.
        val written = disk.contents.getValue(cart)
        disk.contents[cart] = written.replace("- discount", "- 2 * discount")
        tool.refresh(git.status)
        until(window, "the choice again") { window.shows("1 of 2 changes") }
        disk.contents[cart] = written
        tool.refresh(git.status)
        until(window, "the text again") { "- discount" in tool.comparison.diff!!.new.toString() }
        tool.tickLines(listOf(texts.last()), on = true)
        tool.commit()
        until(window, "the commit") { git.made.size == 1 && !tool.busy }
        val diff = FileDiff(before, now)
        assertEquals(mapOf(cart to diff.part(diff.choose(LeftOut(), texts.drop(2).dropLast(1), go = false))), git.made.single().parts)
        // The tick of a change that is cut puts all of it in.
        tool.show(cart)
        until(window, "the comparison") { window.shows("+4") }
        tool.tickLines(listOf(texts.last()), on = false)
        window.renderFrame()
        val tick = window.find { it.key == "tick" && it.bounds.x > window.boundsOf("comparison").x }.maxBy { it.bounds.y }
        window.click(tick)
        window.renderFrame()
        assertFalse(tool.isParted(cart))
    }

    @Test
    fun commitsAPartOfANewFile() {
        val (ide, window) = open()
        val tool = ide.commits!!
        disk.contents[notes] = "# Todo\n\nMilk\nBread\nTea\n"
        tool.show(notes)
        until(window, "the comparison") { window.shows("+5") }
        assertFalse(tool.isTicked(notes), "a new file goes in when it is asked for")
        assertTrue(tool.comparison.diff!!.changeStarts.single().let { ChangedLine(it, 2) in LeftOut(setOf(it)) })
        // Its lines are chosen as those of a change are, and a first one takes the file along.
        fun lines() = window.find { it.key == "line" }.sortedBy { it.bounds.y }
        window.click(lines()[0])
        window.click(lines()[3])
        window.renderFrame()
        assertTrue(tool.isParted(notes) && window.shows("2 of 5 lines"))
        window.screenshot(File("build/editor/commit-new-file.png"))
        tool.refresh(git.status)
        until(window, "the comparison again") { window.shows("2 of 5 lines") }
        tool.message = "Bread first"
        tool.commit()
        until(window, "the commit") { git.made.size == 1 && !tool.busy }
        assertEquals(mapOf(notes to "# Todo\nBread\n"), git.made.single().parts)
        // All of it again is the file as a whole.
        tool.show(notes)
        until(window, "the comparison") { window.shows("+5") }
        tool.tickChange(0)
        assertTrue(tool.isTicked(notes) && !tool.isParted(notes))
        tool.tickChange(0)
        assertFalse(tool.isTicked(notes))
    }

    @Test
    fun aChoiceAmongChangesFollowsTheFile() {
        val (ide, window) = open()
        val tool = ide.commits!!
        tool.show(cart)
        until(window, "the comparison") { window.shows("+4") }
        tool.tickChange(5)
        // Another line changes further up, and the one that stays out changes again.
        fun write(text: String, shown: String) {
            disk.contents[cart] = text
            tool.refresh(git.status)
            until(window, shown) { window.shows(shown) }
        }
        write(now.replace("package shop", "package store").replace("- discount", "- 2 * discount"), "2 of 3 changes")
        // Behind the panel's back nothing goes in that was not seen.
        tool.message = "x"
        disk.contents[cart] = "// more\n" + disk.contents.getValue(cart).replace("class Cart", "class Basket")
        tool.commit()
        until(window, "the refusal") { tool.refused != null && !tool.busy }
        assertEquals("Cart.kt changed since you chose what goes in. Look at its ticks again.", tool.refused)
        assertTrue(git.made.isEmpty())
        until(window, "what is there now") { window.shows("class Basket {") }
        assertTrue(window.shows("2 of 3 changes"))
        tool.commit()
        until(window, "the commit") { git.made.size == 1 && !tool.busy }
        assertTrue(git.made.single().parts.getValue(cart).startsWith("// more\npackage store") && "discount" !in git.made.single().parts.getValue(cart))
        // Undone, there is nothing left out.
        tool.show(cart)
        until(window, "the comparison") { tool.comparison.diff != null }
        tool.tickChange(5)
        assertTrue(tool.isParted(cart))
        disk.contents[cart] = before.replace("package shop", "package store")
        tool.refresh(git.status)
        until(window, "the only change") { !tool.isParted(cart) }
        assertTrue(tool.isTicked(cart))
    }

    @Test
    fun rollsAFileBackAfterAsking() {
        val (ide, window) = open()
        ide.commits!!.show(cart)
        until(window, "the comparison") { window.shows("+4") }
        window.click("rollbackFile")
        pass(window, 400)
        // The focus starts on "Cancel": Enter alone loses nothing.
        window.window.keyDown(Keys.Enter)
        pass(window, 400)
        assertTrue(window.find { it.key == "rollbackYes" }.isEmpty())
        assertTrue(git.rolledBack.isEmpty())
        window.click("rollbackFile")
        pass(window, 400)
        window.click("rollbackYes")
        until(window, "the rollback") { git.rolledBack.isNotEmpty() && !ide.commits!!.busy }
        assertEquals(listOf(cart), git.rolledBack)
        assertNull(ide.commits!!.shown)
    }

    @Test
    fun changesTheLastCommit() {
        val (ide, window) = open()
        val tool = ide.commits!!
        window.clickText("Change the last commit")
        until(window, "its message") { tool.message == "Last one" }
        val warning = "It is on origin/feat/discount already: the next push then has to replace it there."
        assertNotNull(window.window.semantics().find(warning))
        window.clickText("Change the last commit")
        assertEquals("", tool.message, "it goes as it came")
        tool.message = "Mine"
        window.clickText("Change the last commit")
        pass(window, 50)
        assertEquals("Mine", tool.message)
        tool.tick(listOf(cart, gone), false)
        tool.commit()
        until(window, "the commit") { git.made.size == 1 && !tool.busy }
        assertEquals(true to emptyList(), git.made.single().let { it.amend to it.paths })
        assertFalse(tool.amend)
    }

    @Test
    fun pushesInTheTerminal() {
        val shells = FakeShells()
        val (ide, window) = open(shells = shells)
        assertFalse(window.shows("Push 1 commit"))
        ide.commits!!.message = "x"
        ide.commits!!.commit()
        until(window, "the commit") { window.shows("Push 1 commit") }
        window.click("push")
        until(window, "the push") { shells.commands == listOf<String?>("git push") }
        assertTrue(ide.runs.isEmpty(), "Shift+F10 pushes nothing")
        git.status = git.status.copy(upstream = null, remote = "my fork")
        ide.pushCommits()
        until(window, "the new branch") { shells.commands.lastOrNull() == "git push -u 'my fork' HEAD" }
    }

    @Test
    fun goesToAnotherBranch() {
        val (ide, window) = open(commit = false)
        window.click("branch")
        val picker = ide.branches!!
        until(window, "the branches") { picker.branches.isNotEmpty() }
        assertEquals(listOf("feat/discount", "main", "fix/cart-total", "origin/feat/coupons"), picker.branches.map { it.name }, "none twice")
        assertTrue(window.shows("3 days ago"))
        // The field has the focus; Enter takes the best match.
        window.window.textInput("mn")
        window.press(Keys.Enter)
        until(window, "the branch") { ide.gitStatus?.branch == "main" }
        assertEquals(listOf("to main"), git.asked)
        assertFalse(picker.isOpen)
        // Git refuses: the list stays, with what it said.
        ide.openBranches()
        git.against = "Your local changes would be overwritten"
        pass(window, 300)
        window.click("branch:origin/feat/coupons")
        until(window, "the refusal") { picker.refused != null }
        assertTrue(window.shows("Your local changes would be overwritten"))
        assertTrue(picker.isOpen)
        window.window.keyDown(Keys.Escape)
        assertFalse(picker.isOpen)
    }

    @Test
    fun makesABranchWithTheNameThatWasTyped() {
        val (ide, window) = open(commit = false)
        window.window.keyDown("b", Modifiers(control = true, shift = true))
        val picker = ide.branches!!
        until(window, "the branches") { picker.branches.isNotEmpty() }
        assertNull(picker.newName)
        picker.query = "main"
        assertNull(picker.newName, "it is there")
        // Close to one that is there: Enter would go to that, a click makes the new one.
        picker.query = "fix/cart"
        pass(window, 300)
        window.click("newBranch")
        until(window, "the branch") { ide.gitStatus?.branch == "fix/cart" }
        ide.openBranches()
        picker.query = "try something  "
        window.renderFrame()
        window.press(Keys.Enter)
        until(window, "the second") { git.asked.size == 2 && !picker.isOpen }
        assertEquals(listOf("new fix/cart", "new try-something"), git.asked)
    }

    @Test
    fun checksBranchesOutInFoldersOfTheirOwn() {
        val (ide, window) = open(commit = false, scale = 2f)
        val opened = ArrayList<String>()
        val out = File("build/editor").apply { mkdirs() }
        ide.onOpenRecent = { opened += it }
        git.trees += listOf(GitWorktree("/work/shop-main", "main"), GitWorktree("/work/shop-old", null, "c1d2e3f4a5"))
        ide.openBranches()
        val picker = ide.branches!!
        until(window, "the folders") { picker.folders.isNotEmpty() }
        window.advance(400)
        // The list says where each one is, and goes there: Git has a branch in one folder only.
        assertTrue(window.shows("in shop-main") && window.shows("in shop-old"))
        window.screenshot(File(out, "branch-folders.png"))
        window.click("branch:main")
        assertEquals(listOf("/work/shop-main"), opened)
        assertTrue(git.asked.isEmpty() && !picker.isOpen)
        ide.openBranches()
        window.advance(400)
        window.click("folder:/work/shop-old")
        assertEquals("/work/shop-old", opened.last())

        // Another branch, in a folder that is named after it.
        ide.openBranches()
        picker.commands(picker.branches.single { it.name == "fix/cart-total" })
        window.advance(400)
        window.click("beside")
        window.renderFrame()
        window.press(Keys.Enter)
        until(window, "the project there") { opened.size == 3 }
        assertEquals("folder /work/shop-fix-cart-total fix/cart-total null", git.asked.last())
        assertEquals("/work/shop-fix-cart-total", opened.last())

        // The one that is here needs a new branch for a second folder, whose name follows the branch's.
        ide.openBranches()
        picker.commands(picker.branches.single { it.isCurrent })
        window.advance(400)
        window.click("beside")
        window.renderFrame()
        for (c in "try it") window.window.textInput("$c")
        window.renderFrame()
        assertTrue(window.shows("/work/shop-try-it"))
        window.screenshot(File(out, "branch-new-folder.png"))
        window.click("folderYes")
        until(window, "the new branch") { opened.size == 4 }
        assertEquals("folder /work/shop-try-it feat/discount try-it", git.asked.last())

        // Its folder goes, after a question where something would be lost; the branch stays.
        ide.openBranches()
        until(window, "the folders") { picker.folders.size == 5 }
        picker.commands(picker.branches.single { it.name == "main" })
        window.advance(400)
        assertTrue(window.find { it.key == "delete" }.isEmpty())
        window.click("deleteFolder")
        until(window, "the question") { window.shows("1 file in it is changed or new, in no commit, and lost with /work/shop-main.") }
        window.click("deleteFolderYes")
        until(window, "the end of it") { picker.done == "Deleted /work/shop-main" }
        assertEquals("no folder /work/shop-main true", git.asked.last())
        assertNull(picker.folderOf(GitBranch("main")))
    }

    @Test
    fun mergesRenamesAndDeletesBranches() {
        val (ide, window) = open(commit = false)
        ide.openBranches()
        val picker = ide.branches!!
        until(window, "the branches") { picker.branches.isNotEmpty() }
        fun names() = picker.branches.map { it.name }
        fun more(branch: String) {
            val line = window.boundsOf("branch:$branch")
            window.click(line.right - 15f, line.center.y)
            window.renderFrame()
            assertEquals(branch, picker.chosen?.name)
        }
        // The current branch can only get another name, one of a remote only be taken in.
        more("feat/discount")
        assertTrue(window.shows("Rename…") && window.find { it.key == "delete" }.isEmpty() && !window.shows("Go to this branch"))
        window.window.keyDown(Keys.Escape)
        window.renderFrame()
        assertTrue(picker.isOpen && picker.chosen == null, "back to the list")
        more("origin/feat/coupons")
        assertTrue(window.shows("Merge into feat/discount") && !window.shows("Rename…") && window.find { it.key == "delete" }.isEmpty())
        window.click("merge")
        until(window, "the answer") { window.shows("origin/feat/coupons has nothing new") }

        // With the keys: down to the second line, right, down to the merge.
        window.press(Keys.Down)
        window.press(Keys.Down)
        window.press(Keys.Right)
        assertEquals("main", picker.chosen?.name)
        window.press(Keys.Down)
        window.press(Keys.Enter)
        until(window, "the merge") { window.shows("Merged main into feat/discount") }
        assertEquals(listOf("merge origin/feat/coupons", "merge main"), git.asked)

        more("main")
        window.click("rename")
        window.renderFrame()
        assertTrue(window.shows("origin/main keeps its name."))
        git.against = "fatal: a branch named 'trunk' already exists"
        window.window.keyDown("a", Modifiers(control = true))
        window.window.textInput("trunk")
        window.press(Keys.Enter)
        until(window, "the refusal") { window.shows("fatal: a branch named 'trunk' already exists") }
        git.against = null
        window.click("renameYes")
        until(window, "the new name") { "trunk" in names() }
        assertTrue(window.shows("main is trunk now") && picker.chosen == null)

        // What only this branch has is lost with it, and that is said before.
        more("fix/cart-total")
        window.click("delete")
        until(window, "the question") { window.shows("3 commits are on no other branch, and lost with this one.") }
        assertTrue("fix/cart-total" in names())
        // Enter once more is no yes.
        window.press(Keys.Enter)
        assertTrue(window.shows("Rename…"))
        window.click("delete")
        until(window, "the question again") { window.find { it.key == "deleteYes" }.isNotEmpty() }
        window.click("deleteYes")
        until(window, "the deletion") { "fix/cart-total" !in names() && window.shows("Deleted fix/cart-total") }
        assertTrue(picker.isOpen)
    }

    @Test
    fun aMergeThatStopsGoesOnInTheCommit() {
        val (ide, window) = open(commit = false)
        disk.contents["$root/.git/MERGE_MSG"] = "Merge branch 'fix/cart-total'\n"
        ide.openBranches()
        val picker = ide.branches!!
        until(window, "the branches") { picker.branches.isNotEmpty() }
        picker.commands(picker.branches.first { it.name == "fix/cart-total" })
        window.renderFrame()
        window.click("merge")
        until(window, "the commit") { ide.commitOpen && ide.commits!!.message == "Merge branch 'fix/cart-total'" }
        assertFalse(picker.isOpen)
        until(window, "what to do") { window.shows("1 file is in conflict.") }
        assertNull(ide.commits!!.refused)
        // Another one has to wait.
        picker.open()
        picker.merge(GitBranch("main"))
        until(window, "the refusal") { picker.refused == "A merge waits to be committed already" }
        picker.close()
        pass(window, 300)
        window.click("abortMerge")
        pass(window, 300)
        // Enter alone gives nothing up.
        window.window.keyDown(Keys.Enter)
        pass(window, 300)
        assertTrue(window.find { it.key == "abortYes" }.isEmpty())
        assertEquals(listOf("merge fix/cart-total"), git.asked)
        window.click("abortMerge")
        pass(window, 300)
        window.click("abortYes")
        until(window, "the end") { window.shows("Gave up the merge") }
        assertEquals(listOf("merge fix/cart-total", "abort"), git.asked)
        assertEquals("", ide.commits!!.message)
        assertTrue(window.find { it.key == "abortMerge" }.isEmpty())
    }

    @Test
    fun aRebaseOfWhatIsPushedAsksAndThePushAfterItReplaces() {
        val (ide, window) = open(commit = false)
        ide.openBranches()
        val picker = ide.branches!!
        until(window, "the branches") { picker.branches.isNotEmpty() }
        picker.commands(picker.branches.first { it.name == "main" })
        window.renderFrame()
        assertTrue(window.shows("Rebase feat/discount onto main"))
        window.click("rebase")
        until(window, "the question") { window.find { it.key == "rebaseYes" }.isNotEmpty() }
        assertEquals(emptyList(), git.asked)
        window.click("rebaseYes")
        until(window, "the rebase") { git.asked.isNotEmpty() && window.find { it.key == "rebaseYes" }.isEmpty() }
        assertEquals(listOf("rebase main"), git.asked)
        picker.close()
        pass(window, 300)

        // The push shows what it does first, from the key as from the button; there is nothing to pull.
        ide.pushCommits()
        until(window, "the question") { window.shows("Replace origin/feat/discount?") }
        assertTrue(window.find { it.key == "pull" }.isEmpty())
        window.press(Keys.Enter)
        pass(window, 300)
        assertEquals(listOf("rebase main"), git.asked, "Enter is no yes")
        window.click("push")
        pass(window, 300)
        window.click("forceYes")
        until(window, "the push") { git.asked.size == 2 && window.find { it.key == "push" }.isEmpty() }
        assertEquals(listOf("rebase main", "ForcePush"), git.asked)
    }

    @Test
    fun theTerminalForcesAPushOnlyAfterTheQuestion() {
        git.status = git.status.copy(ahead = 1, behind = 1, replaces = true)
        val shells = FakeShells()
        val (ide, window) = open(shells = shells, commit = false)
        ide.pushCommits()
        until(window, "the question") { window.shows("Replace origin/feat/discount?") }
        assertEquals(emptyList(), shells.commands)
        pass(window, 300)
        window.click("forceYes")
        until(window, "the push") { shells.commands.isNotEmpty() }
        assertEquals(listOf<String?>("git push --force-with-lease --force-if-includes"), shells.commands)
    }

    @Test
    fun aRebaseThatStopsGoesOnCommitByCommit() {
        val (ide, window) = open(commit = false)
        ide.openBranches()
        val picker = ide.branches!!
        picker.rebase(GitBranch("fix/cart-total"))
        until(window, "the first stop") { ide.commitOpen && window.shows("Rebase, commit 1 of 3") && window.shows("1 file is in conflict.") }
        assertFalse(picker.isOpen)
        assertTrue(window.shows("rebasing 1 of 3"), "in the bar at the foot")
        assertTrue(window.find { it.key == "commitMessage" || it.key == "commit" || it.key == "push" }.isEmpty())
        picker.open()
        picker.merge(GitBranch("main"))
        until(window, "the refusal") { picker.refused?.startsWith("A rebase waits") == true }
        picker.close()
        pass(window, 300)
        window.click("continueRebase")
        until(window, "the marks") { window.shows("Still in conflict: Cart.kt") }

        // Mine is what my commit has, though Git writes it as what comes in.
        ide.open(cart)
        until(window, "the conflict") { window.shows("1 conflict") }
        val code = ide.editorOf(cart)!!.code
        code.goToConflict()
        window.renderFrame()
        window.click("keepMine")
        assertEquals("package shop\n\nclass Cart {\n    val items = ArrayList<Item>(1)\n}\n", code.rope.toString())
        window.renderFrame()
        // What is not saved yet goes in as well.
        window.click("continueRebase")
        until(window, "the next stop") { window.shows("Rebase, commit 3 of 3") }
        until(window, "its text in the editor") { "ArrayList<Item>(3)" in code.rope.toString() }
        code.goToConflict()
        code.resolveConflict(ConflictSide.Theirs)
        assertTrue("LinkedHashSet" in code.rope.toString() && "ArrayList" !in code.rope.toString())
        window.renderFrame()
        window.click("continueRebase")
        until(window, "the end") { git.status.rebasing == null && window.find { it.key == "commitMessage" }.isNotEmpty() }
        assertEquals(listOf("rebase fix/cart-total", "continue with [Cart.kt]", "continue with [Cart.kt]"), git.asked)
    }

    @Test
    fun aRebaseCanBeGivenUp() {
        val (ide, window) = open(commit = false)
        val before = disk.contents[cart]
        ide.openBranches()
        ide.branches!!.rebase(GitBranch("fix/cart-total"))
        until(window, "the stop") { ide.commitOpen && window.shows("1 file is in conflict.") }
        ide.commits!!.message = "typed before"
        window.click("abortMerge")
        pass(window, 300)
        window.click("abortYes")
        until(window, "the end") { window.shows("Gave up the rebase") }
        assertEquals(listOf("rebase fix/cart-total", "abort the rebase"), git.asked)
        assertEquals("typed before", ide.commits!!.message)
        assertEquals(before, disk.contents[cart])
    }

    @Test
    fun deletingOnTheRemoteAlwaysAsks() {
        val (ide, window) = open(commit = false)
        ide.openBranches()
        val picker = ide.branches!!
        until(window, "the branches") { picker.branches.isNotEmpty() }
        fun asked() = window.find { it.key == "deleteYes" }.isNotEmpty()
        picker.commands(picker.branches.first { it.name == "origin/feat/coupons" })
        window.renderFrame()
        window.click("deleteThere")
        until(window, "the question") { asked() }
        window.click("deleteCancel")
        window.renderFrame()
        assertTrue(git.all.any { it.name == "origin/feat/coupons" })
        window.click("deleteThere")
        until(window, "the question") { asked() }
        window.click("deleteYes")
        until(window, "the deletion") { window.shows("Deleted origin/feat/coupons") }
        // The one that a branch here is pushed to, which the list does not name; not one it only started at.
        picker.commands(GitBranch("feat/discount", isCurrent = true, upstream = "origin/feat/discount"))
        window.renderFrame()
        window.click("deleteThere")
        until(window, "the question") { asked() }
        window.click("deleteYes")
        until(window, "the deletion") { window.shows("Deleted origin/feat/discount") }
        picker.commands(GitBranch("feat/new", upstream = "origin/main"))
        window.renderFrame()
        assertTrue(window.find { it.key == "deleteThere" }.isEmpty())
    }

    @Test
    fun solvesTheConflictsOfAMergeInTheText() {
        val (ide, window) = open(commit = false)
        ide.openBranches()
        ide.branches!!.merge(GitBranch("fix/cart-total"))
        until(window, "the commit") { ide.commitOpen && window.shows("1 file is in conflict.") }
        window.clickText("Cart.kt")
        until(window, "the comparison") { window.shows("Solve…") }
        window.click("openFile")
        until(window, "the conflicts") { window.shows("2 conflicts") }
        val code = ide.editorOf(cart)!!.code
        // Away from them the buttons do nothing: which one they mean has to be seen.
        window.click("keepMine")
        assertEquals(2, code.conflicts().size)
        window.click("previousConflict")
        assertTrue(window.shows("Conflict 2 of 2"))
        window.click("nextConflict")
        assertTrue(window.shows("Conflict 1 of 2"))
        window.click("keepBoth")
        assertTrue(window.shows("Conflict 1 of 1"), "on to the next one")
        assertTrue("\n    val coupons = ArrayList<Coupon>()\n    val items = LinkedHashSet<Item>()\n\n" in code.rope.toString())
        code.edit(EditCommand.ShowActions)
        until(window, "the actions") { window.shows("Keep their lines") }
        window.clickText("Keep their lines")
        assertTrue(window.shows("No conflict left in this file"))
        assertTrue(code.rope.toString().endsWith("\n    fun total() = max(0, items.sumOf { it.price })\n}\n"))
        // One step back brings one of them back.
        window.window.keyDown("z", Modifiers(control = true))
        window.renderFrame()
        assertEquals(1, code.conflicts().size)
        code.goToConflict()
        code.resolveConflict(ConflictSide.Mine)
        ide.editorOf(cart)!!.save()
        window.renderFrame()
        window.click("commitMerge")
        until(window, "what is solved") { window.shows("src, solved") && !window.shows("1 file is in conflict.") }
        assertFalse("<<<<" in disk.contents.getValue(cart))
        ide.commits!!.message = "Merge"
        ide.commits!!.commit()
        until(window, "the commit") { git.made.size == 1 }
        // Without a merge such marks are text.
        ide.show("$root/guide.md", "<<<<<<< HEAD\na\n=======\nb\n>>>>>>> x\n")
        pass(window, 300)
        assertTrue(window.find { it.key == "nextConflict" }.isEmpty())
    }

    @Test
    fun showsWhatStoodThereBeforeBothChangedIt() {
        val (ide, window) = open(commit = false)
        ide.openBranches()
        ide.branches!!.merge(GitBranch("fix/cart-total"))
        until(window, "the commit") { ide.commitOpen }
        ide.open(cart)
        until(window, "the conflicts") { window.shows("2 conflicts") && window.shows("Before") }
        val code = ide.editorOf(cart)!!.code
        fun lines() = window.find { it.key == "beforeLines" }.size
        assertEquals(0, lines())
        window.click("beforeConflict")
        assertTrue(window.shows("Go to a conflict to see what stood there before"))
        code.goToConflict()
        window.renderFrame()
        assertEquals("    val items = ArrayList<Item>()\n", code.beforeConflict(code.conflictAtCaret()!!).toString())
        assertEquals(1, lines())
        code.goToConflict()
        assertEquals("    fun total() = items.sumOf { it.price }\n", code.beforeConflict(code.conflictAtCaret()!!).toString())
        // Solved, the other one is shown, where it was before.
        window.click("keepMine")
        assertEquals("    val items = ArrayList<Item>()\n", code.beforeConflict(code.conflictAtCaret()!!).toString())
        code.edit(EditCommand.ShowActions)
        until(window, "the actions") { window.shows("Hide what stood here before") }
        window.clickText("Hide what stood here before")
        assertEquals(0, lines())
        window.click("beforeConflict")
        assertEquals(1, lines())
        window.click("keepTheirs")
        assertEquals(0, lines(), "no conflict is left")
    }

    // Both sides made the file, or the computer's editor is older: nobody can say it.
    @Test
    fun showsTheSidesOfAConflictBesideEachOther() {
        val (ide, window) = open(commit = false)
        ide.openBranches()
        ide.branches!!.merge(GitBranch("fix/cart-total"))
        until(window, "the commit") { ide.commitOpen }
        ide.open(cart)
        until(window, "the conflicts") { window.shows("2 conflicts") && window.shows("Side by side") }
        val code = ide.editorOf(cart)!!.code
        window.click("threeSides")
        window.renderFrame()
        assertTrue(window.shows("Conflict 1 of 2") && window.shows("Theirs, fix/cart-total") && window.shows("Result"))
        assertTrue(window.find { it.key == "beforeConflict" }.isEmpty(), "it is in the middle already")
        assertFalse(window.shows("<<<<<<< HEAD"))
        assertEquals(2, window.find { it.key == "takeMine" }.size)
        // The arrows go from one to the other, as the bar does.
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        assertTrue(window.shows("Conflict 2 of 2"))
        // The arrow at the lines of a side takes them, wherever the caret is.
        window.find { it.key == "takeTheirs" }.minBy { it.bounds.y }.center.let { window.window.click(it.x, it.y) }
        window.renderFrame()
        assertTrue("class Cart {\n    val items = LinkedHashSet<Item>()\n\n" in code.rope.toString())
        assertTrue(window.shows("Conflict 1 of 1"))
        window.window.keyDown("z", Modifiers(control = true))
        window.renderFrame()
        assertEquals(2, code.conflicts().size)
        window.window.keyDown("z", Modifiers(control = true, shift = true))
        window.renderFrame()
        // On to the one that is left, and both of it with the bar.
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        window.click("keepBoth")
        assertTrue(window.shows("No conflict left in this file"))
        assertTrue(window.find { it.key == "takeMine" }.isEmpty())
        // What came of it stays to be looked at, until the text is asked for.
        assertTrue(window.shows("Theirs, fix/cart-total"))
        window.window.keyDown(Keys.Escape)
        window.renderFrame()
        assertFalse(window.shows("Theirs, fix/cart-total"))
        assertTrue(code.focus.isFocused)
        val text = code.rope.toString()
        window.window.textInput("x")
        assertEquals(text.length + 1, code.rope.length, "the keyboard is in the text again")
    }

    @Test
    fun movesLongLinesOfAllSidesTogether() {
        val long = "    val names = listOf(${(1..40).joinToString { "\"name $it\"" }})\n"
        val (ide, window) = open(commit = false)
        ide.openBranches()
        ide.branches!!.merge(GitBranch("fix/cart-total"))
        until(window, "the commit") { ide.commitOpen }
        disk.contents[cart] = disk.contents.getValue(cart).replace("    fun isEmpty", long + "    fun isEmpty")
        ide.open(cart)
        until(window, "the conflicts") { window.shows("Side by side") }
        window.click("threeSides")
        window.renderFrame()
        val before = window.find { it.text == "class Cart {" }.map { it.bounds.x }
        assertEquals(3, before.size)
        val at = window.boundsOf("sideLines").center
        window.window.scroll(at.x, at.y, 20f, 0f)
        window.renderFrame()
        assertEquals(before.map { it - 20f }, window.find { it.text == "class Cart {" }.map { it.bounds.x })
        repeat(200) { window.window.keyDown(Keys.Right) }
        window.renderFrame()
        val ends = window.find { it.text?.endsWith("\"name 40\")") == true }.map { it.bounds.right }
        val third = window.boundsOf("sideLines").width / 3f
        assertEquals(listOf(true, true, true), ends.mapIndexed { index, end -> end in window.boundsOf("sideLines").x + index * third..window.boundsOf("sideLines").x + (index + 1) * third }, "the ends are in view: $ends")
        window.window.keyDown(Keys.Left)
        repeat(200) { window.window.keyDown(Keys.Left) }
        window.renderFrame()
        assertEquals(before, window.find { it.text == "class Cart {" }.map { it.bounds.x })
    }

    @Test
    fun offersNoTextBeforeWhereThereIsNone() {
        git.baseText = null
        val (ide, window) = open(commit = false)
        ide.openBranches()
        ide.branches!!.merge(GitBranch("fix/cart-total"))
        ide.open(cart)
        until(window, "the conflicts") { window.shows("2 conflicts") }
        ide.editorOf(cart)!!.code.goToConflict()
        pass(window, 300)
        assertTrue(window.find { it.key == "beforeConflict" }.isEmpty())
    }

    // Three commits that follow each other, on one that a merge made.
    private fun lately() {
        git.story = listOf(
            GitCommit("e3", listOf("e2"), "Mina", "2 minutes ago", subject = "Fix a typo"),
            GitCommit("e2", listOf("e1"), "Mina", "1 hour ago", subject = "Round the total", body = "To whole cents."),
            GitCommit("e1", listOf("a1"), "Mina", "2 hours ago", subject = "Take the discount off the totl"),
            GitCommit("a1", listOf("b1", "b2"), "Jon", "3 hours ago", subject = "Merge the coupons"),
            GitCommit("b1", listOf("c1"), "Jon", "3 days ago", subject = "Name the items of the cart"),
        )
        git.status = git.status.copy(commit = "e3")
    }

    private fun edit(ide: IdeView, window: HeadlessWindow, subject: String): CommitRewriter {
        ide.openLog()
        until(window, "the commits") { window.shows(subject) }
        window.clickText(subject)
        until(window, "the commit") { window.find { it.key == "editCommits" }.isNotEmpty() }
        window.click("editCommits")
        until(window, "the dialog") { ide.rewriter?.busy == false }
        return ide.rewriter!!
    }

    @Test
    fun makesTheLastCommitsAnew() {
        lately()
        val (ide, window) = open(commit = false)
        val tool = edit(ide, window, "Take the discount off the totl")
        assertEquals(listOf("e3", "e2", "e1") to 2, tool.plan!!.commits.map { it.id } to tool.selected)
        tool.rewrite()
        assertTrue(tool.isOpen && !tool.busy, "nothing is changed yet")
        tool.say("Take the discount off the total")
        window.renderFrame()
        assertTrue(window.shows("1 of these commits is pushed already."))
        // The keys go through the list, and move with Alt.
        window.press(Keys.Up)
        window.press(Keys.Up)
        assertEquals(0, tool.selected)
        window.window.keyDown(Keys.Down, Modifiers(alt = true))
        window.renderFrame()
        assertEquals(listOf("e2", "e3", "e1") to 1, tool.plan!!.commits.map { it.id } to tool.selected)
        window.click("rewriteJoin")
        assertTrue(window.shows("The message of the 2 commits together"))
        assertEquals("Take the discount off the total\n\nFix a typo", tool.plan!!.messageOf(1))
        tool.say("Take the discount off the total")
        window.window.keyDown(Keys.Up)
        window.renderFrame()
        window.click("rewriteLeaveOut")
        assertTrue(window.shows("left out") && window.shows("What the commit changed is taken back."))
        window.click("rewriteYes")
        until(window, "the end") { !tool.isOpen }
        assertEquals("a1" to listOf(RewriteStep("e1", message = "Take the discount off the total"), RewriteStep("e3", CommitFate.Join), RewriteStep("e2", CommitFate.LeaveOut)), git.rewritten)
        until(window, "the log") { window.shows("Made anew") }
    }

    @Test
    fun saysWhyCommitsCannotBeMadeAnew() {
        lately()
        val (ide, window) = open(commit = false)
        val tool = edit(ide, window, "Name the items of the cart")
        assertTrue(window.shows("A merge was made after this commit. Only what came after that can be changed."))
        window.click("rewriteCancel")
        window.clickText("Merge the coupons")
        pass(window, 300)
        assertTrue(window.find { it.key == "editCommits" }.isEmpty(), "not for a merge")
        // What Git has against it is said, and nothing of the plan is lost.
        edit(ide, window, "Fix a typo")
        tool.say(" ")
        window.renderFrame()
        assertTrue(window.shows("A commit needs a message"))
        window.click("rewriteYes")
        assertFalse(tool.busy)
        tool.say("Fix a word")
        git.against = "error: You have unstaged changes."
        window.renderFrame()
        window.click("rewriteYes")
        until(window, "what Git says") { window.shows("error: You have unstaged changes.") }
        assertTrue(tool.isOpen && tool.plan!!.messageOf(0) == "Fix a word")
        git.against = null
        tool.close()
        // One that stops goes on where the commits of a rebase are made.
        edit(ide, window, "Round the total")
        tool.toggle(CommitFate.LeaveOut)
        window.renderFrame()
        window.click("rewriteYes")
        until(window, "the stop") { !tool.isOpen && ide.commitOpen && window.shows("Rebase, commit 1 of 3") }
        git.status = git.status.copy(commit = "e3")
        ide.editCommits(git.story[0])
        until(window, "why not") { window.shows("A rebase waits for its next commit") }
    }

    @Test
    fun showsTheCommitsAndWhatTheyChanged() {
        val (ide, window) = open(commit = false)
        window.window.keyDown("9", Modifiers(alt = true))
        assertEquals(BottomTool.Log, ide.bottomTool)
        val log = ide.log!!
        until(window, "the commits") { log.commits.isNotEmpty() }
        assertEquals(200, log.commits.size)
        // The list has the focus: the arrows go through the commits.
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        window.window.keyDown(Keys.Down)
        until(window, "the files") { log.files.size == 3 }
        assertEquals("b1c2d3e4f5", log.selected?.id)
        assertNull(log.shown, "the editors stay until a file is chosen")
        window.clickText("Cart.kt")
        until(window, "the comparison") { window.shows("+1") && window.shows("−1") }
        window.window.keyDown(Keys.Escape)
        window.renderFrame()
        assertNull(log.shown)
        window.clickText("todo.md")
        until(window, "another file") { log.shown?.was == "$root/ideas.md" }
        window.click("openFile")
        until(window, "the file") { ide.files.activePath == notes }
        assertNull(log.shown)
        // One that was deleted since cannot be opened.
        window.clickText("Coupon.kt")
        until(window, "the third file") { log.shown?.change == GitChange.Added }
        window.click("openFile")
        until(window, "the word on it") { window.shows("Coupon.kt is not there any more") }
        window.click("copyId")
        assertEquals("b1c2d3e4f5", window.window.clipboardText)
        // A search while it is typed, and all of them again.
        window.click("logQuery")
        window.window.textInput("discount")
        until(window, "the matches") { log.commits.size == 1 }
        log.search("nothing like it")
        until(window, "no match") { window.shows("No commit says that") }
        assertNull(log.selected)
        log.search("")
        until(window, "all") { log.commits.size == 200 }
        // The next page is behind the last row.
        window.window.dispatch(ToggleLog)
        assertNull(ide.bottomTool)
        ide.bottomHeight = 600f
        window.window.dispatch(ToggleLog)
        window.renderFrame()
        window.click("commits")
        window.window.keyDown(Keys.End)
        until(window, "the rest") { log.commits.size == git.story.size }
    }

    @Test
    fun takesACommitBackFromTheLog() {
        val (ide, window) = open(commit = false)
        ide.openLog()
        val log = ide.log!!
        until(window, "the commits") { log.commits.isNotEmpty() && log.branches.isNotEmpty() }
        log.select(log.commits[1])
        window.renderFrame()
        assertTrue(window.find { it.key == "cherryPick" }.isEmpty(), "it is here already")
        window.click("revert")
        until(window, "the new commit") { window.shows("Took back b1c2d3e4 in a new commit") && log.commits.first().subject == "Revert \"Take the discount off the total\"" }
        assertEquals(listOf("revert b1c2d3e4f5"), git.asked)
        // What Git has against it stays there to be read, until another commit is chosen.
        git.against = "error: Your local changes would be overwritten"
        window.click("revert")
        until(window, "the refusal") { window.shows("error: Your local changes would be overwritten") }
        assertNull(log.done)
        log.select(log.commits.first())
        window.renderFrame()
        assertNull(log.refused)
        // A merge can be taken back, but not made anew.
        log.select(log.commits.first { it.parents.size == 2 })
        window.renderFrame()
        assertTrue(window.find { it.key == "editCommits" }.isEmpty() && window.find { it.key == "revert" }.isNotEmpty())
    }

    @Test
    fun bringsCommitsOverFromAnotherBranch() {
        val (ide, window) = open(commit = false)
        ide.openBranches()
        until(window, "the branches") { ide.branches!!.branches.isNotEmpty() }
        ide.branches!!.commands(ide.branches!!.branches.first { it.name == "origin/feat/coupons" })
        window.renderFrame()
        window.click("log")
        val log = ide.log!!
        until(window, "its commits") { log.commits.size > 2 && log.commits.first().subject == "Print the coupon" && log.branches.isNotEmpty() }
        assertFalse(ide.branches!!.isOpen)
        assertEquals("origin/feat/coupons", log.branch?.name)
        window.click("onlyNew")
        until(window, "what is only there") { log.commits.size == 2 }
        window.clickText("Add the coupon")
        until(window, "where it is") { log.isHere == false && log.files.isNotEmpty() }
        assertTrue(window.find { it.key == "revert" || it.key == "editCommits" }.isEmpty())
        window.click("cherryPick")
        until(window, "the new commit") { window.shows("Brought e2f3a4b5 to feat/discount") && log.commits.size == 1 }

        // The other one does not fit: it goes on where commits are made.
        window.clickText("Print the coupon")
        until(window, "where it is") { log.isHere == false }
        window.click("cherryPick")
        until(window, "the commit") { ide.commitOpen && ide.commits!!.message == "Print the coupon" }
        until(window, "what to do") { window.shows("Commit cherry-pick") && window.shows("1 file is in conflict.") }
        // Nothing else goes before it.
        ide.branches!!.merge(GitBranch("main"))
        until(window, "the refusal") { ide.branches!!.refused == "A cherry-pick waits to be committed already" }
        log.apply(GitApply.CherryPick)
        until(window, "the refusal here") { log.refused == "A cherry-pick waits to be committed already" }
        window.click("abortMerge")
        pass(window, 300)
        assertTrue(window.shows("Give up the cherry-pick?"))
        window.click("abortYes")
        until(window, "the end") { window.shows("Gave up the cherry-pick") }
        assertEquals("", ide.commits!!.message)
        assertEquals("abort the cherry-pick", git.asked.last())

        // The branch from the list in the log, and what happens to it.
        ide.openLog()
        window.renderFrame()
        assertEquals("origin/feat/coupons", log.branch?.name, "it is as it was left")
        window.click("logBranch")
        pass(window, 300)
        window.clickText("fix/cart-total")
        until(window, "that branch") { log.branch?.name == "fix/cart-total" && log.commits.size == 200 }
        log.choose(log.branch, new = true)
        until(window, "nothing") { window.shows("All of them are in feat/discount") }
        git.all = git.all.filter { it.name != "fix/cart-total" }
        log.refresh()
        until(window, "the current one again") { log.branch == null && log.commits.size == 200 }
        // By its id a commit is found wherever it is.
        ide.openLog(git.coupons.single())
        assertNull(log.isHere)
    }

    // A click on the row that says [text], maybe with Ctrl or Shift held. The details beside the list say it too.
    private fun HeadlessWindow.clickRow(text: String, modifiers: Modifiers = Modifiers.None) {
        val at = find { it.text == text }.minBy { it.bounds.x }.bounds
        window.mouseDown(at.x + 5f, at.y + 5f, modifiers = modifiers)
        window.mouseUp(at.x + 5f, at.y + 5f, modifiers = modifiers)
        renderFrame()
    }

    @Test
    fun takesSeveralCommitsAtOnce() {
        val (ide, window) = open(commit = false)
        ide.openLog()
        val log = ide.log!!
        until(window, "the commits") { log.commits.isNotEmpty() && log.branches.isNotEmpty() }
        fun chosen() = log.chosen.map { it.id.take(2) }
        window.clickRow("Step 1")
        window.clickRow("Merge the coupons", Modifiers(control = true))
        assertEquals(listOf("a1", "d1"), chosen())
        assertNull(log.selected)
        // Two that lie apart are compared, the upper one with the lower one.
        until(window, "how they differ") { log.files.size == 3 && window.shows("How the upper one differs from the lower one:") }
        assertEquals(GitCommit("a1b2c3d4e5", listOf("d1")), git.lookedAt)
        window.clickText("Cart.kt")
        until(window, "the comparison") { window.shows("from d1 to a1b2c3d4") }
        window.clickRow("Step 3", Modifiers(control = true))
        assertTrue(window.shows("They do not follow each other. Two of them can be compared."))
        assertNull(log.shown)
        assertEquals(emptyList(), log.files)
        window.clickRow("Step 3", Modifiers(control = true))
        assertEquals(listOf("a1", "d1"), chosen())

        // With Shift all in between, by the mouse and by the keys; what follows each other shows as one.
        window.clickRow("Step 1")
        window.clickRow(window.find { it.text?.startsWith("Take the ") == true }.first().text!!, Modifiers(shift = true))
        assertEquals(listOf("b1", "c1", "d1"), chosen())
        window.window.keyDown(Keys.Down, Modifiers(shift = true))
        window.renderFrame()
        assertEquals(listOf("c1", "d1"), chosen())
        until(window, "their files") { log.files.size == 3 && window.shows("What they changed together:") }
        assertEquals(GitCommit("c1d2e3f4a5", listOf("d2")), git.lookedAt)
        window.click("copyId")
        assertEquals("c1d2e3f4a5\nd1", window.window.clipboardText)

        // Each is taken back in a commit of its own, the last one first; one that is gone already is no hindrance.
        window.window.keyDown(Keys.Up, Modifiers(shift = true))
        window.renderFrame()
        git.done = "c1d2e3f4a5"
        window.click("revert")
        until(window, "the new commits") { log.done == "Took back 2 commits, each in a new one" && log.commits.first().subject == "Revert \"Step 1\"" }
        assertEquals(listOf("revert b1c2d3e4f5", "revert d1"), git.asked)
        assertEquals(listOf("b1", "c1", "d1"), chosen())

        // The arrows to the sides follow the lines.
        log.select(log.commits[1])
        window.click("commits")
        log.select(log.commits[1])
        window.renderFrame()
        window.window.keyDown(Keys.Right)
        assertEquals(listOf("a1"), chosen())
        window.window.keyDown(Keys.Left)
        assertEquals(log.commits[1], log.selected)

        // Those that are not pushed can become one.
        log.select(log.commits.take(2))
        window.renderFrame()
        window.click("joinCommits")
        until(window, "the plan") { ide.rewriter?.plan != null }
        assertEquals(listOf(CommitFate.Join, CommitFate.Keep), ide.rewriter!!.plan!!.let { listOf(it.fateOf(0), it.fateOf(1)) })
        assertEquals("Revert \"Take the discount off the total\"\n\nRevert \"Step 1\"", ide.rewriter!!.plan!!.messageOf(1))
    }

    @Test
    fun bringsSeveralCommitsOverUpToOneThatDoesNotFit() {
        val (ide, window) = open(commit = false)
        git.coupons = listOf(GitCommit("e0f1a2b3c4", listOf("e1f2a3b4c5"), "Mina", "5 days ago", subject = "Fold the coupon")) + git.coupons
        git.misfit = "e1f2a3b4c5"
        ide.openLog()
        val log = ide.log!!
        until(window, "the branches") { log.branches.isNotEmpty() }
        log.choose(git.all.last(), new = true)
        until(window, "what is new") { log.commits.size == 3 }
        window.clickText("Add the coupon")
        window.window.keyDown("a", Modifiers(control = true))
        until(window, "where they are") { log.chosen.size == 3 && log.isHere == false }
        window.click("cherryPick")
        until(window, "the commit") { ide.commitOpen && ide.commits!!.message == "Print the coupon" }
        assertEquals(listOf("cherry-pick e2f3a4b5c6", "cherry-pick e1f2a3b4c5"), git.asked)
        assertEquals("1 of 3 commits is done. e1f2a3b4 waits to be committed.", log.done)
        // The one that is left can be gone on with.
        assertEquals(listOf("Fold the coupon"), log.chosen.map { it.subject })
        // What Git has against one of them ends it as well.
        git.status = git.status.copy(applying = null)
        log.select(log.commits)
        git.against = "error: No space left"
        log.apply(GitApply.CherryPick)
        until(window, "the refusal") { log.refused == "0 of 2 commits are done. error: No space left" }
        assertEquals(2, log.chosen.size)
    }

    @Test
    fun drawsTheLinesBetweenTheCommits() {
        val (ide, window) = open(commit = false)
        ide.openLog()
        val log = ide.log!!
        until(window, "the commits") { log.commits.isNotEmpty() && log.branches.isNotEmpty() }
        assertEquals(log.commits.size, log.lines.size)
        assertEquals(1, log.lines.last().lower.size, "there are more")
        window.click("logBranch")
        pass(window, 300)
        window.clickText("All branches")
        until(window, "all of them") { log.everywhere && log.commits.any { it.id == "e1f2a3b4c5" } }
        assertEquals(listOf(0, 0, 2, 2, 0, 0), log.lines.take(6).map { it.column })
        // One that only another branch has can be brought over, one from here taken back.
        window.clickText("Add the coupon")
        until(window, "where it is") { log.isHere == false }
        log.select(log.commits.first { it.subject == "Name the items of the cart" })
        until(window, "where that is") { log.isHere == true }
        // What is found is not all, so no line leads from one to the next.
        log.search("coupon")
        until(window, "what is found") { log.commits.size == 3 }
        assertEquals(0, log.lines.size)
        window.renderFrame()
        log.choose(null)
        until(window, "the current one") { !log.everywhere && log.commits.none { it.id == "e1f2a3b4c5" } }
        // A file's history is none of all branches.
        log.chooseAll()
        ide.openLog(cart)
        until(window, "the file's") { log.file == cart && log.commits.isNotEmpty() && log.lines.isEmpty() }
        assertFalse(log.everywhere)
    }

    @Test
    fun showsWhoWroteALine() {
        val (ide, window) = open(commit = false)
        ide.open(cart)
        until(window, "the file") { ide.activeEditor?.code?.committed != null }
        val code = ide.activeEditor!!.code
        fun who() = code.lineAuthors().take(10).joinToString("") { it?.author?.take(1) ?: "-" }
        window.window.dispatch(ToggleAuthors)
        until(window, "the authors") { code.authors != null }
        // What changed since the last commit is nobody's yet.
        assertEquals("JJJ-M---MJ", who())
        assertTrue(window.shows("2026-12-21 Jon"))
        // They stay at their lines while something is typed.
        code.document.setCaret(0)
        code.document.type("// mine\n")
        code.refresh()
        window.renderFrame()
        assertEquals("-JJJ-M---M", who())
        code.document.undo()
        code.refresh()
        window.renderFrame()

        // A click shows the commit, and what it did to the file under the name it had then.
        window.click("author-4")
        val log = ide.log!!
        until(window, "the commit") { log.selected?.id == "b1c2d3e4f5" && log.shown?.path == cart }
        assertEquals(BottomTool.Log, ide.bottomTool)
        assertEquals(listOf("b1c2d3e4f5"), log.commits.map { it.id })
        assertEquals("b1c2d3e4", log.query)
        until(window, "the comparison") { window.shows("−1") }
        window.click("closeBottom")

        // Another commit has other lines.
        git.status = git.status.copy(commit = "c2")
        ide.followGit()
        until(window, "the next answer") { git.asked.lastOrNull() == "who at c2" }
        assertEquals(listOf("who at c1", "who at c2"), git.asked)
        window.window.dispatch(ToggleAuthors)
        window.renderFrame()
        assertNull(code.authors)
        assertFalse(window.shows("2026-12-21 Jon"))
        // Of a file that Git does not know nothing is said but that.
        ide.open(notes)
        until(window, "the other file") { ide.activeEditor?.fileName == "todo.md" }
        ide.toggleAuthors()
        until(window, "why not") { window.shows("No commit has this file yet") }
    }

    @Test
    fun showsTheHistoryOfOneFile() {
        val (ide, window) = open(commit = false)
        ide.open(cart)
        until(window, "the file") { ide.files.activePath == cart }
        window.window.dispatch(FileHistory)
        val log = ide.log!!
        until(window, "the commits") { log.commits.isNotEmpty() }
        assertEquals(cart, log.file)
        assertTrue(window.shows("History of Cart.kt"))
        // Here a commit shows at once what it did to the file.
        window.window.keyDown(Keys.Down)
        until(window, "the comparison") { log.shown?.path == cart && window.shows("−1") }
        window.click("logAll")
        until(window, "all commits") { log.commits.firstOrNull()?.id == "a1b2c3d4e5" }
        assertNull(log.file)
        assertNull(log.shown)
        window.click("closeBottom")
        assertNull(ide.bottomTool)
        // A new file has none.
        ide.open(notes)
        until(window, "the new file") { ide.files.activePath == notes }
        window.renderFrame()
        assertFalse(window.window.isActionAvailable(FileHistory))
    }

    @Test
    fun pullsAndFetchesInTheTerminal() {
        val shells = FakeShells()
        val (ide, window) = open(shells = shells, commit = false)
        window.window.keyDown("t", Modifiers(control = true))
        until(window, "the pull") { shells.commands == listOf<String?>("git pull") }
        window.window.dispatch(FetchCommits)
        until(window, "the fetch") { shells.commands.lastOrNull() == "git fetch" }
        assertTrue(ide.runs.isEmpty())
    }

    @Test
    fun withoutATerminalThePanelSaysHowItWent() {
        val (ide, window) = open(commit = false)
        assertFalse(ide.commitOpen)
        window.window.dispatch(FetchCommits)
        until(window, "the fetch") { window.shows("2 commits to pull") }
        assertTrue(ide.commitOpen)
        window.click("pull")
        until(window, "the pull") { window.shows("Pulled from origin/feat/discount") }
        assertTrue(window.find { it.key == "pull" }.isEmpty())
        ide.pushCommits()
        until(window, "nothing") { window.shows("Nothing to push") }
        git.status = git.status.copy(upstream = null, remote = "origin")
        git.against = "remote: No."
        ide.pushCommits()
        until(window, "why not") { window.shows("remote: No.") }
        git.against = null
        window.click("push")
        until(window, "the push") { window.shows("Pushed to origin/feat/discount") }
        assertEquals(listOf("Fetch", "Pull", "Push"), git.asked)
    }

    @Test
    fun aMergeGoesInAsAWhole() {
        git.status = git.status.copy(merging = true, changes = mapOf(cart to GitChange.Conflicted, notes to GitChange.Untracked))
        disk.contents["$root/.git/MERGE_MSG"] = "Merge branch 'side'\n\n# Conflicts:\n#\tsrc/Cart.kt\n"
        disk.contents[cart] = "<<<<<<< HEAD\na\n=======\nb\n>>>>>>> side\n"
        val (ide, window) = open()
        val tool = ide.commits!!
        until(window, "its message") { tool.message == "Merge branch 'side'" }
        tool.tick(listOf(cart), false)
        assertEquals(listOf(cart), tool.ticked)
        tool.commit()
        until(window, "the conflict") { tool.refused == "Still in conflict: Cart.kt" }
        disk.contents[cart] = "a\nb\n"
        tool.commit()
        until(window, "the commit") { git.made.size == 1 }
    }

    @Test
    fun putsAwayWhatIsTickedAndBringsItBack() {
        val (ide, window) = open()
        val tool = ide.commits!!
        ide.open(cart)
        until(window, "the file") { ide.activeEditor != null }
        assertFalse(window.shows("Stashes"))
        tool.tick(listOf(gone), false)
        tool.tick(listOf(notes), true)
        tool.message = "A discount\n\nnot ready"
        window.renderFrame()
        window.click("stash")
        until(window, "the stash") { tool.stashes.size == 1 && !tool.busy }
        assertEquals(setOf(gone), tool.status!!.changes.keys)
        assertEquals("", tool.message)
        assertTrue(window.shows("Put away 2 files") && window.shows("Stashes") && window.shows("A discount"))
        until(window, "the file as it was committed") { ide.activeEditor!!.code.document.rope.toString() == before }

        // What is in it, and what was changed in a file of it.
        window.clickText("A discount")
        until(window, "its files") { tool.stashedFiles.size == 2 }
        assertEquals(listOf(notes to GitChange.Untracked, cart to GitChange.Modified), tool.stashedFiles.map { it.path to it.change })
        window.click("stashed:$cart")
        until(window, "what changed") { window.shows("+4") && window.shows("put away") }
        assertEquals(cart, tool.shownStashed?.path)
        assertFalse(window.shows("Rollback…"))

        // It stays open when it is older, as Git says it with every look at the project.
        git.away = git.away.map { it.copy(age = "3 minutes ago") }
        ide.followGit()
        until(window, "the other age") { tool.stashes.single().age == "3 minutes ago" }
        assertEquals(tool.stashes.single(), tool.openStash)
        assertEquals(cart to 2, tool.shownStashed?.path to tool.stashedFiles.size)
        assertTrue(window.shows("+4"))
        tool.show(gone)
        assertEquals(null, tool.shownStashed)
        window.clickText("todo.md")
        until(window, "the new file") { window.shows("+1") && tool.shown == null }
        window.click("closeComparison")
        window.renderFrame()
        assertFalse(tool.isComparing)

        // What Git has against it leaves everything as it is.
        git.against = "Changed since, commit or stash first: src/Cart.kt"
        window.click("unstash")
        until(window, "the refusal") { tool.refused != null && !tool.busy }
        assertEquals(1, tool.stashes.size)
        git.against = null
        window.click("unstash")
        until(window, "the way back") { tool.stashes.isEmpty() && !tool.busy }
        assertEquals("A discount\n\nnot ready", tool.message)
        assertEquals(setOf(cart, gone, notes), tool.status!!.changes.keys)
        assertEquals(null, tool.openStash)
        until(window, "the file as it was put away") { ide.activeEditor!!.code.document.rope.toString() == now }

        // One without a name; deleting asks.
        tool.message = ""
        tool.stash()
        until(window, "another") { tool.stashes.size == 1 && !tool.busy }
        assertTrue(window.find { it.text?.startsWith("2 minutes ago") == true }.isNotEmpty())
        window.click("dropStash")
        until(window, "the question") { window.shows("The changes that were put away in it are lost.") }
        window.window.keyDown(Keys.Enter)
        pass(window, 400)
        assertFalse(window.shows("The changes that were put away in it are lost."), "Enter is \"Cancel\"")
        assertEquals(1, git.away.size)
        window.click("dropStash")
        pass(window, 400)
        window.click("dropYes")
        until(window, "the end of it") { tool.stashes.isEmpty() }
        assertFalse(window.shows("Stashes"))
    }

    @Test
    fun picturesOfWhatIsPutAway() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            host?.dispose()
            disk.contents[cart] = now
            git.away = emptyList()
            git.status = git.status.copy(ahead = 1, changes = mapOf(cart to GitChange.Modified, gone to GitChange.Deleted, notes to GitChange.Untracked))
            val (ide, window) = open(theme, scale = 2f, shells = FakeShells())
            val tool = ide.commits!!
            tool.tick(listOf(notes), true)
            tool.tick(listOf(gone), false)
            tool.message = "Discount for a whole cart"
            tool.stash()
            until(window, "the stash") { tool.stashes.size == 1 && !tool.busy }
            tool.stash()
            until(window, "the second") { tool.stashes.size == 1 && tool.refused != null }
            tool.tick(listOf(gone), true)
            tool.stash()
            until(window, "the second") { tool.stashes.size == 2 && !tool.busy }
            git.status = git.status.copy(changes = mapOf("$root/src/Item.kt" to GitChange.Modified))
            tool.refresh(git.status)
            tool.open(tool.stashes.last())
            until(window, "its files") { tool.stashedFiles.size == 2 }
            tool.showStashed(tool.stashedFiles.last())
            until(window, "what changed") { window.shows("+4") }
            pass(window, 600)
            window.screenshot(File(out, "stash-$name.png"))
        }
    }

    @Test
    fun nothingToCommitWithWhereGitOnlyReads() {
        val reading = object : ProjectFs by disk {
            override val git: Git = object : Git {
                override suspend fun status(root: String): GitStatus = this@GitCommandsTest.git.status
                override suspend fun committed(path: String, status: GitStatus): String? = null
            }
        }
        val ide = IdeView(reading, root)
        val window = HeadlessWindow(1200, 760, clock = clock) { Themed(Theme.light(), ide) }
        host = window
        until(window, "Git") { ide.gitStatus != null }
        ide.openCommit()
        window.renderFrame()
        assertFalse(ide.commitOpen)
        assertTrue(window.find { it.key == "Commit (Ctrl+K)" }.isEmpty())
    }

    @Test
    fun commitsToARealRepository() {
        val folder = Files.createTempDirectory("kpui-editor-commit").toRealPath()
        fun run(command: String): String {
            val process = ProcessBuilder("sh", "-c", "export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null; $command")
                .directory(folder.toFile()).redirectErrorStream(true).start()
            val said = process.inputStream.bufferedReader().readText()
            assertEquals(0, process.waitFor(), "$command: $said")
            return said.trim()
        }
        try {
            val file = folder.resolve("App.kt")
            file.writeText("one\ntwo\n")
            run("git init -q -b main && git config user.name T && git config user.email t@example.org && git config commit.gpgsign false && git add . && git commit -q -m first")
            val (ide, window) = open(fs = NioProjectFs, at = folder.toString())
            val tool = ide.commits!!
            assertTrue(window.shows("Nothing changed since the last commit"))
            // What is typed and not saved yet is part of it.
            ide.open(file.toString())
            until(window, "the file") { !ide.activeEditor!!.loading }
            val code = ide.activeEditor!!.code
            code.document.setCaret(0)
            code.document.type("zero\n")
            code.refresh()
            ide.openCommit()
            until(window, "the change") { tool.ticked == listOf(file.toString()) }
            folder.resolve("New.kt").writeText("class New\n")
            until(window, "the new file") { tool.status!!.changes.size == 2 }
            tool.tick(listOf(folder.resolve("New.kt").toString()), true)
            tool.message = "Second\n\nWith a body"
            tool.commit()
            until(window, "the commit") { tool.done != null }
            assertNull(tool.refused)
            assertEquals("Second\n\nWith a body", run("git log -1 --format=%B"))
            assertEquals("App.kt\nNew.kt", run("git show --format= --name-only"))
            assertEquals("zero\none\ntwo\n", file.readText())
            // Rolled back in the open editor as well, where Ctrl+Z has it again.
            file.writeText("other\n")
            until(window, "the text from disk") { code.document.rope.toString() == "other\n" && tool.status!!.changes.isNotEmpty() }
            tool.show(file.toString())
            window.renderFrame()
            window.click("rollbackFile")
            pass(window, 400)
            window.click("rollbackYes")
            until(window, "the rollback") { code.document.rope.toString() == "zero\none\ntwo\n" }
            assertTrue(file.exists())
            code.document.undo()
            assertEquals("other\n", code.document.rope.toString())
            code.document.redo()
            // The open file is the other branch's after going there; what was typed is saved first.
            ide.openBranches()
            until(window, "the branches") { ide.branches!!.branches.size == 1 }
            ide.branches!!.create("next")
            until(window, "the new branch") { ide.gitStatus?.branch == "next" }
            file.writeText("next\n")
            run("git commit -q -a -m third")
            until(window, "its text") { code.document.rope.toString() == "next\n" && ide.gitStatus?.changes?.isEmpty() == true }
            ide.branches!!.choose(GitBranch("main"))
            until(window, "main's text") { code.document.rope.toString() == "zero\none\ntwo\n" && ide.gitStatus?.branch == "main" }
        } finally {
            host?.dispose()
            host = null
            folder.toFile().deleteRecursively()
        }
    }

    // The IDE at the size of a phone, with a file open; what is pressed there is taken from the drawer.
    private fun phone(theme: Theme = Theme.light(), scale: Float = 1f): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(GitDisk(), root)
        val window = HeadlessWindow(412, 892, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        until(window, "Git") { ide.gitStatus != null }
        ide.open(cart)
        until(window, "the file") { window.shows("class Cart {") }
        return ide to window
    }

    private fun drawer(window: HeadlessWindow, key: String) {
        window.click("Project")
        settle(window)
        window.click(key)
        settle(window)
    }

    // Lets what slides in arrive.
    private fun settle(window: HeadlessWindow) = repeat(4) {
        window.renderFrame()
        window.advance(200)
        window.renderFrame()
    }

    @Test
    fun aPhoneCommitsAndPushesOnAPageOfItsOwn() {
        git.status = git.status.copy(ahead = 0)
        val (ide, window) = phone()
        assertFalse(window.window.handlesBack)
        drawer(window, "drawerCommit")
        val tool = ide.commits!!
        until(window, "the files") { window.shows("Cart.kt") && window.find { it.key == "switch" }.isEmpty() }
        assertFalse(window.window.acceptsTextInput, "no keyboard over the files")
        // A file's changes fill the screen, and back leads step by step to the editor.
        window.clickText("Cart.kt")
        until(window, "the comparison") { window.shows("+4") }
        assertTrue(window.boundsOf("comparison").let { it.width == 412f && it.right <= 412f })
        assertTrue(window.boundsOf("closeComparison").right <= 412f, "all buttons fit")
        // A tap anywhere on a change takes it out, and in again.
        window.clickText("    fun isEmpty() = items.isEmpty()")
        window.renderFrame()
        assertTrue(tool.isParted(cart))
        window.clickText("    fun isEmpty() = items.isEmpty()")
        window.renderFrame()
        assertFalse(tool.isParted(cart))
        // A finger that rests on a line takes out this one.
        val line = window.find { it.text == "    fun isEmpty() = items.isEmpty()" }.single().center
        window.window.touchDown(0, line.x, line.y, 0L)
        repeat(30) {
            window.advance(20)
            window.renderFrame()
        }
        window.window.touchUp(0, line.x, line.y, 600L)
        window.renderFrame()
        assertTrue(tool.isParted(cart))
        assertTrue(window.window.back())
        window.renderFrame()
        assertNull(tool.shown)
        assertTrue(window.shows("5 of 6 lines"))
        assertTrue(ide.commitOpen)
        tool.message = "From the train"
        window.click("commit")
        until(window, "the commit") { git.made.size == 1 && window.shows("Push 1 commit") }
        window.click("push")
        until(window, "the push") { window.shows("Pushed to origin/feat/discount") }
        assertTrue(window.window.back())
        window.renderFrame()
        assertFalse(ide.commitOpen)
        assertTrue(window.shows("class Cart {") && !window.window.handlesBack)
        // A file that is opened from the page is seen.
        ide.openCommit()
        until(window, "the page") { window.shows("todo.md") }
        ide.open(notes)
        until(window, "the file") { window.shows("- ship it") }
        assertFalse(ide.commitOpen)
    }

    @Test
    fun aPhoneShowsTheLogAndTheBranches() {
        val (ide, window) = phone()
        drawer(window, "drawerLog")
        until(window, "the commits") { window.shows("Name the items of the cart") }
        val log = ide.log!!
        window.clickText("Take the discount off the total")
        until(window, "the commit") { window.shows("Coupon.kt") }
        assertTrue(window.shows("Commit b1c2d3e4") && !window.shows("Name the items of the cart"))
        window.clickText("Coupon.kt")
        until(window, "what changed") { log.shown != null && window.shows("package shop") }
        for (left in listOf("copyId", "commits", "switch")) {
            assertTrue(window.window.back(), left)
            window.renderFrame()
            until(window, left) { window.find { it.key == left }.isNotEmpty() }
        }
        // One file's history comes from the commands, as does the rest.
        assertTrue(window.window.isActionAvailable(FileHistory) && window.window.isActionAvailable(PullCommits))
        assertFalse(window.window.isActionAvailable(ToggleAuthors))
        ide.openCommit()
        ide.openLog(cart)
        until(window, "the history") { window.shows("History of Cart.kt") }
        window.window.back()
        window.renderFrame()

        drawer(window, "drawerBranch")
        until(window, "the branches") { window.shows("fix/cart-total") }
        assertEquals(44f, window.boundsOf("branch:main").height)
        ide.branches!!.commands(GitBranch("fix/cart-total"))
        window.renderFrame()
        assertEquals(44f, window.boundsOf("delete").height)
        window.click("branchBack")
        window.renderFrame()
        window.click("branch:main")
        until(window, "the other branch") { ide.gitStatus?.branch == "main" }
    }

    @Test
    fun phonePictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            host?.dispose()
            git.status = git.status.copy(ahead = 1, behind = 2)
            val (ide, window) = phone(theme, 2f)
            window.click("Project")
            settle(window)
            window.screenshot(File(out, "git-phone-drawer-$name.png"))
            window.click("drawerCommit")
            until(window, "the files") { window.shows("todo.md") }
            ide.commits!!.message = "Add a discount to the cart"
            settle(window)
            window.screenshot(File(out, "git-phone-commit-$name.png"))
            window.clickText("Cart.kt")
            until(window, "the comparison") { window.shows("+4") }
            ide.commits!!.tickChange(5)
            window.renderFrame()
            window.screenshot(File(out, "git-phone-changes-$name.png"))
            ide.commits!!.closeComparison()
            ide.commits!!.tick(listOf(cart), false)
            window.renderFrame()
            window.click("stash")
            until(window, "the stash") { ide.commits!!.stashes.isNotEmpty() && !ide.commits!!.busy }
            ide.commits!!.open(ide.commits!!.stashes.single())
            until(window, "its files") { ide.commits!!.stashedFiles.isNotEmpty() }
            settle(window)
            assertTrue(window.boundsOf("unstash").height >= 40f)
            window.screenshot(File(out, "git-phone-stash-$name.png"))
            ide.commits!!.unstash(ide.commits!!.stashes.single())
            until(window, "the way back") { ide.commits!!.stashes.isEmpty() && !ide.commits!!.busy }
            ide.openLog()
            until(window, "the commits") { window.shows("Name the items of the cart") }
            window.screenshot(File(out, "git-phone-log-$name.png"))
            window.clickText("Take the discount off the total")
            until(window, "the commit") { window.shows("Coupon.kt") }
            window.screenshot(File(out, "git-phone-details-$name.png"))
            ide.openBranches()
            until(window, "the branches") { window.shows("fix/cart-total") }
            settle(window)
            window.screenshot(File(out, "git-phone-branches-$name.png"))
            ide.branches!!.commands(GitBranch("fix/cart-total"))
            settle(window)
            window.screenshot(File(out, "git-phone-branch-$name.png"))
            window.click("merge")
            until(window, "the conflict") { window.shows("1 file is in conflict.") }
            settle(window)
            window.screenshot(File(out, "git-phone-conflict-$name.png"))
            ide.open(cart)
            until(window, "the bar") { window.shows("2 conflicts") }
            window.click("nextConflict")
            settle(window)
            window.screenshot(File(out, "git-phone-solve-$name.png"))
            window.click("beforeConflict")
            settle(window)
            window.screenshot(File(out, "git-phone-before-$name.png"))
            runBlocking { git.abortMerge(root) }
        }
    }

    @Test
    fun picturesOfCommitsMadeAnew() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) for (phone in listOf(false, true)) {
            host?.dispose()
            lately()
            git.story = listOf(GitCommit("e5", listOf("e4"), "Mina", "now", subject = "Show the coupons in the list"), GitCommit("e4", listOf("e3"), "Mina", "now", subject = "Try another colour")) + git.story
            git.status = git.status.copy(commit = "e5")
            git.own = 4
            val ide = IdeView(GitDisk(), root)
            ide.mainMenu = !phone
            val window = HeadlessWindow(if (phone) 412 else 1200, if (phone) 892 else 760, scale = 2f, clock = clock) { Themed(theme, ide) }
            host = window
            until(window, "Git") { ide.gitStatus != null }
            val tool = edit(ide, window, "Take the discount off the totl")
            tool.say("Take the discount off the total")
            tool.select(1)
            tool.toggle(CommitFate.LeaveOut)
            tool.select(2)
            tool.move(1)
            tool.toggle(CommitFate.Join)
            pass(window, 600)
            window.window.mouseMove(5f, 5f)
            pass(window, 600)
            window.screenshot(File(out, "${if (phone) "git-phone-" else ""}rewrite-$name.png"))
        }
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            host?.dispose()
            git.status = git.status.copy(ahead = 1)
            val (ide, window) = open(theme, scale = 2f, shells = FakeShells())
            window.window.textInput("Add a discount to the cart")
            ide.commits!!.show(cart)
            until(window, "the comparison") { window.shows("+4") }
            assertNotNull(ide.commits!!.shown)
            ide.commits!!.tickChange(5)
            pass(window, 600)
            window.screenshot(File(out, "commit-$name.png"))
            ide.commits!!.tickLines(listOf(ChangedLine(5, 0), ChangedLine(5, 1)), on = true)
            window.renderFrame()
            window.find { it.key == "line" }.maxBy { it.bounds.y }.let { window.window.mouseMove(it.center.x, it.center.y) }
            pass(window, 300)
            window.screenshot(File(out, "commit-lines-$name.png"))
            ide.closeCommit()
            ide.open(cart)
            ide.openBranches()
            until(window, "the branches") { window.shows("fix/cart-total") }
            window.window.textInput("ca")
            pass(window, 600)
            window.screenshot(File(out, "branches-$name.png"))
            ide.branches!!.query = ""
            ide.branches!!.commands(GitBranch("fix/cart-total"))
            pass(window, 300)
            window.screenshot(File(out, "branches-commands-$name.png"))
            ide.branches!!.delete(GitBranch("fix/cart-total"))
            until(window, "the question") { window.shows("3 commits are on no other branch") }
            window.screenshot(File(out, "branches-delete-$name.png"))
            ide.branches!!.close()
            window.window.keyDown("9", Modifiers(alt = true))
            until(window, "the log") { ide.log?.commits?.isNotEmpty() == true }
            window.window.keyDown(Keys.Down)
            window.renderFrame()
            window.window.keyDown(Keys.Down)
            until(window, "the files of the commit") { ide.log!!.files.isNotEmpty() }
            ide.log!!.show(ide.log!!.files.first())
            until(window, "the comparison") { window.shows("−1") }
            pass(window, 600)
            window.screenshot(File(out, "log-$name.png"))
            ide.log!!.open(git.all.last(), ide.settings)
            until(window, "the other branch") { ide.log!!.commits.first().subject == "Print the coupon" && ide.log!!.branches.isNotEmpty() }
            ide.log!!.choose(git.all.last(), new = true)
            until(window, "what is new there") { ide.log!!.commits.size == 2 }
            ide.log!!.select(ide.log!!.commits[1])
            until(window, "where it is") { ide.log!!.isHere == false && ide.log!!.files.isNotEmpty() }
            pass(window, 600)
            window.screenshot(File(out, "log-branch-$name.png"))
            ide.log!!.chooseAll()
            until(window, "all branches") { ide.log!!.commits.size == 200 }
            ide.log!!.select(ide.log!!.commits[2])
            until(window, "where it is") { ide.log!!.isHere == false && ide.log!!.files.isNotEmpty() }
            pass(window, 600)
            window.screenshot(File(out, "log-all-$name.png"))
            ide.log!!.select(ide.log!!.commits.subList(2, 4))
            until(window, "what they changed") { ide.log!!.isHere == false && ide.log!!.files.isNotEmpty() }
            window.renderFrame()
            window.screenshot(File(out, "log-several-$name.png"))
            ide.log!!.choose(null)
            window.click("closeBottom")
            window.window.dispatch(ToggleAuthors)
            until(window, "the authors") { ide.activeEditor!!.code.authors != null }
            val box = window.find { it.key == "author-4" }.single().bounds
            window.window.mouseMove(box.x + 30f, box.y + 6f)
            // It opens after a while, and comes in.
            repeat(3) {
                window.renderFrame()
                window.advance(400)
            }
            window.renderFrame()
            assertTrue(window.shows("Take the discount off the total"))
            window.screenshot(File(out, "authors-$name.png"))
            ide.branches!!.merge(GitBranch("fix/cart-total"))
            until(window, "the conflict") { ide.commitOpen && window.shows("1 file is in conflict.") }
            ide.open(cart)
            until(window, "the bar") { window.shows("2 conflicts") }
            window.click("nextConflict")
            window.window.mouseMove(600f, 700f)
            pass(window, 300)
            window.screenshot(File(out, "conflicts-$name.png"))
            window.click("beforeConflict")
            window.click("nextConflict")
            window.window.mouseMove(600f, 700f)
            pass(window, 300)
            window.screenshot(File(out, "conflicts-before-$name.png"))
            window.click("threeSides")
            window.window.mouseMove(600f, 700f)
            pass(window, 300)
            window.screenshot(File(out, "conflicts-sides-$name.png"))
            window.click("threeSides")
            window.click("beforeConflict")
            runBlocking { git.abortMerge(root) }
            ide.closeCommit()
            ide.branches!!.rebase(GitBranch("fix/cart-total"))
            until(window, "the rebase") { ide.commitOpen && window.shows("Rebase, commit 1 of 3") && window.shows("1 file is in conflict.") }
            until(window, "the bar") { ide.editorOf(cart)!!.code.conflicts().size == 1 }
            window.click("nextConflict")
            pass(window, 300)
            window.screenshot(File(out, "rebase-$name.png"))
            runBlocking { git.abortRebase(root) }
            git.status = git.status.copy(ahead = 3, behind = 2, replaces = true)
            ide.pushCommits()
            until(window, "the question") { window.shows("Replace origin/feat/discount?") }
            pass(window, 600)
            window.screenshot(File(out, "force-push-$name.png"))
            git.status = git.status.copy(ahead = 1, behind = 0, replaces = false)
        }
    }
}
