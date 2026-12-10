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
        assertEquals(260f, divider.x, 1f)
        window.window.mouseDown(divider.center.x, 300f)
        window.window.mouseMove(divider.center.x + 60f, 300f)
        window.renderFrame()
        window.window.mouseMove(divider.center.x + 100f, 300f)
        window.window.mouseUp(divider.center.x + 100f, 300f)
        window.renderFrame()
        assertEquals(360f, ide.sidebarWidth, 1f)
        assertEquals(360f, window.boundsOf("divider").x, 1f)
        window.window.mouseDown(window.boundsOf("divider").center.x, 300f)
        window.window.mouseMove(10f, 300f)
        window.window.mouseUp(10f, 300f)
        window.renderFrame()
        assertEquals(160f, ide.sidebarWidth, "no narrower than its least width")
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("ide-light" to Theme.light(), "ide-dark" to Theme.dark())) {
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
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "ide-dark.png").length() > 0)
    }
}
