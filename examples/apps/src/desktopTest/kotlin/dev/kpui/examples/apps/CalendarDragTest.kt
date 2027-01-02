package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarInfo
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarScreen
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.RecordedCalendarPlatform
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.RepeatUnit
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.nio.file.Files
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Moving, stretching and drawing events in the hours of a week and a day. */
class CalendarDragTest {
    // Wednesday, 2 December 2026, 9:41 UTC.
    private val today = CalendarDate(2026, 12, 2).epochDay
    private val time = SetClockTime((today * WallTime.DAY + 9 * 60 + 41) * 60_000L, TimeZone.getTimeZone("UTC"))
    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            PermissionAnswer((request as PermissionRequest).permissions.associateWith { PermissionState.Granted }) as A
        override suspend fun openSettings() {}
    }
    private var model = model(MemoryCalendars.sample(today))
    private var window: HeadlessWindow? = null

    private fun model(source: CalendarSource) = CalendarModel(source, asker, time, SettingsStore.inMemory(), RecordedCalendarPlatform())

    @AfterTest
    fun close() {
        window?.dispose()
        model.release()
    }

    private fun window(page: CalendarPage, width: Int = 390, height: Int = 800): HeadlessWindow {
        val shown = HeadlessWindow(width, height, clock = VirtualClock()) { CalendarView(model) }
        window = shown
        shown.renderFrame()
        model.resume()
        shown.advance(100)
        model.openPage(page)
        shown.comeToRest()
        return shown
    }

    /** Lets what moves come to rest, with a frame before and one after for what is measured in between. */
    private fun HeadlessWindow.comeToRest() {
        for (i in 0..1) {
            renderFrame()
            advance(600)
        }
        renderFrame()
    }

    private fun event(title: String, day: Long): CalendarEvent = model.on(day).first { it.title == title }
    private fun hours(title: String, day: Long) = event(title, day).let { WallTime.ofDay(it.start) to WallTime.ofDay(it.end) }
    private fun HeadlessWindow.block(title: String, day: Long): Rect = event(title, day).let { boundsOf("block-${it.id}-${it.start}") }

    private fun Rect.at(part: Float) = Point(x + width / 2f, y + height * part)

    private fun HeadlessWindow.press(at: Point, millis: Long = 600) {
        window.touchDown(0, at.x, at.y, 100_000)
        advance(millis)
        renderFrame()
    }

    private fun HeadlessWindow.move(to: Point) {
        window.touchMove(0, to.x, to.y, 101_000)
        advance(20)
        renderFrame()
    }

    private fun HeadlessWindow.lift(at: Point) {
        window.touchUp(0, at.x, at.y, 102_000)
        comeToRest()
    }

    /** Rests a finger on [from], drags it by ([dx], [dy]) and lets go. */
    private fun HeadlessWindow.carry(from: Point, dx: Float, dy: Float) {
        press(from)
        val to = Point(from.x + dx, from.y + dy)
        move(Point(from.x + dx / 2f, from.y + dy / 2f))
        move(to)
        lift(to)
    }

    private fun HeadlessWindow.mouse(from: Point, dx: Float, dy: Float) {
        window.mouseDown(from.x, from.y)
        window.mouseMove(from.x + dx / 2f, from.y + dy / 2f)
        advance(20)
        window.mouseMove(from.x + dx, from.y + dy)
        advance(20)
        window.mouseUp(from.x + dx, from.y + dy)
        comeToRest()
    }

    @Test
    fun aRestingFingerMovesAnEventByQuartersOfAnHourAndUndoBringsItBack() {
        val window = window(CalendarPage.Day)
        val was = hours("Dentist", today)
        val from = window.block("Dentist", today).at(0.3f)
        window.press(from)
        assertFalse(window.shows("15:30"))
        // An hour and four minutes: 56 px are an hour.
        window.move(Point(from.x, from.y + 60f))
        assertEquals(was, hours("Dentist", today), "nothing is written before it is let go")
        assertTrue(window.find { it.text.orEmpty().contains("15:30") }.isNotEmpty(), "but shown")
        window.lift(Point(from.x, from.y + 60f))
        assertEquals(15 * 60 + 30 to 16 * 60 + 15, hours("Dentist", today))
        assertTrue(window.shows("Moved to Wed, 2 Dec, 15:30."), model.problem.orEmpty())
        assertEquals(CalendarScreen.Pages, model.nav.top)
        window.clickText("Undo")
        window.comeToRest()
        assertEquals(was, hours("Dentist", today))
    }

    @Test
    fun aFingerThatMovesAtOnceScrollsAndOneThatOnlyRestsOpens() {
        val window = window(CalendarPage.Day)
        val was = hours("Dentist", today)
        val before = window.block("Dentist", today)
        val at = before.at(0.3f)
        window.drag(at.x, at.y, at.x, at.y - 80f, holdMillis = 200)
        window.comeToRest()
        assertEquals(was, hours("Dentist", today))
        assertTrue(window.block("Dentist", today).y < before.y - 40f)
        assertNull(model.problem)

        val there = window.block("Dentist", today).at(0.3f)
        window.press(there)
        window.lift(there)
        assertEquals("Dentist", model.opened?.title)
    }

    @Test
    fun theMouseMovesAnEventToAnotherDayOfTheWeek() {
        val window = window(CalendarPage.Week, 1000, 800)
        val from = window.block("Dentist", today).at(0.3f)
        // The dentist stands beside the study group in half of the day's width.
        window.mouse(from, window.block("English", today).width + 2f, 0f)
        assertTrue(model.on(today).none { it.title == "Dentist" })
        assertEquals(14 * 60 + 30 to 15 * 60 + 15, hours("Dentist", today + 1))
        // Far beyond the week it stays in it.
        window.mouse(window.block("Dentist", today + 1).at(0.3f), 2_000f, 0f)
        assertEquals(14 * 60 + 30 to 15 * 60 + 15, hours("Dentist", today + 4))
    }

    @Test
    fun theLowerEdgeIsTheEnd() {
        val window = window(CalendarPage.Day, 700, 800)
        val block = window.block("Study group", today)
        window.mouse(Point(block.x + 20f, block.y + block.height - 3f), 0f, 56f)
        assertEquals(14 * 60 to 17 * 60, hours("Study group", today))
        assertTrue(window.shows("Ends at 17:00 now."))
        // A finger has a wider strip to hold; the end never comes before the start. The message
        // goes first: it floats above the tabs, over the evening's hours.
        model.problem = null
        val now = window.block("Study group", today)
        window.carry(Point(now.x + 20f, now.y + now.height - 15f), 0f, -168f)
        assertEquals(14 * 60 to 14 * 60 + 15, hours("Study group", today))
    }

    @Test
    fun aSeriesAsksWhichTimesAndStaysWithoutAnAnswer() {
        val window = window(CalendarPage.Day)
        val was = hours("English", today)
        window.carry(window.block("English", today).at(0.3f), 0f, 56f)
        assertTrue(window.shows("Move which?"))
        assertEquals(was, hours("English", today))
        window.click("scope-cancel")
        window.comeToRest()
        assertEquals(was, hours("English", today))

        window.carry(window.block("English", today).at(0.3f), 0f, 56f)
        window.click("scope-all")
        window.comeToRest()
        assertEquals(was.first + 60, hours("English", today).first)
        assertEquals(was.first + 60, hours("English", today + 7).first)
        window.clickText("Undo")
        window.comeToRest()
        assertEquals(was, hours("English", today))
        assertEquals(was, hours("English", today + 7))
        assertEquals(was, hours("English", today - 7))

        window.carry(window.block("English", today).at(0.3f), 0f, 56f)
        window.click("scope-one")
        window.comeToRest()
        assertEquals(was.first + 60, hours("English", today).first)
        assertEquals(was, hours("English", today + 7))
        window.clickText("Undo")
        window.comeToRest()
        assertEquals(was, hours("English", today))
    }

    @Test
    fun aNewEventIsDrawn() {
        val window = window(CalendarPage.Day)
        val day = window.boundsOf("hours-$today")
        // From 16:18, where nothing is, up by an hour: it ends with the quarter it was begun in.
        window.carry(Point(day.x + 30f, day.y + 16.3f * 56f), 0f, -56f)
        assertEquals(CalendarScreen.Edit, model.nav.top)
        val draft = model.editor!!.draft
        assertEquals(15 * 60 + 15 to 16 * 60 + 30, WallTime.ofDay(draft.start) to WallTime.ofDay(draft.end))
        assertTrue(model.editor!!.isNew)
    }

    @Test
    fun theHoursScrollAlongNearTheEdge() {
        val window = window(CalendarPage.Day)
        val from = window.block("Dentist", today).at(0.3f)
        window.press(from)
        val low = Point(from.x, 800f - 90f)
        window.move(low)
        repeat(200) { window.advance(16); window.renderFrame() }
        window.lift(low)
        assertTrue(event("Dentist", today).start >= today * WallTime.DAY + 21 * 60, "it went on while the finger rested: ${hours("Dentist", today)}")
    }

    @Test
    fun whatCannotBeWrittenToStays() {
        val window = window(CalendarPage.Week, 1000, 800)
        val holiday = (today - 2..today + 60).firstNotNullOf { day -> model.on(day).firstOrNull { it.calendar == "holidays" } }
        model.show(holiday.firstDay)
        window.comeToRest()
        window.mouse(window.boundsOf("block-${holiday.id}-${holiday.start}").at(0.5f), 130f, 0f)
        assertEquals(holiday, model.on(holiday.firstDay).first { it.id == holiday.id })
        assertNull(model.editor)
    }

    @Test
    fun wholeDaysMoveAboveTheHours() {
        val window = window(CalendarPage.Week, 1000, 800)
        val day = today - 2 + 12
        model.show(day)
        window.comeToRest()
        val event = event("Weekend in Salzburg", day)
        val block = window.find { it.key == "block-${event.id}-${event.start}" }.minBy { it.bounds.x }.bounds
        window.mouse(block.at(0.5f), -2f * (block.width + 2f), 0f)
        assertEquals(day - 2, event("Weekend in Salzburg", day - 1).firstDay)
        assertEquals(day - 1, event("Weekend in Salzburg", day - 1).lastDay)
        assertTrue(window.shows("Moved to Thu, 10 Dec."), model.problem.orEmpty())
    }

    @Test
    fun aSeriesInFilesMovesAndComesBack() {
        val folder = Files.createTempDirectory("kpui-drag").toFile()
        try {
            for (scope in EditScope.entries) {
                model.release()
                val store = StoredCalendars(JavaFolder(File(folder, scope.name)), { TimeZone.getTimeZone("UTC") }, { 1_796_000_000_000L }, Dispatchers.Unconfined, CalendarInfo("", "Personal", 0x2E8B57))
                model = model(store)
                val window = window(CalendarPage.Day)
                val first = (today - 14) * WallTime.DAY + 15 * 60
                val calendar = model.calendars.single().id
                runBlocking { store.save(EventDraft(null, calendar, "Piano", first, first + 60, repeat = Repeat(RepeatUnit.Week, count = 6))) }
                model.load()
                window.comeToRest()
                window.carry(window.block("Piano", today).at(0.3f), 0f, 56f)
                window.click("scope-${scope.name.lowercase()}")
                window.comeToRest()
                fun starts() = listOf(-14L, -7, 0, 7, 21).map { hours("Piano", today + it).first / 60 }
                val moved = when (scope) {
                    EditScope.One -> listOf(15, 15, 16, 15, 15)
                    EditScope.Following -> listOf(15, 15, 16, 16, 16)
                    EditScope.All -> List(5) { 16 }
                }
                assertEquals(moved, starts(), "$scope")
                window.clickText("Undo")
                window.comeToRest()
                assertEquals(List(5) { 15 }, starts(), "$scope taken back")
                assertTrue(model.on(today + 28).none { it.title == "Piano" }, "$scope, and no more of them than before")
                window.dispose()
            }
        } finally {
            folder.deleteRecursively()
        }
    }
}
