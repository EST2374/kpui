package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.LocalHistory
import dev.kpui.editor.model.MemoryHistory
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.RecordedFs
import dev.kpui.editor.model.SearchQuery
import dev.kpui.editor.model.StateEnd
import dev.kpui.editor.model.TestDisk
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** What writes files without anybody pressing Save forces nothing: leaving the app, closing a tab, replacing in files. */
class UnaskedSavesTest {
    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val clock = VirtualClock()
    private var time = 1_800_000_000_000L
    private val history = LocalHistory(MemoryHistory { time }) { time }
    private var host: HeadlessWindow? = null
    private lateinit var folder: File

    // "größer" as an old Windows editor saved it: its ö and ß are no UTF-8.
    private val old = "val size = \"größer\"\n".toByteArray(Charsets.ISO_8859_1)
    private val oldFile get() = File(folder, "Old.kt")

    @BeforeTest
    fun makeFolder() {
        folder = Files.createTempDirectory("kpui-unasked").toRealPath().toFile()
        oldFile.writeBytes(old)
        File(folder, "New.kt").writeText("val size = \"kleiner, für später\"\n")
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        folder.deleteRecursively()
    }

    // Files do not save themselves here, so that what is written was written by what is tested.
    private fun open(fs: ProjectFs, root: String, path: String?, phone: Boolean = false, scale: Float = 1f, theme: Theme = Theme.light()): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(RecordedFs(fs, history), root)
        ide.changeSettings(ide.settings.copy(autoSave = false))
        val window = HeadlessWindow(if (phone) 412 else 1000, if (phone) 892 else 640, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        pass(window)
        if (path != null) {
            ide.open(path)
            until(window, "the file") { ide.activeEditor?.loading == false }
        }
        return ide to window
    }

