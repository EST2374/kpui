package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarInfo
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.CalendarScreen
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.CustomLead
import dev.kpui.examples.apps.calendar.LeadUnit
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.Picking
import dev.kpui.examples.apps.calendar.RecordedCalendarPlatform
import dev.kpui.examples.apps.calendar.RepeatUnit
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.calendar.calendarThemes
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.RecordedClockPlatform
import dev.kpui.examples.apps.clock.SetClockTime
import java.io.File
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.sign
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** W12 of APPS-ROADMAP.md: the calendar, driven through what it shows. */
class CalendarViewTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    // Wednesday, 2 December 2026, 9:41 UTC.
    private val today = CalendarDate(2026, 12, 2).epochDay
    private val time = SetClockTime((today * WallTime.DAY + 9 * 60 + 41) * 60_000L, TimeZone.getTimeZone("UTC"))
    private val source = MemoryCalendars.sample(today)
    private val platform = RecordedCalendarPlatform()
    private val settings = SettingsStore.inMemory()
    private var granted = true
    private var picks = emptyList<PickedFile>()

    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A = when (request) {
            is PermissionRequest -> {
                if (request.ask) granted = true
                PermissionAnswer(request.permissions.associateWith { if (granted) PermissionState.Granted else PermissionState.Denied }) as A
            }
            is PickFilesRequest -> PickFilesAnswer(picks) as A
            else -> error("not asked for in the calendar")
        }
        override suspend fun openSettings() {}
    }
    private val model = CalendarModel(source, asker, time, settings, platform)

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        model.release()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private var shown: CalendarView? = null
    private fun view() = shown!!

    private fun window(width: Int = 390, height: Int = 800): HeadlessWindow =
        HeadlessWindow(width, height, clock = VirtualClock()) { CalendarView(model).also { shown = it } }.also {
            host = it
            it.advance(0)
            model.resume()
            it.advance(0)
        }

    private fun HeadlessWindow.slide() = advance(Nav.SLIDE_MILLIS.toLong() + 200)
    private fun HeadlessWindow.tap(id: String) { click(id); advance(300) }

    private fun HeadlessWindow.type(text: String) { window.textInput(text); advance(300) }

    private fun titles(day: Long) = model.on(day).map { it.title }

    @Test
    fun theDaysBesideTheMonthArePaleWithoutALayerEach() {
        val window = window()
        window.advance(1_000)
        val scene = window.renderFrame()
        // A layer for each of them, as `opacity` makes it, flickered on a phone while the months
        // were swiped: their colours are paler instead.
        assertEquals(emptyList(), scene.ops.filterIsInstance<DrawOp.PushLayer>().filter { it.opacity < 1f })
    }

    @Test
    fun aRowOfDaysHasTheNumberOfTheWeekMostOfItIsIn() {
        val sunday = CalendarDate(2026, 12, 27).epochDay
        assertEquals(52, CalendarText.week(sunday), "the last day of its week by ISO 8601")
        assertEquals(53, CalendarText.weekOfRow(sunday), "with weeks from Sunday on it begins the next")
        assertEquals(53, CalendarText.weekOfRow(sunday + 1), "from Monday on")
        assertEquals(53, CalendarText.weekOfRow(sunday - 1), "from Saturday on")
        assertEquals(1, CalendarText.weekOfRow(sunday + 7))
    }

    @Test
    fun largeTextFindsItsRoomInTheEditorAndBesideTheHours() {
        try {
            SystemAppearance.fontScale = FontScale { it * 1.5f }
            val window = window()
            model.newEvent()
            window.slide()
            window.screenshot(File("build/calendar/editor-large-text.png").apply { parentFile.mkdirs() })
            for (word in listOf("Starts", "Ends", "Notification", "Repeats")) {
                val box = (window.find { it.text == word }.firstOrNull() ?: error("no $word in ${window.find { it.text != null }.map { it.text }}")).bounds
                assertTrue(box.height < 40f, "$word on one line, ${box.height} high")
                // Whole, not with an ellipsis: as wide as the same words with all the room there is.
                val whole = window.window.text.layout(word, TextStyle(fontSize = 16f), Float.POSITIVE_INFINITY).width
                assertTrue(box.width >= whole - 1f, "$word is ${box.width} wide of $whole")
            }
            for (id in listOf("edit-start-day", "edit-start-time", "edit-end-day", "edit-end-time")) {
                assertTrue(window.boundsOf(id).right <= 390f, "$id ends at ${window.boundsOf(id).right}")
            }
            model.closeEditor()
            model.openPage(CalendarPage.Week)
            window.slide()
            window.screenshot(File("build/calendar/week-large-text.png"))
            val days = window.boundsOf("hours-${model.weekStart(today)}").left
            val hour = window.find { it.text == "10:00" || it.text == "10 AM" }.first().bounds
            assertTrue(hour.left >= 0f && hour.right <= days && hour.height < 30f, "the hour at $hour beside the days from $days")
        } finally {
            SystemAppearance.fontScale = FontScale.Unscaled
        }
    }

    @Test
    fun theMonthShowsTheChosenDay() {
        val window = window()
        assertTrue(window.shows("December"))
        assertTrue(window.shows("Today · Wednesday, 2 December"))
        assertTrue(window.shows("Databases"))
        window.tap("day-${today + 1}")
        assertTrue(window.shows("Tomorrow · Thursday, 3 December"))
        assertTrue(window.shows("Hand in the physics report"))
        // Six days on, over the month's end and back with the button.
        window.tap("day-${today + 30}")
        assertTrue(window.shows("Jan 2027"))
        window.tap("today")
        assertTrue(window.shows("December"))
        assertEquals(today, model.day)
    }

    /** Turns the wheel [id] by [rows] with a finger that rests before it lets go. */
    private fun HeadlessWindow.turn(id: String, rows: Int, row: Float = 72f) {
        val at = boundsOf(id).center
        window.touchDown(0, at.x, at.y, 0)
        for (i in 1..abs(rows)) window.touchMove(0, at.x, at.y - i * row * rows.sign, 100L * i)
        window.touchUp(0, at.x, at.y - rows * row, 100L * abs(rows) + 1_000)
        advance(1_000)
    }

    @Test
    fun anEndThatPassesTheStartOnItsWheelLeavesItWhereItWas() {
        model.newEvent()
        val editor = model.editor!!
        editor.startOn(today)
        editor.startAt(10 * 60)
        editor.pick(Picking.EndTime)
        val length = editor.draft.end - editor.draft.start
        for (hour in listOf(10, 9, 8)) editor.endAt(hour * 60)
        assertEquals(8 * 60 - length, editor.draft.start - today * WallTime.DAY, "the end before the start takes it along")
        for (hour in listOf(9, 10, 12)) editor.endAt(hour * 60)
        assertEquals(10 * 60L, editor.draft.start - today * WallTime.DAY)
        assertEquals(12 * 60L, editor.draft.end - today * WallTime.DAY)
    }

    @Test
    fun anEventRemindsMoreThanOnceAndAtTimesOfItsOwn() {
        val window = window()
        window.click("new-event")
        window.slide()
        val editor = model.editor!!
        fun choose(row: String, words: String) {
            window.tap(row)
            // The open list is what is drawn last.
            window.click(window.find { it.text == words }.last())
            window.advance(300)
        }
        window.type("Flight")
        assertEquals(listOf(15), editor.draft.notify)
        // One more is an hour before, and the next a day; a list leaves out what the others have.
        window.tap("notify-add")
        window.tap("notify-add")
        assertEquals(listOf(15, 60, 1440), editor.draft.notify)
        assertFalse(60 in editor.leads(0))
        choose("edit-notify-1", "Off")
        assertEquals(listOf(15, 1440), editor.draft.notify)

        // Three hours are not in the list.
        choose("edit-notify", "Custom…")
        window.turn("lead-unit", 1, 52f)
        assertTrue(window.shows("hours"))
        window.turn("lead-count", -5, 52f)
        assertEquals(10 * 60, view().customLead?.minutes)
        assertEquals(listOf(15, 1440), editor.draft.notify, "nothing before it is set")
        window.tap("lead-set")
        assertEquals(listOf(600, 1440), editor.draft.notify)
        assertTrue(window.shows("10 hours before"))

        // A whole day before stays one when the event takes whole days, and comes in the morning.
        window.tap("edit-allday")
        assertEquals(listOf(-540, 900), editor.draft.notify)
        choose("edit-notify-1", "Custom…")
        assertTrue(window.boundsOf("lead-set").bottom > window.find { it.key == "box" }.last().bounds.bottom - 30f, "no empty room under the buttons")
        repeat(2) { window.tap("lead-days-more") }
        window.turn("hour", 3)
        window.tap("lead-set")
        assertEquals(listOf(-540, 3 * 1440 - 12 * 60), editor.draft.notify)
        assertTrue(window.shows("3 days before at 12:00"))
        // Left with back, the dialog changes nothing, and the event stays.
        choose("edit-notify", "Custom…")
        window.window.back()
        window.advance(300)
        assertEquals(null, view().customLead)
        assertEquals(CalendarScreen.Edit, model.nav.top)
        window.tap("edit-allday")
        assertEquals(listOf(15, 3 * 1440), editor.draft.notify)

        // The alarm takes a time of its own too.
        choose("edit-ring", "Custom…")
        assertTrue(window.shows("minutes"))
        window.tap("lead-set")
        assertEquals(30, editor.ring)
        window.tap("edit-save")
        window.slide()
        val event = model.on(model.day).single { it.title == "Flight" }
        model.open(event)
        window.slide()
        assertTrue(window.shows("15 minutes before"))
        assertTrue(window.shows("3 days before"))
    }

    @Test
    fun noMoreNotificationsThanACalendarKeeps() {
        model.newEvent()
        val editor = model.editor!!
        while (true) editor.notifyBefore(editor.nextLead ?: break, editor.draft.notify.size)
        assertEquals(5, editor.draft.notify.distinct().size)
        editor.setAllDay(true)
        while (true) editor.notifyBefore(editor.nextLead ?: break, editor.draft.notify.size)
        assertEquals(5, editor.draft.notify.distinct().size)
        editor.notifyBefore(null)
        repeat(4) { editor.notifyBefore(null) }
        assertEquals(emptyList(), editor.draft.notify)
        assertEquals(null, editor.nextLead, "the first one is chosen in its list")
    }

    @Test
    fun aTimeOfOnesOwnBeginsWithWhatWasSet() {
        fun of(set: Int?, allDay: Boolean = false) = CustomLead("Notification", allDay, set) {}
        assertEquals(LeadUnit.Hours to 2, of(120).let { it.unit to it.count })
        assertEquals(LeadUnit.Weeks to 1, of(10080).let { it.unit to it.count })
        assertEquals(LeadUnit.Minutes to 90, of(90).let { it.unit to it.count })
        assertEquals(LeadUnit.Minutes to 30, of(0).let { it.unit to it.count })
        // Another program's 100 minutes, which nothing here says.
        assertEquals(LeadUnit.Hours to 1, of(100).let { it.unit to it.count })
        for (set in listOf(-540, 360, 0, 28 * 1440)) assertEquals(set, of(set, allDay = true).minutes)
        val lead = of(40)
        lead.countIn(LeadUnit.Weeks)
        assertEquals(4 * 10080, lead.minutes, "calendars remind four weeks ahead at most")
    }

    @Test
    fun aDayIsChosenKnowingWhatIsOnIt() {
        val window = window()
        window.click("new-event")
        window.slide()
        window.tap("edit-start-day")
        window.screenshot(java.io.File("build/calendar/day-picker.png"))
        // Months ahead of what the pages have read, the picker still knows.
        val far = CalendarDate(2027, 10, 1)
        assertEquals(emptyList(), titles(far.epochDay))
        repeat(10) { window.tap("next-month") }
        assertTrue(window.shows("October 2027"))
        assertTrue((0 until far.lengthOfMonth).any { titles(far.epochDay + it).isNotEmpty() })
    }

    @Test
    fun anEventIsWrittenAndRingsInTheClock() {
        val window = window()
        window.click("new-event")
        window.slide()
        assertTrue(window.shows("New event"))
        window.type("Pack the bag")
        window.tap("edit-start-day")
        window.clickText("9")
        window.advance(300)
        window.tap("edit-start-day")
        window.tap("edit-start-time")
        window.turn("hour", 7 - (WallTime.ofDay(model.editor!!.draft.start) / 60).toInt())
        window.turn("minute", 30)
        window.advance(300)
        window.tap("edit-start-time")
        window.tap("edit-ring")
        window.clickText("At the time")
        window.advance(300)
        window.tap("edit-save")
        window.slide()
        assertEquals(CalendarDate(2026, 12, 9).epochDay, model.day)
        val event = model.on(model.day).single { it.title == "Pack the bag" }
        assertEquals(7 * 60 + 30, WallTime.ofDay(event.start))
        assertEquals(60, event.end - event.start, "the end came along")
        val alarm = platform.rings.single()
        assertEquals(CalendarRings.link(event.id, event.start), alarm.link)
        assertEquals(Triple(model.day, 7, 30), Triple(alarm.date, alarm.hour, alarm.minute))

        // The clock shows it, apart from its own alarms.
        val clock = ClockModel(SettingsStore.inMemory(), time, RecordedClockPlatform(), RecordedNotifications())
        clock.setLinked(platform.rings)
        val clockWindow = HeadlessWindow(390, 800, clock = window.clock) { ClockView(clock) }
        clockWindow.advance(0)
        assertTrue(clockWindow.shows("From the calendar"))
        assertTrue(clockWindow.shows("Pack the bag"))
        assertTrue(clockWindow.shows("Alarm in 6 d 21 h"), clockWindow.find { it.text != null }.joinToString { it.text!! })
        clockWindow.dispose()
        clock.release()

        // Deleted, it does not ring either.
        model.open(event)
        window.slide()
        window.tap("event-delete")
        window.tap("confirm-action")
        window.slide()
        assertFalse("Pack the bag" in titles(event.firstDay))
        assertEquals(emptyList(), platform.rings)
        assertFalse(model.rings.any)
    }

    @Test
    fun anEventHasAColourOfItsOwn() {
        val window = window()
        window.click("new-event")
        window.slide()
        window.type("Flight")
        val calendars = model.calendar(model.editor!!.draft.calendar)!!.color
        assertTrue(window.shows("The calendar's"))
        window.tap("edit-color")
        assertTrue(window.find { it.key == "color-dc143c" }.any())
        // Back closes the colours, not the event.
        window.window.back()
        window.advance(300)
        assertFalse(window.find { it.key == "color-dc143c" }.any())
        assertTrue(model.editor != null)
        window.tap("edit-color")
        window.tap("color-dc143c")
        assertTrue(window.shows("Red"))
        window.tap("edit-save")
        window.slide()
        val event = model.on(model.day).single { it.title == "Flight" }
        assertEquals(0xDC143C, event.color)
        assertEquals(0xDC143C, model.colorOf(event))

        // And its calendar's again.
        model.open(event)
        window.slide()
        window.tap("event-edit")
        window.slide()
        assertTrue(window.shows("Red"))
        window.tap("edit-color")
        window.tap("color-calendar")
        window.tap("edit-save")
        window.slide()
        assertEquals(calendars, model.colorOf(model.on(event.firstDay).single { it.title == "Flight" }))
    }

    @Test
    fun aReminderHasAMomentAndNoEnd() {
        val window = window()
        window.tap("more")
        window.tap("menu-reminder")
        window.slide()
        assertTrue(window.shows("New reminder"))
        assertFalse(window.shows("Ends"))
        window.type("Water the plants")
        window.tap("edit-save")
        window.slide()
        val saved = model.on(today).single { it.title == "Water the plants" }
        assertTrue(saved.isReminder)
        assertEquals(10 * 60, WallTime.ofDay(saved.start), "the next full hour")
    }

    @Test
    fun aRepeatingEventAsksWhichTimesAreMeant() {
        val window = window()
        window.clickText("Databases")
        window.slide()
        assertTrue(window.shows("Every week on Wed"))
        window.tap("event-edit")
        window.slide()
        window.tap("edit-title")
        window.type(" (moved)")
        window.tap("edit-save")
        window.tap("scope-one")
        window.slide()
        assertTrue(model.on(today).any { it.title.contains("moved") })
        assertTrue("Databases" in titles(today + 7))
        assertEquals(CalendarScreen.Event(model.on(today).first { it.title.contains("moved") }.id, today * WallTime.DAY + 11 * 60), model.nav.top)

        window.tap("back")
        window.slide()
        window.tap("day-${today + 7}")
        window.clickText("Databases")
        window.slide()
        window.tap("event-delete")
        // There is no trash for events: the focus is on "Cancel", and Enter deletes none of them.
        window.window.keyDown(Keys.Enter)
        window.slide()
        assertFalse(window.shows("Delete which?"))
        assertTrue("Databases" in titles(today + 7))
        window.tap("event-delete")
        window.tap("scope-following")
        window.slide()
        assertFalse("Databases" in titles(today + 7))
        assertTrue("Databases" in titles(today - 7))
    }

    @Test
    fun whatWasWrittenIsNotThrownAwayWithoutAQuestion() {
        val window = window()
        window.click("new-event")
        window.slide()
        window.tap("edit-cancel")
        window.slide()
        assertEquals(CalendarScreen.Pages, model.nav.top, "nothing written, nothing asked")
        window.click("new-event")
        window.slide()
        window.type("Half")
        window.tap("edit-cancel")
        assertTrue(window.shows("Discard this event?"))
        window.tap("confirm-action")
        window.slide()
        assertEquals(CalendarScreen.Pages, model.nav.top)
    }

    @Test
    fun theMonthsNameLeadsToAnyMonthAndDay() {
        val window = window()
        fun tap(key: String) {
            window.tap(key)
            window.slide()
        }
        tap("go-to")
        tap("next-year")
        tap("month-6")
        assertEquals(CalendarDate(2027, 6, 1).epochDay, model.day)
        assertTrue(window.shows("Jun 2027"))
        assertTrue(window.find { it.key == "go-to-box" }.isEmpty(), "it closes with the choice")
        // Back in this month today is chosen, as after a swipe.
        tap("go-to")
        tap("title")
        tap("year-2026")
        tap("month-12")
        assertEquals(today, model.day)
        // The week and the day go to a day; back closes the box and nothing else.
        tap("tab-day")
        tap("go-to")
        assertTrue(window.window.back())
        window.slide()
        assertEquals(today, model.day)
        tap("go-to")
        tap("title")
        tap("month-2")
        tap("day-28")
        assertEquals(CalendarDate(2026, 2, 28).epochDay, model.day)
        tap("tab-list")
        assertTrue(window.find { it.key == "go-to" }.isEmpty(), "a list of what comes is nowhere else")
    }

    @Test
    fun backClosesTheOpenPickerBeforeTheEvent() {
        val window = window()
        window.click("new-event")
        window.slide()
        for (value in listOf("edit-start-day", "edit-start-time", "edit-end-day", "edit-end-time")) {
            window.tap(value)
            assertNotNull(model.editor?.picking, value)
            assertTrue(window.window.back())
            window.slide()
            assertNull(model.editor?.picking, value)
            assertEquals(CalendarScreen.Edit, model.nav.top, value)
            assertFalse(window.shows("Discard this event?"), value)
        }
        // Escape is the same back on a computer.
        window.tap("edit-start-day")
        window.window.keyDown(Keys.Escape)
        window.slide()
        assertNull(model.editor?.picking)
        assertEquals(CalendarScreen.Edit, model.nav.top)
        // The cross is about the event, and nothing was written.
        window.tap("edit-start-day")
        window.tap("edit-cancel")
        window.slide()
        assertEquals(CalendarScreen.Pages, model.nav.top)
    }

    @Test
    fun backClosesTheDayARepeatEndsOnBeforeItAsks() {
        val window = window()
        window.click("new-event")
        window.slide()
        window.type("Choir")
        model.editor!!.repeatBy(RepeatUnit.Week)
        model.editor!!.repeatUntil(today + 70)
        window.advance(300)
        model.editor!!.pick(Picking.Until)
        window.advance(300)
        window.window.back()
        window.advance(300)
        assertNull(model.editor?.picking)
        assertFalse(window.shows("Discard this event?"))
        window.window.back()
        window.advance(300)
        assertTrue(window.shows("Discard this event?"), "the next one is about the event")
        assertEquals("Choir", model.editor?.draft?.title)
    }

    @Test
    fun anotherAppsEventWaitsUntilTheCalendarsAreRead() {
        granted = false
        val window = window()
        // An event to add, as Android's ACTION_INSERT brings it: the editor opens with it, saved is nothing yet.
        val start = (today + 1) * WallTime.DAY + 15 * 60
        model.whenLoaded { model.create(EventDraft(title = "Concert", start = start, end = start + 120)) }
        assertNull(model.editor)
        window.tap("access-allow")
        window.slide()
        assertEquals("Concert", model.editor?.draft?.title)
        assertEquals("personal", model.editor?.draft?.calendar)
        assertFalse("Concert" in titles(today + 1))
        // And one to show, which names no time: the next one it takes place at.
        model.openEvent("e6", null)
        window.slide()
        assertTrue(window.shows("Databases"))
        assertEquals(CalendarScreen.Event("e6", today * WallTime.DAY + 11 * 60), model.nav.top)
    }

    @Test
    fun theHoursTakeATapAndTurnTheWeeks() {
        val window = window()
        window.tap("tab-week")
        assertTrue(window.shows("49"), "the week's number")
        assertNotNull(window.boundsOf("block-e6-${today * WallTime.DAY + 11 * 60}"))
        window.tap("open-${today + 1}")
        assertEquals(CalendarPage.Day, model.page)
        assertEquals(today + 1, model.day)
        assertTrue(window.shows("Tomorrow · Thursday, 3 December"))
        // Below the last lesson nothing is in the way: 13:00 is five hours under 8:00.
        val eight = window.boundsOf("block-e7-${(today + 1) * WallTime.DAY + 8 * 60}")!!
        window.click(eight.x + 40f, eight.y + 5 * 56f + 10f)
        window.slide()
        assertEquals((today + 1) * WallTime.DAY + 13 * 60, model.editor?.draft?.start)
    }

    @Test
    fun theSearchFindsPlacesAndWhatWas() {
        val window = window()
        window.tap("search")
        window.slide()
        window.type("salz")
        window.advance(300)
        assertTrue(window.shows("Weekend in Salzburg"))
        model.query = "football"
        window.advance(300)
        assertEquals(1, model.hits.size, "a series once")
        assertTrue(model.hits.single().firstDay >= today)
        model.query = "nothing like it"
        window.advance(300)
        assertTrue(window.shows("No event matches."))
    }

    @Test
    fun calendarsAreSwitchedOffAndStayOff() {
        val window = window()
        window.tap("more")
        window.tap("menu-calendars")
        window.slide()
        assertTrue(window.shows("Only to read"))
        window.tap("show-school")
        assertFalse("Databases" in titles(today))
        val again = CalendarModel(source, asker, time, settings, platform)
        assertFalse(again.shows(model.calendars.first { it.id == "school" }))
        again.release()
    }

    @Test
    fun nothingIsReadBeforeItIsAllowed() {
        granted = false
        val window = window()
        assertFalse(model.loaded)
        assertTrue(window.shows("Your calendar"))
        assertFalse(window.find { it.text == "Databases" }.any())
        window.tap("access-allow")
        window.advance(0)
        assertTrue(model.loaded)
        assertTrue(window.shows("Databases"))
    }

    @Test
    fun withoutThePhonesCalendarsItSaysSo() {
        granted = false
        // As Android's: nothing to read and nobody to tell of changes until it is allowed.
        val phone = object : CalendarSource by source {
            override suspend fun calendars() = if (granted) source.calendars() else emptyList()
            override suspend fun events(from: Long, to: Long) = if (granted) source.events(from, to) else emptyList()
            override fun observe(onChange: () -> Unit) = if (granted) source.observe(onChange) else Subscription {}
        }
        val own = MemoryCalendars(listOf(CalendarInfo("server", "Mine", 0x2E8B57, "anna on example.org")))
        fun open() = CalendarModel(JoinedCalendars(phone, own), asker, time, settings, platform, hasOwn = { true })
        var app = open()
        fun show() = HeadlessWindow(390, 800, clock = VirtualClock()) { CalendarView(app, calendarThemes(ThemeMode.Light)) }.also {
            host?.dispose(); host = it
            it.advance(0); app.resume(); it.advance(0)
        }
        fun HeadlessWindow.picture(name: String) = screenshot(java.io.File("build/$name.png").apply { parentFile.mkdirs() })
        var window = show()
        assertEquals(1, window.find { it.key == "phone-missing-close" }.size)
        window.picture("calendar-phone-missing")

        // Closed it stays closed, but the list of calendars still says it.
        window.tap("phone-missing-close")
        assertTrue(window.find { it.key == "phone-missing-close" }.isEmpty())
        app.release(); app = open(); window = show()
        assertTrue(window.find { it.key == "phone-missing-close" }.isEmpty())
        window.tap("more"); window.tap("menu-calendars")
        window.slide()
        window.picture("calendar-phone-missing-list")
        window.tap("allow-phone")
        window.advance(0)
        assertTrue(window.find { it.key == "allow-phone" }.isEmpty())
        assertTrue(app.calendars.any { it.name == "Personal" } && app.calendars.any { it.name == "Mine" })

        // From now on it follows the phone's calendars, not only from the next start.
        runBlocking { source.save(EventDraft(null, "personal", "By another app", today * WallTime.DAY + 600, today * WallTime.DAY + 660)) }
        window.advance(0)
        assertTrue(app.on(today).any { it.title == "By another app" })

        // Taken away later, it is said again.
        granted = false
        app.pause(); app.resume()
        window.advance(400)
        assertTrue(app.noticesPhone)
        app.release()
    }

    @Test
    fun aFileIsAddedToACalendar() {
        fun event(uid: String, title: String, day: Int) =
            "BEGIN:VEVENT\r\nUID:$uid\r\nSUMMARY:$title\r\nDTSTART:202612${day}T080000Z\r\nDTEND:202612${day}T090000Z\r\nEND:VEVENT\r\n"
        fun file(name: String, events: String) = PickedFile(name, null) { "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n${events}END:VCALENDAR\r\n".encodeToByteArray() }
        val window = window()
        fun pick(file: PickedFile) {
            picks = listOf(file)
            val before = model.importing
            window.click("more")
            window.advance(300)
            window.click("menu-file")
            // The file is read on a thread of its own.
            for (i in 0..200) if ((model.importing === before || model.importing?.there == null) && model.problem == null) { Thread.sleep(5); window.advance(0) }
            window.slide()
        }

        pick(file("exams.ics", event("a", "Maths exam", 10) + event("b", "Physics exam", 11)))
        assertTrue(window.shows("Maths exam") && window.shows("Physics exam"))
        window.clickText("Add 2")
        window.slide()
        assertEquals(listOf(CalendarScreen.Pages), model.nav.stack)
        assertEquals(CalendarDate(2026, 12, 10).epochDay, model.day)
        assertTrue(window.shows("Maths exam"), "the day of the first one")
        assertEquals("2 events were added to Personal.", model.problem)
        window.advance(5_500)
        assertNull(model.problem)

        // The same file with one more: only that one is new.
        pick(file("exams.ics", event("a", "Maths exam", 10) + event("b", "Physics exam", 11) + event("c", "Art exam", 14)))
        assertEquals(listOf("Art exam"), model.importing!!.new.map { it.event.title })
        window.clickText("Add")
        window.slide()
        assertEquals(1, model.on(CalendarDate(2026, 12, 10).epochDay).count { it.title == "Maths exam" })
        assertEquals("The event was added to Personal.", model.problem)
        model.problem = null
        window.advance(500)

        model.importFile("page.html") { "<html>".encodeToByteArray() }
        for (i in 0..200) if (model.problem == null) { Thread.sleep(5); window.advance(0) }
        assertEquals("page.html is not a calendar file.", model.problem)
    }
}
