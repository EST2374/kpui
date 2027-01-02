package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.FakeServer
import dev.kpui.backend.MemorySyncStore
import dev.kpui.backend.MemoryVault
import dev.kpui.backend.SyncStatus
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.Note
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesSync
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.Shelf
import dev.kpui.examples.apps.notes.UnreadNotesException
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** What becomes of notes that cannot be written or read: they are kept, told of, and written or read once they can be. */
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

    /** A folder on a disk that is [full] for the files whose name holds one of these words, and does not give out the [unreadable] files and folders. */
    private class FullDisk(private val folder: Folder) : Folder by folder {
        @Volatile var full: Set<String> = emptySet()
        @Volatile var unreadable: Set<String> = emptySet()

        /** Called before a file is read. */
        @Volatile var beforeReading: () -> Unit = {}

        override fun list(path: String) = if (path in unreadable) null else folder.list(path)

        override fun read(path: String): ByteArray {
            beforeReading()
            if (path in unreadable) throw IOException("read failed: EIO (Input/output error)")
            return folder.read(path)
        }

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

    private fun unread(store: FolderNoteStore, shelf: Shelf = Shelf.Notes) =
        assertFailsWith<UnreadNotesException> { runBlocking { store.load(shelf) } }

    @Test
    fun aNoteThatCannotBeReadIsNotOneThatIsNotThere() {
        val store = FolderNoteStore(disk)
        assertEquals(emptySet(), names(store), "no folder yet is no failure")
        store.write(Note("a.md", "One", now))
        store.write(Note("b.md", "Other", now))
        store.write(Note("c.md", "Old", now), Shelf.Trash)
        store.flush()
        disk.unreadable = setOf("a.md")
        unread(store).let { assertEquals(setOf("a.md") to listOf("b.md"), it.names to it.read.map { note -> note.name }) }
        assertEquals(setOf("c.md"), names(store, Shelf.Trash))
        // A folder that is there and cannot be listed: nobody knows what is in it.
        disk.unreadable = setOf("", ".trash")
        for (shelf in Shelf.entries) unread(store, shelf).let { assertEquals(emptySet<String>() to emptyList(), it.names to it.read) }
        disk.unreadable = emptySet()
        assertEquals(setOf("a.md", "b.md"), names(store))
    }

    @Test
    fun aChangeThatWaitsMakesUpForAFileThatCannotBeRead() {
        val store = FolderNoteStore(disk)
        store.write(Note("a.md", "Old", now))
        store.write(Note("b.md", "Other", now))
        store.flush()
        disk.unreadable = setOf("a.md")
        disk.full = setOf("a.md")
        store.write(Note("a.md", "New", now + 1))
        assertEquals(setOf("New", "Other"), runBlocking { store.load(Shelf.Notes) }.map { it.text }.toSet())
    }

    @Test
    fun aFolderThatMayNotBeEnteredCannotBeRead() {
        if (System.getProperty("os.name") != "Linux" || System.getProperty("user.name") == "root") return
        val store = FolderNoteStore(JavaFolder(dir))
        store.write(Note("a.md", "One", now))
        store.flush()
        // Its files are still named, and nothing can be said of them.
        assertTrue(dir.setExecutable(false))
        try {
            assertEquals(emptySet(), unread(store).names)
        } finally {
            dir.setExecutable(true)
        }
        assertEquals(setOf("a.md"), names(store))
    }

    @Test
    fun theAppSaysWhatCouldNotBeReadUntilItIs() {
        dir.resolve("a.md").writeText("# Shopping")
        dir.resolve("b.md").writeText("# Door code")
        disk.unreadable = setOf("a.md")
        val (window, model) = window(FolderNoteStore(disk))
        window.advance(1_000)
        assertTrue(window.shows("Door code"))
        assertTrue(window.shows("A note could not be read"))
        assertTrue(window.shows("It is not deleted. The storage does not answer."))
        File("build/notes/unread.png").apply { parentFile.mkdirs() }.writeBytes(window.renderPng())
        window.clickText("Try again")
        window.advance(100)
        assertTrue(window.shows("Reading…"))
        window.advance(1_000)
        assertTrue(window.shows("A note could not be read"))
        // Once it can be read it is there without being asked for.
        disk.unreadable = emptySet()
        window.advance(NotesModel.RETRY_MILLIS)
        until(window) { model.unread == null }
        window.advance(1_000)
        assertTrue(window.shows("Shopping"))
        assertFalse(window.shows("could not be read"))
        // What was read once stays when it cannot be read again.
        disk.unreadable = setOf("")
        model.start()
        until(window) { model.unread != null }
        assertEquals(setOf("a.md", "b.md"), model.notes.map { it.name }.toSet())
    }

    @Test
    fun aFolderThatCannotBeReadIsNoEmptyOne() {
        dir.resolve("a.md").writeText("# Shopping")
        disk.unreadable = setOf("")
        val (window, _) = window(FolderNoteStore(disk))
        window.advance(1_000)
        assertFalse(window.shows("No notes yet"))
        assertTrue(window.shows("Your notes could not be read."))
        assertTrue(window.shows("They are not deleted."))
        File("build/notes/unread-folder.png").apply { parentFile.mkdirs() }.writeBytes(window.renderPng())
    }

    @Test
    fun aNoteWrittenWhileTheNotesAreReadStays() {
        dir.resolve("a.md").writeText("# Shopping")
        val reading = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        disk.beforeReading = {
            reading.countDown()
            goOn.await(10, TimeUnit.SECONDS)
        }
        val model = NotesModel(FolderNoteStore(disk), SettingsStore.inMemory(), SampleDates(), io = Dispatchers.Unconfined)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { NotesView(model, notesThemes(ThemeMode.Light)) }
        windows += window
        model.start()
        window.advance(0)
        assertTrue(reading.await(10, TimeUnit.SECONDS))
        model.create("Milk", "Two")
        goOn.countDown()
        until(window) { model.loaded }
        assertEquals(setOf("# Shopping", "# Milk\n\nTwo"), model.notes.map { it.text }.toSet())
    }

    @Test
    fun notesThatCannotBeReadAreNotDeletedOnTheServer() {
        val server = FakeServer()
        val anna = server.addUser("anna", "secret-password")
        val state = MemorySyncStore()
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo("Phone", "linux"), MemoryVault()) { server.transport("Phone") }
        lateinit var store: FolderNoteStore
        fun start(): Triple<HeadlessWindow, NotesModel, NotesSync> {
            lateinit var sync: NotesSync
            store = FolderNoteStore(disk)
            val (window, model) = window(store) { NotesSync(it, backend, state, listen = false).also { s -> sync = s } }
            return Triple(window, model, sync)
        }
        // The sync's state is written behind the notes, on the store's thread. Read before that, the next process
        // would send the notes anew, and what the server then answers brings back the file that is deleted below.
        fun end(sync: NotesSync) {
            store.flush()
            sync.release()
        }
        fun titles() = server.items(anna, "notes").values.map { it["title"] }.toSet()
        dir.resolve("a.md").writeText("# Shopping")
        dir.resolve("b.md").writeText("# Door code")
        val (_, _, sync) = start()
        runBlocking { assertTrue(backend.signIn("localhost:8080", "anna", "secret-password"), backend.signInError) }
        runBlocking { sync.sync.syncNow() }
        assertEquals(setOf<Any?>("Shopping", "Door code"), titles())
        end(sync)
        // One note, then the whole folder, at the start of the next process.
        for (unreadable in listOf("a.md", "")) {
            disk.unreadable = setOf(unreadable)
            val (_, _, next) = start()
            runBlocking { next.sync.syncNow() }
            assertEquals(setOf<Any?>("Shopping", "Door code"), titles(), "without $unreadable")
            assertTrue("could not be read" in (next.sync.status as SyncStatus.Failed).message)
            end(next)
        }
        // It goes on once they can be read, and a deletion is one again.
        disk.unreadable = setOf("a.md")
        val (window, model, last) = start()
        disk.unreadable = emptySet()
        window.advance(NotesModel.RETRY_MILLIS)
        until(window) { model.unread == null }
        dir.resolve("b.md").delete()
        model.start()
        until(window) { model.notes.size == 1 }
        runBlocking { last.sync.syncNow() }
        assertEquals(setOf<Any?>("Shopping"), titles())
    }
}