    private fun pass(window: HeadlessWindow) {
        repeat(4) {
            Thread.sleep(3)
            clock.advance(20)
            window.renderFrame()
        }
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            pass(window)
        }
        pass(window)
    }

    private fun type(ide: IdeView, window: HeadlessWindow, text: String) {
        ide.activeEditor!!.code.document.type(text)
        ide.activeEditor!!.code.refresh()
        window.renderFrame()
    }

    private fun kept(path: String) = runBlocking { history.of(path) }

    @Test
    fun leavingTheAppLeavesAFileThatIsNotUtf8AsItIs() {
        val (ide, window) = open(NioProjectFs, folder.invariantSeparatorsPath, oldFile.invariantSeparatorsPath)
        type(ide, window, "// ")
        ide.saveBeforeLeaving()
        until(window, "the refusal") { ide.activeEditor!!.error != null }
        assertContentEquals(old, oldFile.readBytes())
        assertTrue(ide.activeEditor!!.isModified)
        // Pressing Save is another matter: the message says what it does.
        ide.saveAll()
        until(window, "the save that was asked for") { !ide.activeEditor!!.isModified }
        assertEquals("// val size = \"gr\uFFFD\uFFFDer\"\n", oldFile.readText())
    }

    @Test
    fun leavingTheAppDoesNotOverwriteWhatAnotherProgramWrote() {
        val path = "/shop/Cart.kt"
        val disk = TestDisk(path to "class Cart\n")
        val (ide, window) = open(disk, "/shop", path)
        // As a phone's folder, which tells nobody.
        disk.contents[path] = "class Cart // synced\n"
        type(ide, window, "open ")
        ide.saveBeforeLeaving()
        until(window, "the refusal") { ide.activeEditor!!.changedOnDisk && kept(path).size == 1 }
        assertEquals("class Cart // synced\n", disk.contents[path])
        // The system may end the app now. What was typed is in the file's history.
        assertEquals("open class Cart\n", kept(path).text(0))
        assertEquals(StateEnd.Replaced, kept(path).end(0))
        // Leaving once more keeps nothing twice.
        ide.saveBeforeLeaving()
        repeat(5) { pass(window) }
        assertEquals(1, kept(path).size)
        assertEquals("class Cart // synced\n", disk.contents[path])
    }

    @Test
    fun leavingTheAppSavesWhatCanBeSaved() {
        val path = "/shop/Cart.kt"
        val disk = TestDisk(path to "class Cart\n")
        val (ide, window) = open(disk, "/shop", path)
        type(ide, window, "open ")
        ide.saveBeforeLeaving()
        until(window, "the save") { !ide.activeEditor!!.isModified }
        assertEquals("open class Cart\n", disk.contents[path])
    }

    @Test
    fun closingATabLeavesAFileThatIsNotUtf8AsItIs() {
        val (ide, window) = open(NioProjectFs, folder.invariantSeparatorsPath, oldFile.invariantSeparatorsPath)
        val editor = ide.activeEditor!!
        type(ide, window, "// ")
        ide.close(0)
        until(window, "the refusal") { editor.error != null }
        assertEquals(oldFile.invariantSeparatorsPath, ide.files.activePath, "the tab stays with what was typed")
        assertContentEquals(old, oldFile.readBytes())
        // With the change taken back there is nothing to lose.
        editor.code.document.undo()
        editor.code.refresh()
        ide.close(0)
        pass(window)
        assertNull(ide.files.activePath)
        assertContentEquals(old, oldFile.readBytes())
    }

    @Test
    fun aTabWhoseFileCannotBeWrittenStaysOpen() {
        val path = "/shop/Cart.kt"
        val other = "/shop/Item.kt"
        val disk = TestDisk(path to "class Cart\n", other to "class Item\n")
        val (ide, window) = open(disk, "/shop", path)
        val editor = ide.activeEditor!!
        type(ide, window, "open ")
        ide.open(other)
        until(window, "the other file") { ide.activeEditor?.loading == false }
        disk.failWrites = true
        ide.close(0)
        until(window, "the failure") { editor.error != null }
        assertEquals(listOf(path, other), ide.files.paths)
        assertEquals(path, ide.files.activePath, "it comes to the front")
        assertTrue(window.shows("Not saved: Cannot write $path: the disk is full"))
        assertEquals("open class Cart\n", editor.code.document.rope.toString())
        // With room again it is written, and only then closed.
        disk.failWrites = false
        ide.close(0)
        until(window, "the closed tab") { ide.files.paths == listOf(other) }
        assertEquals("open class Cart\n", disk.contents[path])
    }

    @Test
    fun aTextThatWasOnlyShownCanBeClosed() {
        val (ide, window) = open(TestDisk("/shop/Cart.kt" to ""), "/shop", null)
        ide.show("/shop/Sample.kt", "class Sample\n")
        type(ide, window, "open ")
        ide.close(0)
        assertNull(ide.files.activePath)
    }

    @Test
    fun replaceInFilesSparesFilesThatAreNotUtf8AndNamesThem() {
        val (ide, window) = open(NioProjectFs, folder.invariantSeparatorsPath, null)
        ide.openReplaceInFiles()
        ide.findInFiles(SearchQuery("size"))
        until(window, "the matches") { !ide.finding && ide.findResult?.count == 2 }
        ide.replaceWith = "width"
        ide.replaceAllInFiles()
        until(window, "the new name") { !ide.finding && window.shows("Replaced 1 match in 1 file. Not UTF-8 and left as it is: Old.kt") }
        assertContentEquals(old, oldFile.readBytes())
        assertEquals("val width = \"kleiner, für später\"\n", File(folder, "New.kt").readText())
    }

    @Test
    fun theImportsOfAFileThatIsNotUtf8StayWhenACodeFileMoves() {
        val source = "package shop\n\nimport shop.model.Item\n\n// größer\nclass Cart(val item: Item)\n".toByteArray(Charsets.ISO_8859_1)
        val cart = File(folder, "src/shop/Cart.kt").apply { parentFile.mkdirs(); writeBytes(source) }
        val item = File(folder, "src/shop/model/Item.kt").apply { parentFile.mkdirs(); writeText("package shop.model\n\nclass Item\n") }
        File(folder, "src/shop/goods").mkdirs()
        val (ide, window) = open(NioProjectFs, folder.invariantSeparatorsPath, item.invariantSeparatorsPath)
        ide.select(item.invariantSeparatorsPath)
        ide.openMoveFile()
        until(window, "the folders") { ide.mover!!.folders().any { it.file.relative == "src/shop/goods" } }
        window.click(File(folder, "src/shop/goods").invariantSeparatorsPath)
        until(window, "the message") { window.shows("Could not change every import. Cart.kt: it is not UTF-8") }
        assertContentEquals(source, cart.readBytes())
    }

    /** A phone has no status bar: what was not saved, and the answers, are under its bar. */
    @Test
    fun aPhoneSaysWhyAFileIsNotSaved() {
        val out = File("build/editor").apply { mkdirs() }
        val path = "/shop/Cart.kt"
        for ((name, theme) in listOf("not-saved-phone" to Theme.light(), "not-saved-phone-dark" to Theme.dark())) {
            val disk = TestDisk(path to "class Cart\n")
            val (ide, window) = open(disk, "/shop", path, phone = true, scale = 2f, theme = theme)
            val editor = ide.activeEditor!!
            type(ide, window, "open ")
            assertFalse(window.shows("Not saved"))
            disk.failWrites = true
            window.click("switch")
            until(window, "the open files") { ide.switcherOpen }
            window.click("close:$path")
            until(window, "the failure") { editor.error != null }
            assertFalse(ide.switcherOpen, "the list would hide what is said")
            repeat(10) { pass(window) }
            assertTrue(window.shows("Not saved: Cannot write $path: the disk is full"))
            window.screenshot(File(out, "$name.png"))
            disk.failWrites = false
            window.click("saveAnyway")
            until(window, "the save") { !editor.isModified }
            assertFalse(window.shows("Not saved"))
            assertEquals("open class Cart\n", disk.contents[path])

            disk.contents[path] = "class Cart // synced\n"
            type(ide, window, "/* mine */ ")
            ide.saveBeforeLeaving()
            until(window, "the question") { editor.changedOnDisk }
            assertTrue(window.shows("Keep mine"))
            window.screenshot(File(out, "$name-changed.png"))
            window.click("loadFromDisk")
            until(window, "the disk's text") { !editor.loading && !editor.changedOnDisk }
            assertEquals("class Cart // synced\n", editor.code.document.rope.toString())
            window.dispose()
            host = null
        }
    }
}
