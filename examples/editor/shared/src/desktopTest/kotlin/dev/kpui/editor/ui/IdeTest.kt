package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.MemoryFs
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The IDE shell of stage E2 in a window: the tree, the tabs, the divider and the status bar. */
class IdeTest {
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

    private fun project() = MemoryFs(
        "/work/kpui/build.gradle.kts" to "plugins {\n    kotlin(\"jvm\")\n}\n",
        "/work/kpui/src/main/App.kt" to "fun main() {\n    println(\"Hello\")\n}\n",
        "/work/kpui/src/main/Util.kt" to "fun twice(x: Int) = 2 * x\n",
        "/work/kpui/src/test/AppTest.kt" to "class AppTest\n",
        "/work/kpui/README.md" to "# kpui\n",
    )

    private fun open(ide: IdeView, width: Int = 1000, height: Int = 640, theme: Theme = Theme.light(), scale: Float = 1f): HeadlessWindow {
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        return window
    }

    // Lets the coroutines run: listing on the UI thread, reading a file on another one.
    private fun settle(window: HeadlessWindow) {
        repeat(8) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    private val ctrl = Modifiers(control = true)

    private fun HeadlessWindow.rowNamed(name: String) = window.find { it.text == name }.single()

    @Test
    fun theTreeUnfoldsAndOpensFilesInTabs() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        assertTrue(window.shows("kpui"), "the header names the project")
        assertTrue(window.shows("No file open"))
        assertEquals(listOf("src", "build.gradle.kts", "README.md"), ide.tree.rows.map { it.entry.name })
        // A double click unfolds a folder and opens a file.
        window.window.click(window.rowNamed("src"))
        window.window.mouseDown(window.rowNamed("src").center.x, window.rowNamed("src").center.y, clickCount = 2)
        window.window.mouseUp(window.rowNamed("src").center.x, window.rowNamed("src").center.y, clickCount = 2)
        settle(window)
        assertTrue(window.shows("main"))
        // The keys walk the tree: down to main, Right unfolds it, Right again to App.kt, Enter opens.
        window.key(Keys.Down)
        assertEquals("/work/kpui/src/main", ide.selected)
        window.key(Keys.Right)
        window.key(Keys.Right)
        assertEquals("/work/kpui/src/main/App.kt", ide.selected)
        window.key(Keys.Enter)
        assertEquals(listOf("/work/kpui/src/main/App.kt"), ide.files.paths)
        assertTrue(window.shows("println(\"Hello\")"))
        assertTrue(window.shows("src/main/App.kt"), "the status bar shows the path in the project")
        assertTrue(window.shows("Ln 1, Col 1 · 4 lines"))
        assertFalse(window.shows("No file open"))
        // Left goes back to the parent folder.
        window.key(Keys.Left)
        assertEquals("/work/kpui/src/main", ide.selected)
    }

