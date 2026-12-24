package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.backend.Account
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.FakeServer
import dev.kpui.backend.MemorySyncStore
import dev.kpui.backend.MemoryVault
import dev.kpui.backend.SyncStatus
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.Note
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesScreen
import dev.kpui.examples.apps.notes.NotesSync
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.SampleNotes
import dev.kpui.examples.apps.notes.Shelf
import dev.kpui.examples.apps.notes.notesThemes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** B4 of kpui-backend's roadmap: the notes in step between a phone and a desktop. */
class NotesSyncTest {
    private val clock = VirtualClock()
    private val server = FakeServer()
    private val windows = ArrayList<HeadlessWindow>()
    private lateinit var account: Account

    @AfterTest
    fun close() {
        windows.forEach { it.dispose() }
    }

    private inner class Device(val name: String, notes: List<Note> = emptyList(), trash: List<Note> = emptyList()) {
        val store = MemoryNoteStore(notes, trash)
        val model = NotesModel(store, SettingsStore.inMemory(), SampleDates(), io = Dispatchers.Unconfined)
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo(name, "linux"), MemoryVault()) { server.transport(name) }
        val sync = NotesSync(model, backend, MemorySyncStore(), listen = false)
        val window = HeadlessWindow(390, 800, clock = clock) { NotesView(model, notesThemes(ThemeMode.Light), sync) }.also { windows += it }

        init {
            model.start()
            window.advance(0)
        }

        fun signIn() = runBlocking { assertTrue(backend.signIn("localhost:8080", "anna", "secret-password"), backend.signInError) }

        fun syncNow() {
            runBlocking { sync.sync.syncNow() }
            window.advance(0)
        }

        fun texts(shelf: Shelf = Shelf.Notes): Set<String> = store.on(shelf).values.map { it.text }.toSet()

        // Writes a new note: a line through the editor, as the user does; more lines as if shared.
        fun write(text: String) {
            if ('\n' in text) {
                model.create(body = text)
            } else {
                window.click("new-note")
                window.advance(Nav.SLIDE_MILLIS.toLong())
                window.window.textInput(text)
                window.advance(NotesModel.SAVE_DELAY_MILLIS)
            }
            window.advance(0)
            model.close()
            window.advance(Nav.SLIDE_MILLIS.toLong())
        }

