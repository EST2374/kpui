package dev.kpui.examples.isle.web

import dev.kpui.CalendarDate
import dev.kpui.SettingsStore
import dev.kpui.backend.Sync
import dev.kpui.examples.apps.calendar.BirthdayCalendar
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.DraftEmail
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.notes.Note
import dev.kpui.examples.apps.notes.SampleNotes
import dev.kpui.examples.apps.notes.Shelf
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the notes, the calendar and the contacts write is there again when the page is loaded anew. */
class KeptFilesTest {
    // As a page that was closed: its memory is gone, and what the browser kept comes back.
    private suspend fun loadAgain() {
        pause(300).await<JsAny?>()
        File.keeper = null
        File(KeptFiles.FOLDER).deleteRecursively()
        KeptFiles.load()
    }

    private suspend fun empty() {
        KeptFiles.load()
        File(KeptFiles.FOLDER).deleteRecursively()
        pause(300).await<JsAny?>()
    }

    @Test
    fun filesComeBackAsTheyWereLeft() = runTest {
        empty()
        val folder = File(KeptFiles.FOLDER, "test").also { it.mkdirs() }
        val bytes = ByteArray(70_000) { (it * 7).toByte() }
        File(folder, "a.bin").writeBytes(bytes)
        File(folder, "a.bin").setLastModified(1_234_567L)
        File(folder, ".b.tmp").writeText("Grüße, 東京 😀")
        assertTrue(File(folder, ".b.tmp").renameTo(File(folder, "b.txt")))
        File(folder, "gone").writeText("not for long")
        loadAgain()
        File(folder, "gone").delete()
        File("/storage-of-the-page").writeText("no")
        loadAgain()

        assertContentEquals(bytes, File(folder, "a.bin").readBytes())
        assertEquals(1_234_567L, File(folder, "a.bin").lastModified())
        assertEquals("Grüße, 東京 😀", File(folder, "b.txt").readText())
        assertEquals(setOf("a.bin", "b.txt"), folder.list()!!.toSet())
        assertTrue(KeptFiles.isOpen)

        // A folder with what is in it.
        folder.renameTo(File(KeptFiles.FOLDER, "moved"))
        loadAgain()
        assertFalse(folder.exists())
        assertEquals(setOf("a.bin", "b.txt"), File(KeptFiles.FOLDER, "moved").list()!!.toSet())
    }

    @Test
    fun notesAreKeptAndTheSamplesComeOnce() = runTest {
        empty()
        val settings = SettingsStore.inMemory()
        val store = keptNotes(settings)
        assertEquals(SampleNotes.notes.map { it.name }.toSet(), store.load(Shelf.Notes).map { it.name }.toSet())
        assertEquals(SampleNotes.pinned, settings["pinned"])
        for (note in SampleNotes.notes) store.move(note.name, Shelf.Notes, Shelf.Trash, now())
        store.write(Note("mine.md", "# Mine\n\n- [ ] ä", 5_000L))
        loadAgain()

        val again = keptNotes(settings)
        assertEquals(listOf(Note("mine.md", "# Mine\n\n- [ ] ä", 5_000L)), again.load(Shelf.Notes))
        assertEquals(SampleNotes.notes.size + SampleNotes.trash.size, again.load(Shelf.Trash).size)
    }

    @Test
    fun theCalendarBeginsWithTheSamplesAndKeepsWhatIsWritten() = runTest {
        empty()
        val today = 20_811L
        val sample = MemoryCalendars.sample(today)
        val calendars = keptCalendars(today)
        assertEquals(sample.calendars().map { it.name }.toSet(), calendars.calendars().map { it.name }.toSet())
        suspend fun shown(source: CalendarSource) =
            source.events(today - 40, today + 400).map { "${it.start} ${it.end} ${it.title} ${it.location} ${it.task?.done}" }.sorted()
        assertEquals(shown(sample), shown(calendars))
        assertEquals(sample.tasks().map { it.title }.sorted(), calendars.tasks().map { it.title }.sorted())

        val home = calendars.calendars().first { it.writable }.id
        val start = today * WallTime.DAY + 600
        assertTrue(calendars.save(EventDraft(null, home, "Mine", start, start + 60)) != null)
        loadAgain()

        val again = keptCalendars(today + 1)
        assertEquals((shown(sample) + "$start ${start + 60} Mine  null").sorted(), shown(again))
    }

