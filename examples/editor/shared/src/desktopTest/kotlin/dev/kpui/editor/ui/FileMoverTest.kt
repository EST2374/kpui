package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.MemoryStore
import dev.kpui.editor.model.StartPlan
import dev.kpui.editor.model.TestDisk
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Files and folders that go to another folder of the project: by the list of folders and by the mouse. */
class FileMoverTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val root = "/home/me/Work/kpui"
    private val src = "$root/src"

    private val fs = TestDisk(
        "$root/README.md" to "# kpui\n",
        "$root/docs/Guide.md" to "Read me\n",
        "$src/App.kt" to "fun main() {}\n",
        "$src/Util.kt" to "fun twice(x: Int) = 2 * x\n",
        "$src/ui/widgets/Button.kt" to "class Button\n",
        "$src/ui/Colors.kt" to "val red = 1\n",
    )

    private fun open(theme: Theme = Theme.light(), width: Int = 1000, height: Int = 640, scale: Float = 1f): Pair<IdeView, HeadlessWindow> {
        val bench = Workbench(fs, emptyList(), "/home/me", MemoryStore(), fs::exists)
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, bench) }
        host = window
        bench.start(StartPlan(root, emptyList(), emptyList(), emptyList()))
        settle(window)
        return bench.ide!! to window
    }

    private fun settle(window: HeadlessWindow, times: Int = 8) {
        repeat(times) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    private fun HeadlessWindow.type(text: String) {
        for (c in text) window.textInput(c.toString())
        settle(this)
    }

    private fun HeadlessWindow.press(id: Any) {
        click(id)
        settle(this)
    }

    private fun HeadlessWindow.rowAt(path: String): Point = window.find { it.key == path }.single().center

    // The name is there twice then: in the tree and beside the pointer.
    private fun HeadlessWindow.carries(path: String): Boolean =
        window.find { it.isVisible && it.text == path.substringAfterLast('/') }.size == 2

    private fun HeadlessWindow.pullTo(x: Float, y: Float) {
        window.mouseMove(x, y)
        renderFrame()
    }

    /** Presses the row of [path] and pulls it to [to], where the button stays down. */
    private fun HeadlessWindow.pull(path: String, to: Point) {
        val at = rowAt(path)
        window.mouseMove(at.x, at.y)
        window.mouseDown(at.x, at.y)
        renderFrame()
        pullTo(at.x + 2f, at.y + 1f)
        assertFalse(carries(path), "a hand that clicks moves a little")
        pullTo((at.x + to.x) / 2f, (at.y + to.y) / 2f)
        pullTo(to.x, to.y)
        settle(this, 2)
    }

    private fun HeadlessWindow.letGo(at: Point) {
        window.mouseUp(at.x, at.y)
        settle(this)
    }

    @Test
    fun f6FindsAFolderByItsLettersAndTheTabGoesAlong() {
        val (ide, window) = open()
        ide.toggle(src)
        ide.open("$src/Util.kt")
        settle(window)
        ide.activeEditor!!.code.focus.focus()
        window.type("// ")
        window.press("$src/Util.kt")
        window.key("f6")
        val mover = assertNotNull(ide.mover)
        assertEquals("$src/Util.kt", mover.moving)
        // Every folder but the one it is in.
        assertEquals(listOf("docs", "kpui", "src/ui", "src/ui/widgets"), mover.folders().map { it.file.relative }.sorted())
        window.type("widg")
        assertEquals(listOf("src/ui/widgets"), mover.folders().map { it.file.relative })
        window.key(Keys.Enter)
        val now = "$src/ui/widgets/Util.kt"
        assertNull(mover.moving, "${mover.refused}")
        assertTrue(now in fs.contents && "$src/Util.kt" !in fs.contents)
        assertEquals(listOf(now), ide.files.paths)
        assertTrue(ide.activeEditor!!.isModified, "what was not saved went along")
        assertEquals(now, ide.selected)
        assertEquals(listOf("$src/ui/widgets/Button.kt", now), ide.tree.rows.map { it.entry.path }.filter { it.startsWith("$src/ui/widgets/") })
        assertFalse(ide.tree.rows.any { it.entry.path == "$src/Util.kt" })
    }

    @Test
    fun aPathThatIsNotThereIsMadeAndAFolderGoesNotIntoItself() {
        val (ide, window) = open()
        ide.select("$src/ui")
        ide.openMoveFile()
        settle(window)
        val mover = ide.mover!!
        assertEquals(listOf("docs", "kpui"), mover.folders().map { it.file.relative }.sorted(), "not where it is, not in itself")
        window.type("src/ui/widgets/more")
        assertNull(mover.newFolder)
        window.key("a", Modifiers(control = true))
        window.type("lib/look")
        assertEquals("lib/look", mover.newFolder)
        window.press("newFolder")
        assertTrue("$root/lib/look/ui/widgets/Button.kt" in fs.contents, "${mover.refused} ${fs.contents.keys}")
        assertNull(mover.moving)
        assertEquals("$root/lib/look/ui", ide.selected)
    }

    @Test
    fun whatStandsInTheWayIsSaidAndNothingMoves() {
        fs.contents["$root/docs/App.kt"] = "another"
        val (ide, window) = open()
        ide.select("$src/App.kt")
        ide.openMoveFile()
        settle(window)
        window.type("docs")
        window.key(Keys.Enter)
        val mover = ide.mover!!
        assertTrue("already there" in mover.refused.orEmpty(), "${mover.refused}")
        assertEquals("$src/App.kt", mover.moving)
        assertEquals("another", fs.contents["$root/docs/App.kt"])
        assertTrue("$src/App.kt" in fs.contents)
        window.key(Keys.Escape)
        assertNull(mover.moving)
    }

    @Test
    fun theMousePullsAFileOntoAFolderAndIsAskedOnce() {
        val (ide, window) = open()
        ide.toggle(src)
        settle(window)
        val docs = window.rowAt("$root/docs")
        window.pull("$src/App.kt", docs)
        assertTrue(window.carries("$src/App.kt"))
        window.letGo(docs)
        val mover = assertNotNull(ide.mover)
        assertEquals("$src/App.kt" to "$root/docs", mover.moving to mover.into)
        assertTrue(window.shows("Move App.kt?") && window.shows("It will go to docs."))
        assertTrue("$src/App.kt" in fs.contents, "nothing before the answer")
        window.key(Keys.Enter)
        assertTrue("$root/docs/App.kt" in fs.contents)
        assertNull(mover.moving)
        assertFalse(window.carries("$root/docs/App.kt"))
    }

    @Test
    fun aFileStandsForItsFolderAndTheEmptySpaceForTheProject() {
        val (ide, window) = open()
        ide.toggle(src)
        settle(window)
        val guide = window.rowAt("$root/README.md")
        window.pull("$src/App.kt", guide)
        window.letGo(guide)
        assertEquals(root, ide.mover?.into)
        window.press("moveCancel")
        val free = Point(guide.x, 560f)
        window.pull("$src/ui", free)
        window.letGo(free)
        assertEquals("$src/ui" to root, ide.mover!!.moving to ide.mover!!.into)
        assertTrue(window.shows("It will go to kpui itself."))
        window.press("moveConfirm")
        assertTrue("$root/ui/Colors.kt" in fs.contents)
    }

    @Test
    fun whereItCannotGoNothingIsAskedAndEscapeLetsItBe() {
        val (ide, window) = open()
        ide.toggle(src)
        settle(window)
        ide.toggle("$src/ui")
        settle(window)
        // To where it is already, into itself, and out of the tree.
        for ((path, to) in listOf("$src/App.kt" to window.rowAt("$src/Util.kt"), "$src/ui" to window.rowAt("$src/ui/widgets"), "$src/App.kt" to Point(700f, 300f))) {
            window.pull(path, to)
            window.letGo(to)
            assertNull(ide.mover?.moving, "$path to $to")
        }
        val docs = window.rowAt("$root/docs")
        window.pull("$src/App.kt", docs)
        assertTrue(window.carries("$src/App.kt"))
        window.key(Keys.Escape)
        assertFalse(window.carries("$src/App.kt"))
        window.letGo(docs)
        assertNull(ide.mover?.moving)
    }

    @Test
    fun aFoldedFolderOpensWhenTheMouseRestsOnIt() {
        val (ide, window) = open()
        val at = window.rowAt(src)
        window.pull("$root/README.md", at)
        assertFalse(ide.tree.isExpanded(src))
        clock.advance(800)
        settle(window)
        assertTrue(ide.tree.isExpanded(src))
        val ui = window.rowAt("$src/ui")
        window.pullTo(ui.x, ui.y)
        settle(window, 2)
        window.letGo(ui)
        assertEquals("$src/ui", ide.mover?.into)
        window.key(Keys.Enter)
        assertTrue("$src/ui/README.md" in fs.contents)
    }

    @Test
    fun aFingerScrollsTheTreeAndPullsNothing() {
        val (ide, window) = open(height = 200)
        ide.toggle(src)
        settle(window)
        val at = window.rowAt("$src/App.kt")
        window.window.touchDown(0, at.x, at.y, 0)
        for (i in 1..6) {
            window.window.touchMove(0, at.x, at.y - i * 10f, i * 16L)
            window.renderFrame()
        }
        assertFalse(window.carries("$src/App.kt"))
        window.window.touchUp(0, at.x, at.y - 60f, 400)
        settle(window)
        assertNull(ide.mover)
    }

    @Test
    fun writesItsPictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = open(theme, scale = 2f)
            ide.toggle(src)
            settle(window)
            ide.open("$src/Util.kt")
            settle(window)
            val docs = window.rowAt("$root/docs")
            window.pull("$src/App.kt", docs)
            window.screenshot(File(out, "move-pulled-$name.png"))
            window.letGo(docs)
            settle(window, 30)
            window.screenshot(File(out, "move-asked-$name.png"))
            window.press("moveCancel")
            window.press("$src/App.kt")
            window.key("f6")
            window.type("w")
            settle(window, 30)
            window.screenshot(File(out, "move-list-$name.png"))
            window.dispose()
            host = null
        }
    }
}
