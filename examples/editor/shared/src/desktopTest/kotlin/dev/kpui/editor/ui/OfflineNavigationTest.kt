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
import kotlin.test.assertTrue

/** Go to declaration, quick documentation and find usages in a project no language server runs for. */
class OfflineNavigationTest {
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

    private val app = "/work/kpui/src/main/App.kt"
    private val camera = "/work/kpui/src/main/MapCamera.kt"
    private val appText = "fun main() {\n    val camera = MapCamera()\n    camera.move(2)\n    helper()\n}\n\n// Does nothing yet.\nfun helper() {}\n"

    private fun project() = MemoryFs(
        app to appText,
        camera to "package demo\n\n/** A camera over the map. */\nclass MapCamera {\n    /**\n     * Moves the camera [by] steps.\n     *\n     * Negative steps go back.\n     */\n    fun move(by: Int) {}\n}\n",
        "/work/kpui/src/main/Other.kt" to "class Other {\n    fun move(by: Int) {}\n}\n",
        "/work/kpui/README.md" to "# kpui\n\nCall move to move.\n",
    )

    private fun open(ide: IdeView, theme: Theme = Theme.light(), scale: Float = 1f): HeadlessWindow {
        val window = HeadlessWindow(1100, 700, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        ide.open(app)
        settle(window)
        return window
    }

    private fun settle(window: HeadlessWindow) {
        repeat(12) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(3)
        }
    }

    private fun caretOn(ide: IdeView, piece: String, nth: Int = 0): CodeView {
        val code = ide.activeEditor!!.code
        val text = code.document.rope.toString()
        var at = -1
        repeat(nth + 1) { at = text.indexOf(piece, at + 1) }
        code.document.setCaret(at + 1)
        return code
    }

    @Test
    fun ctrlBGoesToADeclarationInAnotherFileAndBackComesBack() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        // With the keys, as a person does: a click into the name, then Ctrl+B.
        window.clickText("    val camera = MapCamera()")
        caretOn(ide, "MapCamera")
        window.window.keyDown("b", Modifiers(control = true))
        settle(window)
        assertEquals(camera, ide.files.activePath)
        assertTrue(window.shows("Ln 4, Col 7 · 12 lines"), "on the name of the class")
        assertTrue(ide.goBack())
        settle(window)
        assertEquals(app, ide.files.activePath)
    }

    @Test
    fun ctrlBInTheSameFileMovesTheCaretAndSaysWhenItIsThere() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        val code = caretOn(ide, "helper")
        code.goToDeclaration()
        settle(window)
        assertEquals(app, ide.files.activePath)
        assertEquals(appText.indexOf("fun helper") + 4, code.document.primary.head)
        code.goToDeclaration()
        settle(window)
        assertTrue(window.shows("helper is declared here"))
        // A name nothing declares, and a keyword.
        caretOn(ide, "camera.move").goToDeclaration()
        settle(window)
        assertTrue(window.shows("No declaration of camera in the project's files. A language server would look further"))
        caretOn(ide, "fun main").goToDeclaration()
        settle(window)
        assertTrue(window.shows("Cannot find a declaration to go to"))
    }

    @Test
    fun ctrlBGoesThroughDeclarationsOfTheSameName() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        caretOn(ide, "move").goToDeclaration()
        settle(window)
        assertEquals(camera, ide.files.activePath, "the first by its path")
        // On that declaration, Ctrl+B goes on to the next one of the name.
        caretOn(ide, "fun move").let { it.document.setCaret(it.document.primary.head + 4); it.goToDeclaration() }
        settle(window)
        assertEquals("/work/kpui/src/main/Other.kt", ide.files.activePath)
    }

    @Test
    fun ctrlQShowsWhatADeclarationSaysAboutItself() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        caretOn(ide, "move").showHoverAtCaret()
        settle(window)
        assertTrue(window.shows("fun move(by: Int)"), "its line")
        assertTrue(window.shows("Moves the camera [by] steps.") && window.shows("Negative steps go back."), "its comment")
        assertTrue(window.shows("function in MapCamera · src/main/MapCamera.kt"), "where it is")
        assertTrue(window.shows("1 more named move: Ctrl+B goes through them"))
        // One of this file, with a line comment.
        caretOn(ide, "helper").showHoverAtCaret()
        settle(window)
        assertTrue(window.shows("fun helper()") && window.shows("Does nothing yet."))
        assertTrue(window.shows("function · src/main/App.kt"))
        // Asked about something nothing is known of, it says so; a keyword shows nothing.
        caretOn(ide, "camera.move").showHoverAtCaret()
        settle(window)
        assertTrue(window.shows("Nothing is known about camera: no language server runs for this file"))
    }

    @Test
    fun findUsagesListsWhereTheNameIsWritten() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        caretOn(ide, "move").findUsages()
        settle(window)
        settle(window)
        assertEquals(BottomTool.Usages, ide.bottomTool)
        assertEquals("move", ide.usages?.name)
        assertEquals(5, ide.usages?.locations?.size, "the call, two declarations and twice in the README; not 'Moves'")
        assertTrue(window.shows("camera.move(2)") && window.shows("Call move to move."))
    }

    @Test
    fun renameSaysThatItNeedsALanguageServer() {
        val ide = IdeView(project(), "/work/kpui")
        val window = open(ide)
        val code = caretOn(ide, "helper")
        code.startRename()
        settle(window)
        assertFalse(code.renameOpen)
        assertTrue(window.shows("Rename needs a language server, and none runs for this file"))
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("ide-quick-doc-offline" to Theme.light(), "ide-quick-doc-offline-dark" to Theme.dark(), "ide-usages-offline" to Theme.light())) {
            val ide = IdeView(project(), "/work/kpui")
            val window = open(ide, theme, scale = 2f)
            if (name.startsWith("ide-quick-doc")) caretOn(ide, "move").showHoverAtCaret() else caretOn(ide, "move").findUsages()
            settle(window)
            settle(window)
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "ide-quick-doc-offline.png").length() > 0)
    }
}
