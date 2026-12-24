package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemorySyncStore
import dev.kpui.backend.MemoryVault
import dev.kpui.backend.Sync
import dev.kpui.backend.SyncStatus
import dev.kpui.backend.UrlTransport
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesSync
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.Shelf
import dev.kpui.examples.apps.notes.notesThemes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The notes app against a real kpui-backend, as [dev.kpui.backend.BackendIntegrationTest] in the
 * client: only when `KPUI_BACKEND_URL`, `KPUI_BACKEND_USER` and `KPUI_BACKEND_PASSWORD` are set.
 * Two notes apps write, trash and pin, and end with the same notes; the server checks every
 * payload against the contract's `NotePayload`. The notes are deleted again at the end.
 */
class NotesSyncIntegrationTest {
    private val url = System.getenv("KPUI_BACKEND_URL")
    private val user = System.getenv("KPUI_BACKEND_USER")
    private val password = System.getenv("KPUI_BACKEND_PASSWORD")

    @Test
    fun twoNotesAppsAgreeThroughARealServer() {
        if (url.isNullOrBlank() || user.isNullOrBlank() || password.isNullOrBlank()) {
            println("NotesSyncIntegrationTest skipped: KPUI_BACKEND_URL, _USER and _PASSWORD are not set")
            return
        }
        val clock = VirtualClock()
        val run = Sync.uuid7().takeLast(8)
        class App(name: String) {
            val store = MemoryNoteStore()
            val model = NotesModel(store, SettingsStore.inMemory(), SampleDates(), io = Dispatchers.Unconfined)
            val backend = Backend(SettingsStore.inMemory(), DeviceInfo("$name $run", "linux"), MemoryVault()) { UrlTransport(it, System.getenv("KPUI_BACKEND_CERTIFICATE")) }
            val sync = NotesSync(model, backend, MemorySyncStore(), listen = false)
            val window = HeadlessWindow(390, 800, clock = clock) { NotesView(model, notesThemes(ThemeMode.Light), sync) }

            init {
                model.start(); window.advance(0)
                runBlocking { assertTrue(backend.signIn(url, user, password), backend.signInError) }
            }

            fun syncNow() {
                // A round the app launched waits on the network and then on the virtual clock:
                // the clock is moved until it is done, then a round runs here.
                val end = System.currentTimeMillis() + 20_000
                while (sync.sync.status == SyncStatus.Syncing && System.currentTimeMillis() < end) {
                    window.advance(0)
                    Thread.sleep(10)
                }
                runBlocking { sync.sync.syncNow() }
                window.advance(0)
                assertTrue(sync.sync.status is SyncStatus.Synced, "${sync.sync.status}")
            }

            fun mine(shelf: Shelf = Shelf.Notes) = store.on(shelf).values.map { it.text }.filter { run in it }.toSet()
        }
        val phone = App("Phone")
        val desktop = App("Desktop")
        try {
            phone.syncNow(); desktop.syncNow()
            phone.model.create("Trip $run", "Train at 8:12"); phone.model.close()
            phone.model.create("Old $run", "Batteries"); phone.model.close()
            phone.syncNow(); desktop.syncNow()
            assertEquals(setOf("# Trip $run\n\nTrain at 8:12", "# Old $run\n\nBatteries"), desktop.mine())
            phone.model.togglePin(phone.model.notes.first { "Trip" in it.text }.name)
            phone.model.moveToTrash(phone.model.notes.first { "Old" in it.text }.name)
            phone.syncNow(); desktop.syncNow()
            assertEquals(setOf("# Trip $run\n\nTrain at 8:12"), desktop.mine())
            assertEquals(setOf("# Old $run\n\nBatteries"), desktop.mine(Shelf.Trash))
            assertTrue(desktop.model.pinnedNotes.any { run in it.text })
        } finally {
            for (note in desktop.model.notes.filter { run in it.text }) desktop.model.moveToTrash(note.name)
            desktop.window.advance(0)
            // Only this run's notes: the account may have others in its trash.
            for (note in desktop.model.trash.filter { run in it.text }) desktop.model.deleteForever(note)
            desktop.syncNow()
            runBlocking { phone.backend.signOut(); desktop.backend.signOut() }
            phone.window.dispose(); desktop.window.dispose()
        }
    }
}
