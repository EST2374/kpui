package dev.kpui.examples.apps.calendar

import dev.kpui.examples.platform.Zone
import dev.kpui.examples.platform.name


/**
 * One item of a calendar as a server keeps it: an iCalendar object with an event, or with a
 * series and the times of it that were changed by themselves. It says when the event takes place on
 * the clock of [device], and makes the changed object for what the editor saves; [text] is the
 * object as whoever wrote it did, until something changes.
 *
 * An object with a [task] says that instead. One that is neither (nothing that can be read) has no
 * times and is only kept.
 */
internal class IcalItem(val text: String, private val device: Zone) {
    private val root: IcalComponent? = ICalendar.parse(text)
    private val events: List<IcalComponent> = root?.children.orEmpty().filter { it.name == "VEVENT" }
    private val clock = PlatformZone(device)
    private val zones = IcalZones(root ?: IcalComponent("VCALENDAR", emptyList()), clock)

    /** The event itself, or the series; missing where a server handed on only the changed times of one. */
    private val master = events.firstOrNull { it.line(RECURRENCE) == null }

    /** The times that were changed by themselves, with the time of the series each stands for. */
    private val changed: List<Pair<IcalComponent, IcalTime>> = events.mapNotNull { event -> zones.time(event.line(RECURRENCE))?.let { event to it } }

    private val first: IcalTime? = zones.time(master?.line(START))

    /** The task in the object, where it is one and no event. */
    val task: IcalTask? = IcalTask.of(root, device)

    /** What makes the event or the task the same one everywhere, whatever a server calls the item. */
    val uid: String? = (events.firstOrNull() ?: root?.children?.firstOrNull { it.name == "VTODO" })?.line("UID")?.value?.trim()

    /** Whether it takes whole days, or `null` when it is no event. */
    val allDay: Boolean? get() = (first ?: changed.firstOrNull()?.second)?.allDay

    /** Whether it comes more than once. */
    private val repeats: Boolean = master != null && (master.line(RULE) != null || master.line(DATES) != null)

    // -----------------------------------------------------------------------------------------
    // When it takes place
    // -----------------------------------------------------------------------------------------

    private class Occurrence(val event: IcalComponent, val start: IcalTime, val changed: IcalTime?)

    /** The times of the event on the days [from] to [to], as [id] in [calendar]. */
    fun events(id: String, calendar: String, from: Long, to: Long): List<CalendarEvent> = occurrences(from, to).mapNotNull { occurrence ->
        val event = occurrence.event
        if (calledOff(event)) return@mapNotNull null
        CalendarEvent(
            if (occurrence.changed == null) id else changedId(id, occurrence.changed), calendar, event.text(TITLE),
            occurrence.start.wall(clock), wallEnd(event, occurrence.start), occurrence.start.allDay, event.text(PLACE), EventColors.read(event.line(COLOR)?.value),
            repeats = occurrence.changed == null && repeats,
        ).takeIf { it.firstDay <= to && it.lastDay >= from }
    }

    private fun occurrences(from: Long, to: Long): List<Occurrence> {
        val out = ArrayList<Occurrence>()
        // Two days more on both sides, for the zones.
        val begin = (from - 2) * DAY
        val end = (to + 3) * DAY
        for ((event, instead) in changed) {
            val start = zones.time(event.line(START)) ?: continue
            if (start.utc < end) out += Occurrence(event, start, instead)
        }
        if (master != null && first != null) {
            if (!repeats) {
                if (first.utc < end) out += Occurrence(master, first, null)
            } else {
                val replaced = changed.mapTo(HashSet()) { it.second.utc }
                for (start in starts(begin - length(master, first), end)) {
                    if (start.utc !in replaced) out += Occurrence(master, start, null)
                }
            }
        }
        return out
    }

