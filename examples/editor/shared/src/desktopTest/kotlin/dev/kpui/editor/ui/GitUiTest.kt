package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.GitStatus
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.TestDisk
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the editor shows of Git: changed lines, the lines they replaced, coloured names, the branch. */
class GitUiTest {
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val root = "/work/kpui"
    private val app = "$root/App.kt"
    private val before = "package app\n\nfun one() = 1\nfun two() = 2\nfun three() = 3\n// old a\n// old b\nfun four() = 4\nfun five() = 5\n"
    private val now = "package app\n\nfun one() = 1\nfun two() = 22\nfun three() = 3\nfun four() = 4\nfun more() = 0\nfun more2() = 0\nfun five() = 5\n"

    // Line numbers from 1: 4 changed, two lines gone before 6, 7 and 8 new.
    private val disk = TestDisk(app to now, "$root/New.kt" to "class New\n", "$root/Same.kt" to "class Same\n", "$root/lib/Loose.kt" to "class Loose\n")

    private class FakeGit(var status: GitStatus?, val texts: HashMap<String, String>) : Git {
        var asked = 0
        var lost = false

        override suspend fun status(root: String): GitStatus? {
            asked++
            check(!lost) { "The computer cannot be reached" }
            return status
        }

        override suspend fun committed(path: String, status: GitStatus): String? = texts[status.commit + path]
    }

    private val git = FakeGit(
        GitStatus(
            "feat/git", "c1", "$root/.git",
            mapOf(app to GitChange.Modified, "$root/New.kt" to GitChange.Added, "$root/lib" to GitChange.Untracked),
        ),
        hashMapOf("c1$app" to before, "c1$root/Same.kt" to "class Same\n"),
    )

    private inner class GitDisk : ProjectFs by disk {
        override val git: Git get() = this@GitUiTest.git
    }

    private fun open(theme: Theme = Theme.light(), scale: Float = 1f, width: Int = 1100, fs: ProjectFs = GitDisk(), at: String = root): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(fs, at)
        ide.mainMenu = true
        val window = HeadlessWindow(width, 700, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        pass(window, 300)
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
    }

    private fun openApp(): Triple<IdeView, HeadlessWindow, CodeView> {
        val (ide, window) = open()
        ide.open(app)
        val code = ide.activeEditor!!.code
        until(window, "the marks") { code.committed != null && !ide.activeEditor!!.loading }
        return Triple(ide, window, code)
    }

    // The lines, from 1, that have a strip beside them.
    private fun HeadlessWindow.strips(): List<Int> =
        find { (it.key as? String)?.startsWith("change-") == true }.map { (it.key as String).removePrefix("change-").toInt() + 1 }.sorted()

    private fun text(code: CodeView) = code.document.rope.toString()

    private fun caretLine(code: CodeView) = code.document.rope.lineOf(code.document.primary.head) + 1

    @Test
    fun marksTheLinesThatDiffer() {
        val (_, window, code) = openApp()
        assertEquals(listOf("4", "6", "7-8"), code.lineChanges().map { if (it.toLine - it.fromLine < 2) "${it.fromLine + 1}" else "${it.fromLine + 1}-${it.toLine}" })
        assertEquals(listOf(4, 6, 7, 8), window.strips())
        // They follow the typing, and go when the text is as it was.
        code.document.setCaret(0)
        code.document.type("// new\n")
        code.refresh()
        window.renderFrame()
        assertEquals(listOf(1, 5, 7, 8, 9), window.strips())
        code.committed = text(code)
        window.renderFrame()
        assertTrue(window.strips().isEmpty())
    }

    @Test
    fun aClickShowsTheOldLinesAndRollsThemBack() {
        val (_, window, code) = openApp()
        val caret = code.document.primary.head
        window.click("change-3")
        window.renderFrame()
        assertTrue(code.changeOpen)
        assertEquals(caret, code.document.primary.head, "the click moves no caret")
        assertTrue(window.shows("Before, 1 line"))
        assertTrue(window.shows("fun two() = 2"))
        window.click("Rollback")
        pass(window, 300)
        assertFalse(code.changeOpen)
        assertEquals(now.replace("= 22", "= 2"), text(code))
        // The lines that are gone come back as well.
        window.click("change-5")
        window.renderFrame()
        assertTrue(window.shows("2 lines removed"))
        window.click("Copy")
        assertEquals("// old a\n// old b\n", window.window.clipboardText)
        window.click("Rollback")
        pass(window, 300)
        code.document.undo()
        code.refresh()
        assertEquals(now.replace("= 22", "= 2"), text(code), "one step to undo")
        // Escape closes the card, and so does a press in the code.
        window.click("change-6")
        window.renderFrame()
        assertTrue(window.shows("2 lines new"))
        code.focus.focus()
        window.renderFrame()
        window.window.keyDown(Keys.Escape)
        assertFalse(code.changeOpen)
        window.click("change-6")
        assertTrue(code.changeOpen)
        window.clickText("package app")
        assertFalse(code.changeOpen)
    }

    @Test
    fun keysGoFromChangeToChangeAndRollBack() {
        val (_, window, code) = openApp()
        code.focus.focus()
        window.renderFrame()
        val lines = ArrayList<Int>()
        repeat(4) {
            window.window.keyDown("f3", Modifiers(alt = true))
            lines += caretLine(code)
        }
        assertEquals(listOf(4, 6, 7, 4), lines)
        window.window.keyDown("f3", Modifiers(alt = true, shift = true))
        assertEquals(7, caretLine(code))
        // The card goes along from one to the next.
        window.click("change-6")
        window.renderFrame()
        window.click("Next change")
        window.renderFrame()
        assertTrue(window.shows("Before, 1 line"))
        window.window.keyDown("z", Modifiers(control = true, alt = true))
        window.renderFrame()
        assertEquals(now.replace("= 22", "= 2"), text(code))
        // A selection takes back every change it touches.
        code.document.selectAll()
        window.window.keyDown("z", Modifiers(control = true, alt = true))
        assertEquals(before, text(code))
        window.window.keyDown("f3", Modifiers(alt = true))
        window.renderFrame()
        assertTrue(window.shows("No changes since the last commit"))
    }

