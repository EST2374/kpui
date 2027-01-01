package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.FakeServer
import dev.kpui.backend.MemorySyncStore
import dev.kpui.backend.MemoryVault
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.Note
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesSync
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.Shelf
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** What becomes of notes that cannot be written: they are kept, told of, and written once they can be. */
class NotesSavingTest {
    private val dir: File = Files.createTempDirectory("kpui-notes").toFile()
    private val disk = FullDisk(JavaFolder(dir))
    private val now = SampleDates.DEC_6_2026_NOON
    private val windows = ArrayList<HeadlessWindow>()

    @AfterTest
    fun close() {
        windows.forEach { it.dispose() }
        dir.setWritable(true)
        dir.deleteRecursively()
    }

    /** A folder on a disk that is [full] for the files whose name holds one of these words. */
    private class FullDisk(private val folder: Folder) : Folder by folder {
        @Volatile var full: Set<String> = emptySet()

        private fun isFull(path: String) = full.any { it in path }

        override fun write(path: String, bytes: ByteArray, modified: Long?) {
            if (isFull(path)) throw IOException("write failed: ENOSPC (No space left on device)")
            folder.write(path, bytes, modified)
        }

        override fun move(from: String, to: String, modified: Long?) = !isFull(from) && folder.move(from, to, modified)
        override fun delete(path: String) = !isFull(path) && folder.delete(path)
    }

    private fun names(store: FolderNoteStore, shelf: Shelf = Shelf.Notes) = runBlocking { store.load(shelf) }.map { it.name }.toSet()

    @Test
    fun aNoteThatCannotBeWrittenIsKeptAndWrittenLater() {
        val store = FolderNoteStore(disk)
        disk.full = setOf("a.md")
        store.write(Note("a.md", "One", now))
        store.write(Note("b.md", "Other", now))
        store.write(Note("a.md", "Two", now + 1))
        store.flush()
        val unsaved = assertNotNull(store.unsaved.value)
        assertEquals(setOf("a.md"), unsaved.names)
        assertTrue("not enough free space" in unsaved.reason, unsaved.reason)
        // The others are saved, and reading gives the text the disk does not have.
        assertEquals("Other", dir.resolve("b.md").readText())
        assertFalse(dir.resolve("a.md").exists())
        assertEquals(setOf(Note("a.md", "Two", now + 1), Note("b.md", "Other", now)), runBlocking { store.load(Shelf.Notes) }.toSet())
        disk.full = emptySet()
        store.retry()
        store.flush()
        assertNull(store.unsaved.value)
        assertEquals("Two", dir.resolve("a.md").readText())
    }

    @Test
    fun whatIsDoneToANoteAfterAFailedWriteWaitsBehindIt() {
        val store = FolderNoteStore(disk)
        store.write(Note("a.md", "Old", now))
        store.write(Note("b.md", "Old", now))
        store.flush()
        disk.full = setOf("a.md", "b.md")
        store.write(Note("a.md", "New", now + 1))
        store.move("a.md", Shelf.Notes, Shelf.Trash, now + 2)
        store.write(Note("b.md", "New", now + 1))
        store.delete("b.md", Shelf.Notes)
        store.flush()
        assertEquals("Old", dir.resolve("a.md").readText())
        assertEquals(emptySet(), names(store))
        assertEquals(listOf(Note("a.md", "New", now + 2)), runBlocking { store.load(Shelf.Trash) })
        disk.full = emptySet()
        store.flush()
        assertNull(store.unsaved.value)
        assertEquals("New", dir.resolve(".trash/a.md").readText())
        assertEquals(listOf(".trash"), dir.list()!!.toList())
    }

    @Test
    fun aMoveOrADeletionOfAFileThatIsGoneIsNoFailure() {
        val store = FolderNoteStore(disk)
        store.move("gone.md", Shelf.Notes, Shelf.Trash, now)
        store.delete("gone.md", Shelf.Trash)
        store.flush()
        assertNull(store.unsaved.value)
    }