    // The times the series begins at between two moments, without those that were taken out.
    private fun starts(near: Long, end: Long): Sequence<IcalTime> = sequence {
        val master = master ?: return@sequence
        val first = first ?: return@sequence
        val without = master.all(EXCEPT).flatMap(zones::times)
        val moments = without.mapTo(HashSet()) { it.utc }
        // Some programs take a whole day out of a series that has a time.
        val days = if (first.allDay) emptySet() else without.filter { it.allDay }.mapTo(HashSet()) { it.day }
        fun out(time: IcalTime) = time.utc in moments || time.day in days
        val seen = HashSet<Long>()
        for (time in listOf(first) + master.all(DATES).flatMap(zones::times)) if (time.utc < end && seen.add(time.utc) && !out(time)) yield(time)
        for (line in master.all(RULE)) {
            val rule = RecurrenceRule.parse(line.value) ?: continue
            val until = rule.until?.let { zones.time(it, null) }
            for (local in rule.from(first.local, near, first.allDay)) {
                val time = first.at(local ?: break)
                if (time.utc >= end || until != null && past(time, until)) break
                if (time.utc !in seen && !out(time)) yield(time)
            }
        }
    }

    // Whether [time] is after the last one that [until] allows. Without a zone that means the series' own.
    private fun past(time: IcalTime, until: IcalTime): Boolean = when {
        until.allDay || time.allDay -> time.day > until.day
        until.form == TimeForm.Utc -> time.utc > until.utc
        else -> time.local > until.local
    }

    // How long [event] lasts, in seconds.
    private fun length(event: IcalComponent, start: IcalTime): Long {
        val end = zones.time(event.line(END))
        val length = when {
            end != null -> if (start.allDay) end.local - start.local else end.utc - start.utc
            else -> event.line(LENGTH)?.let { IcalDuration.parse(it.value) }?.total
        }
        // One that does not say lasts its day, or is a moment (RFC 5545, 3.6.1).
        return (length ?: if (start.allDay) DAY else 0L).coerceAtLeast(if (start.allDay) DAY else 0L)
    }

    // The minute the clock shows when the occurrence of [event] that begins at [start] is over.
    private fun wallEnd(event: IcalComponent, start: IcalTime): Long {
        val own = zones.time(event.line(START)) ?: start
        return if (start.allDay) (start.local + length(event, own)).floorDiv(60L) else clock.local(start.utc + length(event, own)).floorDiv(60L)
    }

    // -----------------------------------------------------------------------------------------
    // What the editor shows
    // -----------------------------------------------------------------------------------------

    /** The event at the time that starts at [start], as the editor shows it; [stamp] names one that was changed by itself. */
    fun draft(id: String, calendar: String, stamp: String?, start: Long): EventDraft? {
        val event = (if (stamp == null) master else changed(stamp)) ?: return null
        val whole = draft(event) ?: return null
        val at = if (stamp == null) start else whole.start
        return whole.copy(
            id = if (stamp == null) id else "$id/$stamp", calendar = calendar, start = at, end = at + whole.end - whole.start, occurrence = at,
        )
    }

    private fun changed(stamp: String): IcalComponent? = changed.firstOrNull { stampOf(it.second) == stamp }?.first

    // The event with its own first time, not an occurrence's.
    private fun draft(event: IcalComponent): EventDraft? {
        val start = zones.time(event.line(START)) ?: return null
        val begin = start.wall(clock)
        val rule = event.line(RULE)?.value?.trim()
        val more = event.all(RULE).size > 1 || event.line(DATES) != null
        // A rule counts its days in the event's zone: where that has another day than the
        // device's, its weekdays are not the ones seen here.
        val repeat = if (rule != null && !more && start.day == WallTime.day(begin)) {
            Repeat.read(rule, start.day) { WallTime.day(WallTime.of(it, device)) }
        } else {
            null
        }
        return EventDraft(
            title = event.text(TITLE), start = begin, end = wallEnd(event, start), allDay = start.allDay,
            location = event.text(PLACE), notes = event.text(NOTES), repeat = repeat,
            otherRule = if (repeat != null) null else rule ?: event.line(DATES)?.value, notify = event.children.mapNotNull(::minutesBefore).distinct(),
            color = EventColors.read(event.line(COLOR)?.value),
        )
    }

