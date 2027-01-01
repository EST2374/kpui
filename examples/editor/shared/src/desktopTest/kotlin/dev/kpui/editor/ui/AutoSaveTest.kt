package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.TestDisk
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Files that save themselves: when they do, and what they leave alone. */
class AutoSaveTest {
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val util = "/work/kpui/Util.kt"
    private val text = "fun twice(x: Int) = 2 * x\n"
    private val fs = TestDisk(util to text, "/work/kpui/README.md" to "# kpui\n")

    private fun open(theme: Theme = Theme.light(), scale: Float = 1f, width: Int = 1100): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(fs, "/work/kpui")
        val window = HeadlessWindow(width, 700, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        pass(window, 100)
        ide.open(util)
        pass(window, 100)
        return ide to window
    }

    // Lets [millis] of the clock pass, and what runs on other threads finish.
    private fun pass(window: HeadlessWindow, millis: Long) {
        clock.advance(millis)
        repeat(10) {
            window.renderFrame()
            clock.advance(1)
            Thread.sleep(3)
        }
        window.renderFrame()
    }

    // Until [done], for what another thread does on a busy machine.
    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            pass(window, 1)
        }
    }

    private fun type(ide: IdeView, window: HeadlessWindow, text: String) {
        ide.activeEditor!!.code.document.type(text)
        ide.activeEditor!!.code.refresh()
        window.renderFrame()
    }

    @Test
    fun aChangeIsWrittenOnceTheTypingPauses() {
        val (ide, window) = open()
        type(ide, window, "a")
        pass(window, 700)
        type(ide, window, "b")
        pass(window, 700)
        assertEquals(text, fs.contents[util], "each change puts it off")
        assertTrue(ide.activeEditor!!.isModified)
        pass(window, 400)
        until(window, "the save") { !ide.activeEditor!!.isModified }
        assertEquals("ab$text", fs.contents[util])
        // Undo reaches behind the save, and is saved in its turn.
        ide.activeEditor!!.code.document.undo()
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the save of the undo") { fs.contents[util] == text }
    }

    @Test
    fun aWordThatIsBeingComposedGoesOn() {
        val (ide, window) = open()
        val document = ide.activeEditor!!.code.document
        document.setComposition("Tas")
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the save") { fs.contents[util] == "Tas$text" }
        until(window, "the mark") { !ide.activeEditor!!.isModified }
        document.setComposition("Tastatur")
        document.commitComposition("Tastatur")
        assertEquals("Tastatur$text", document.rope.toString(), "still the same word")
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the save of the word") { fs.contents[util] == "Tastatur$text" }
    }

    @Test
    fun inANarrowWindowTheMessageGivesWayToTheShortFacts() {
        val (ide, window) = open(width = 620)
        fs.contents[util] = "// from another program\n$text"
        type(ide, window, "a")
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the refusal") { ide.activeEditor!!.changedOnDisk }
        // The bar is the window's last line.
        for (fact in listOf("Ln 1, Col 2 · 2 lines", "4 spaces", "UTF-8", "Keep mine", "Load from disk")) {
            val line = window.find { it.text == fact }.singleOrNull()
            assertTrue(line != null, "$fact is on one line")
            assertTrue(line.bounds.right <= 620f && line.bounds.bottom <= 700f, "$fact is inside: ${line.bounds}")
        }
    }

    @Test
    fun aFileThatChangedOnDiskIsNotWrittenOver() {
        val (ide, window) = open()
        val editor = ide.activeEditor!!
        fs.contents[util] = "// from another program\n$text"
        type(ide, window, "a")
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the refusal") { editor.changedOnDisk }
        assertEquals("// from another program\n$text", fs.contents[util])
        assertTrue(window.shows("Not saved: the file changed on disk"))
        // Closing its tab would lose one of the two.
        ide.close(0)
        assertEquals(util, ide.files.activePath)
        // The disk's text, with what was typed here gone.
        window.click("loadFromDisk")
        until(window, "the reload") { !editor.changedOnDisk && !editor.loading }
        assertEquals(fs.contents[util], editor.code.document.rope.toString())
        assertFalse(editor.isModified)
        // Once more, and this time what is here goes over it.
        fs.contents[util] = "// again\n"
        type(ide, window, "b")
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the second refusal") { editor.changedOnDisk }
        window.click("keepMine")
        until(window, "the save") { !editor.isModified }
        assertEquals(editor.code.document.rope.toString(), fs.contents[util])
        assertFalse(editor.changedOnDisk)
        assertFalse(window.shows("Keep mine"))
    }

    @Test
    fun aDeletedFileDoesNotComeBackAndADamagedOneIsLeftAlone() {
        val (ide, window) = open()
        val editor = ide.activeEditor!!
        fs.contents.remove(util)
        type(ide, window, "a")
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the refusal") { editor.error != null }
        assertFalse(util in fs.contents)
        assertTrue(editor.isModified)
        // Read with characters missing: written back, they would be lost for good.
        fs.contents[util] = "gr\uFFFDn\n"
        editor.reload()
        until(window, "the reload") { !editor.loading && editor.error == null }
        type(ide, window, "a")
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the second refusal") { editor.error != null }
        assertEquals("gr\uFFFDn\n", fs.contents[util])
        editor.save()
        until(window, "the save that was asked for") { !editor.isModified }
        assertEquals("agr\uFFFDn\n", fs.contents[util])
    }

    // What another program writes shows by itself.
    private fun write(window: HeadlessWindow, editor: EditorView, text: String) {
        fs.writeElsewhere(util, text)
        pass(window, 200)
        until(window, "the disk's text") { editor.code.document.rope.toString() == text }
    }

    @Test
    fun whatAnotherProgramWritesIsTakenOver() {
        val (ide, window) = open()
        val editor = ide.activeEditor!!
        val document = editor.code.document
        document.setCaret(text.indexOf("Int"))
        write(window, editor, "// from another program\n$text\n// and its end\n")
        assertFalse(editor.isModified)
        assertEquals("// from another program\nfun twice(x: ".length, document.primary.head, "the caret stays with its text")
        assertTrue(window.shows("Ln 2, Col 14 · 5 lines"))
        assertEquals(-1, document.lastEditOffset, "no edit of the user's")
        // Typing goes on from there, and is saved on top of it.
        type(ide, window, "Big")
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the save") { !editor.isModified }
        assertEquals("// from another program\n${text.replace("Int", "BigInt")}\n// and its end\n", fs.contents[util])
        // Undo takes back the typing first, then what the other program did.
        document.undo()
        document.undo()
        assertEquals(text, document.rope.toString())
    }

    @Test
    fun theLinesInSightStayInSight() {
        val long = (1..300).joinToString("") { "// line $it\n" }
        fs.contents[util] = long
        val (ide, window) = open()
        val editor = ide.activeEditor!!
        editor.revealOffset(long.indexOf("// line 200\n"))
        pass(window, 50)
        fun top() = window.find { it.text == "200" }.single().bounds.top
        val before = top()
        fs.writeElsewhere(util, "// new\n".repeat(50) + long)
        pass(window, 200)
        until(window, "the disk's text") { editor.code.document.rope.lineCount == 351 }
        pass(window, 50)
        assertEquals(before, window.find { it.text == "250" }.single().bounds.top, "line 200 is 250 now, in the same place")
    }

    @Test
    fun changesOnBothSidesAreAskedAbout() {
        val (ide, window) = open()
        val editor = ide.activeEditor!!
        ide.changeSettings(ide.settings.copy(autoSave = false))
        type(ide, window, "a")
        fs.writeElsewhere(util, "// from another program\n")
        pass(window, 200)
        until(window, "the question") { editor.changedOnDisk }
        assertTrue(window.shows("Keep mine") && window.shows("Load from disk"))
        assertEquals("a$text", editor.code.document.rope.toString())
        // The other program takes it back: nothing left to ask.
        fs.writeElsewhere(util, text)
        pass(window, 200)
        until(window, "the answer") { !editor.changedOnDisk }
        assertTrue(editor.isModified && editor.error == null)
        // Or it writes what is here: that is as good as saved.
        write(window, editor, "a$text")
        until(window, "the mark") { !editor.isModified }
    }

    @Test
    fun aFileThatIsGoneStaysOpenAndAWordBeingComposedIsFinishedFirst() {
        val (ide, window) = open()
        val editor = ide.activeEditor!!
        val document = editor.code.document
        fs.writeElsewhere(util, null)
        pass(window, 300)
        assertEquals(text, document.rope.toString())
        assertEquals(null, editor.error)
        // As git does when it switches branches: gone, then there again with another text.
        write(window, editor, "// main\n")
        document.setComposition("Tas")
        editor.code.refresh()
        window.renderFrame()
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the save") { !editor.isModified }
        fs.writeElsewhere(util, "// both\n")
        pass(window, 300)
        assertTrue(document.isComposing)
        document.commitComposition("Tas")
        pass(window, 300)
        until(window, "the disk's text") { document.rope.toString() == "// both\n" }
    }

    @Test
    fun aRealDiskTellsOfAFilePutInTheOldOnesPlace() {
        val folder = Files.createTempDirectory("kpui-follow").toFile()
        try {
            val file = File(folder, "Notes.md").apply { writeText("# Notes\n") }
            val ide = IdeView(NioProjectFs, folder.invariantSeparatorsPath)
            val window = HeadlessWindow(1100, 700, clock = clock) { Themed(Theme.light(), ide) }
            host = window
            ide.open(file.invariantSeparatorsPath)
            val editor = ide.activeEditor!!
            until(window, "the file") { !editor.loading }
            // As most programs save: beside it first, then over it.
            val beside = File(folder, "Notes.md.tmp").apply { writeText("# Notes\n\nMore\n") }
            Files.move(beside.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            until(window, "the new text") { editor.code.document.rope.toString() == "# Notes\n\nMore\n" }
            // And as others do, into the file itself.
            file.writeText("# Notes\n")
            until(window, "the old text") { editor.code.document.rope.toString() == "# Notes\n" }
            assertFalse(editor.isModified)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun onlyTheFoldersOfOpenFilesAreWatched() {
        fs.contents["/work/other/Notes.md"] = "# Notes\n"
        val (ide, window) = open()
        ide.open("/work/other/Notes.md")
        pass(window, 50)
        assertTrue("/work/other" in fs.watched)
        fs.writeElsewhere("/work/other/Notes.md", "# Notes\n\nMore\n")
        pass(window, 200)
        until(window, "the disk's text") { ide.activeEditor!!.code.document.rope.lineCount == 4 }
        ide.close(1)
        assertFalse("/work/other" in fs.watched)
        assertTrue("/work/kpui" in fs.watched)
    }

    @Test
    fun savingTidiesAsTheProjectWantsButNotWhereSomebodyTypes() {
        fs.contents["/work/kpui/.editorconfig"] = "root = true\n[*]\ntrim_trailing_whitespace = true\ninsert_final_newline = true\n"
        val messy = "val a = 1  \nval b = 2\nval c = 3"
        fs.contents[util] = messy
        val (ide, window) = open()
        val document = ide.activeEditor!!.code.document
        assertFalse(ide.activeEditor!!.isModified, "a file that is only read stays as it is")
        document.setCaret(document.rope.lineEnd(1))
        type(ide, window, " ")
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the save by itself") { fs.contents[util] != messy }
        assertEquals("val a = 1\nval b = 2 \nval c = 3\n", fs.contents[util], "the caret's line keeps its space")
        type(ide, window, "+ 1 ")
        window.window.keyDown("s", Modifiers(control = true))
        until(window, "the save that was asked for") { fs.contents[util]!!.contains("+ 1") }
        assertEquals("val a = 1\nval b = 2 + 1\nval c = 3\n", fs.contents[util])
        assertFalse(ide.activeEditor!!.isModified)
        // Nothing was changed by saving alone, so nothing is saved for ever.
        pass(window, 3 * AUTO_SAVE_DELAY)
        assertEquals("val a = 1\nval b = 2 + 1\nval c = 3\n", document.rope.toString())
    }

    @Test
    fun openFilesFollowAnEditorConfigThatIsSaved() {
        val config = "/work/kpui/.editorconfig"
        fs.contents[config] = "root = true\n[*.kt]\nindent_size = 2\n"
        val (ide, window) = open()
        val code = ide.activeEditor!!.code
        assertEquals("  ", code.indentation)
        assertEquals(2, code.tabSize)
        assertTrue(window.shows("2 spaces"))
        ide.open(config)
        pass(window, 100)
        val document = ide.activeEditor!!.code.document
        document.select(0, document.rope.length)
        type(ide, window, "root = true\n[*.kt]\nindent_style = tab\ntab_width = 3\n")
        window.window.keyDown("s", Modifiers(control = true))
        until(window, "the new style") { code.indentation == "\t" }
        assertEquals(3, code.tabSize)
        // Where nothing is said, the settings hold again.
        document.select(0, document.rope.length)
        type(ide, window, "root = true\n")
        window.window.keyDown("s", Modifiers(control = true))
        until(window, "the settings' width") { code.tabSize == ide.settings.tabSize }
        assertEquals(null, code.indentation, "nothing in the file tells it either")
    }

    @Test
    fun theSettingsTurnItOff() {
        val (ide, window) = open()
        assertTrue(ide.settings.autoSave, "on from the start")
        type(ide, window, "a")
        ide.changeSettings(ide.settings.copy(autoSave = false))
        pass(window, 5 * AUTO_SAVE_DELAY)
        assertEquals(text, fs.contents[util])
        // On again, what waited is written.
        ide.changeSettings(ide.settings.copy(autoSave = true))
        pass(window, AUTO_SAVE_DELAY + 50)
        until(window, "the save") { fs.contents[util] == "a$text" }
    }

    @Test
    fun theSettingsAreAsHighAsWhatIsInThem() {
        val (ide, window) = open()
        window.window.keyDown("s", Modifiers(control = true, alt = true))
        pass(window, 500)
        assertTrue(ide.settingsOpen)
        assertFalse(window.shows("not kept after the editor closes"), "the settings are kept, and no line says otherwise")
        val nodes = window.window.semantics().nodes
        val dialog = nodes.first { it.role == Role.Dialog }.bounds
        val done = nodes.first { it.role == Role.Button && it.label == "Done" }.bounds
        // The dialog's padding below its last row, and nothing more: it was 220 px of empty box.
        assertEquals(20f, dialog.bottom - done.bottom, 2f)
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("ide-changed-on-disk" to Theme.light(), "ide-changed-on-disk-dark" to Theme.dark())) {
            val (ide, window) = open(theme, scale = 2f)
            fs.contents[util] = "// from another program\n"
            type(ide, window, "a")
            pass(window, AUTO_SAVE_DELAY + 50)
            until(window, "the refusal") { ide.activeEditor!!.changedOnDisk }
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            fs.contents[util] = text
        }
        val (ide, window) = open(scale = 2f)
        window.window.keyDown("s", Modifiers(control = true, alt = true))
        pass(window, 500)
        assertTrue(ide.settingsOpen && window.shows("Save files automatically"))
        window.screenshot(File(out, "ide-settings-autosave.png"))
    }
}
