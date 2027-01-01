package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarFile
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarReminders
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.CalendarScreen
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.HolidayCalendar
import dev.kpui.examples.apps.calendar.HolidayPlace
import dev.kpui.examples.apps.calendar.HolidayPlaces
import dev.kpui.examples.apps.calendar.HolidayRule
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.RecordedCalendarPlatform
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.SetClockTime
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The public holidays in W12's calendar. */
class CalendarHolidaysTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private var model: CalendarModel? = null
    private val vienna = TimeZone.getTimeZone("Europe/Vienna")

    // Wednesday, 2 December 2026, 9:41 in Vienna.
    private val today = CalendarDate(2026, 12, 2).epochDay
    private val settings = SettingsStore.inMemory()

    @BeforeTest
    fun setUp() {
        Kpui.staleReadCheck = { staleReads.add(it) }
        TimeZone.setDefault(vienna)
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        model?.release()
        TimeZone.setDefault(null)
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun place(id: String) = assertNotNull(HolidayPlaces.find(id), id)

    private fun days(id: String, year: Int): String = place(id).holidays(year).map { CalendarDate.ofEpochDay(it.day) }.distinct()
        .joinToString(" ") { "%02d-%02d".format(it.month, it.day) }

    // -----------------------------------------------------------------------------------------
    // The days
    // -----------------------------------------------------------------------------------------

    @Test
    fun easterIsWhereBothChurchesHaveIt() {
        fun date(day: Long) = CalendarDate.ofEpochDay(day).let { "${it.day}.${it.month}." }
        assertEquals(listOf("31.3.", "5.4.", "28.3.", "25.4.", "12.4."), listOf(2024, 2026, 2027, 2038, 2099).map { date(HolidayRule.easter(it)) })
        assertEquals(listOf("5.5.", "12.4.", "2.5.", "25.4.", "12.4."), listOf(2024, 2026, 2027, 2038, 2099).map { date(HolidayRule.orthodoxEaster(it)) })
    }

    /** What the Python package `holidays` 0.111 says of the kinds of rules there are. */
    @Test
    fun everyKindOfRuleGivesItsDays() {
        assertEquals("01-01 01-06 03-29 05-01 05-06 05-17 05-27 08-15 10-26 11-01 12-08 12-25 12-26", days("AT", 2027))
        assertEquals("01-01 03-26 03-29 05-01 05-06 05-17 10-03 12-25 12-26", days("DE", 2027))
        // The first Wednesday from a day on.
        assertEquals("01-01 03-26 03-29 05-01 05-06 05-17 10-03 10-31 11-17 12-25 12-26", days("DE-SN", 2027))
        // April's first Thursday, unless it is the one before Easter.
        assertEquals("01-01 04-03 04-06 04-09 05-14 05-25 08-01 11-01 12-25 12-26", days("CH-GL", 2026))
        assertEquals("01-01 03-26 03-29 04-01 05-06 05-17 08-01 11-01 12-25 12-26", days("CH-GL", 2027))
        // A day off for one on a weekend: two in a row, and one that finds the next day taken.
        assertEquals("01-01 01-02 01-03 01-04 04-14 05-01 05-29 08-07 11-30 12-25 12-26", days("GB-SCT", 2028))
        assertEquals("01-01 01-02 01-03 01-04 04-15 05-02 05-30 08-01 11-30 12-25 12-26 12-27", days("GB-SCT", 2033))
        assertEquals("01-01 03-26 03-29 05-03 05-31 08-30 12-25 12-26 12-27 12-28", days("GB-ENG", 2027))
        assertEquals("01-01 03-03 04-30 05-01 05-02 05-03 05-04 05-06 05-24 09-06 09-22 12-24 12-25 12-26 12-27 12-28", days("BG", 2027))
        // The day before one on a Saturday, for New Year's Day of 2028 in the year before.
        assertEquals("01-01 01-18 02-15 05-31 06-18 06-19 07-04 07-05 09-06 10-11 11-11 11-25 12-24 12-25 12-31", days("US", 2027))
        assertEquals("01-01 01-02 01-06 01-07 01-24 04-30 05-01 05-02 05-03 06-01 06-20 06-21 08-15 11-30 12-01 12-25 12-26", days("RO", 2027))
        assertEquals("01-01 01-06 03-26 03-28 03-29 05-01 05-06 05-16 06-06 06-26 11-06 12-25 12-26", days("SE", 2027))
        // The first of February when it is a Friday, and its first Monday otherwise.
        assertEquals("01-01 02-01 03-17 04-22 05-06 06-03 08-05 10-28 12-25 12-26", days("IE", 2030))
        assertTrue("02-02" in days("IE", 2026))
        // The King's birthday is never kept on a Sunday.
        assertTrue("04-26" in days("NL", 2036) && "04-27" !in days("NL", 2036) && "04-27" in days("NL", 2027))
        // Only for a year, not in a year, and from a year on.
        assertEquals(listOf(false, true, false), listOf(2027, 2028, 2029).map { "06-17" in days("DE-BE", it) })
        assertEquals(listOf(true, false, true), listOf(2025, 2026, 2027).map { "05-08" in days("SK", it) })
        assertEquals(listOf(false, true, true), listOf(2024, 2025, 2030).map { "12-24" in days("PL", it) })
    }

    @Test
    fun everyPlaceHasAFullYear() {
        val places = HolidayPlaces.countries + HolidayPlaces.countries.flatMap { it.parts }
        assertEquals(places.size, places.map { it.id }.toSet().size)
        assertEquals(listOf(16, 26), listOf("DE", "CH").map { place(it).parts.size })
        assertEquals(HolidayPlaces.countries.map { it.title }.sorted(), HolidayPlaces.countries.map { it.title })
        for (place in places) for (year in HolidayPlace.FIRST_YEAR..HolidayPlace.LAST_YEAR) {
            val holidays = place.holidays(year)
            assertTrue(holidays.size in 4..22, "${place.id} $year: ${holidays.size}")
            assertTrue(holidays.all { CalendarText.year(it.day) == year && it.name.isNotBlank() }, place.id)
            assertEquals(holidays.size, holidays.map { it.rule }.toSet().size, "${place.id} $year")
            // A part has all that the country has.
            place.country?.let { country -> assertTrue(holidays.map { it.rule }.containsAll(country.holidays(year).map { it.rule }), place.id) }
        }
        assertEquals(emptyList(), place("AT").holidays(2023))
        assertNull(HolidayPlaces.find("DE-XX"))
        assertNull(HolidayPlaces.find("XX"))
    }

    // -----------------------------------------------------------------------------------------
    // The calendar
    // -----------------------------------------------------------------------------------------

    @Test
    fun eachPlaceIsACalendarThatOnlyShows(): Unit = runBlocking {
        val calendar = HolidayCalendar(settings, home = "AT")
        val source = JoinedCalendars.withHolidays(MemoryCalendars(), calendar)
        assertEquals("AT", calendar.countries.first().id)
        assertFalse(calendar.on)
        calendar.add(place("AT"))
        calendar.add(place("DE-BY"))
        calendar.add(place("NL"))
        calendar.add(place("AT"))
        val calendars = source.calendars().filter { it.account == HolidayCalendar.ACCOUNT }
        assertEquals(listOf("Holidays in Austria", "Holidays in Bavaria", "Holidays in the Netherlands"), calendars.map { it.name })
        assertTrue(calendars.all { it.own && !it.writable })
        // Another start of the app finds them again.
        assertEquals(setOf("AT", "DE-BY", "NL"), HolidayCalendar(settings).chosen)
        val december = source.events(today, today + 29)
        assertEquals(listOf("holidays:AT:12/8"), december.filter { it.title == "Immaculate Conception" }.map { it.id })
        assertEquals(3, december.count { it.title == "Christmas Day" && it.allDay })
        val day = CalendarDate(2026, 12, 8).epochDay
        val draft = source.draft("holidays:AT:12/8", day * WallTime.DAY)!!
        assertEquals("A public holiday in Austria.", draft.notes)
        assertFalse(draft.repeats)
        assertNull(source.draft("holidays:AT:12/8", (day + 1) * WallTime.DAY), "no holiday then")
        assertNull(source.save(draft.copy(title = "Mine"), EditScope.All))
        assertFalse(source.delete(draft.id!!, draft.start, EditScope.All))
        // The next one is found over the turn of the year, wherever Easter is.
        assertEquals(listOf(CalendarDate(2027, 3, 29).epochDay), source.next("holidays:AT:e+1", today, 3).map { it.firstDay })
        val file = source.file(draft.id!!, draft.start, EditScope.All)!!
        assertEquals(listOf("Immaculate Conception"), CalendarFile.read(file, vienna)!!.map { it.event.title })
        // Name and colour are the user's.
        assertEquals("holidays:AT", source.saveCalendar("holidays:AT", "Frei", 0x3367D6))
        assertEquals("Frei" to 0x3367D6, source.calendars().first { it.id == "holidays:AT" }.let { it.name to it.color })
        assertTrue(source.deleteCalendar("holidays:AT"))
        assertEquals(setOf("DE-BY", "NL"), calendar.chosen)
    }

    @Test
    fun theyRemindAndRingWhenAsked(): Unit = runBlocking {
        val calendar = HolidayCalendar(settings, home = "AT")
        val source = JoinedCalendars.withHolidays(MemoryCalendars(), calendar)
        calendar.add(place("AT"))
        calendar.add(place("DE"))
        val evening = CalendarDate(2026, 12, 7).epochDay * WallTime.DAY + 18 * 60
        assertFalse(calendar.reminds)
        assertNull(CalendarReminders.round(source, evening - 60, evening).now.firstOrNull())
        // 18:00 the day before, while the shops are open.
        calendar.remind("AT", 360)
        assertTrue(calendar.reminds)
        assertEquals(listOf("Immaculate Conception"), CalendarReminders.round(source, evening - 60, evening).now.map { it.title })
        val rings = CalendarRings(settings)
        rings.set("holidays:AT:12/8", 360)
        val alarm = rings.plan(source, today * WallTime.DAY).first()
        assertEquals(CalendarDate(2026, 12, 7).epochDay, alarm.date)
        assertEquals("holidays:AT:12/8", CalendarRings.event(alarm.link)?.first)
    }

    // -----------------------------------------------------------------------------------------
    // The screens
    // -----------------------------------------------------------------------------------------

    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            PermissionAnswer((request as PermissionRequest).permissions.associateWith { PermissionState.Granted }) as A
        override suspend fun openSettings() {}
    }

    private fun window(home: String): HeadlessWindow {
        val holidays = HolidayCalendar(settings, home)
        val source = JoinedCalendars.withHolidays(MemoryCalendars(), holidays)
        val time = SetClockTime(WallTime.millis(today * WallTime.DAY + 9 * 60 + 41, vienna), vienna)
        val model = CalendarModel(source, asker, time, settings, RecordedCalendarPlatform(), holidays = holidays).also { this.model = it }
        return HeadlessWindow(390, 900, clock = VirtualClock()) { CalendarView(model) }.also {
            host = it
            it.advance(0)
            model.resume()
            model.openPage(CalendarPage.List)
            it.advance(1000)
        }
    }

    @Test
    fun theUserSwitchesOnTheirCountry() {
        val window = window("AT")
        val model = model!!
        window.click("more")
        window.advance(1000)
        window.click("menu-holidays")
        window.advance(1000)
        assertTrue(window.find { it.text == "Your country" }.isNotEmpty())
        window.click("holidays-AT")
        window.advance(1000)
        assertEquals(setOf("AT"), model.holidayPlaces)
        // The whole row takes the tap, the name as well as the switch.
        window.clickText("Austria")
        window.advance(1000)
        assertEquals(emptySet(), model.holidayPlaces)
        window.click("holidays-AT-row")
        window.advance(1000)
        assertEquals(setOf("AT"), model.holidayPlaces)
        model.nav.pop()
        window.advance(1000)
        window.clickText("Immaculate Conception")
        window.advance(1000)
        assertFalse(model.canEditOpened)
        assertTrue(window.find { it.text == "A public holiday in Austria." }.isNotEmpty())
        // Removed in the list of calendars, the switch is off again; hidden before, it comes back shown.
        model.show(model.calendars.last(), false)
        model.nav.reset(listOf(CalendarScreen.Pages, CalendarScreen.Calendars))
        window.advance(1000)
        window.click("name-holidays:AT")
        window.advance(1000)
        assertTrue(window.find { it.text == "Off" }.isNotEmpty())
        window.click("calendar-delete")
        window.advance(1000)
        window.clickText("Remove")
        window.advance(1000)
        assertEquals(emptySet(), model.holidayPlaces)
        window.click("holidays")
        window.advance(1000)
        window.click("holidays-AT")
        window.advance(1000)
        assertTrue(model.shows(model.calendars.last()))
    }

    @Test
    fun aStateHasMoreThanItsCountry() {
        val window = window("DE")
        val model = model!!
        model.nav.push(CalendarScreen.Holidays)
        window.advance(1000)
        // The user's own country is open, others open with a tap, one at a time.
        window.click("holidays-DE-BY")
        window.advance(1000)
        window.click("country-DE")
        window.advance(1000)
        assertTrue(window.find { it.key == "holidays-DE-BY" }.isEmpty())
        assertTrue(window.find { it.text == "Bavaria" }.isNotEmpty())
        val epiphany = CalendarDate(2027, 1, 6).epochDay
        model.show(epiphany)
        window.advance(1000)
        assertEquals(listOf("Epiphany"), model.on(epiphany).map { it.title })
        window.click("country-DE")
        window.advance(1000)
        window.click("holidays-DE-BY")
        window.advance(1000)
        assertEquals(emptySet(), model.holidayPlaces)
    }

    @Test
    fun whatItSaysStandsAboveThePhonesButtons() {
        SystemAppearance.safeArea = Edges(24f, 0f, 48f, 0f)
        try {
            val window = window("AT")
            model!!.problem = "The calendar could not be saved."
            window.advance(1000)
            val said = window.find { it.key == "problem" }.single().bounds
            assertTrue(said.y + said.height <= 900f - 48f, "$said")
        } finally {
            SystemAppearance.safeArea = Edges.Zero
        }
    }
}