    /** The item as [CalendarFile] hands it on, or `null` when it is no event, or one that was called off. */
    fun inFile(): FileEvent? {
        val master = master?.takeIf { !calledOff(it) } ?: return null
        val first = first ?: return null
        val event = draft(master.without(DATES)) ?: return null
        fun starts(line: IcalLine): List<Long> = zones.times(line).map { time ->
            // Some programs take a whole day out of a series that has a time.
            if (time.allDay && !first.allDay) WallTime.day(time.local / 60L) * WallTime.DAY + WallTime.ofDay(event.start) else time.wall(clock)
        }
        val (off, moved) = changed.partition { calledOff(it.first) }
        return FileEvent(
            uid = uid ?: return null, text = text,
            event = event.copy(zone = (first.zone as? PlatformZone)?.zone?.name?.takeIf { first.form == TimeForm.Zoned }),
            changed = moved.mapNotNull { (time, instead) -> draft(time)?.copy(repeat = null, otherRule = null, occurrence = instead.wall(clock)) },
            without = (master.all(EXCEPT).flatMap(::starts) + off.map { it.second.wall(clock) }).distinct(),
            also = master.all(DATES).flatMap(::starts).filter { it != event.start }.distinct(),
        )
    }

    // -----------------------------------------------------------------------------------------
    // For others
    // -----------------------------------------------------------------------------------------

    /**
     * A calendar file with the event, as one hands it to somebody else: what it is, when and where, and not
     * what is its owner's, the reminders and the people who are asked. [EditScope.One] is the time
     * alone that starts at [start], or the changed one [stamp] names; anything else is the event with
     * every time it takes place. `null` when there is no such event.
     */
    fun forOthers(stamp: String?, start: Long, scope: EditScope, now: Long): String? {
        if (root == null) return null
        val at = IcalLine("DTSTAMP", IcalTime.moment(now / 1000L) + "Z")
        fun clean(event: IcalComponent) = IcalComponent(event.name, event.lines.filter { it.name in SHARED }).with("DTSTAMP", event.line("DTSTAMP") ?: at)
        fun alone(event: IcalComponent, name: String) = clean(event).without(RECURRENCE, RULE, DATES, EXCEPT).with("UID", IcalLine("UID", "${uid.orEmpty()}-$name"))
        val shared = when {
            stamp != null -> listOf(alone(changed(stamp) ?: return null, stamp))
            master == null || calledOff(master) -> return null
            repeats && scope == EditScope.One -> {
                val time = timeAt(start) ?: return null
                val length = length(master, first ?: return null)
                val end = if (length == 0L) null else if (time.allDay) time.at(time.local + length) else time.atMoment(time.utc + length)
                listOf(alone(master, stampOf(time)).without(LENGTH).with(START, time.line(START)).with(END, end?.line(END)))
            }
            else -> events.map(::clean)
        }
        // Every zone that is named is described too: not all programs know them by name.
        val named = shared.flatMap { event -> event.lines.mapNotNull { it.parameter("TZID") } }.distinct()
        val zones = named.mapNotNull { name ->
            root.children.firstOrNull { it.name == "VTIMEZONE" && it.line("TZID")?.value?.trim() == name }
                ?: PlatformZone.named(name)?.takeIf { it.name == name }?.let { describeZone(it, CalendarText.year(WallTime.day(start))) }
        }
        return ICalendar.write(IcalComponent("VCALENDAR", listOf(IcalLine("VERSION", "2.0"), IcalLine("PRODID", PRODUCT)), zones + shared))
    }

    private fun calledOff(event: IcalComponent): Boolean = event.line("STATUS")?.value?.trim().equals("CANCELLED", ignoreCase = true)

    /** Whether the time [stamp] is one of the changed ones. */
    fun hasChanged(stamp: String): Boolean = changed(stamp) != null

    // -----------------------------------------------------------------------------------------
    // What the editor saves
    // -----------------------------------------------------------------------------------------

    /** What a change made of the item: its new text, `null` when nothing is left of it, and the text of a new item beside it. */
    class Change(val text: String?, val stamp: String? = null, val added: String? = null)

