package dev.kpui.examples.apps.calendar

import dev.kpui.examples.platform.Zone


/**
 * A task as a server keeps it (`VTODO`), the way [IcalItem] is an event: what it says on the clock
 * of [device], and the changed object for what the editor saves and for a tick. What Nextcloud
 * Tasks, Tasks.org or a reminders app wrote into it stays, also what this app does not know.
 *
 * A task that is due is the same thing as an event that begins then, so its words, its time and
 * its rule are read and written by an [IcalItem] of such an event ([seen]).
 */
internal class IcalTask private constructor(private val root: IcalComponent, private val task: IcalComponent, private val device: Zone) {
    private val clock = PlatformZone(device)
    private val zones = IcalZones(root, clock)
    private val start: IcalTime? = zones.time(task.line(START))

    // One without a due time may say how long it takes from its start, or only when it can be begun.
    private val due: IcalTime? = zones.time(task.line(DUE))
        ?: start?.let { start -> start.at(start.local + (task.line(LENGTH)?.let { IcalDuration.parse(it.value) }?.total ?: 0L)) }

    private val repeats: Boolean = due != null && (task.line(RULE) != null || task.line(DATES) != null)

    // Its alarms, each beside what it would be in an event.
    private val alarms: List<Pair<IcalComponent, IcalComponent>> = task.children.map { it to asEvents(it) }

    private val seen: IcalItem = item(
        task.lines.filter { it.name !in OWN } + (due?.line(START) ?: IcalLine("$START;VALUE=DATE", "19700101")), alarms.map { it.second },
    )

    // The times that some programs tick off one by one, each as a part of its own beside the series.
    private val ticked: List<IcalComponent> = root.children.filter { it.name == TASK && it.line(RECURRENCE) != null }

    /** What the task has that an event has not. */
    val state: TaskState = TaskState(doneAt(), dated = due != null)

    private fun doneAt(): Long? {
        val status = task.line(STATUS)?.value?.trim()?.uppercase()
        val done = when (status) {
            "COMPLETED", "CANCELLED" -> true
            null -> task.line(COMPLETED) != null || task.line(PERCENT)?.value?.trim() == "100"
            else -> false
        }
        return if (done) (zones.time(task.line(COMPLETED)) ?: zones.time(task.line("LAST-MODIFIED")))?.wall(clock) ?: 0L else null
    }

    private fun item(lines: List<IcalLine>, children: List<IcalComponent> = emptyList(), more: List<IcalComponent> = emptyList()): IcalItem = IcalItem(
        ICalendar.write(root.copy(children = root.children.filter { it.name != TASK } + IcalComponent("VEVENT", lines, children) + more)), device,
    )

    // -----------------------------------------------------------------------------------------
    // When it is due
    // -----------------------------------------------------------------------------------------

    // The rule counts from the start where there is one, and from the due time in the tasks of programs that write none.
    private val anchor: IcalTime? = start ?: due

