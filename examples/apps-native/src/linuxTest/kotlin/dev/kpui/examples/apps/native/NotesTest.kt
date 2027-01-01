package dev.kpui.examples.apps.native

import dev.kpui.SettingsStore
import dev.kpui.ThemeMode
import dev.kpui.examples.apps.ClockDates
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.Note
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.Shelf
import dev.kpui.examples.apps.notes.UnreadNotesException
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.examples.platform.readText
import dev.kpui.kpuiTest
import dev.kpui.native.HeadlessWindow
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import platform.posix.chmod
import platform.posix.geteuid
import platform.posix.mkdir

/** The notes app as a program for Linux has it: its views drawn without Skia, its notes on the disk without Java. */
class NotesTest {
    private val place = "/tmp/kpui-notes-${Random.nextLong().toULong()}"
    private val folder = PosixFolder(place)

    @AfterTest
    fun clean() {
        chmod(place, 0x1EDu)
        for (dir in listOf(".trash", "")) {
            for (file in folder.list(dir).orEmpty()) folder.delete(if (dir.isEmpty()) file.name else "$dir/${file.name}")
            folder.delete(dir)
        }
    }

    @Test
    fun theSamplesAreDrawn() = kpuiTest {
        for ((name, mode) in listOf("notes" to ThemeMode.Light, "notes-dark" to ThemeMode.Dark)) {
            val model = NotesModel()
            val host = HeadlessWindow(420, 780, scale = 2f) { NotesView(model, notesThemes(mode)) }
            model.start()
            host.settle()
            assertTrue(host.shows("Weekend in Salzburg"))
            picture(host, name)
            host.clickText("Weekend in Salzburg")
            host.settle()
            assertTrue(host.shows("Rain jacket"))
            picture(host, "$name-open")
            model.release()
            host.dispose()
        }
    }

    @Test
    fun aNoteIsWrittenIntoItsFile() = kpuiTest {
        folder.write("door.md", "# Door code\n\nGarden gate 4711".encodeToByteArray())
        val store = FolderNoteStore(folder)
        val model = NotesModel(store, SettingsStore.inMemory(emptyMap()), ClockDates())
        val host = HeadlessWindow(420, 780) { NotesView(model, notesThemes(ThemeMode.Light)) }
        model.start()
        host.settle()
        host.clickText("Door code")
        host.settle()
        model.close()

        model.create("Bread", "Flour")
        host.settle()
        assertTrue(host.shows("Flour"))
        model.close()
        store.flush()
        val bread = folder.list().orEmpty().single { it.name.endsWith(".md") && it.name != "door.md" }
        assertEquals("# Bread\n\nFlour", folder.readText(bread.name))

        model.moveToTrash("door.md")
        store.flush()
        assertFalse(folder.exists("door.md"))
        assertEquals("# Door code\n\nGarden gate 4711", folder.readText(".trash/door.md"))
        model.release()
        store.flush()
        host.dispose()
    }

    @Test
    fun aNoteTheDiskRefusesIsToldOfAndWrittenLater() = kpuiTest {
        if (geteuid() == 0u) return@kpuiTest // root may write anywhere
        folder.write("door.md", "Door".encodeToByteArray())
        chmod(place, 0x16Du) // r-xr-xr-x
        val store = FolderNoteStore(folder)
        store.write(Note("bread.md", "Flour", 1_000))
        store.flush()
        assertTrue("not allowed" in store.unsaved.value?.reason.orEmpty(), "${store.unsaved.value}")
        assertFalse(folder.exists("bread.md"))
        chmod(place, 0x1EDu) // rwxr-xr-x
        store.flush()
        assertEquals(null, store.unsaved.value)
        assertEquals("Flour", folder.readText("bread.md"))
    }

    @Test
    fun aFolderThatMayNotBeEnteredCannotBeRead() = runBlocking {
        if (geteuid() == 0u) return@runBlocking // root may read anything
        folder.write("door.md", "Door".encodeToByteArray())
        val store = FolderNoteStore(folder)
        // Its files are still named, and nothing can be said of them.
        chmod(place, 0x1A4u) // rw-r--r--
        assertFailsWith<UnreadNotesException> { store.load(Shelf.Notes) }
        chmod(place, 0x1EDu) // rwxr-xr-x
        assertEquals(listOf("Door"), store.load(Shelf.Notes).map { it.text })
    }

    @Test
    fun argumentsAreFoundByTheirName() {
        assertEquals("/home/me/my=notes", argument(arrayOf("--other", "--folder=/home/me/my=notes"), "folder"))
        assertEquals(null, argument(arrayOf("--folder="), "folder"))
    }

    // For looking at, in examples/apps-native/build/apps/.
    private fun picture(host: HeadlessWindow, name: String) {
        mkdir("build/apps", 0x1FFu)
        assertTrue(host.screenshot("build/apps/$name.png"))
    }
}
