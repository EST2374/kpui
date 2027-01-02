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
import kotlin.test.assertTrue

/** Several files and folders of the project's tree at once: how they are chosen, moved, deleted and opened. */
class TreeChoiceTest {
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
        pullTo((at.x + to.x) / 2f, (at.y + to.y) / 2f)
        pullTo(to.x, to.y)
        settle(this, 2)
    }

    private fun HeadlessWindow.letGo(at: Point) {
        window.mouseUp(at.x, at.y)
        settle(this)
    }

    private fun HeadlessWindow.press(path: String, modifiers: Modifiers, button: MouseButton = MouseButton.Left) {
        val at = rowAt(path)
        window.mouseMove(at.x, at.y)
        window.mouseDown(at.x, at.y, button, modifiers = modifiers)
        window.mouseUp(at.x, at.y, button, modifiers = modifiers)
        settle(this)
    }

    private val ctrl = Modifiers(control = true)
    private val shift = Modifiers(shift = true)

    private fun IdeView.chosen(): List<String> = selection.map { it.removePrefix("$root/") }

    // docs, src, src/ui, src/App.kt, src/Util.kt, README.md
    private fun unfolded(theme: Theme = Theme.light(), scale: Float = 1f): Pair<IdeView, HeadlessWindow> {
        val (ide, window) = open(theme, scale = scale)
        ide.toggle(src)
        settle(window)
        return ide to window
    }

    @Test
    fun ctrlAndShiftWithTheMouseChooseMoreThanOne() {
        val (ide, window) = unfolded()
        window.press("$src/App.kt")
        window.press("$root/README.md", ctrl)
        assertEquals(listOf("src/App.kt", "README.md"), ide.chosen())
        assertEquals("$root/README.md", ide.selected)
        val rows = window.window.semantics().nodes.filter { it.role == Role.TreeItem && it.selected == true }
        assertEquals(listOf("App.kt", "README.md"), rows.map { it.label })
        window.press("$root/docs", shift)
        assertEquals(listOf("docs", "src", "src/ui", "src/App.kt", "src/Util.kt", "README.md"), ide.chosen(), "from the row pressed last without Shift")
        window.press("$src/App.kt", shift)
        assertEquals(listOf("src/App.kt", "src/Util.kt", "README.md"), ide.chosen(), "the same start again")
        window.press("$src/Util.kt", ctrl)
        assertEquals(listOf("src/App.kt", "README.md"), ide.chosen())
        window.press("$src/App.kt", ctrl)
        window.press("$root/README.md", ctrl)
        assertEquals(listOf("README.md"), ide.chosen(), "one stays")
    }

    @Test
    fun aClickOnOneOfThemChoosesItAloneAndTheRightButtonKeepsThem() {
        val (ide, window) = unfolded()
        window.press("$src/App.kt")
        window.press("$src/Util.kt", shift)
        window.press("$src/App.kt", Modifiers.None, MouseButton.Right)
        assertEquals(listOf("src/App.kt", "src/Util.kt"), ide.chosen())
        assertTrue(window.shows("Move…") && window.shows("Delete…"))
        assertFalse(window.shows("Rename…"), "a name is one file's")
        window.key(Keys.Escape)
        window.press("$src/App.kt")
        assertEquals(listOf("src/App.kt"), ide.chosen())
        window.press("$src/Util.kt", shift)
        window.press("$root/docs", Modifiers.None, MouseButton.Right)
        assertEquals(listOf("docs"), ide.chosen(), "a menu on another row is about that one")
        assertTrue(window.window.semantics().find("Rename… Shift+F6")!!.enabled)
    }

    @Test
    fun shiftWithTheArrowsAndCtrlAChooseWithTheKeys() {
        val (ide, window) = unfolded()
        window.press("$src/ui")
        window.key(Keys.Down, shift)
        window.key(Keys.Down, shift)
        assertEquals(listOf("src/ui", "src/App.kt", "src/Util.kt"), ide.chosen())
        window.key(Keys.Up, shift)
        assertEquals(listOf("src/ui", "src/App.kt"), ide.chosen())
        window.key("c", Modifiers(control = true, shift = true))
        assertEquals("$src/ui\n$src/App.kt", window.window.clipboardText)
        window.key(Keys.Home, shift)
        assertEquals(listOf("docs", "src", "src/ui"), ide.chosen())
        window.key(Keys.Down)
        assertEquals(listOf("src"), ide.chosen(), "on from the row in front, one again")
        window.key("a", ctrl)
        assertEquals(ide.tree.rows.map { it.entry.path }, ide.selection)
        // What a folded folder hides is no longer among them.
        ide.toggle(src)
        settle(window)
        assertEquals(listOf("docs", "src", "README.md"), ide.chosen())
    }

    @Test
    fun theRowInFrontStaysInSight() {
        for (i in 10..60) fs.contents["$root/file$i.txt"] = "x"
        val (ide, window) = open(height = 400)
        window.press("$root/docs")
        repeat(30) { window.window.keyDown(Keys.Down, shift); window.renderFrame() }
        settle(window)
        val list = window.window.semantics().nodes.single { it.role == Role.Tree }.bounds
        fun shownWhole(path: String) = assertTrue(window.rowAt(path).y in list.y + 13f..list.y + list.height - 12f, "$path at ${window.rowAt(path)} in $list")
        assertEquals(31, ide.selection.size)
        shownWhole(ide.selected!!)
        window.key(Keys.Home, shift)
        shownWhole("$root/docs")
        window.key(Keys.End)
        assertEquals(1, ide.selection.size)
        shownWhole(ide.selected!!)
        repeat(30) { window.window.keyDown(Keys.Up); window.renderFrame() }
        settle(window)
        shownWhole(ide.selected!!)
    }

    @Test
    fun enterOpensEveryFileOfThem() {
        val (ide, window) = unfolded()
        window.press("$src/ui")
        window.key(Keys.Down, shift)
        window.key(Keys.Down, shift)
        window.key(Keys.Enter)
        assertEquals(listOf("$src/App.kt", "$src/Util.kt"), ide.files.paths)
        assertEquals("$src/Util.kt", ide.files.activePath)
    }

    @Test
    fun deletingAsksOnceForAllAndAFolderTakesWhatIsInIt() {
        val (ide, window) = unfolded()
        ide.toggle("$src/ui")
        settle(window)
        window.press("$src/ui")
        window.press("$src/ui/Colors.kt", ctrl)
        window.press("$src/App.kt", ctrl)
        window.press("$root/README.md", ctrl)
        window.key(Keys.Delete)
        assertEquals(listOf("$src/ui", "$src/App.kt", "$root/README.md"), ide.deleting)
        assertTrue(window.shows("Delete 3 files and folders?") && window.shows("ui, App.kt, README.md"))
        assertTrue(window.shows("They and everything in the folders will be deleted for good."))
        window.press("deleteConfirm")
        assertEquals(emptyList(), ide.deleting)
        assertEquals(listOf("$src/ui", "$src/App.kt", "$root/README.md"), fs.deleted)
        assertEquals(setOf("$root/docs/Guide.md", "$src/Util.kt"), fs.contents.keys)
        assertEquals(listOf("docs", "src", "src/Util.kt"), ide.tree.rows.map { it.entry.path.removePrefix("$root/") })
    }

    @Test
    fun whereTheDiskRefusesOneTheQuestionGoesOnAboutTheRest() {
        fs.stuck += "$src/Util.kt"
        val (ide, window) = unfolded()
        window.press("$src/App.kt")
        window.press("$root/README.md", shift)
        window.key(Keys.Delete)
        window.press("deleteConfirm")
        assertEquals(listOf("$src/Util.kt", "$root/README.md"), ide.deleting)
        assertEquals(listOf("src/Util.kt", "README.md"), ide.chosen())
        assertTrue(window.shows("permission denied") && window.shows("Delete 2 files?"))
        assertEquals(-1, ide.tree.indexOf("$src/App.kt"))
        fs.stuck.clear()
        window.press("deleteConfirm")
        assertEquals(emptyList(), ide.deleting)
        assertEquals(setOf("$root/docs/Guide.md", "$src/ui/widgets/Button.kt", "$src/ui/Colors.kt"), fs.contents.keys)
    }

    @Test
    fun theMousePullsAllOfThem() {
        val (ide, window) = unfolded()
        window.press("$src/App.kt")
        window.press("$root/README.md", shift)
        val docs = window.rowAt("$root/docs")
        window.pull("$src/Util.kt", docs)
        assertTrue(window.shows("3 files"))
        window.letGo(docs)
        assertTrue(window.shows("Move 3 files?") && window.shows("They will go to docs."))
        window.key(Keys.Enter)
        assertEquals(emptyList(), ide.mover!!.moving, "${ide.mover!!.refused}")
        assertEquals(setOf("App.kt", "Guide.md", "README.md", "Util.kt").map { "$root/docs/$it" }.toSet(), fs.contents.keys.filter { "/docs/" in it }.toSet())
        assertEquals(listOf("docs/App.kt", "docs/README.md", "docs/Util.kt"), ide.chosen().sorted(), "they stay chosen where they are now")
        // One that is not among them is pulled alone, and one on another of them goes nowhere.
        val alone = window.rowAt("$root/docs/App.kt")
        window.pull("$root/docs/Util.kt", alone)
        window.letGo(alone)
        assertEquals(emptyList(), ide.mover!!.moving)
        window.pull("$root/docs/Guide.md", window.rowAt(src))
        window.letGo(window.rowAt(src))
        assertEquals(listOf("$root/docs/Guide.md"), ide.mover!!.moving)
    }

    @Test
    fun twoOfOneNameAndANameThatIsTakenAreSaidBeforeAnythingMoves() {
        fs.contents["$root/docs/App.kt"] = "another"
        val (ide, window) = unfolded()
        ide.toggle("$root/docs")
        settle(window)
        val before = fs.contents.keys.toList()
        window.press("$root/docs/App.kt")
        window.press("$src/App.kt", ctrl)
        window.key("f6")
        window.type("src/ui")
        window.key(Keys.Enter)
        assertTrue("Two of them are called App.kt" in ide.mover!!.refused.orEmpty(), "${ide.mover!!.refused}")
        window.key(Keys.Escape)
        window.press("$src/Util.kt")
        window.press("$src/App.kt", ctrl)
        window.key("f6")
        window.type("docs")
        window.key(Keys.Enter)
        assertEquals("App.kt is already there", ide.mover!!.refused)
        assertEquals(before, fs.contents.keys.toList())
    }

    @Test
    fun packagesFollowAllOfThemAlsoWhereOneStaysBehind() {
        val app = "$src/main/kotlin/app"
        fs.contents["$app/Main.kt"] = "package app\n\nfun main() = println(User(Name()))\n"
        fs.contents["$app/Name.kt"] = "package app\n\nclass Name\n"
        fs.contents["$app/User.kt"] = "package app\n\nclass User(val name: Name)\n"
        fs.contents["$app/Zoo.kt"] = "package app\n\nclass Zoo\n"
        fs.stuck += "$app/Zoo.kt"
        val (ide, window) = open()
        ide.toggle(src)
        settle(window)
        for (folder in listOf("$src/main", "$src/main/kotlin", app)) {
            ide.toggle(folder)
            settle(window)
        }
        window.press("$app/Name.kt")
        window.press("$app/Zoo.kt", shift)
        window.key("f6")
        assertTrue(window.shows("Move 3 files"))
        window.type("src/main/kotlin/app/model")
        window.press("newFolder")
        for (i in 1..100) if (!window.shows("Changed packages and imports in 3 files")) settle(window, 2)
        assertEquals("package app\n\nimport app.model.Name\nimport app.model.User\n\nfun main() = println(User(Name()))\n", fs.contents["$app/Main.kt"])
        assertEquals("package app.model\n\nclass User(val name: Name)\n", fs.contents["$app/model/User.kt"])
        val mover = ide.mover!!
        assertEquals(listOf("$app/Zoo.kt"), mover.moving)
        assertTrue("permission denied" in mover.refused.orEmpty())
        assertEquals("package app\n\nclass Zoo\n", fs.contents["$app/Zoo.kt"])
    }

    @Test
    fun aFingerChoosesOne() {
        val (ide, window) = unfolded()
        window.press("$root/docs")
        window.press("$src/App.kt", ctrl)
        val at = window.rowAt("$src/App.kt")
        window.window.touchDown(0, at.x, at.y, 0)
        window.renderFrame()
        window.window.touchUp(0, at.x, at.y, 40)
        settle(window)
        assertEquals(listOf("src/App.kt"), ide.chosen())
        assertEquals(listOf("$src/App.kt"), ide.files.paths)
    }

    @Test
    fun writesItsPictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (_, window) = unfolded(theme, scale = 2f)
            window.press("$src/App.kt")
            window.press("$root/README.md", ctrl)
            val docs = window.rowAt("$root/docs")
            window.pull("$src/App.kt", docs)
            window.screenshot(File(out, "tree-several-pulled-$name.png"))
            window.key(Keys.Escape)
            window.letGo(docs)
            window.press("$src/App.kt", Modifiers.None, MouseButton.Right)
            settle(window, 30)
            window.screenshot(File(out, "tree-several-menu-$name.png"))
            window.key(Keys.Escape)
            settle(window, 30)
            window.key(Keys.Delete)
            settle(window, 30)
            window.screenshot(File(out, "tree-several-delete-$name.png"))
            window.dispose()
            host = null
        }
    }
}