    /** The item after [draft] was saved for the times [scope] names, or `null` when it cannot be done. */
    fun save(draft: EventDraft, stamp: String?, scope: EditScope, now: Long, uid: String): Change? {
        if (root == null) return null
        if (stamp != null) {
            val event = changed(stamp) ?: return null
            val was = draft(event) ?: return null
            val to = texts(event, was, draft).let { if (moved(was, draft)) timed(it, was, draft.copy(repeat = null, otherRule = null)) else it }
            return Change(write(root.replace(event, touched(to, now)), draft), stamp)
        }
        val master = master ?: return null
        val first = first ?: return null
        val was = draft(master) ?: return null
        val from = draft.occurrence ?: was.start
        return when {
            !was.repeats || scope == EditScope.All || scope == EditScope.Following && from == was.start -> Change(whole(root, master, first, was, draft, now) ?: return null)
            scope == EditScope.One -> {
                val time = timeAt(from) ?: return null
                val one = was.copy(start = from, end = from + was.end - was.start, repeat = null, otherRule = null)
                val event = texts(master.without(RULE, DATES, EXCEPT), was, draft).with(RECURRENCE, time.line(RECURRENCE))
                    .let { timed(it.with(START, time.line(START)), one, draft.copy(repeat = null, otherRule = null)) }
                Change(write(root.copy(children = root.children + touched(event, now)), draft), stampOf(time))
            }
            else -> {
                val repeat = was.repeat ?: return null
                val time = timeAt(from) ?: return null
                val next = Series.following(was.start, repeat, draft)
                // The later half, as it is so far, under a name of its own; then the change on it.
                val later = root.copy(
                    children = root.children.mapNotNull { child ->
                        if (child.name != "VEVENT") return@mapNotNull child
                        val instead = zones.time(child.line(RECURRENCE))
                        if (instead != null && instead.utc < time.utc) null else child.with("UID", IcalLine("UID", uid)).without("SEQUENCE", "CREATED")
                    },
                )
                val series = later.children.first { it.name == "VEVENT" && it.line(RECURRENCE) == null }
                val before = was.copy(start = from, end = from + was.end - was.start)
                Change(ended(root, master, repeat, from, time, now), added = change(later, series, time, before, next, draft.repeat == repeat, now) ?: return null)
            }
        }
    }

    /** The item without the times [scope] names, or `null` when it cannot be done. */
    fun delete(start: Long, stamp: String?, scope: EditScope, now: Long): Change? {
        if (root == null) return null
        if (stamp != null) {
            val (event, instead) = changed.firstOrNull { stampOf(it.second) == stamp } ?: return null
            val rest = root.copy(children = root.children - event)
            // Without a word the series' own time would come back.
            return Change(master?.let { ICalendar.write(rest.replace(it, touched(excluding(it, instead), now))) } ?: if (changed.size > 1) ICalendar.write(rest) else null)
        }
        val master = master ?: return null
        val was = draft(master) ?: return null
        return when {
            !was.repeats || scope == EditScope.All || scope == EditScope.Following && start == was.start -> Change(null)
            scope == EditScope.One -> {
                val time = timeAt(start) ?: return null
                val rest = ICalendar.write(root.replace(master, touched(excluding(master, time), now)))
                val left = changed.isNotEmpty() || IcalItem(rest, device).starts(Long.MIN_VALUE / 4, Long.MAX_VALUE / 4).any()
                Change(rest.takeIf { left })
            }
            else -> Change(ended(root, master, was.repeat ?: return null, start, timeAt(start) ?: return null, now))
        }
    }

    // The time of the series that starts at the minute [start] here.
    private fun timeAt(start: Long): IcalTime? {
        val day = WallTime.day(start)
        starts((day - 2) * DAY, (day + 3) * DAY).firstOrNull { it.wall(clock) == start }?.let { return it }
        val first = first ?: return null
        return if (first.allDay) first.at(day * DAY) else first.atMoment(clock.utc(start * 60L))
    }

    private fun excluding(series: IcalComponent, time: IcalTime): IcalComponent = series.copy(lines = series.lines + time.line(EXCEPT))

    // The series until before [from], without what was changed or taken out after that.
    private fun ended(root: IcalComponent, master: IcalComponent, repeat: Repeat, from: Long, time: IcalTime, now: Long): String {
        val rest = root.copy(children = root.children.filter { child -> child.name != "VEVENT" || zones.time(child.line(RECURRENCE))?.let { it.utc < time.utc } ?: true })
        val rule = Series.endedBefore(repeat, WallTime.day(from))
        val lines = master.lines.mapNotNull { line -> if (line.name == EXCEPT) times(line) { it.takeIf { old -> old.utc < time.utc } } else line }
        return ICalendar.write(rest.replace(master, touched(master.copy(lines = lines).with(RULE, IcalLine(RULE, ruleOf(rule, first!!.day, first.allDay))), now)))
    }