    @Test
    fun tabsSwitchCloseAndCycle() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/README.md")
        ide.open("/work/kpui/build.gradle.kts")
        settle(window)
        assertEquals(listOf("README.md", "build.gradle.kts"), ide.files.paths.map { it.substringAfterLast('/') })
        assertTrue(window.shows("kotlin(\"jvm\")"))
        window.click("tab:/work/kpui/README.md")
        settle(window)
        assertTrue(window.shows("# kpui"))
        assertEquals("/work/kpui/README.md", ide.selected, "the tree follows the tab in front")
        window.key(Keys.Tab, ctrl)
        assertEquals("/work/kpui/build.gradle.kts", ide.files.activePath)
        window.key("w", ctrl)
        assertEquals(listOf("/work/kpui/README.md"), ide.files.paths)
        // The close button of a tab.
        window.click("close")
        settle(window)
        assertNull(ide.files.activePath)
        assertTrue(window.shows("No file open"))
    }

    @Test
    fun aChangedTabShowsADotAndIsSavedWhenItCloses() {
        val fs = project()
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/src/main/Util.kt")
        settle(window)
        val editor = ide.editorOf("/work/kpui/src/main/Util.kt")!!
        window.clickText("fun twice(x: Int) = 2 * x")
        window.window.textInput("re")
        settle(window)
        assertTrue(editor.isModified)
        assertTrue(window.window.semantics().find("Util.kt, modified") != null, "the tab says it has changes")
        window.key("w", ctrl)
        settle(window)
        assertTrue("re" in fs.contents.getValue("/work/kpui/src/main/Util.kt"), "saved on closing: ${fs.contents}")
    }

    @Test
    fun theDividerDragsBetweenItsLimits() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        val divider = window.boundsOf("divider")
        // Right of the tool stripe, which is 36 wide.
        assertEquals(36f + 260f, divider.x, 1f)
        window.window.mouseDown(divider.center.x, 300f)
        window.window.mouseMove(divider.center.x + 60f, 300f)
        window.renderFrame()
        window.window.mouseMove(divider.center.x + 100f, 300f)
        window.window.mouseUp(divider.center.x + 100f, 300f)
        window.renderFrame()
        assertEquals(360f, ide.sidebarWidth, 1f)
        assertEquals(36f + 360f, window.boundsOf("divider").x, 1f)
        window.window.mouseDown(window.boundsOf("divider").center.x, 300f)
        window.window.mouseMove(10f, 300f)
        window.window.mouseUp(10f, 300f)
        window.renderFrame()
        assertEquals(160f, ide.sidebarWidth, "no narrower than its least width")
    }

    @Test
    fun goToFileFindsAFileByAFuzzyNameAndOpensIt() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        window.key("n", Modifiers(control = true, shift = true))
        assertTrue(ide.goToFileOpen)
        for (c in "AT") window.window.textInput(c.toString())
        settle(window)
        assertEquals("src/test/AppTest.kt", ide.fileMatches().first().file.relative)
        assertTrue(window.shows("src/test"), "the folder beside the name")
        window.key(Keys.Enter)
        assertFalse(ide.goToFileOpen)
        assertEquals("/work/kpui/src/test/AppTest.kt", ide.files.activePath)
        assertTrue(window.shows("class AppTest"))
    }

    @Test
    fun theCommandPaletteListsTheIdesCommandsWithTheirKeys() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        window.key("a", Modifiers(control = true, shift = true))
        assertTrue(ide.paletteOpen)
        assertTrue(window.shows("Go to file"))
        assertTrue(window.shows("Ctrl+Shift+N"))
        for (c in "split") window.window.textInput(c.toString())
        settle(window)
        assertTrue(window.shows("Split right"))
        window.key(Keys.Escape)
        assertFalse(ide.paletteOpen)
    }

    @Test
    fun theProjectToolHidesAndTheFontGrowsInEveryFile() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/README.md")
        settle(window)
        window.key("1", Modifiers(alt = true))
        assertFalse(ide.projectToolOpen)
        assertFalse(window.shows("build.gradle.kts"), "the tree is gone")
        window.click("Project (Alt+1)")
        settle(window)
        assertTrue(ide.projectToolOpen)
        window.key("=", ctrl)
        window.key("=", ctrl)
        assertEquals(15f, ide.editorOf("/work/kpui/README.md")!!.code.fontSize)
        ide.open("/work/kpui/build.gradle.kts")
        settle(window)
        assertEquals(15f, ide.editorOf("/work/kpui/build.gradle.kts")!!.code.fontSize, "a file opened later too")
    }

    @Test
    fun theSettingsChangeTheLookAndTheTabSize() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/README.md")
        settle(window)
        window.click("Settings (Ctrl+Alt+S)")
        settle(window)
        assertTrue(ide.settingsOpen)
        window.clickText("Dark")
        settle(window)
        assertEquals(dev.kpui.editor.model.Appearance.Dark, ide.settings.appearance)
        window.click("Tab size more")
        settle(window)
        assertEquals(5, ide.editorOf("/work/kpui/README.md")!!.code.tabSize)
        assertTrue(window.shows("5 spaces"))
        window.clickText("Done")
        settle(window)
        assertFalse(ide.settingsOpen)
    }

    @Test
    fun theEditorSplitsIntoTwoGroupsAndBack() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        ide.open("/work/kpui/README.md")
        ide.open("/work/kpui/build.gradle.kts")
        settle(window)
        window.key("\\", ctrl)
        assertEquals(2, ide.groups.size)
        assertEquals(listOf("/work/kpui/README.md"), ide.groups[0].paths)
        assertEquals(listOf("/work/kpui/build.gradle.kts"), ide.groups[1].paths)
        assertTrue(window.shows("# kpui") && window.shows("kotlin(\"jvm\")"), "both files show")
        // A file opens in the group that was pressed last.
        window.window.mouseDown(window.boundsOf("group0").center.x, window.boundsOf("group0").center.y)
        window.window.mouseUp(window.boundsOf("group0").center.x, window.boundsOf("group0").center.y)
        settle(window)
        assertEquals(0, ide.activeGroup)
        ide.open("/work/kpui/src/main/Util.kt")
        assertEquals(listOf("/work/kpui/README.md", "/work/kpui/src/main/Util.kt"), ide.groups[0].paths)
        // Opening a file of the other group goes there.
        ide.open("/work/kpui/build.gradle.kts")
        assertEquals(1, ide.activeGroup)
        ide.unsplit()
        settle(window)
        assertEquals(1, ide.groups.size)
        assertEquals("/work/kpui/build.gradle.kts", ide.files.activePath)
    }

    @Test
    fun aFileAddedOnDiskShowsInTheTree() {
        val fs = project()
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide)
        fs.contents["/work/kpui/LICENSE"] = ""
        fs.changed("/work/kpui/LICENSE")
        settle(window)
        assertTrue(window.shows("LICENSE"))
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("ide-light" to Theme.light(), "ide-dark" to Theme.dark(), "ide-split" to Theme.light(), "ide-go-to-file" to Theme.dark())) {
            val ide = IdeView(project(), "/work/kpui")
            val window = open(ide, 1100, 700, theme, scale = 2f)
            ide.toggle("/work/kpui/src")
            settle(window)
            ide.toggle("/work/kpui/src/main")
            settle(window)
            ide.open("/work/kpui/build.gradle.kts")
            ide.open("/work/kpui/src/main/App.kt")
            ide.select("/work/kpui/src/main/App.kt")
            settle(window)
            if (name == "ide-split") {
                ide.splitRight()
                settle(window)
            }
            if (name == "ide-go-to-file") {
                ide.openGoToFile()
                settle(window)
                ide.searchFile("apt")
                settle(window)
            }
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "ide-dark.png").length() > 0)
    }
}
