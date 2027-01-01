package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.Birthday
import dev.kpui.examples.apps.calendar.BirthdayCalendar
import dev.kpui.examples.apps.calendar.BirthdaySource
import dev.kpui.examples.apps.calendar.CalendarFile
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarNotes
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarReminders
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.CalendarScreen
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.RecordedCalendarPlatform
import dev.kpui.examples.apps.calendar.StoredBirthdays
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.nio.file.Files
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** The birthdays of the contacts in W12's calendar. */
class CalendarBirthdaysTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private var model: CalendarModel? = null
    private val folder: File = Files.createTempDirectory("kpui-birthdays").toFile()
    private val vienna = TimeZone.getTimeZone("Europe/Vienna")

    // Wednesday, 2 December 2026, 9:41 in Vienna.
    private val today = CalendarDate(2026, 12, 2).epochDay
    private val settings = SettingsStore.inMemory()
    private val platform = RecordedCalendarPlatform()

    // The contacts of a phone: what is in them, and whether the app may read them.
    private var allowed = true
    private var people = listOf(born("1", "Anna", "1996-12-04"), born("2", "Ben", "--12-02"), born("3", "Clara", "2000-02-29"))
    private var listeners = emptyList<() -> Unit>()
    private val contacts = object : BirthdaySource {
        override val permissions get() = listOf(BirthdayCalendar.PERMISSION)
        override suspend fun all() = people.takeIf { allowed }
        override fun observe(onChange: () -> Unit): Subscription {
            listeners = listeners + onChange
            return Subscription { listeners = listeners - onChange }
        }
    }

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        model?.release()
        folder.deleteRecursively()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun born(person: String, name: String, text: String) = assertNotNull(Birthday.of(person, name, text))

    private fun BirthdayCalendar.shows(from: Long, to: Long) = runBlocking { events(from, to).map { CalendarText.short(it.firstDay, null) + " " + it.title } }

    @Test
    fun birthdaysAreReadAsContactsKeepThem() {
        fun read(text: String) = Birthday.of("1", " Anna ", text)?.let { listOf(it.year, it.month, it.day) }
        assertEquals(listOf<Int?>(1990, 5, 1), read("1990-05-01"))
        assertEquals(listOf<Int?>(1990, 5, 1), read("19900501"))
        assertEquals(listOf<Int?>(1990, 5, 1), read("1990-05-01T00:00:00Z"))
        assertEquals(listOf<Int?>(null, 5, 1), read("--05-01"))
        assertEquals(listOf<Int?>(null, 5, 1), read("--0501"))
        assertEquals(listOf<Int?>(null, 2, 29), read("--02-29"))
        assertEquals(listOf<Int?>(null, 5, 1), read("1604-05-01"), "a year that stands for none")
        assertEquals(listOf<Int?>(null, 5, 1), read("0000-05-01"))
        for (none in listOf("", "in May", "1990", "1990-13-01", "1990-02-30", "1999-02-29", "1990-05-012", "--00-01")) assertNull(read(none), none)
        assertEquals("Anna", born("1", " Anna ", "1990-05-01").name)
        assertNull(Birthday.of("1", " ", "1990-05-01"), "nobody's")
    }

    @Test
    fun everyYearOnTheDayWithTheAge() {
        val calendar = BirthdayCalendar(contacts, settings)
        assertEquals(emptyList(), calendar.shows(today, today + 400), "nobody asked for them yet")
        calendar.add()
        assertEquals(
            listOf("2 Dec 2026 Ben's birthday", "4 Dec 2026 Anna turns 30", "28 Feb 2027 Clara turns 27", "2 Dec 2027 Ben's birthday", "4 Dec 2027 Anna turns 31"),
            calendar.shows(today, today + 370),
        )
        assertEquals(listOf("29 Feb 2028 Clara turns 28"), calendar.shows(CalendarDate(2028, 2, 1).epochDay, CalendarDate(2028, 3, 31).epochDay))
        // Not before there was anything to celebrate.
        assertEquals(listOf("28 Feb 2001 Clara turns 1"), calendar.shows(CalendarDate(2000, 1, 1).epochDay, CalendarDate(2001, 3, 1).epochDay).filter { "Clara" in it })
        // Another start of the app, and once they are taken away.
        assertTrue(BirthdayCalendar(contacts, settings).on)
        runBlocking { assertTrue(calendar.deleteCalendar(calendar.calendars().single().id)) }
        assertFalse(BirthdayCalendar(contacts, settings).on)
        assertEquals(emptyList(), calendar.shows(today, today + 400))
    }

    @Test
    fun onePageOfABirthday(): Unit = runBlocking {
        val calendar = BirthdayCalendar(contacts, settings).also { it.add() }
        val anna = calendar.events(today, today + 5).last()
        val draft = calendar.draft(anna.id, anna.start)!!
        assertEquals("Anna turns 30", draft.title)
        assertEquals("Born on Wednesday, 4 December 1996", draft.notes)
        assertEquals("Every year", draft.repeat!!.text(anna.firstDay))
        assertEquals("", calendar.draft("2", today * WallTime.DAY)!!.notes)
        assertNull(calendar.draft("9", anna.start))
        // Corrected in the contacts: nothing is on the day before any more.
        people = listOf(born("1", "Anna", "1996-12-05"))
        assertNull(calendar.draft(anna.id, anna.start))
        assertNull(calendar.save(draft))
        assertFalse(calendar.delete(anna.id, anna.start))
        // For somebody else, the one time or all of them.
        val day = anna.start + WallTime.DAY
        val one = CalendarFile.read(calendar.file("1", day, EditScope.One)!!, vienna)!!.single().event
        assertEquals(listOf("Anna turns 30", null, day), listOf(one.title, one.repeat, one.start))
        val all = CalendarFile.read(calendar.file("1", day, EditScope.All)!!, vienna)!!.single().event
        assertEquals("Anna's birthday", all.title)
        assertNotNull(all.repeat)
    }

    @Test
    fun theyRemindAndRing(): Unit = runBlocking {
        val calendar = BirthdayCalendar(contacts, settings)
        val source = JoinedCalendars.withBirthdays(MemoryCalendars(), calendar)
        assertFalse(calendar.reminds)
        calendar.add()
        assertTrue(calendar.reminds, "a birthday that nobody hears of helps nobody")
        val night = today * WallTime.DAY
        val round = CalendarReminders.round(source, night + 60, night + 9 * 60)
        assertEquals(listOf("Ben's birthday"), round.now.map { it.title })
        assertEquals((today + 2) * WallTime.DAY + 9 * 60, round.next)
        assertEquals("Today", CalendarNotes.of(round.now.single(), today, true).text)
        // A week before, to find a present.
        assertTrue(source.calendars().last().id.let { it.startsWith("birthdays:") })
        calendar.remind(9540)
        assertEquals(listOf("Anna turns 30"), CalendarReminders.round(source, (today - 6) * WallTime.DAY, (today - 6) * WallTime.DAY + 9 * 60).now.map { it.title } +
            CalendarReminders.round(source, (today - 5) * WallTime.DAY, (today - 5) * WallTime.DAY + 9 * 60).now.map { it.title } - "Ben's birthday")
        calendar.remind(null)
        assertFalse(calendar.reminds)
        assertNull(CalendarReminders.round(source, night, night + 60).next)
        // The clock rings for one that somebody must not forget.
        val rings = CalendarRings(settings)
        val anna = source.events(today, today + 5).last()
        rings.set(anna.id, -540)
        assertEquals(listOf(today + 2, CalendarDate(2027, 12, 4).epochDay), rings.plan(source, night).map { it.date })
    }

    @Test
    fun aFolderOfCardsIsReadAgainWhenItChanged(): Unit = runBlocking {
        val source = StoredBirthdays(JavaFolder(folder), Dispatchers.Unconfined)
        assertEquals(emptyList(), source.all())
        val book = File(folder, "personal").also { it.mkdirs() }
        fun card(key: String, vararg lines: String) = File(book, "$key.vcf").writeText((listOf("BEGIN:VCARD", "VERSION:3.0") + lines + "END:VCARD").joinToString("\r\n", postfix = "\r\n"))
        card("a", "FN:Anna Berger", "BDAY:1996-12-04")
        card("b", "FN:Ben", "TEL:1")
        // As an iPhone writes one without a year.
        card("c", "FN:Clara", "BDAY;X-APPLE-OMIT-YEAR=1604:1604-03-01")
        File(book, ".d.vcf.tmp").writeText("BEGIN:VCARD")
        assertEquals(listOf(Birthday("a", "Anna Berger", 12, 4, 1996), Birthday("c", "Clara", 3, 1)), source.all())
        assertTrue(source.all() === source.all(), "read once")
        card("b", "FN:Ben", "TEL:1", "BDAY:19991231")
        File(book, "a.vcf").delete()
        assertEquals(listOf(Birthday("b", "Ben", 12, 31, 1999), Birthday("c", "Clara", 3, 1)), source.all())
    }

    // -----------------------------------------------------------------------------------------
    // The screens
    // -----------------------------------------------------------------------------------------

    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A {
            val asked = (request as PermissionRequest).permissions
            val contacts = asked == listOf(BirthdayCalendar.PERMISSION)
            if (contacts && request.ask) allowed = answer
            return PermissionAnswer(asked.associateWith { if (!contacts || allowed) PermissionState.Granted else PermissionState.Denied }) as A
        }
        override suspend fun openSettings() {}
    }
    private var answer = true

    private fun window(): HeadlessWindow {
        val calendar = BirthdayCalendar(contacts, settings)
        val source = JoinedCalendars.withBirthdays(MemoryCalendars(), calendar)
        val model = CalendarModel(source, asker, SetClockTime(WallTime.millis(today * WallTime.DAY + 9 * 60 + 41, vienna), vienna), settings, platform, birthdays = calendar).also { this.model = it }
        return HeadlessWindow(390, 900, clock = VirtualClock()) { CalendarView(model) }.also {
            host = it
            it.advance(0)
            model.resume()
            model.openPage(CalendarPage.List)
            it.advance(1000)
        }
    }

    @Test
    fun theUserAddsAndRemovesThem() {
        allowed = false
        val window = window()
        val model = model!!
        model.nav.push(CalendarScreen.Calendars)
        window.advance(1000)
        // Refused: nothing is added, and it can be asked again.
        answer = false
        window.click("add-birthdays")
        window.advance(100)
        assertEquals("Without the contacts the calendar knows no birthdays.", model.problem)
        assertTrue(model.offersBirthdays)
        answer = true
        window.click("add-birthdays")
        window.advance(100)
        assertEquals("3 birthdays were added.", model.problem)
        assertFalse(model.offersBirthdays)
        assertTrue(window.find { it.text == "3 birthdays" }.isNotEmpty())
        // A name, and a week to find a present.
        window.click("name-birthdays:all")
        window.advance(1000)
        assertTrue(window.find { it.text == "On the day at 9:00" }.isNotEmpty())
        model.saveCalendar("birthdays:all", "Friends", 0xB3475E)
        model.remindOf("birthdays:all", model.calendars.last().from!!.leads.copy(wholeDays = 9540))
        window.click("calendar-cancel")
        window.advance(1000)
        assertEquals("Friends" to 9540, model.calendars.last().let { it.name to it.from!!.leads.wholeDays })
        window.click("name-birthdays:all")
        window.advance(1000)
        window.click("calendar-delete")
        window.advance(1000)
        window.clickText("Remove")
        window.advance(1000)
        assertTrue(model.offersBirthdays)
        assertEquals(listOf("personal"), model.calendars.map { it.id })
    }

    @Test
    fun aBirthdayLeadsToThePerson() {
        BirthdayCalendar(contacts, settings).add()
        val window = window()
        val model = model!!
        window.clickText("Anna turns 30")
        window.advance(1000)
        assertFalse(model.canEditOpened)
        window.click("event-person")
        assertEquals(listOf("1"), platform.people)
        // Married, in the contacts, while the page is open.
        people = listOf(born("1", "Anna Huber", "1996-12-04"))
        listeners.forEach { it() }
        window.advance(100)
        assertEquals("Anna Huber turns 30", model.opened!!.title)
        // The search finds a person's day.
        model.nav.reset(listOf(CalendarScreen.Pages))
        model.openSearch()
        model.query = "huber"
        window.advance(1000)
        assertEquals(listOf("Anna Huber turns 30"), model.hits.map { it.title })
    }

    @Test
    fun theCalendarSaysWhenItMayNotReadThemAnyMore() {
        BirthdayCalendar(contacts, settings).add()
        val window = window()
        val model = model!!
        assertFalse(model.lacksContacts)
        allowed = false
        model.resume()
        model.nav.push(CalendarScreen.Calendars)
        window.advance(1000)
        assertTrue(model.lacksContacts)
        assertTrue(window.find { it.text.orEmpty().startsWith("The app may not read") }.isNotEmpty())
        window.click("allow-contacts")
        window.advance(100)
        assertFalse(model.lacksContacts)
        assertTrue(window.find { it.text == "3 birthdays" }.isNotEmpty())
    }
}