    // The dates of an `EXDATE` or `RDATE`, each as [to] has it; null when none is left.
    private fun times(line: IcalLine, to: (IcalTime) -> IcalTime?): IcalLine? {
        val left = zones.times(line).mapNotNull(to)
        if (left.isEmpty()) return null
        return IcalLine(line.name + left.first().parameters, left.joinToString(",") { it.text() })
    }

    private fun whole(root: IcalComponent, master: IcalComponent, first: IcalTime, was: EventDraft, draft: EventDraft, now: Long): String? {
        // More dates than a rule has (RDATE) are not written again; only a series without them can move.
        val next = if (draft.otherRule != null) Series.moved(was.start, null, draft.copy(repeat = null)) else Series.moved(was.start, was.repeat, draft)
        return change(root, master, first, was, next, draft.repeat == was.repeat && draft.otherRule == was.otherRule, now)
    }

    /**
     * [series] in [root] with what is new in [draft] against [was]. When the series moves, what
     * was changed or taken out of it moves along: [from] is where its first time was. Unless the
     * user kept its rule ([sameRule]), a changed time goes that the new rule does not have.
     */
    private fun change(root: IcalComponent, series: IcalComponent, from: IcalTime, was: EventDraft, draft: EventDraft, sameRule: Boolean, now: Long): String? {
        var event = texts(series, was, draft)
        val others = root.children.filter { it.name == "VEVENT" && it !== series }
        val shifted = HashMap<IcalComponent, IcalComponent?>()
        val changes = moved(was, draft) || from.utc != zones.time(series.line(START))?.utc
        if (changes) {
            if (draft.otherRule != null && series.line(RULE) == null) return null
            event = timed(event.with(START, from.line(START)), was, draft)
            val to = IcalZones(root, clock).time(event.line(START))!!
            fun shift(old: IcalTime): IcalTime {
                val local = if (old.allDay || from.allDay) old.day * DAY + if (from.allDay) 0L else from.local.mod(DAY) else from.zone.local(old.utc)
                val by = local - from.local
                return to.at(to.local + if (to.allDay || from.allDay) by.floorDiv(DAY) * DAY else by)
            }
            event = event.copy(
                lines = event.lines.mapNotNull { line ->
                    if (line.name == EXCEPT) if (draft.repeats) times(line, ::shift) else null else line
                },
            )
            val rule = event.line(RULE)?.value?.let(RecurrenceRule::parse)
            for (other in others) {
                val instead = zones.time(other.line(RECURRENCE)) ?: continue
                val now = shift(instead)
                val there = draft.repeats && (sameRule || rule == null || rule.from(to.local, now.local - 40 * DAY, to.allDay).takeWhile { it != null && it <= now.local }.any { it == now.local })
                shifted[other] = if (!there) null else other.with(RECURRENCE, now.line(RECURRENCE)).let { kept ->
                    val own = zones.time(other.line(START))
                    // One whose hour was the series' goes with it; one that was moved stays where it was put.
                    if (own == null || own.utc != instead.utc || to.allDay != own.allDay) kept else {
                        val length = length(other, own)
                        kept.with(START, now.line(START)).without(LENGTH).with(END, if (length == 0L) null else (if (now.allDay) now.at(now.local + length) else now.atMoment(now.utc + length)).line(END))
                    }
                }
            }
        }
        val children = root.children.mapNotNull { child ->
            when {
                child === series -> touched(event, now)
                child.name != "VEVENT" -> child
                child in shifted -> shifted[child]?.let { follow(it, series, event) }
                else -> follow(child, series, event)
            }
        }
        return write(root.copy(children = children), draft)
    }

    // A changed time of a series says the new words too where it said the old ones, and has its new colour.
    private fun follow(event: IcalComponent, was: IcalComponent, now: IcalComponent): IcalComponent {
        var out = event
        for (name in listOf(TITLE, PLACE, NOTES)) if (out.text(name) == was.text(name) && was.text(name) != now.text(name)) out = out.withText(name, now.text(name))
        val color = was.line(COLOR)?.value
        if (out.line(COLOR)?.value == color && color != now.line(COLOR)?.value) out = out.with(COLOR, now.line(COLOR))
        return out
    }