    private val series: IcalItem? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (!repeats || anchor == null) return@lazy null
        val uid = listOfNotNull(task.line("UID"))
        item(
            uid + anchor.line(START) + task.lines.filter { it.name == RULE || it.name == DATES || it.name == EXCEPT },
            more = ticked.map { IcalComponent("VEVENT", uid + it.line(RECURRENCE)!!) },
        )
    }

    // The first time of the series from the minute [from] on that is [wanted].
    private fun step(from: Long, wanted: (Long) -> Boolean): Long? {
        val day = WallTime.day(from)
        for (days in intArrayOf(60, 800, 4000)) series?.events("", "", day - 1, day + days)?.map { it.start }?.filter(wanted)?.minOrNull()?.let { return it }
        return null
    }

    // How far the times of the task move, in seconds, when the time of the series it stands for is the one at the minute [to].
    private fun shift(to: Long): Long {
        val anchor = anchor!!
        return (if (anchor.allDay) to * 60L else anchor.atMoment(clock.utc(to * 60L)).local) - anchor.local
    }

    private fun dueAt(step: Long): Long = due!!.let { it.at(it.local + shift(step)) }.wall(clock)

    // The time of the series that is to be done now: the first that was not ticked off by itself.
    private val current: Long? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val first = anchor?.wall(clock) ?: return@lazy null
        if (ticked.isEmpty() || !repeats) first else step(first) { it >= first } ?: first
    }

    /** The task as [id] in [calendar], when it is due next; one without a day is at 0. */
    fun event(id: String, calendar: String): CalendarEvent {
        val at = current?.let(::dueAt) ?: 0L
        val allDay = due?.allDay ?: true
        return CalendarEvent(
            id, calendar, task.text(TITLE), at, if (allDay) at + WallTime.DAY else at, allDay, task.text(PLACE), EventColors.read(task.line(COLOR)?.value),
            repeats = repeats && state.done == null, task = state,
        )
    }

    /** The task as the editor shows it. */
    fun draft(id: String, calendar: String): EventDraft? {
        val at = current?.let(::dueAt) ?: 0L
        val draft = seen.draft(id, calendar, null, at) ?: return null
        // A rule that counts from another day than the one it is due on cannot be shown by the due day.
        val elsewhere = start != null && due != null && start.day != due.day
        return draft.copy(
            repeat = if (elsewhere) null else draft.repeat, otherRule = if (elsewhere) task.line(RULE)?.value?.trim() ?: draft.otherRule else draft.otherRule,
            notify = if (due == null) emptyList() else draft.notify, task = state,
        )
    }

    // -----------------------------------------------------------------------------------------
    // Changing it
    // -----------------------------------------------------------------------------------------

    /** The object after [draft] was saved, or `null` when it cannot be done. */
    fun save(draft: EventDraft, now: Long): String? {
        // Where times were ticked off one by one, the change is for those that are left.
        val by = current?.let(::shift) ?: 0L
        if (by != 0L) return IcalTask(root.copy(children = root.children - task), task.moved(START, by).moved(DUE, by), device).save(draft, now)
        val was = draft("", "") ?: return null
        val dated = draft.task?.dated != false
        // Without a day there is nothing to remind of, and nothing that could come again.
        val asked = if (dated) draft else was.copy(title = draft.title, location = draft.location, notes = draft.notes, color = draft.color)
        val changed = seen.save(asked.copy(task = null), null, EditScope.All, now, "")?.text?.let { ICalendar.parse(it) } ?: return null
        val event = changed.children.firstOrNull { it.name == "VEVENT" } ?: return null
        var out = task
        for (name in SAME) out = out.withAll(name, event.all(name))
        out = out.copy(children = event.children.map { child -> alarms.firstOrNull { it.second == child }?.first ?: ofDue(child) })
        if (!dated) {
            out = out.without(DUE, START, LENGTH, RULE, DATES, EXCEPT)
            out = out.copy(children = out.children.filter { minutesBefore(it) == null })
        } else {
            val to = IcalZones(changed, clock).time(event.line(START)) ?: return null
            if (due == null || to.text() != due.text() || to.parameters != due.parameters) out = dueOn(out, to)
            if (draft.repeats && task.line(RULE) == null && out.line(START) == null) out = out.with(START, to.line(START))
        }
        return written(changed.children.filter { it.name != "VEVENT" }, out)
    }

    // [task] with [to] as the time it is due. The day it can be begun on keeps its distance.
    private fun dueOn(task: IcalComponent, to: IcalTime): IcalComponent {
        if (due != null && start != null && this.task.line(DUE) == null && this.task.line(LENGTH) == null) return task.with(START, to.line(START))
        val begin = if (start != null && due != null && to.allDay == due.allDay) start.at(start.local + to.local - due.local) else null
        return task.without(LENGTH).with(DUE, to.line(DUE)).with(START, begin?.line(START))
    }

    /** What a tick made of the task: its new [text], and when it is due [next] if it comes again. */
    class Ticked(val text: String, val next: Long?)

    /**
     * The task ticked off at [now], or not any more. One that repeats is not done but due again:
     * the next time from [today] on, as Tasks.org and Apple's reminders do it, and so what was
     * missed for weeks is done with one tick.
     */
    fun tick(done: Boolean, now: Long, today: Long): Ticked {
        val open = task.with(STATUS, IcalLine(STATUS, "NEEDS-ACTION")).without(COMPLETED, PERCENT)
        val next = if (done && state.done == null) current?.takeIf { repeats }?.let { from -> step(from) { it > from && WallTime.day(dueAt(it)) >= today } } else null
        val out = when {
            next != null -> {
                val by = shift(next)
                val gone = series!!.events("", "", WallTime.day(anchor!!.wall(clock)), WallTime.day(next)).count { it.start < next }
                val rule = task.line(RULE)?.let { rule -> IcalLine(rule.head, COUNT.replace(rule.value) { "COUNT=" + (it.groupValues[1].toInt() - gone).coerceAtLeast(1) }) }
                open.with(RULE, rule).moved(START, by).moved(DUE, by)
            }
            done -> open.with(STATUS, IcalLine(STATUS, "COMPLETED")).with(PERCENT, IcalLine(PERCENT, "100")).with(COMPLETED, IcalLine(COMPLETED, IcalTime.moment(now / 1000L) + "Z"))
            else -> open
        }
        return Ticked(written(root.children.filter { it.name != TASK }, IcalItem.touched(out, now)), next?.let(::dueAt))
    }

    private fun IcalComponent.moved(name: String, by: Long): IcalComponent = with(name, zones.time(line(name))?.let { it.at(it.local + by).line(name) })

    private fun written(zones: List<IcalComponent>, task: IcalComponent): String =
        ICalendar.write(root.copy(children = zones + root.children.filter { it.name == TASK && it !== this.task } + task))

    // The alarm of a task as an event would have it, counted from when it begins.
    private fun asEvents(alarm: IcalComponent): IcalComponent = minutesBefore(alarm)?.let { alarm.with(TRIGGER, IcalLine(TRIGGER, IcalDuration.before(it))) } ?: alarm

    // How many minutes before it is due the alarm shows something, or `null` for one that is no such thing.
    private fun minutesBefore(alarm: IcalComponent): Int? {
        val trigger = alarm.line(TRIGGER) ?: return null
        val length = IcalDuration.parse(trigger.value) ?: return null
        // An event's alarm is never one of its end, so the question whether it shows something is asked without that.
        val minutes = IcalItem.minutesBefore(alarm.with(TRIGGER, IcalLine(TRIGGER, trigger.value))) ?: return null
        val fromStart = !trigger.parameter("RELATED").equals("END", ignoreCase = true) && start != null && due != null
        return if (fromStart) ((due!!.local - start!!.local - length.total) / 60L).toInt() else minutes
    }

    companion object {
        private const val TASK = "VTODO"
        private const val TITLE = "SUMMARY"
        private const val PLACE = "LOCATION"
        private const val START = "DTSTART"
        private const val DUE = "DUE"
        private const val LENGTH = "DURATION"
        private const val RULE = "RRULE"
        private const val DATES = "RDATE"
        private const val EXCEPT = "EXDATE"
        private const val RECURRENCE = "RECURRENCE-ID"
        private const val TRIGGER = "TRIGGER"
        private const val STATUS = "STATUS"
        private const val COMPLETED = "COMPLETED"
        private const val PERCENT = "PERCENT-COMPLETE"
        private val COUNT = Regex("COUNT=(\\d{1,9})", RegexOption.IGNORE_CASE)

        // What an event does not have, or has another meaning for.
        private val OWN = setOf(START, DUE, LENGTH, STATUS, COMPLETED, PERCENT)

        // What the editor changes in a task as in an event.
        private const val COLOR = "COLOR"
        private val SAME = listOf(TITLE, PLACE, "DESCRIPTION", COLOR, RULE, DATES, EXCEPT, "DTSTAMP", "LAST-MODIFIED", "CREATED", "SEQUENCE")

        /** The task in the object [root], or `null` when it holds an event, or nothing this app knows. */
        fun of(root: IcalComponent?, device: Zone): IcalTask? {
            if (root == null || root.children.any { it.name == "VEVENT" }) return null
            return root.children.firstOrNull { it.name == TASK && it.line(RECURRENCE) == null }?.let { IcalTask(root, it, device) }
        }

        /** A new item for [draft], made at [now] (milliseconds) on a device in [device]. */
        fun create(draft: EventDraft, uid: String, device: Zone, now: Long): String {
            val at = IcalTime.moment(now / 1000L) + "Z"
            val task = IcalComponent(TASK, listOf(IcalLine("UID", uid), IcalLine("DTSTAMP", at), IcalLine("CREATED", at), IcalLine(STATUS, "NEEDS-ACTION")))
            val root = IcalComponent("VCALENDAR", listOf(IcalLine("VERSION", "2.0"), IcalLine("PRODID", IcalItem.PRODUCT)), listOf(task))
            return IcalTask(root, task, device).save(draft, now)!!
        }

        private fun ofDue(alarm: IcalComponent): IcalComponent =
            alarm.line(TRIGGER)?.let { alarm.with(TRIGGER, IcalLine("$TRIGGER;RELATED=END", it.value)) } ?: alarm

        // It with [lines] in the place of those named [name].
        private fun IcalComponent.withAll(name: String, lines: List<IcalLine>): IcalComponent {
            val at = this.lines.indexOfFirst { it.name == name }
            if (at < 0) return copy(lines = this.lines + lines)
            return copy(lines = this.lines.take(at) + lines + this.lines.drop(at).filter { it.name != name })
        }
    }
}
