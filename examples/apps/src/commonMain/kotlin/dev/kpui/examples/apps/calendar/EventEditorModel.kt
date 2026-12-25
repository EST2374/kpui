package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate
import dev.kpui.DatePart
import dev.kpui.Entity

/** Which of the editor's dates and times is open to be picked, or its colour. */
enum class Picking { StartDay, StartTime, EndDay, EndTime, Until, Color }

/** What the editor writes: something that takes a while, a moment to remind of, or something to tick off. */
enum class EventKind(val label: String) { Event("Event"), Reminder("Reminder"), Task("Task") }

/** What the repeat's end is counted by. */
enum class RepeatEnd(val label: String) { Never("Never"), OnDay("On a day"), After("After some times") }

/**
 * The editor of one event or reminder: what [original] becomes. It keeps what is asked for in
 * order as it changes: an end never before the start, a week's days always with the day it
 * starts on.
 *
 * @param originalRing how many minutes before the event the clock rings, or `null`.
 */
class EventEditorModel(
    val original: EventDraft,
    private val originalRing: Int?,
    private val calendar: CalendarModel,
) : Entity() {
    /** The event as it is written so far. */
    var draft: EventDraft by state(original)
        private set

    /** How many minutes before the start the clock rings, or `null`. */
    var ring: Int? by state(originalRing)

    /** What is written. */
    var kind: EventKind by state(if (original.task != null) EventKind.Task else if (original.isReminder) EventKind.Reminder else EventKind.Event)
        private set

    /** What a new one can be: tasks only where something keeps them. */
    val kinds: List<EventKind> get() = if (calendar.keepsTasks) EventKind.entries else EventKind.entries - EventKind.Task

    /** Whether it has a moment, or a day, and no end. */
    val reminder: Boolean get() = kind != EventKind.Event

    /** Whether it is on a day: everything but a task that is due on none. */
    val dated: Boolean get() = draft.task?.dated != false

    /** The date or time open to be picked. */
    var picking: Picking? by state(null)
        private set

    /** What the open date picker shows to choose from, such as the years on the way to a birthday. */
    var part: DatePart by state(DatePart.Days)

    /** The month the open date picker shows. */
    var month: CalendarDate by state(CalendarDate.ofEpochDay(WallTime.day(original.start)))

    // Start and end as they were when the end's time was opened to be picked.
    private var spanBefore = 0L..0L

    /** Whether it is being written, so that a second tap on "Save" does nothing. */
    var saving: Boolean by state(false)
        private set

    /** Why it was not saved, or `null`. */
    var problem: String? by state(null)
        private set

    /** What the title says of when it is, "Dentist Friday 15:30", to be taken over with [take]; or `null`. */
    var suggestion: QuickEntry? by state(null)
        private set

    /** The last [suggestion] there was, which is still seen while it goes. */
    var suggested: QuickEntry? by state(null)
        private set

    val isNew: Boolean get() = original.id == null

    /** Whether anything differs from what was opened, which leaving would lose. */
    val changed: Boolean get() = draft != original || ring != originalRing

    /** The first and the last epoch day, as the editor writes them. */
    val firstDay: Long get() = WallTime.day(draft.start)
    val lastDay: Long get() = if (draft.allDay) WallTime.day(draft.end - 1).coerceAtLeast(firstDay) else WallTime.day(draft.end)

    // The times to go back to when "All day" is switched off again.
    private var timeOfDay = if (original.allDay) 9 * 60 else WallTime.ofDay(original.start)
    private var length = if (original.allDay || original.isReminder) 60L else original.end - original.start

    /** Writes the title, and reads what it says of the time ([suggestion]). */
    fun setTitle(text: String) {
        draft = draft.copy(title = text.replace('\n', ' '))
        // A title that came with the event is one, whatever it says: "Flight 10:30".
        suggestion = if (draft.title == original.title) null else QuickEntry.read(draft.title, calendar.today, places = draft.location.isBlank())
        suggestion?.let { suggested = it }
    }
    fun setLocation(text: String) { draft = draft.copy(location = text.replace('\n', ' ')) }
    fun setNotes(text: String) { draft = draft.copy(notes = text) }

    /** Shows it in [color], or in its calendar's with `null`. */
    fun setColor(color: Int?) { draft = draft.copy(color = color) }

    /** Puts it into the calendar [id]; only a new event can choose, since no store moves one. */
    fun setCalendar(id: String) { if (isNew) draft = draft.copy(calendar = id) }

    /** Makes it a [kind]: an event is an hour long, or as long as it was. */
    fun make(kind: EventKind) {
        val before = this.kind
        if (kind == before) return
        if (!dated) setDated(true)
        this.kind = kind
        picking = null
        // Each is kept where such a thing can be, and stays where it is when it can.
        val there = if (kind == EventKind.Task) calendar.taskCalendars else calendar.writable
        draft = draft.copy(
            task = if (kind == EventKind.Task) TaskState() else null,
            calendar = draft.calendar.takeIf { id -> there.any { it.id == id } && (kind == EventKind.Task) == (before == EventKind.Task) } ?: calendar.usual(kind),
        )
        if ((kind != EventKind.Event) != (before != EventKind.Event)) makeMoment(kind != EventKind.Event)
    }

    /** Lets a task be due on a day, or on none. */
    fun setDated(on: Boolean) {
        val now = draft
        if (now.task == null || on == dated) return
        picking = null
        if (on) {
            val day = maxOf(calendar.day, calendar.today)
            draft = now.copy(allDay = true, start = day * WallTime.DAY, end = (day + 1) * WallTime.DAY, notify = listOf(MORNING), task = now.task.copy(dated = true))
        } else {
            draft = now.copy(repeat = null, otherRule = null, notify = emptyList(), task = now.task.copy(dated = false))
            ring = null
        }
    }

    /**
     * Takes the [suggestion] over: the day, the hours, the repeat and the place out of the title
     * and into where they belong. What it does not say stays as it is.
     */
    fun take() {
        val entry = suggestion ?: return
        suggestion = null
        picking = null
        draft = draft.copy(title = entry.title, location = entry.place ?: draft.location)
        if (!dated) setDated(true)
        val last = entry.lastDay
        if (last != null && !reminder) setAllDay(true)
        if (entry.from != null) setAllDay(false)
        entry.day?.let(::startOn)
        entry.from?.let(::startAt)
        val length = entry.minutes
        if (!reminder) {
            if (last != null) endOn(last) else if (length != null && !draft.allDay) draft = draft.copy(end = draft.start + length)
        }
        entry.repeat?.let { draft = draft.copy(repeat = it, otherRule = null) }
    }

    private fun makeMoment(on: Boolean) {
        val now = draft
        if (now.allDay) {
            if (on) draft = now.copy(end = now.start + WallTime.DAY)
            return
        }
        if (on) length = (now.end - now.start).coerceAtLeast(30L)
        // The usual notification of the one becomes that of the other; a chosen one stays.
        val notify = if (now.notify == listOf(if (on) 15 else 0)) listOf(if (on) 0 else 15) else now.notify
        draft = now.copy(end = if (on) now.start else now.start + length, notify = notify)
    }

    /** Lets it take whole days, or gives it its times back. */
    fun setAllDay(on: Boolean) {
        val now = draft
        if (now.allDay == on) return
        picking = null
        if (on) {
            timeOfDay = WallTime.ofDay(now.start)
            if (!reminder) length = now.end - now.start
            val first = firstDay
            val last = if (now.end > now.start) WallTime.day(now.end - 1) else first
            draft = now.copy(
                allDay = true, start = first * WallTime.DAY, end = (last + 1) * WallTime.DAY,
                notify = now.notify.map(::wholeDay).distinct(),
            )
            ring = ring?.let(::wholeDay)
        } else {
            val start = firstDay * WallTime.DAY + timeOfDay
            draft = now.copy(
                allDay = false, start = start,
                end = if (reminder) start else start + length.coerceAtLeast(5L) + (lastDay - firstDay - (length - 1) / WallTime.DAY).coerceAtLeast(0L) * WallTime.DAY,
                notify = now.notify.map { timed(it, if (reminder) 0 else 15) }.distinct(),
            )
            ring = ring?.let { timed(it, 0) }
        }
    }

    /** Opens the picker of [which], or closes it when it is open. */
    fun pick(which: Picking) {
        if (picking == which) {
            picking = null
            return
        }
        when (which) {
            Picking.StartDay -> month = CalendarDate.ofEpochDay(firstDay)
            Picking.EndDay -> month = CalendarDate.ofEpochDay(lastDay)
            Picking.Until -> month = CalendarDate.ofEpochDay(draft.repeat?.until ?: firstDay)
            Picking.EndTime -> spanBefore = draft.start..draft.end
            Picking.StartTime, Picking.Color -> {}
        }
        part = DatePart.Days
        picking = which
    }

    /** Closes the picker that is open; returns whether one was. */
    fun closePicker(): Boolean {
        if (picking == null) return false
        picking = null
        return true
    }

    /** Starts on [day]; the end keeps its distance. */
    fun startOn(day: Long) = moveStart(day * WallTime.DAY + WallTime.ofDay(draft.start))

    /** Starts at [minute] of its day; the end keeps its distance. */
    fun startAt(minute: Int) = moveStart(firstDay * WallTime.DAY + minute)

    private fun moveStart(start: Long) {
        draft = moved(draft, start, start + draft.end - draft.start)
    }

    /** Ends on [day]; before the start, the start goes along. */
    fun endOn(day: Long) {
        if (draft.allDay) moveEnd((day + 1) * WallTime.DAY) else moveEnd(day * WallTime.DAY + WallTime.ofDay(draft.end))
    }

    /**
     * Ends at [minute] of its day; before the start, the start goes along. It is where it was
     * again once the end is behind it: a wheel that was turned too far is turned back.
     */
    fun endAt(minute: Int) {
        val end = lastDay * WallTime.DAY + minute
        val start = if (end > spanBefore.first) spanBefore.first else end - (spanBefore.last - spanBefore.first)
        if (start != draft.start) moveStart(start)
        draft = draft.copy(end = end)
    }

    private fun moveEnd(end: Long) {
        val now = draft
        if (end > now.start) {
            draft = now.copy(end = end)
            return
        }
        val length = now.end - now.start
        moveStart(end - length)
    }

    // -----------------------------------------------------------------------------------------
    // Repeating
    // -----------------------------------------------------------------------------------------

    /** Repeats by [unit], or not at all. */
    fun repeatBy(unit: RepeatUnit?) {
        val now = draft.repeat
        if (picking == Picking.Until) picking = null
        draft = draft.copy(repeat = if (unit == null) null else Repeat(unit, 1, until = now?.until, count = now?.count), otherRule = null)
    }

    /** Repeats every [count] of its unit. */
    fun repeatEvery(count: Int) = changeRepeat { it.copy(every = count.coerceIn(1, 99)) }

    /** The weekdays it falls on, a bit per day from Monday. */
    val repeatDays: Int get() = draft.repeat?.days?.takeIf { it != 0 } ?: startBit

    private val startBit: Int get() = 1 shl (CalendarDate.ofEpochDay(firstDay).dayOfWeek - 1)

    /** Adds the weekday [day] (0 for Monday) or takes it out; the one it starts on stays. */
    fun toggleDay(day: Int) = changeRepeat { repeat ->
        val days = (repeatDays xor (1 shl day)) or startBit
        repeat.copy(days = if (days == startBit) 0 else days)
    }

    /** What a month's repeat can go by: the day of the month (0), the nth of its weekday, or the last. */
    val monthChoices: List<Int> get() {
        val start = CalendarDate.ofEpochDay(firstDay)
        val nth = Repeat.nthOf(start)
        return if (nth != -1 && start.day + 7 > start.lengthOfMonth) listOf(0, nth, -1) else listOf(0, nth)
    }

    /** Sets what a month's repeat goes by, one of [monthChoices]. */
    fun repeatNth(nth: Int) = changeRepeat { it.copy(nth = nth) }

    val repeatEnd: RepeatEnd get() = when {
        draft.repeat?.until != null -> RepeatEnd.OnDay
        draft.repeat?.count != null -> RepeatEnd.After
        else -> RepeatEnd.Never
    }

    /** Sets how the repeat ends, with a first guess at when. */
    fun endRepeat(end: RepeatEnd) {
        if (end == repeatEnd) return
        if (picking == Picking.Until) picking = null
        changeRepeat {
            when (end) {
                RepeatEnd.Never -> it.copy(until = null, count = null)
                RepeatEnd.OnDay -> it.copy(until = guess(it.unit), count = null)
                RepeatEnd.After -> it.copy(until = null, count = 10)
            }
        }
    }

    // A month of days, a quarter of weeks, a year of months, five of years.
    private fun guess(unit: RepeatUnit): Long {
        val start = CalendarDate.ofEpochDay(firstDay)
        val months = when (unit) { RepeatUnit.Day -> 1; RepeatUnit.Week -> 3; RepeatUnit.Month -> 12; RepeatUnit.Year -> 60 }
        return start.plusMonths(months).epochDay
    }

    /** The last day it may fall on. */
    fun repeatUntil(day: Long) = changeRepeat { it.copy(until = day.coerceAtLeast(firstDay), count = null) }

    /** How often it comes in all. */
    fun repeatTimes(count: Int) = changeRepeat { it.copy(count = count.coerceIn(1, 999), until = null) }

    private fun changeRepeat(change: (Repeat) -> Repeat) {
        draft = draft.copy(repeat = change(draft.repeat ?: return))
    }

    // -----------------------------------------------------------------------------------------
    // Reminding
    // -----------------------------------------------------------------------------------------

    /** The leads the editor offers for the notification [index], the one set among them, without those of the others. */
    fun leads(index: Int): List<Int?> {
        val set = draft.notify.getOrNull(index)
        return CalendarWords.choices(set, draft.allDay).filter { it == null || it == set || it !in draft.notify }
    }

    /** What one more notification begins with, or `null` when there is none to add to, or no room for more. */
    val nextLead: Int?
        get() {
            if (draft.notify.isEmpty() || draft.notify.size >= MOST_NOTIFICATIONS) return null
            return (if (draft.allDay) NEXT_DAY_LEADS else NEXT_LEADS).firstOrNull { it !in draft.notify }
        }

    /** The alarm's leads the editor offers. */
    val ringLeads: List<Int?> get() = CalendarWords.choices(ring, draft.allDay)

    /** Lets the notification [index] come [minutes] before the start, or takes it away; one behind the last is added. */
    fun notifyBefore(minutes: Int?, index: Int = 0) {
        val all = draft.notify.toMutableList()
        if (index in all.indices) all.removeAt(index)
        if (minutes != null) all.add(index.coerceAtMost(all.size), minutes)
        draft = draft.copy(notify = all.distinct())
    }

    // The same day before, for an event that takes whole days now: at 9:00, since minutes before
    // midnight mean nothing to anyone.
    private fun wholeDay(minutes: Int): Int = (minutes / 1440).coerceAtLeast(0) * 1440 + MORNING

    // And back, for one that has a time again. What came on the day itself comes when it [usually] does.
    private fun timed(minutes: Int, usually: Int): Int = (-(-minutes).floorDiv(1440)).let { if (it > 0) it * 1440 else usually }

    // -----------------------------------------------------------------------------------------
    // Saving
    // -----------------------------------------------------------------------------------------

    /**
     * Which times a save can be for: none to choose from for an event that comes once. A repeat
     * that was changed cannot be for one time alone, and a series this app cannot read is not
     * split. A task is there only once, at the time it is due next.
     */
    val scopes: List<EditScope> get() = scopesOf(original, repeatChanged())

    // A move turns the days with it, which is no change of the repeat.
    private fun repeatChanged(): Boolean {
        if (draft.otherRule != original.otherRule) return true
        val was = original.repeat ?: return draft.repeat != null
        val days = firstDay - WallTime.day(original.start)
        return draft.repeat != turned(was, days, firstDay)
    }

    /** Writes the event for the times [scope] names and closes the editor. */
    fun save(scope: EditScope = EditScope.All) {
        if (saving) return
        saving = true
        problem = null
        launch {
            val saved = calendar.save(draft.copy(title = draft.title.trim(), location = draft.location.trim()), ring, scope)
            saving = false
            if (!saved) problem = "It could not be saved. The calendar may not be written to."
        }
    }

    companion object {
        // 9:00 on the day, in minutes before its midnight.
        private const val MORNING = -540

        /** As many as other programs and servers keep for an event. */
        private const val MOST_NOTIFICATIONS = 5

        // An hour and a day before go best with the usual quarter of an hour.
        private val NEXT_LEADS = listOf(60, 1440, 15, 0, 10080, 30)
        private val NEXT_DAY_LEADS = listOf(360, 9540, MORNING, 900, 2 * 1440 + MORNING)

        /** [event] from [start] to [end], with the days of its repeat turned along. */
        fun moved(event: EventDraft, start: Long, end: Long): EventDraft {
            val by = WallTime.day(start) - WallTime.day(event.start)
            return event.copy(start = start, end = end, repeat = event.repeat?.let { turned(it, by, WallTime.day(start)) })
        }

        // The repeat of an event that moved by [by] days: Tuesdays become Wednesdays with it.
        private fun turned(repeat: Repeat, by: Long, start: Long): Repeat {
            if (by == 0L) return repeat
            val turn = by.mod(7)
            return repeat.copy(
                days = ((repeat.days shl turn) or (repeat.days shr (7 - turn))) and 0b1111111,
                nth = if (repeat.nth == 0) 0 else Repeat.nthOf(CalendarDate.ofEpochDay(start)),
                until = repeat.until?.coerceAtLeast(start),
            )
        }

        /** What a change of [event], opened at one of its times, can be for. */
        fun scopesOf(event: EventDraft, repeatChanged: Boolean = false): List<EditScope> = when {
            event.id == null || !event.repeats || event.task != null -> emptyList()
            event.otherRule != null -> if (repeatChanged) emptyList() else listOf(EditScope.One, EditScope.All)
            repeatChanged -> listOf(EditScope.Following, EditScope.All)
            else -> listOf(EditScope.One, EditScope.Following, EditScope.All)
        }
    }
}