    private fun moved(was: EventDraft, now: EventDraft): Boolean =
        now.start != was.start || now.end != was.end || now.allDay != was.allDay || now.repeat != was.repeat || now.otherRule != was.otherRule

    // [event] with the words, the colour and the reminders of [draft] where they are not what they [was].
    private fun texts(event: IcalComponent, was: EventDraft, draft: EventDraft): IcalComponent {
        var out = event
        if (draft.title != was.title) out = out.withText(TITLE, draft.title)
        if (draft.location != was.location) out = out.withText(PLACE, draft.location)
        if (draft.notes != was.notes) out = out.withText(NOTES, draft.notes)
        if (draft.color != was.color) out = out.with(COLOR, draft.color?.let { IcalLine(COLOR, EventColors.write(it)) })
        if (draft.notify != was.notify) {
            val kept = out.children.filter { child -> minutesBefore(child)?.let { it in draft.notify } ?: true }
            val there = kept.mapNotNull(::minutesBefore)
            out = out.copy(children = kept + draft.notify.filter { it !in there }.map { alarm(it, draft.title) })
        }
        return out
    }

    // [event], which was at [was], at the times of [draft] and with its rule. It keeps its zone.
    private fun timed(event: IcalComponent, was: EventDraft, draft: EventDraft): IcalComponent {
        val old = zones.time(event.line(START))
        var kind = if (draft.allDay) DAY_KIND else old?.takeIf { !it.allDay } ?: deviceTime(device)
        // Where another zone has another day, or summer time does not count, a new rule would mean other hours than those seen here.
        if (!kind.allDay && draft.repeat != null && draft.repeat != was.repeat) {
            if (kind.form == TimeForm.Utc || kind.atMoment(clock.utc(draft.start * 60L)).day != WallTime.day(draft.start)) kind = deviceTime(device)
        }
        fun time(minute: Long) = if (kind.allDay) kind.at(minute * 60L) else kind.atMoment(clock.utc(minute * 60L))
        val start = time(draft.start)
        var out = event.without(LENGTH).with(START, start.line(START))
        out = out.with(END, if (draft.end > draft.start) time(draft.end).line(END) else null)
        val rule = when {
            draft.repeat != null -> ruleOf(draft.repeat, WallTime.day(draft.start), draft.allDay)
            draft.otherRule != null -> otherRule(draft.otherRule, old, start)
            else -> null
        }
        out = if (rule != null) out.with(RULE, IcalLine(RULE, rule)) else out.without(RULE, DATES)
        return out
    }

    private fun ruleOf(repeat: Repeat, start: Long, allDay: Boolean): String =
        repeat.rule(start, if (allDay) null else { day -> WallTime.millis((day + 1) * WallTime.DAY, device) - 1000L })

    // A rule this app cannot show, as it is but for its end, which goes along with the hours.
    private fun otherRule(rule: String, was: IcalTime?, now: IcalTime): String = rule.split(';').joinToString(";") { part ->
        val until = if (part.startsWith("UNTIL=", ignoreCase = true)) zones.time(part.substringAfter('=').trim(), null) else null
        when {
            until == null || was == null -> part
            now.allDay -> "UNTIL=" + IcalTime.stamp(until.day)
            until.allDay || was.allDay -> "UNTIL=" + IcalTime.moment(now.zone.utc(until.day * DAY + DAY - 1)) + "Z"
            else -> "UNTIL=" + IcalTime.moment(until.utc + now.utc - was.utc) + "Z"
        }
    }

    // The object as text, with the zone its times are in.
    private fun write(root: IcalComponent, draft: EventDraft): String {
        val named = root.children.filter { it.name == "VEVENT" }.flatMap { event -> event.lines.mapNotNull { it.parameter("TZID") } }
        return ICalendar.write(withZone(root, device, WallTime.day(draft.start)) { it in named })
    }

