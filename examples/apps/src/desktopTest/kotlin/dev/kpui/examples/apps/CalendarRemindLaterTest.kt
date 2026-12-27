package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.calendar.CalendarInfo
import dev.kpui.examples.apps.calendar.CalendarNotes
import dev.kpui.examples.apps.calendar.CalendarReminders
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.RemindLater
import dev.kpui.examples.apps.calendar.TaskState
import dev.kpui.examples.apps.calendar.WallTime
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W12 of APPS-ROADMAP.md: a reminder that the user put off comes once more. */
class CalendarRemindLaterTest {
    private val today = CalendarDate(2026, 12, 2).epochDay
    private fun at(day: Long, hour: Int, minute: Int = 0) = day * WallTime.DAY + hour * 60 + minute

    private val settings = SettingsStore.inMemory()
    private val later = RemindLater(settings)
    private val calendars = MemoryCalendars(
        listOf(CalendarInfo("personal", "Personal", 0x2E8B57, "This phone", tasks = true), CalendarInfo("work", "Work", 0x4169E1, "This phone")),
        now = { at(today, 9) },
    )

    private suspend fun event(title: String, start: Long, vararg notify: Int, calendar: String = "personal", allDay: Boolean = false, task: TaskState? = null) =
        calendars.save(EventDraft(null, calendar, title, start, if (task != null) start else start + 60, allDay, notify = notify.toList(), task = task))!!

    private fun link(id: String, start: Long) = CalendarRings.link(id, start)

    // A round of the reminders, as the phone and the computer run them: what is shown, and when the next one is.
    private suspend fun round(last: Long, now: Long, hidden: Set<String> = emptySet()) =
        CalendarReminders.round(calendars, last, now, hidden, RemindLater(settings)).let { round -> round.now.map { it.title } to round.next }

    @Test
    fun theButtonSaysHowLong() = runBlocking {
        event("Dentist", at(today, 14), 15)
        event("Trip", today * WallTime.DAY, 0, allDay = true)
        event("Dishes", at(today, 19), 0, task = TaskState())
        fun buttons(title: String) = runBlocking { (calendars.events(today, today) + calendars.tasks()).first { it.title == title } }
            .let { CalendarNotes.of(it, today, true).actions.map { action -> action.label to RemindLater.asked(action.id) } }
        assertEquals(listOf("Remind in 10 min" to 10), buttons("Dentist"))
        assertEquals(listOf("Remind in an hour" to 60), buttons("Trip"))
        assertEquals(listOf("Done" to null, "Remind in an hour" to 60), buttons("Dishes"))
        for (other in listOf(null, "", "done", "later", "later0", "later-5", "later1441", "laterx", "10")) assertNull(RemindLater.asked(other), other)
        assertEquals(1440, RemindLater.asked("later1440"))
    }

    @Test
    fun aReminderThatIsPutOffComesOnceMore() = runBlocking {
        val id = event("Dentist", at(today, 14), 15)
        assertEquals(listOf("Dentist") to null, round(at(today, 13), at(today, 13, 45)))
        later.add(link(id, at(today, 14)), at(today, 13, 55))
        assertTrue(later.any)
        assertEquals(emptyList<String>() to at(today, 13, 55), round(at(today, 13, 45), at(today, 13, 50)), "the next round is for it")
        assertEquals(listOf("Dentist") to null, round(at(today, 13, 50), at(today, 13, 55)))
        assertFalse(later.any)
        assertEquals(emptyList<String>() to null, round(at(today, 13, 55), at(today, 14, 30)), "once")

        // Put off twice, it has the later time alone; a round that comes late shows it all the same.
        later.add(link(id, at(today, 14)), at(today, 14, 5))
        later.add(link(id, at(today, 14)), at(today, 14, 15))
        assertEquals(at(today, 14, 15), later.next)
        assertEquals(emptyList<String>() to at(today, 14, 15), round(at(today, 14), at(today, 14, 10)))
        assertEquals(listOf("Dentist") to null, round(at(today, 14, 10), at(today, 16)))
    }

    @Test
    fun itComesOnceWhereTheEventRemindsAtTheSameMinute() = runBlocking {
        val id = event("Dentist", at(today, 14), 15, 5)
        later.add(link(id, at(today, 14)), at(today, 13, 55))
        assertEquals(listOf("Dentist") to null, round(at(today, 13, 45), at(today, 13, 55)))
    }

    @Test
    fun whatChangedMeanwhileStaysQuiet() = runBlocking {
        val moved = event("Moved", at(today, 14), 0)
        val deleted = event("Deleted", at(today, 14), 0)
        val hidden = event("Hidden", at(today, 14), 0, calendar = "work")
        val done = event("Done", at(today, 14), 0, task = TaskState())
        val old = event("Old", at(today, 14), 0)
        val there = event("There", at(today, 14), 0)
        val nowhere = event("No day", at(today, 14), 0, task = TaskState(dated = false))
        for (id in listOf(moved, deleted, hidden, done, there, nowhere)) later.add(link(id, at(today, 14)), at(today, 14, 10))
        later.add(link(old, at(today, 14)), at(today - 1, 14))
        later.add("no link", at(today, 14, 10))
        calendars.save(calendars.draft(moved, at(today, 14))!!.let { it.copy(start = it.start + 60, end = it.end + 60) })
        calendars.delete(deleted, at(today, 14))
        calendars.tick(done, true)
        // The moved one reminds at its new time, by itself.
        assertEquals(listOf("There", "No day") to at(today, 15), round(at(today, 14), at(today, 14, 10), hidden = setOf("work")))
        assertFalse(later.any, "none of them comes back")
    }

    @Test
    fun aCalendarThatAnotherProgramRemindsOfIsLookedUpToo() = runBlocking {
        val id = event("Dentist", at(today, 14), 15)
        later.add(link(id, at(today, 14)), at(today, 13, 55))
        val none = MemoryCalendars()
        val round = CalendarReminders.round(none, at(today, 13, 45), at(today, 13, 55), later = later, laterIn = calendars)
        assertEquals(listOf("Dentist"), round.now.map { it.title })
        // What is in the settings from elsewhere does no harm.
        val odd = RemindLater(SettingsStore.inMemory(mapOf("later" to "x\ty\n12\n\n${at(today, 13)}\t$id@x")))
        assertEquals(emptyList(), odd.due(calendars, at(today, 14)))
        assertFalse(odd.any)
    }
}
