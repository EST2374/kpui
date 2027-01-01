package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate
import dev.kpui.DateNames
import dev.kpui.Subscription
import java.util.TimeZone

/**
 * One calendar of the phone or of a server: "Family", "School". [color] is `0xRRGGBB`;
 * [account] says where it is kept, as the user knows it ("This phone", an address). Events of a
 * calendar that is not [writable] (holidays, a calendar shared for reading) only show.
 * [shown] is whether the user has it switched on where the platform keeps such a choice, and
 * [own] whether this app may rename or delete it ([CalendarSource.saveCalendar]). [from] is where
 * one comes from that the user subscribed to ([SubscribedCalendars]) or that shows what another
 * app keeps ([BirthdayCalendar]) or the law says ([HolidayCalendar]). [tasks] is whether it holds
 * tasks beside events ([TaskState]), which Android's store and most calendars on the web do not.
 */
data class CalendarInfo(
    val id: String,
    val name: String,
    val color: Int,
    val account: String = "",
    val writable: Boolean = true,
    val shown: Boolean = true,
    val own: Boolean = false,
    val from: CalendarOrigin? = null,
    val tasks: Boolean = false,
)

/**
 * The [server] a calendar is published on, the minute it was [fetched] last, and whether the last
 * try [failed]. One that is read on this device is always as of now: it has no such minute, and
 * [server] says in words what is in it. [timed] and [wholeDays] say which kinds of events are in it, and [leads] when this
 * device reminds of them.
 */
data class CalendarOrigin(
    val server: String,
    val fetched: Long?,
    val failed: Boolean = false,
    val leads: CalendarLeads = CalendarLeads(),
    val timed: Boolean = true,
    val wholeDays: Boolean = true,
)

/**
 * How many minutes before its start each event of a calendar reminds that nobody here can write
 * to: one with a time ([timed]) and one that takes whole days ([wholeDays], before its midnight as
 * in [EventDraft.notify]). `null` is not at all.
 */
data class CalendarLeads(val timed: Int? = null, val wholeDays: Int? = null) {
    /** Whether anything reminds. */
    val any: Boolean get() = timed != null || wholeDays != null
}

/**
 * What makes a [CalendarEvent] a task, something to tick off: [done] is the minute it was, or
 * `null` while it is to be done. A task need not be [dated]: "buy a new lamp" is due on no day, and
 * its start and end then mean nothing.
 */
data class TaskState(val done: Long? = null, val dated: Boolean = true)

/**
 * One time an event takes place: an event that repeats comes as one of these for each time.
 *
 * Times are the minutes of the wall clock since 1 January 1970, `day * 1440 + minute`
 * ([WallTime]), so days and hours are plain arithmetic and an event at 9:00 is at 9:00 on both
 * sides of a change to summer time; only a [CalendarSource] knows time zones. [end] is
 * the first minute after it. An [allDay] event starts and ends at midnight.
 *
 * @property id the event, the same for every time a repeating one takes place.
 * @property color the event's own colour, or `null` for its calendar's.
 * @property task what it is when it is a task: due at its start, or on the day it takes whole. One that
 *   repeats comes only once, at the time it is to be done next.
 */
data class CalendarEvent(
    val id: String,
    val calendar: String,
    val title: String,
    val start: Long,
    val end: Long,
    val allDay: Boolean = false,
    val location: String = "",
    val color: Int? = null,
    val repeats: Boolean = false,
    val task: TaskState? = null,
) {
    /** The epoch day it starts on. */
    val firstDay: Long get() = WallTime.day(start)

    /** The last epoch day it touches; one that ends at midnight does not touch the day that begins. */
    val lastDay: Long get() = if (end > start) WallTime.day(end - 1) else firstDay

    /** Whether it is a task that was ticked off. */
    val isDone: Boolean get() = task?.done != null

    /**
     * Whether it is a reminder ("take the bins out") and not an event: something at a moment,
     * without a length. Calendars have no other word for it that every one of them keeps.
     */
    val isReminder: Boolean get() = !allDay && end <= start
}