    @Test
    fun contactsAreKeptWithAllThatIsEntered() = runTest {
        empty()
        val contacts = keptContacts()
        assertEquals(SampleContacts.defaults.sortedBy { it.name }.map(::said), contacts.contacts().map(::said))
        assertEquals("This browser", contacts.newContactHome())

        val id = contacts.save(
            ContactDraft(
                name = "Żaneta Öz", numbers = listOf(DraftNumber("+43 650 4201076", "Mobile"), DraftNumber("01 23", "Oma, Opa")),
                emails = listOf(DraftEmail("z@example.org", "Work")), birthday = "1990-02-28",
            ),
        )!!
        val anna = contacts.contacts().first { it.name == "Anna Berg" }
        assertTrue(contacts.save(contacts.draft(anna.id)!!.copy(name = "Anna Berger")) == anna.id)
        assertTrue(contacts.delete(contacts.contacts().first { it.name == "Paul Neumann" }.id))
        loadAgain()

        val again = keptContacts()
        assertEquals(SampleContacts.defaults.size, again.contacts().size)
        assertEquals("Żaneta Öz false +43 650 4201076 Mobile, 01 23 Oma, Opa, z@example.org Work 1990-02-28", said(again.contacts().first { it.id == id }))
        assertEquals("Anna Berger", again.lookup("0151 23456789")?.name)
        assertEquals(null, again.contacts().firstOrNull { it.name == "Paul Neumann" })

        // The calendar finds her birthday where the contacts are.
        val birthdays = BirthdayCalendar(KeptBirthdays, SettingsStore.inMemory()).also { it.add() }
        val day = CalendarDate(2027, 2, 28).epochDay
        assertEquals(listOf("Żaneta Öz turns 37"), birthdays.events(day, day).map { it.title })
    }

    @Test
    fun whatAnotherPageWritesShowsInAnOpenApp() = runTest {
        empty()
        val contacts = keptContacts()
        val today = 20_811L
        val calendars = keptCalendars(today)
        val before = contacts.contacts()
        val events = calendars.events(today, today).size
        var told = 0
        contacts.observe { told++ }

        val card = "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:u\r\nFN:Zoe\r\nN:;Zoe;;;\r\nEND:VCARD\r\n"
        otherPageWrites("kpui-isle-files", File(contactsFolder, "personal/u.vcf").path, card)
        val gone = File(contactsFolder, "personal").listFiles()!!.first { it.name.endsWith(".vcf") && "Emma" in it.readText() }
        otherPageWrites("kpui-isle-files", gone.path, null)
        val home = calendars.calendars().first { it.writable }.id
        pause(300).await<JsAny?>()

        assertEquals((before.map { it.name } - "Emma Weber" + "Zoe"), contacts.contacts().map { it.name })
        assertTrue(told in 1..2, "$told")
        // Those that were there are the same people still.
        assertEquals(before.first { it.name == "Anna Berg" }.id, contacts.contacts().first().id)
        assertEquals(events, calendars.events(today, today).size)
        assertTrue(calendars.save(EventDraft(null, home, "Mine", today * WallTime.DAY, today * WallTime.DAY + 60)) != null)
        assertEquals(events + 1, calendars.events(today, today).size)
    }

    // The label of a number and all the rest of a contact, but not its id.
    private fun said(contact: Contact) =
        "${contact.name} ${contact.starred} " + (contact.numbers + contact.emails).joinToString { "${it.number} ${it.label}" } + (if (contact.birthday.isEmpty()) "" else " ${contact.birthday}")

    @Test
    fun idsAreMadeAsTheBackendsClientMakesThem() {
        val a = Sync.uuid7(1_000)
        val b = Sync.uuid7(2_000)
        assertTrue(a < b)
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(a), a)
    }
}

internal fun pause(millis: Int): Promise<JsAny?> = js("new Promise(done => setTimeout(done, millis))")

/** As a second page of the site tells the others: [text] is what the file holds now, `null` that it is gone. */
internal fun otherPageWrites(channel: String, path: String, text: String?) {
    js(
        """{
            const other = new BroadcastChannel(channel);
            other.postMessage([{ path, text: text ?? null, modified: 5 }]);
            other.close();
        }""",
    )
}
