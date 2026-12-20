package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.MemoryFs
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Stage EM3 in the IDE: completion from the open files, the file structure and brackets, without a server. */
class OfflineLanguageUiTest {
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private val main = "/work/app/Main.kt"
    private val util = "/work/app/Util.kt"
    private val notes = "/work/app/notes.txt"

    private fun project() = MemoryFs(
        main to "class Shop {\n    val counter = 1\n    fun sell(count: Int) {\n        \n    }\n}\n",
        util to "fun compute() = 2\nobject Registry { fun register() {} }\n",
        notes to "colour codes\n",
    )

    private fun open(ide: IdeView, width: Int = 1000, height: Int = 640, theme: Theme = Theme.light(), scale: Float = 1f): HeadlessWindow {
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { ThemedIde(theme, ide) }
        host = window
        settle(window)
        return window
    }

    private class ThemedIde(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun settle(window: HeadlessWindow) {
        repeat(8) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    private fun HeadlessWindow.type(text: String) {
        for (c in text) window.textInput(c.toString())
        settle(this)
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    // The IDE with both Kotlin files open, Main.kt in front, focused, with the caret on the
    // empty line of `sell`.
    private fun editing(width: Int = 1000, height: Int = 640, theme: Theme = Theme.light(), scale: Float = 1f): Triple<IdeView, HeadlessWindow, CodeView> {
        val ide = IdeView(project(), "/work/app")
        val window = open(ide, width, height, theme, scale)
        ide.open(util)
        ide.open(main)
        settle(window)
        window.clickText("class Shop {")
        val code = ide.editorOf(main)!!.code
        val text = code.document.rope.toString()
        code.document.setCaret(text.indexOf("\n    }"))
        settle(window)
        return Triple(ide, window, code)
    }

    @Test
    fun namesOfTheOpenFilesAndKeywordsCompleteWithoutAServer() {
        val (_, window, code) = editing()
        window.type("co")
        assertTrue(code.completionOpen, "the first letter of a name opens the list, as with a server")
        // This file's names first (the nearest first), then the other file's, then keywords.
        assertEquals(listOf("count", "counter", "compute", "companion", "const", "constructor", "continue"), code.completionLabels())
        window.type("mpu")
        assertEquals(listOf("compute"), code.completionLabels())
        window.key(Keys.Enter)
        assertFalse(code.completionOpen)
        assertTrue("        compute\n" in code.document.rope.toString(), code.document.rope.toString())
        // Ctrl+Space lists them when asked for.
        window.type(" r")
        window.key(Keys.Escape)
        window.key(Keys.Space, Modifiers(control = true))
        assertEquals(listOf("Registry", "register", "reified", "return"), code.completionLabels())
    }

    @Test
    fun aWordTheKeyboardComposesOpensTheListAndAProposalEndsTheComposition() {
        val (_, window, code) = editing()
        // Android's keyboards compose every word; the list must not wait for a space.
        window.window.setComposition("c")
        window.window.setComposition("cou")
        settle(window)
        assertEquals(listOf("count", "counter"), code.completionLabels())
        window.window.setComposition("count")
        settle(window)
        assertEquals(listOf("count", "counter"), code.completionLabels())
        window.key(Keys.Down)
        window.key(Keys.Enter)
        assertEquals(null, window.window.composition, "the keyboard lets go of the word")
        assertTrue("        counter\n" in code.document.rope.toString(), code.document.rope.toString())
    }

    @Test
    fun plainTextCompletesOnlyWhenAskedFor() {
        val ide = IdeView(project(), "/work/app")
        val window = open(ide)
        ide.open(notes)
        settle(window)
        window.clickText("colour codes")
        val code = ide.editorOf(notes)!!.code
        code.document.setCaret(code.document.rope.length)
        window.type("c")
        assertFalse(code.completionOpen, "prose does not open a list at every word")
        window.key(Keys.Space, Modifiers(control = true))
        assertEquals(listOf("codes", "colour"), code.completionLabels())
    }

    @Test
    fun theFileStructureListsTheDeclarationsAndGoesToOne() {
        val (ide, window, code) = editing()
        window.key("f12", Modifiers(control = true))
        assertTrue(ide.structureOpen, "Ctrl+F12 opens it")
        for (name in listOf("Shop", "counter", "sell")) assertTrue(window.shows(name), name)
        // Indented by the class they are in.
        fun nameX(name: String): Float {
            val row = window.boundsOf("symbol-${code.document.rope.toString().indexOf(name)}")
            return window.window.find { it.text == name && row.contains(it.bounds.center) }.single().bounds.x
        }
        assertTrue(nameX("counter") > nameX("Shop"), "indented")
        window.type("se")
        window.key(Keys.Enter)
        assertFalse(ide.structureOpen)
        val text = code.document.rope.toString()
        assertEquals(text.indexOf("sell"), code.document.primary.head)
        // The palette offers it, and Ctrl+Shift+M jumps between brackets.
        window.key("a", Modifiers(control = true, shift = true))
        window.type("structure")
        assertTrue(window.shows("File structure"), "in the palette")
        window.key(Keys.Escape)
        window.key("a", Modifiers(control = true, shift = true))
        window.type("bracket")
        assertTrue(window.shows("Go to matching bracket"), "in the palette")
        window.key(Keys.Escape)
        code.document.setCaret(text.indexOf("{"))
        window.key("m", Modifiers(control = true, shift = true))
        assertEquals(text.lastIndexOf("}") + 1, code.document.primary.head)
        window.key("m", Modifiers(control = true, shift = true))
        assertEquals(text.indexOf("{"), code.document.primary.head)
    }

    @Test
    fun onAPhoneTheFileStructureFillsTheScreen() {
        val (ide, window, _) = editing(412, 892)
        ide.openStructure()
        settle(window)
        val box = window.boundsOf("fileStructure")
        assertEquals(892f - 16f, box.height, 1f, "full screen above the keyboard: $box")
        assertTrue(window.shows("Shop"))
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, size) in listOf("offline-completion" to (1000 to 640), "offline-structure" to (1000 to 640), "phone-structure" to (412 to 892))) {
            val (ide, window, _) = editing(size.first, size.second, if (name == "offline-structure") Theme.dark() else Theme.light(), scale = 2f)
            if (name == "offline-completion") window.type("co") else {
                ide.openStructure()
                settle(window)
            }
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "phone-structure.png").length() > 0)
    }
}