/**
 * An event as the editor reads and writes it. [id] is `null` for a new one. [occurrence] is the
 * start the opened time of a repeating event had, which says what "only this one" means;
 * [start] and [end] are that time's too, not the first one's.
 *
 * @property notify minutes before the start (for a whole day: before its midnight, so that
 *   -540 is 9:00 on the day) at which a notification reminds of it, the usual one first.
 * @property otherRule a repeat this app cannot show ([Repeat.read]) and leaves as it is.
 * @property zone the time zone a new event keeps its hours in, by its name, where that is another
 *   than the device's: a series from a file ([CalendarFile]). The times here are the device's all the same.
 * @property task what it is when it is a task ([CalendarEvent.task]).
 * @property color the event's own colour, `0xRRGGBB`, or `null` for its calendar's ([EventColors]).
 */
data class EventDraft(
    val id: String? = null,
    val calendar: String = "",
    val title: String = "",
    val start: Long,
    val end: Long,
    val allDay: Boolean = false,
    val location: String = "",
    val notes: String = "",
    val repeat: Repeat? = null,
    val otherRule: String? = null,
    val notify: List<Int> = emptyList(),
    val occurrence: Long? = null,
    val zone: String? = null,
    val task: TaskState? = null,
    val color: Int? = null,
) {
    /** Whether it comes more than once. */
    val repeats: Boolean get() = repeat != null || otherRule != null

    /** [CalendarEvent.isReminder] of what is saved. */
    val isReminder: Boolean get() = !allDay && end <= start
}

/** The event as the text of a calendar file for somebody else, under a name made of its [id] here. */
internal fun EventDraft.toFile(id: String, zone: TimeZone, now: Long): String? =
    IcalItem(IcalItem.create(this, "kpui-$id", zone, now), zone).forOthers(null, start, EditScope.All, now)

/** Which times of a repeating event a change is for. */
enum class EditScope { One, Following, All }

/** The platform names of what the calendar asks for. */
object CalendarPermissions {
    const val Read = "android.permission.READ_CALENDAR"
    const val Write = "android.permission.WRITE_CALENDAR"
}

/**
 * Where the calendar app finds its events (APPS-ROADMAP.md, W12). On Android it is the phone's
 * own store, `CalendarContract`, which every calendar account writes into: DAVx⁵ keeps it in
 * step with a CalDAV server, kpui-backend among them, and no Google account is needed. The
 * tests and the screenshots use [MemoryCalendars]. [StoredCalendars] keeps calendars in files of
 * the app's own, which [CalendarSync] keeps in step with kpui-backend: the desktop has nothing
 * else, and Android shows them beside the phone's ([JoinedCalendars]).
 *
 * The functions suspend, since a phone may hold thousands of events.
 */
interface CalendarSource {
    /** Every calendar, in the order the app lists them. */
    suspend fun calendars(): List<CalendarInfo>

    /** What takes place on the days [from] to [to] (epoch days, both included), also what began before or goes on after, and the tasks due on them. */
    suspend fun events(from: Long, to: Long): List<CalendarEvent>

    /** The event [id] with the time that starts at [start], as the editor shows it, or `null` when it is gone. */
    suspend fun draft(id: String, start: Long): EventDraft?

    /** Writes [draft], for the times [scope] names, and returns the event's id, or `null` when nothing was written. */
    suspend fun save(draft: EventDraft, scope: EditScope = EditScope.All): String?

    /** Deletes the times [scope] names of the event [id], opened at [start]; returns whether they are gone. */
    suspend fun delete(id: String, start: Long, scope: EditScope = EditScope.All): Boolean

    /** Whether tasks can be kept here, if need be in a calendar yet to be made ([saveCalendar]). */
    val keepsTasks: Boolean get() = false

    /** Every task, done or not and with a day or without. */
    suspend fun tasks(): List<CalendarEvent> = emptyList()