    companion object {
        private const val DAY = 86_400L
        private const val TITLE = "SUMMARY"
        private const val PLACE = "LOCATION"
        private const val NOTES = "DESCRIPTION"
        private const val START = "DTSTART"
        private const val END = "DTEND"
        private const val LENGTH = "DURATION"
        private const val RULE = "RRULE"
        private const val DATES = "RDATE"
        private const val EXCEPT = "EXDATE"
        private const val RECURRENCE = "RECURRENCE-ID"
        private const val COLOR = "COLOR"
        const val PRODUCT = "-//kpui//Calendar//EN"

        // What somebody else gets to see of an event.
        private val SHARED = setOf(
            "UID", "DTSTAMP", "SEQUENCE", "STATUS", TITLE, PLACE, NOTES, "GEO", "URL", START, END, LENGTH, RULE, DATES, EXCEPT, RECURRENCE,
        )

        private val DAY_KIND = IcalTime(0L, TimeForm.Date, UtcZone)

        /** The name of a time of the series [id] that was changed by itself. */
        private fun changedId(id: String, instead: IcalTime): String = id + "/" + stampOf(instead)

        private fun stampOf(time: IcalTime): String = if (time.allDay) time.text() else IcalTime.moment(time.utc) + "Z"

        // How a new event's time is written on a device in [device]: with the name of its zone, or in UTC where it has none.
        private fun deviceTime(device: Zone): IcalTime =
            if ('/' in device.name && PlatformZone.named(device.name) != null) IcalTime(0L, TimeForm.Zoned, PlatformZone(device), device.name) else IcalTime(0L, TimeForm.Utc, UtcZone)

        private fun withZone(root: IcalComponent, device: Zone, day: Long, named: (String) -> Boolean): IcalComponent {
            if (!named(device.name) || root.children.any { it.name == "VTIMEZONE" && it.line("TZID")?.value?.trim() == device.name }) return root
            return root.copy(children = listOf(describeZone(device, CalendarText.year(day))) + root.children)
        }

        private fun IcalComponent.replace(old: IcalComponent, now: IcalComponent) = copy(children = children.map { if (it === old) now else it })

        // What tells other programs that the event is a newer version.
        fun touched(event: IcalComponent, now: Long): IcalComponent {
            val at = IcalTime.moment(now / 1000L) + "Z"
            val sequence = event.line("SEQUENCE")?.value?.trim()?.toIntOrNull()
            var out = event.with("DTSTAMP", IcalLine("DTSTAMP", at)).with("LAST-MODIFIED", IcalLine("LAST-MODIFIED", at))
            if (event.line("CREATED") == null) out = out.with("CREATED", IcalLine("CREATED", at))
            return out.with("SEQUENCE", IcalLine("SEQUENCE", ((sequence ?: -1) + 1).toString()))
        }

        private fun alarm(minutes: Int, title: String) = IcalComponent(
            "VALARM",
            listOf(
                IcalLine("ACTION", "DISPLAY"), IcalLine("TRIGGER", IcalDuration.before(minutes)),
                IcalLine("DESCRIPTION", ICalendar.escape(title.ifEmpty { "Reminder" })),
            ),
        )

        // The minutes before the start at which the alarm shows something; null for one that sends mail, or is tied to something else.
        fun minutesBefore(alarm: IcalComponent): Int? {
            if (alarm.name != "VALARM" || alarm.line("ACTION")?.value?.trim()?.uppercase() !in listOf("DISPLAY", "AUDIO")) return null
            val trigger = alarm.line("TRIGGER") ?: return null
            if (trigger.parameter("RELATED").equals("END", ignoreCase = true)) return null
            return IcalDuration.parse(trigger.value)?.let { (-it.total / 60).toInt() }
        }

        /** A new item for [draft], made at [now] (milliseconds) on a device in [device]. */
        fun create(draft: EventDraft, uid: String, device: Zone, now: Long): String {
            val empty = IcalComponent("VEVENT", listOf(IcalLine("UID", uid)))
            val item = IcalItem("", device)
            val nothing = EventDraft(start = 0L, end = 0L)
            val event = touched(item.timed(item.texts(empty, nothing, draft), nothing, draft), now)
            val root = IcalComponent("VCALENDAR", listOf(IcalLine("VERSION", "2.0"), IcalLine("PRODID", PRODUCT)), listOf(event))
            return item.write(root, draft)
        }
    }
}