    @Test
    fun aFolderThatMayNotBeWrittenIntoIsAFailureToo() {
        if (System.getProperty("os.name") != "Linux" || System.getProperty("user.name") == "root") return
        val store = FolderNoteStore(JavaFolder(dir))
        assertTrue(dir.setWritable(false))
        store.write(Note("a.md", "One", now))
        store.flush()
        assertTrue("not allowed" in assertNotNull(store.unsaved.value).reason)
        dir.setWritable(true)
        store.flush()
        assertNull(store.unsaved.value)
        assertEquals(listOf("a.md"), dir.list()!!.toList())
    }

    private fun window(store: FolderNoteStore, sync: (NotesModel) -> NotesSync? = { null }): Pair<HeadlessWindow, NotesModel> {
        val model = NotesModel(store, SettingsStore.inMemory(), SampleDates(), io = Dispatchers.Unconfined)
        val account = sync(model)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { NotesView(model, notesThemes(ThemeMode.Light), account) }
        windows += window
        model.start()
        until(window) { model.loaded }
        return window to model
    }

    // The store has a thread of its own, whose answers the window's clock does not wait for.
    private fun until(window: HeadlessWindow, true_: () -> Boolean) {
        repeat(400) {
            window.advance(0)
            if (true_()) return
            Thread.sleep(5)
        }
        throw AssertionError("It did not come to pass")
    }

    @Test
    fun theAppSaysWhatIsNotSavedUntilItIs() {
        val store = FolderNoteStore(disk)
        val (window, model) = window(store)
        disk.full = setOf(".md")
        model.create("Shopping", "Milk")
        until(window) { model.unsaved != null }
        window.advance(1_000)
        assertTrue(window.shows("Shopping is not saved"))
        assertTrue(window.shows("not enough free space"))
        // Over the list too, and a try that fails again is seen.
        model.close()
        window.advance(1_000)
        assertTrue(window.shows("Shopping is not saved"))
        window.clickText("Try again")
        window.advance(100)
        assertTrue(window.shows("Saving…"))
        window.advance(1_000)
        assertTrue(window.shows("Shopping is not saved"))
        // Once there is room it is saved without being asked.
        disk.full = emptySet()
        window.advance(NotesModel.RETRY_MILLIS)
        until(window) { model.unsaved == null }
        window.advance(1_000)
        assertFalse(window.shows("is not saved"))
        assertEquals("# Shopping\n\nMilk", dir.listFiles()!!.single().readText())
    }

    @Test
    fun aNoteThatNeverReachedTheDiskIsNotDeletedOnTheServer() {
        val server = FakeServer()
        server.addUser("anna", "secret-password")
        val state = MemorySyncStore()
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo("Phone", "linux"), MemoryVault()) { server.transport("Phone") }
        // A disk for each process: the first one goes on trying to save, also when it is over here, and
        // what it wrote once there was room would be a file that the real one never made.
        fun start(disk: FullDisk): Triple<HeadlessWindow, NotesModel, NotesSync> {
            lateinit var sync: NotesSync
            val (window, model) = window(FolderNoteStore(disk)) { NotesSync(it, backend, state, listen = false).also { s -> sync = s } }
            return Triple(window, model, sync)
        }
        val (first, model, sync) = start(disk)
        runBlocking { assertTrue(backend.signIn("localhost:8080", "anna", "secret-password"), backend.signInError) }
        runBlocking { sync.sync.syncNow() }
        first.advance(0)
        disk.full = setOf(".md")
        model.create("Shopping", "Milk")
        until(first) { model.unsaved != null }
        runBlocking { sync.sync.syncNow() }
        // The process ends here; what was only in it is gone. The next one starts from the disk.
        sync.release()
        assertEquals(emptyList(), dir.listFiles().orEmpty().filter { it.isFile })
        val (second, again, sync2) = start(FullDisk(JavaFolder(dir)))
        runBlocking { sync2.sync.syncNow() }
        until(second) { again.notes.isNotEmpty() }
        assertEquals(listOf("# Shopping\n\nMilk"), again.notes.map { it.text })
    }
}