    /** Ticks the task [id] off, or takes the tick back; `null` when it was not written. One that repeats is due again instead ([Ticked.next]). */
    suspend fun tick(id: String, done: Boolean): Ticked? = null

    /**
     * Writes an [event] of a file into [calendar], a series with what was changed in it, and
     * returns its id, or `null` when it was not written.
     */
    suspend fun add(event: FileEvent, calendar: String): String? {
        val draft = event.event.copy(calendar = calendar)
        val id = save(draft) ?: return null
        for (start in event.without) delete(id, start, EditScope.One)
        for (time in event.changed) save(time.copy(id = id, calendar = calendar), EditScope.One)
        for (start in event.also) save(draft.copy(start = start, end = start + draft.end - draft.start, repeat = null, otherRule = null))
        return id
    }

    /**
     * The event [id], opened at [start], as the text of a calendar file for somebody else
     * ([IcalItem.forOthers]): that time alone, or the event with every time it takes place. `null` when it is gone.
     */
    suspend fun file(id: String, start: Long, scope: EditScope): String? {
        val draft = draft(id, start) ?: return null
        return (if (scope == EditScope.One) draft.copy(repeat = null, otherRule = null) else draft).toFile(id, TimeZone.getDefault(), System.currentTimeMillis())
    }

    /** The next [count] times of the event [id] from the day [from] on, for what must be planned ahead. */
    suspend fun next(id: String, from: Long, count: Int): List<CalendarEvent> =
        events(from, from + 400).filter { it.id == id && it.firstDay >= from }.sortedBy { it.start }.take(count)

    /** Whether the user can make calendars here, and change and delete the ones that are [CalendarInfo.own]. */
    val makesCalendars: Boolean get() = false

    /** Names and colours the calendar [id], or makes one without it; returns its id, or `null` when nothing was written. */
    suspend fun saveCalendar(id: String?, name: String, color: Int): String? = null

    /** Deletes the calendar [id] with everything in it; returns whether it is gone. */
    suspend fun deleteCalendar(id: String): Boolean = false

    /** Calls [onChange] when something in the calendars changed, in this app or another. */
    fun observe(onChange: () -> Unit): Subscription = Subscription {}
}

/** What came of a tick: when a task that repeats is due [next], and [undo], which puts it back as it was. */
class Ticked(val next: Long?, val undo: suspend () -> Unit)

/** The wall clock's minutes since 1970 that events count in, and the way to and from moments. */
object WallTime {
    const val DAY = 1440L

    /** The epoch day of [minute]. */
    fun day(minute: Long): Long = minute.floorDiv(DAY)

    /** The minutes since midnight of [minute]. */
    fun ofDay(minute: Long): Int = minute.mod(DAY).toInt()

    /** What the clock in [zone] shows at [millis]. */
    fun of(millis: Long, zone: TimeZone): Long = (millis + zone.getOffset(millis)).floorDiv(60_000L)

    /**
     * The moment the clock in [zone] shows [minute]. One that a change to summer time skips
     * comes out after the jump, and of an hour that comes twice it is the first.
     */
    fun millis(minute: Long, zone: TimeZone): Long {
        val local = minute * 60_000L
        // The offsets well before and after: the earlier one holds up to a change.
        val before = zone.getOffset(local - 86_400_000L)
        val after = zone.getOffset(local + 86_400_000L)
        val early = local - before
        if (before == after || zone.getOffset(early) == before) return early
        val late = local - after
        return if (zone.getOffset(late) == after) late else early
    }
}

/** Days as the calendar writes them, in English as the rest of the apps. */
object CalendarText {
    private val names = DateNames.English

    fun weekday(date: CalendarDate): String = names.weekdays[date.dayOfWeek - 1]
    fun month(date: CalendarDate): String = names.months[date.month - 1]

    /** "4 Dec", with the year unless it is [thisYear]. */
    fun short(day: Long, thisYear: Int?): String = CalendarDate.ofEpochDay(day).let { date ->
        "${date.day} ${month(date).take(3)}" + if (date.year == thisYear) "" else " ${date.year}"
    }