        // Opens the note holding [text] and adds [more] at its end.
        fun append(text: String, more: String) {
            val note = model.notes.first { text in it.text }
            model.open(note)
            window.advance(Nav.SLIDE_MILLIS.toLong())
            val draft = model.draft!!
            val last = draft.blocks.last()
            draft.edit(last.id, last.text + more)
            model.close()
            window.advance(Nav.SLIDE_MILLIS.toLong())
        }
    }

    private fun accountOnServer() {
        account = server.addUser("anna", "secret-password")
    }

    @Test
    fun aNoteWrittenOfflineOnThePhoneAppearsOnTheDesktopAfterReconnecting() {
        accountOnServer()
        val phone = Device("Phone")
        val desktop = Device("Desktop")
        phone.signIn(); desktop.signIn()
        phone.syncNow(); desktop.syncNow()
        server.offline += "Phone"
        phone.write("Buy stamps")
        phone.window.advance(5_000)
        assertTrue(phone.sync.sync.status is SyncStatus.Offline)
        server.offline -= "Phone"
        phone.syncNow()
        desktop.syncNow()
        assertEquals(setOf("Buy stamps"), desktop.texts())
        assertTrue(desktop.window.shows("Buy stamps"))
    }

    @Test
    fun aChangeIsPushedAMomentAfterTheTypingStops() {
        accountOnServer()
        val phone = Device("Phone")
        phone.signIn()
        phone.window.advance(0)
        phone.write("Call the plumber")
        assertTrue(server.items(account, "notes").isEmpty())
        phone.window.advance(2_000)
        assertEquals("Call the plumber", server.items(account, "notes").values.single()["body"])
    }

    @Test
    fun theSameNoteEditedOnBothEndsOfflineLosesNothing() {
        accountOnServer()
        val phone = Device("Phone")
        val desktop = Device("Desktop")
        phone.signIn(); desktop.signIn()
        phone.write("# Shopping\n\n- milk\n- bread\n- eggs")
        phone.syncNow(); desktop.syncNow()
        server.offline += "Phone"; server.offline += "Desktop"
        // Different lines: they merge.
        phone.append("Shopping", "\n- coffee")
        val note = desktop.model.notes.single()
        desktop.store.write(note.copy(text = note.text.replace("- milk", "- oat milk")))
        desktop.model.start(); desktop.window.advance(0)
        server.offline.clear()
        phone.syncNow(); desktop.syncNow(); phone.syncNow()
        val merged = "# Shopping\n\n- oat milk\n- bread\n- eggs\n- coffee"
        assertEquals(setOf(merged), phone.texts())
        assertEquals(setOf(merged), desktop.texts())
        // The same line two ways: the server's stays, the other becomes a copy.
        server.offline += "Phone"; server.offline += "Desktop"
        phone.append("Shopping", "\n- tea")
        desktop.append("Shopping", "\n- cocoa")
        server.offline.clear()
        phone.syncNow(); desktop.syncNow(); phone.syncNow()
        val both = setOf("$merged\n- tea", "# Shopping (conflict)\n\n${merged.removePrefix("# Shopping\n\n")}\n- cocoa")
        assertEquals(both, phone.texts())
        assertEquals(both, desktop.texts())
        assertEquals(2, server.items(account, "notes").size)
    }

    @Test
    fun theTrashAndThePinsSyncAndEmptyingTheTrashDeletes() {
        accountOnServer()
        val phone = Device("Phone")
        val desktop = Device("Desktop")
        phone.signIn(); desktop.signIn()
        phone.write("Door code 4711")
        phone.write("Old list")
        phone.syncNow(); desktop.syncNow()
        val code = phone.model.notes.first { "4711" in it.text }.name
        phone.model.togglePin(code)
        phone.model.moveToTrash(phone.model.notes.first { "Old" in it.text }.name)
        phone.syncNow(); desktop.syncNow()
        assertEquals(setOf("Door code 4711"), desktop.texts())
        assertEquals(setOf("Old list"), desktop.texts(Shelf.Trash))
        assertEquals(listOf("Door code 4711"), desktop.model.pinnedNotes.map { it.text })
        desktop.model.emptyTrash()
        desktop.syncNow(); phone.syncNow()
        assertTrue(phone.texts(Shelf.Trash).isEmpty())
        assertEquals(1, server.items(account, "notes").size)
    }

    @Test
    fun aNoteOpenOnTheDesktopShowsWhatThePhoneChanged() {
        accountOnServer()
        val phone = Device("Phone")
        val desktop = Device("Desktop")
        phone.signIn(); desktop.signIn()
        phone.write("# Trip\n\nTrain at 8:12")
        phone.syncNow(); desktop.syncNow()
        desktop.model.open(desktop.model.notes.single())
        desktop.window.advance(Nav.SLIDE_MILLIS.toLong())
        phone.append("Trip", ", platform 4")
        phone.syncNow(); desktop.syncNow()
        assertEquals("Train at 8:12, platform 4", desktop.model.draft!!.body())
        assertTrue(desktop.window.shows("Train at 8:12, platform 4"))
    }

    @Test
    fun aFirstSyncDoesNotDoubleNotesBothDevicesAlreadyHave() {
        accountOnServer()
        val phone = Device("Phone", SampleNotes.notes, SampleNotes.trash)
        val desktop = Device("Desktop", SampleNotes.notes, SampleNotes.trash)
        phone.signIn(); phone.syncNow()
        desktop.signIn(); desktop.syncNow(); phone.syncNow()
        assertEquals(SampleNotes.notes.size + SampleNotes.trash.size, server.items(account, "notes").size)
        assertEquals(SampleNotes.notes.size, desktop.store.on(Shelf.Notes).size)
        assertEquals(SampleNotes.notes.size, phone.store.on(Shelf.Notes).size)
    }

    @Test
    fun revokingThePhoneOnTheDesktopSignsItOut() {
        accountOnServer()
        val phone = Device("Phone")
        val desktop = Device("Desktop")
        phone.signIn(); desktop.signIn()
        phone.write("Mine")
        phone.syncNow()
        // The desktop's menu opens the account, which lists the devices.
        desktop.window.click("list-menu")
        desktop.window.advance(300)
        desktop.window.click("menu-sync")
        desktop.window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(NotesScreen.Account, desktop.model.nav.top)
        assertTrue(desktop.window.shows("Desktop (this device)"))
        val phoneId = desktop.backend.devices.first { it.name == "Phone" }.id
        desktop.window.click("revoke-$phoneId")
        desktop.window.advance(0)
        desktop.window.click("revoke-confirm")
        desktop.window.advance(100)
        assertEquals(listOf("Desktop"), server.devices(account))
        phone.write("Written after")
        phone.syncNow()
        assertFalse(phone.backend.signedIn)
        assertNotNull(phone.backend.signedOutBecause)
        // Its notes stay, and it keeps working without the server.
        assertEquals(setOf("Mine", "Written after"), phone.texts())
        phone.model.openAccount()
        phone.window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(phone.window.shows("Sign in"))
    }

    @Test
    fun withoutAnAccountNothingIsSent() {
        accountOnServer()
        val phone = Device("Phone")
        phone.write("Private")
        phone.window.advance(10 * 60_000L)
        assertEquals(0, server.calls)
        assertEquals(SyncStatus.Off, phone.sync.sync.status)
        assertEquals(setOf("Private"), phone.texts())
    }

    // R9 of docs/UPDATES-ROADMAP.md: the server moved on, and this version of the app did not.
    @Test
    fun notesOfAnAppThatIsTooOldStayAndTheListSaysWhy() {
        accountOnServer()
        val phone = Device("Phone")
        phone.signIn()
        phone.write("Before")
        phone.syncNow()
        assertFalse(phone.window.shows("Update to keep syncing"))
        server.oldest = "1.0.0"
        phone.write("After")
        phone.syncNow()
        assertTrue(phone.window.shows("Update to keep syncing"))
        assertTrue(phone.window.shows("Before"))
        assertEquals(setOf("Before", "After"), phone.texts())
        assertEquals(1, server.items(account, "notes").size)
        server.oldest = "0.1.0"
        phone.syncNow()
        assertFalse(phone.window.shows("Update to keep syncing"))
        assertEquals(2, server.items(account, "notes").size)
    }
}