    @Test
    fun aRollbackLeavesAReadOnlyFileAlone() {
        val (_, window, code) = openApp()
        code.readOnly = true
        window.renderFrame()
        window.click("change-3")
        window.renderFrame()
        assertTrue(window.shows("Before, 1 line"))
        assertTrue(window.find { it.key == "Rollback" }.isEmpty())
        code.document.selectAll()
        code.edit(EditCommand.RollbackLines)
        assertEquals(now, text(code))
    }

    @Test
    fun aFoldedRowShowsTheChangesInIt() {
        val old = "fun a() {\n    one()\n    two()\n    three()\n}\n\nfun b() = 1\n"
        disk.contents[app] = old.replace("two()", "2")
        git.texts["c1$app"] = old
        val (_, window, code) = openApp()
        assertEquals(listOf(3), window.strips())
        code.document.setCaret(0)
        code.edit(EditCommand.Fold)
        window.renderFrame()
        assertFalse(window.shows("    three()"))
        assertEquals(listOf(1), window.strips())
        window.click("change-0")
        window.renderFrame()
        assertTrue(window.shows("Before, 1 line"))
    }

    @Test
    fun namesTheBranchAndColoursTheTree() {
        val (ide, window) = open()
        until(window, "Git") { ide.gitStatus != null }
        window.renderFrame()
        assertTrue(window.shows("feat/git"))
        assertTrue(window.shows("Git"), "its menu")
        // Another commit: the marks go with it, and one question answers several.
        ide.open(app)
        until(window, "the marks") { ide.activeEditor!!.code.committed == before }
        val asked = git.asked
        git.status = git.status!!.copy(branch = "main", commit = "c2", changes = emptyMap())
        git.texts["c2$app"] = now
        repeat(5) { ide.followGit() }
        until(window, "the commit") { ide.activeEditor!!.code.committed == now }
        assertEquals(asked + 1, git.asked)
        assertTrue(window.shows("main"))
        assertTrue(ide.activeEditor!!.code.lineChanges().isEmpty())
        // No repository any more.
        git.status = null
        ide.followGit()
        until(window, "no Git") { ide.gitStatus == null && ide.activeEditor!!.code.committed == null }
        assertFalse(window.shows("Git"))
    }

    @Test
    fun whatWasKnownStaysWhileTheComputerIsOutOfReach() {
        val (ide, window, code) = openApp()
        git.lost = true
        val asked = git.asked
        ide.followGit()
        until(window, "the question") { git.asked > asked }
        pass(window, 100)
        assertEquals("feat/git", ide.gitStatus?.branch)
        assertEquals(4, window.strips().size)
        git.lost = false
        git.status = git.status!!.copy(commit = "c2")
        git.texts["c2$app"] = now
        ide.followGit()
        until(window, "the commit") { code.committed == now }
    }

    @Test
    fun aNewFileHasNoMarks() {
        val (ide, window) = open()
        ide.open("$root/New.kt")
        ide.open("$root/lib/Loose.kt")
        pass(window, 500)
        assertNull(ide.activeEditor!!.code.committed)
        assertTrue(window.strips().isEmpty())
    }

    @Test
    fun followsARealRepository() {
        val folder = Files.createTempDirectory("kpui-editor-git").toRealPath()
        fun run(command: String) {
            val process = ProcessBuilder("sh", "-c", "export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null; $command")
                .directory(folder.toFile()).redirectErrorStream(true).start()
            val said = process.inputStream.bufferedReader().readText()
            assertEquals(0, process.waitFor(), "$command: $said")
        }
        try {
            val file: Path = folder.resolve("App.kt")
            file.writeText("one\ntwo\n")
            val (ide, window) = open(fs = NioProjectFs, at = folder.toString())
            ide.open(file.toString())
            pass(window, 300)
            assertNull(ide.gitStatus)
            // The repository is made, and committed to, while the project is open.
            run("git init -q -b main && git config user.name T && git config user.email t@example.org && git add . && git commit -q -m first")
            val code = ide.activeEditor!!.code
            until(window, "the first commit") { code.committed == "one\ntwo\n" }
            assertTrue(code.lineChanges().isEmpty())
            file.writeText("one\n2\n")
            until(window, "the change") { ide.gitStatus?.of(file.toString()) == GitChange.Modified && code.lineChanges().size == 1 }
            code.document.selectAll()
            code.edit(EditCommand.RollbackLines)
            ide.saveAll()
            until(window, "the rollback on disk") { file.readText() == "one\ntwo\n" && ide.gitStatus?.of(file.toString()) == null }
            run("git switch -q -c other && echo three >> App.kt && git commit -q -a -m second")
            until(window, "the second commit") { ide.gitStatus?.branch == "other" && code.committed == "one\ntwo\nthree\n" }
        } finally {
            host?.dispose()
            host = null
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            host?.dispose()
            val (ide, window) = open(theme, scale = 2f)
            ide.open("$root/New.kt")
            ide.open(app)
            until(window, "the marks") { ide.activeEditor!!.code.committed != null }
            assertNotNull(ide.gitStatus)
            window.click("change-5")
            pass(window, 400)
            window.screenshot(File(out, "git-$name.png"))
        }
    }
}