    /** "Friday, 4 December", with the year unless it is [thisYear]. */
    fun long(day: Long, thisYear: Int?): String = CalendarDate.ofEpochDay(day).let { date ->
        "${weekday(date)}, ${date.day} ${month(date)}" + if (date.year == thisYear) "" else " ${date.year}"
    }

    /** "Fri, 4 Dec", with the year unless it is [thisYear]. */
    fun medium(day: Long, thisYear: Int?): String =
        weekday(CalendarDate.ofEpochDay(day)).take(3) + ", " + short(day, thisYear)

    /** The year [day] is in. */
    fun year(day: Long): Int = CalendarDate.ofEpochDay(day).year

    /** The number of the week [day] is in, as ISO 8601 counts them: week 1 has the year's first Thursday. */
    fun week(day: Long): Int {
        val thursday = day - (CalendarDate.ofEpochDay(day).dayOfWeek - 4)
        return ((thursday - CalendarDate(CalendarDate.ofEpochDay(thursday).year, 1, 1).epochDay) / 7 + 1).toInt()
    }

    /**
     * The number beside a row of seven days that begins on [first], whatever weekday that is: the
     * week its Thursday is in. A row from Sunday on has six of its days in the week after that Sunday's.
     */
    fun weekOfRow(first: Long): Int = week(first + (4 - CalendarDate.ofEpochDay(first).dayOfWeek).mod(7))
}

/** The arithmetic of changing a series, which every [CalendarSource] needs the same. */
object Series {
    /**
     * The whole series after [draft] changed one of its times: [start] is where the series
     * began and [repeat] how it came again. What moved is moved for all of them, and the
     * weekdays and the last day with it: Tuesdays moved by a day are Wednesdays. One that does not repeat any
     * more is left at the time that was opened, not where the series began.
     */
    fun moved(start: Long, repeat: Repeat?, draft: EventDraft): EventDraft {
        if (!draft.repeats) return draft.copy(occurrence = null)
        val shift = draft.start - (draft.occurrence ?: start)
        var first = start + shift
        val length = draft.end - draft.start
        var now = draft.repeat
        if (now != null) {
            val days = WallTime.day(first) - WallTime.day(start)
            if (now == repeat && days != 0L) {
                val turn = days.mod(7)
                val mask = now.days
                if (mask != 0) now = now.copy(days = ((mask shl turn) or (mask shr (7 - turn))) and 0b1111111)
                // The last day too, or a series that ends soon would end before it begins.
                val until = now.until
                if (until != null) now = now.copy(until = until + days)
                if (now.nth != 0) now = now.copy(nth = Repeat.nthOf(CalendarDate.ofEpochDay(WallTime.day(first))))
            }
            // Other weekdays than before: the series starts on the first of them.
            val on = now.days
            if (on != 0) while (on and (1 shl (CalendarDate.ofEpochDay(WallTime.day(first)).dayOfWeek - 1)) == 0) first += WallTime.DAY
        }
        return draft.copy(start = first, end = first + length, repeat = now, occurrence = null)
    }

    /**
     * The new series that [draft] and the times after it become when the old one, which began
     * on [start] with [repeat], ends before them ([endedBefore]).
     */
    fun following(start: Long, repeat: Repeat?, draft: EventDraft): EventDraft {
        val from = draft.occurrence ?: start
        val now = draft.repeat
        val left = if (now?.count != null && now.count == repeat?.count) {
            val gone = repeat.occurrences(WallTime.day(start)).takeWhile { it < WallTime.day(from) }.count()
            now.copy(count = (now.count - gone).coerceAtLeast(1))
        } else {
            now
        }
        // The days turn with a move, as for the whole series.
        val turned = moved(from, if (left != now) left else repeat, draft.copy(repeat = left))
        return turned.copy(id = null)
    }

    /** [repeat] without the times from [day] on. */
    fun endedBefore(repeat: Repeat, day: Long): Repeat = repeat.copy(until = day - 1, count = null)
}

/** Calendars kept in memory: the desktop, the tests and the screenshots. */
class MemoryCalendars(
    internal val infos: List<CalendarInfo> = listOf(CalendarInfo("personal", "Personal", 0x2E8B57, "This phone", tasks = true)),
    events: List<EventDraft> = emptyList(),
    /** What the clock shows, for ticks. */
    private val now: () -> Long = { WallTime.of(System.currentTimeMillis(), TimeZone.getDefault()) },
) : CalendarSource {
    /** An event with the days on which it does not take place although it would. */
    private class Kept(val event: EventDraft, val without: Set<Long> = emptySet())

    private var kept: List<Kept> = events.mapIndexed { index, event -> Kept(event.copy(id = event.id ?: "e${index + 1}")) }
    private var made = events.size
    private var listeners = emptyList<() -> Unit>()

    /** Every event and task as it is kept, a series at its first time: what fills another place with the same. */
    internal val all: List<EventDraft> get() = kept.map { it.event }

    /** Whether [save] and [delete] work; a test turns it off to see what a failure shows. */
    var saves: Boolean = true

    override suspend fun calendars(): List<CalendarInfo> = infos

    override suspend fun events(from: Long, to: Long): List<CalendarEvent> = kept.flatMap { if (it.event.task != null) listOf(task(it.event)) else times(it, from, to) }
        .filter { it.task?.dated != false && it.firstDay <= to && it.lastDay >= from }
        .sortedWith(compareBy({ it.start }, { it.id }))

    private fun times(series: Kept, from: Long, to: Long): List<CalendarEvent> {
        val event = series.event
        val first = WallTime.day(event.start)
        // How many days after its first one an occurrence may still go on.
        val reach = WallTime.day(event.end) - first
        val days = event.repeat?.occurrences(first) ?: sequenceOf(first)
        return days.takeWhile { it <= to }.filter { it + reach >= from && it !in series.without }.map { day ->
            val shift = (day - first) * WallTime.DAY
            CalendarEvent(
                event.id!!, event.calendar, event.title, event.start + shift, event.end + shift, event.allDay,
                event.location, event.color, event.repeats,
            )
        }.filter { it.lastDay >= from }.toList()
    }

    private fun task(event: EventDraft) =
        CalendarEvent(event.id!!, event.calendar, event.title, event.start, event.end, event.allDay, event.location, event.color, event.repeats, event.task)

    override val keepsTasks: Boolean get() = infos.any { it.tasks }

    override suspend fun tasks(): List<CalendarEvent> = kept.filter { it.event.task != null }.map { task(it.event) }

    override suspend fun tick(id: String, done: Boolean): Ticked? {
        val old = find(id)?.takeIf { saves } ?: return null
        val event = old.event
        val first = WallTime.day(event.start)
        val next = if (done) event.repeat?.occurrences(first)?.takeWhile { it < first + 4000 }?.firstOrNull { it > first && it >= WallTime.day(now()) } else null
        val by = ((next ?: first) - first) * WallTime.DAY
        val new = Kept(event.copy(start = event.start + by, end = event.end + by, task = event.task?.copy(done = if (done && next == null) now() else null)))
        replace(old, new)
        changed()
        return Ticked(next?.let { new.event.start }) {
            replace(new, old)
            changed()
        }
    }

    private fun find(id: String): Kept? = kept.firstOrNull { it.event.id == id }

    override suspend fun draft(id: String, start: Long): EventDraft? {
        val event = find(id)?.event ?: return null
        if (event.task != null) return event.copy(occurrence = event.start)
        return event.copy(start = start, end = start + event.end - event.start, occurrence = start)
    }

    override suspend fun save(draft: EventDraft, scope: EditScope): String? {
        if (!saves || infos.none { it.id == draft.calendar && it.writable }) return null
        val old = draft.id?.let { find(it) ?: return null }
        val from = draft.occurrence ?: old?.event?.start ?: draft.start
        val saved = when {
            old == null -> add(draft.copy(occurrence = null))
            !old.event.repeats || scope == EditScope.All || scope == EditScope.Following && from == old.event.start -> {
                val whole = Series.moved(old.event.start, old.event.repeat, draft)
                val days = WallTime.day(whole.start) - WallTime.day(old.event.start)
                replace(old, Kept(whole, old.without.mapTo(HashSet()) { it + days }))
                draft.id
            }
            scope == EditScope.One -> {
                replace(old, Kept(old.event, old.without + WallTime.day(from)))
                add(draft.copy(repeat = null, occurrence = null))
            }
            else -> {
                val rest = Series.following(old.event.start, old.event.repeat, draft)
                val days = WallTime.day(rest.start) - WallTime.day(from)
                replace(old, Kept(old.event.copy(repeat = Series.endedBefore(old.event.repeat!!, WallTime.day(from))), old.without))
                // What was taken out of the later times stays out.
                add(rest, old.without.filter { it > WallTime.day(from) }.mapTo(HashSet()) { it + days })
            }
        }
        changed()
        return saved
    }

    private fun add(event: EventDraft, without: Set<Long> = emptySet()): String {
        val id = "e${++made}"
        kept = kept + Kept(event.copy(id = id), without)
        return id
    }

    private fun replace(old: Kept, now: Kept?) {
        kept = kept.mapNotNull { if (it === old) now else it }
    }

    override suspend fun delete(id: String, start: Long, scope: EditScope): Boolean {
        val old = find(id) ?: return false
        if (!saves) return false
        val repeat = old.event.repeat
        when {
            repeat == null || scope == EditScope.All || scope == EditScope.Following && start == old.event.start -> replace(old, null)
            scope == EditScope.One -> replace(old, Kept(old.event, old.without + WallTime.day(start)))
            else -> replace(old, Kept(old.event.copy(repeat = Series.endedBefore(repeat, WallTime.day(start))), old.without))
        }
        changed()
        return true
    }

    private fun changed() {
        for (listener in listeners) listener()
    }

    override fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        return Subscription { listeners = listeners - onChange }
    }

    companion object {
        /** A made-up pupil's calendars around [today] (an epoch day): lessons, a trip, birthdays, reminders, tasks. */
        fun sample(today: Long): MemoryCalendars {
            val monday = today - (CalendarDate.ofEpochDay(today).dayOfWeek - 1)
            val year = CalendarDate.ofEpochDay(today).year
            fun at(day: Long, hour: Int, minute: Int = 0) = day * WallTime.DAY + hour * 60 + minute
            fun event(calendar: String, title: String, day: Long, from: Int, to: Int, place: String = "", repeat: Repeat? = null, notes: String = "", notify: List<Int> = listOf(15)) =
                EventDraft(null, calendar, title, day * WallTime.DAY + from, day * WallTime.DAY + to, location = place, notes = notes, repeat = repeat, notify = notify)
            fun days(calendar: String, title: String, first: Long, last: Long = first, place: String = "", repeat: Repeat? = null) =
                EventDraft(null, calendar, title, first * WallTime.DAY, (last + 1) * WallTime.DAY, allDay = true, location = place, repeat = repeat)
            fun task(calendar: String, title: String, day: Long?, minute: Int? = null, repeat: Repeat? = null, done: Long? = null): EventDraft {
                val start = (day ?: 0L) * WallTime.DAY + (minute ?: 0)
                return EventDraft(
                    null, calendar, title, start, if (minute == null) start + WallTime.DAY else start, allDay = minute == null, repeat = repeat,
                    notify = if (day == null) emptyList() else listOf(if (minute == null) -540 else 0), task = TaskState(done, dated = day != null),
                )
            }
            // The lessons began some weeks ago, so that the weeks before are not empty.
            val term = monday - 8 * 7
            fun lesson(weekday: Int, from: Int, to: Int, title: String, room: String) =
                event("school", title, term + weekday, from, to, room, Repeat(RepeatUnit.Week), notify = emptyList())
            return MemoryCalendars(
                listOf(
                    CalendarInfo("personal", "Personal", 0x2E8B57, "This phone", tasks = true),
                    CalendarInfo("school", "School", 0x3367D6, "kpui server", tasks = true),
                    CalendarInfo("family", "Family", 0xD9822B, "kpui server", tasks = true),
                    CalendarInfo("holidays", "Holidays in Austria", 0xB3475E, "Subscribed", writable = false),
                ),
                listOf(
                    lesson(0, 8 * 60, 9 * 60 + 40, "Mathematics", "Room 214"),
                    lesson(0, 10 * 60, 11 * 60 + 40, "German", "Room 214"),
                    lesson(1, 8 * 60, 9 * 60 + 40, "Programming", "Lab 2"),
                    lesson(1, 10 * 60, 11 * 60 + 40, "Physics", "Room 118"),
                    lesson(2, 9 * 60, 10 * 60 + 40, "English", "Room 210"),
                    lesson(2, 11 * 60, 13 * 60, "Databases", "Lab 1"),
                    lesson(3, 8 * 60, 9 * 60 + 40, "History", "Room 109"),
                    lesson(3, 10 * 60, 12 * 60, "Programming", "Lab 2"),
                    lesson(4, 8 * 60, 9 * 60 + 40, "Mathematics", "Room 214"),
                    lesson(4, 10 * 60, 11 * 60 + 40, "Sports", "Gym"),
                    event("personal", "Football training", term + 1, 17 * 60 + 30, 19 * 60, "Sports ground", Repeat(RepeatUnit.Week, days = 0b0001010)),
                    event("personal", "Dentist", monday + 2, 14 * 60 + 30, 15 * 60 + 15, "Hauptstraße 12", notes = "Bring the insurance card.", notify = listOf(60)),
                    event("family", "Dinner at Grandma's", monday + 5, 18 * 60, 21 * 60, "Linz"),
                    event("personal", "Study group", monday + 2, 14 * 60, 16 * 60, "Library"),
                    event("school", "Maths test", monday + 11, 8 * 60, 9 * 60 + 40, "Room 214", notify = listOf(1440)),
                    EventDraft(null, "personal", "Hand in the physics report", at(monday + 3, 16), at(monday + 3, 16), notify = listOf(0)),
                    EventDraft(null, "personal", "Take the bins out", at(monday, 19), at(monday, 19), repeat = Repeat(RepeatUnit.Week, every = 2), notify = listOf(0)),
                    days("family", "Weekend in Salzburg", monday + 12, monday + 13, "Salzburg"),
                    days("family", "Mum's birthday", CalendarDate(year - 1, 12, 9).epochDay, repeat = Repeat(RepeatUnit.Year)),
                    days("holidays", "Immaculate Conception", CalendarDate(year - 1, 12, 8).epochDay, repeat = Repeat(RepeatUnit.Year)),
                    days("holidays", "Christmas Day", CalendarDate(year - 1, 12, 25).epochDay, repeat = Repeat(RepeatUnit.Year)),
                    days("holidays", "New Year's Day", CalendarDate(year - 1, 1, 1).epochDay, repeat = Repeat(RepeatUnit.Year)),
                    task("personal", "Return the library books", today - 2),
                    task("personal", "Print the German essay", today, 17 * 60),
                    task("school", "Maths, page 84, 1 to 6", today + 1),
                    task("family", "Clean the kitchen", today + 3, repeat = Repeat(RepeatUnit.Week)),
                    task("personal", "Renew the bus ticket", today + 12),
                    task("personal", "New batteries for the remote", null),
                    task("family", "Find a present for Dad", null),
                    task("personal", "Call the bike shop", today - 1, done = at(today - 1, 15, 20)),
                    task("school", "Read chapter 3", today, done = at(today, 7, 50)),
                ),
                now = { at(today, 9, 41) },
            )
        }
    }
}
