package dev.kpui.examples.apps.health

import dev.kpui.CalendarDate
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.steps.StepLog
import dev.kpui.examples.platform.Zone

/** What happened to the screen: see [UseEvent]. */
enum class UseKind {
    /** A page of an app came to the front. */
    Front,

    /** A page of an app left it again. */
    Left,

    /** The screen went dark, or the phone was turned off: nothing is in front any more. */
    Dark,

    /** The phone was unlocked. */
    Unlocked,
}

/** One line of the phone's own record of what was used: at [at] milliseconds since 1970, [page] of [app]. */
class UseEvent(val at: Long, val kind: UseKind, val app: String = "", val page: String = "")

/**
 * The longest time from an evening to the next midday in which the phone was not used, [from] and
 * [to] in milliseconds since 1970. It is no measured sleep, only the frame for it. [looks] is how
 * often the phone was used in between, each time for less than two minutes.
 */
data class Night(val from: Long, val to: Long, val looks: Int = 0) {
    val millis: Long get() = to - from
}

/**
 * How the phone was used on [day], an epoch day.
 *
 * @property seconds the seconds with an app in front, in the whole day.
 * @property hours the same for each of its 24 hours, `null` where that is no longer known.
 * @property apps the seconds of each app by its id, empty where that is no longer known.
 * @property unlocks how often it was unlocked, 0 where the phone does not say.
 * @property night the night that ended on this day, `null` where there was none to see.
 */
class ScreenDay(
    val day: Long,
    val seconds: Int,
    val hours: IntArray? = null,
    val apps: Map<String, Int> = emptyMap(),
    val unlocks: Int = 0,
    val night: Night? = null,
)

/** Turns the phone's record into days. */
object ScreenTime {
    // Between two pages or two apps there is a moment with neither.
    private const val PAUSE = 60_000L
    private const val LOOK = 2 * 60_000L
    private const val SHORTEST_NIGHT = 3 * 3_600_000L
    private const val HOUR = 3_600_000L
    private const val DAY = 86_400_000L

    private class Stretch(val app: String, val from: Long, val to: Long)

    /**
     * The days from [first] to that of [now], by the clock of [zone]. [events] are in their order,
     * and best begin a day earlier, for the first night. A day in which nothing happened is one
     * with 0 seconds.
     */
    fun days(events: List<UseEvent>, first: Long, now: Long, zone: Zone): List<ScreenDay> {
        val last = StepLog.dayOf(now, zone)
        if (last < first) return emptyList()
        val stretches = stretches(events, now)
        val count = (last - first + 1).toInt()
        val hours = Array(count) { LongArray(24) }
        val apps = Array(count) { HashMap<String, Long>() }
        val unlocks = IntArray(count)
        for (it in stretches) {
            var at = it.from
            while (at < it.to) {
                val local = at + zone.getOffset(at)
                val end = minOf(at + HOUR - local.mod(HOUR), it.to)
                val index = (local.floorDiv(DAY) - first).toInt()
                if (index in 0 until count) {
                    hours[index][(local.mod(DAY) / HOUR).toInt()] += end - at
                    apps[index][it.app] = (apps[index][it.app] ?: 0L) + end - at
                }
                at = end
            }
        }
        for (event in events) if (event.kind == UseKind.Unlocked) {
            val index = (StepLog.dayOf(event.at, zone) - first).toInt()
            if (index in 0 until count) unlocks[index]++
        }
        val nights = nights(stretches, zone)
        return List(count) { index ->
            val seconds = IntArray(24) { (hours[index][it] / 1000L).toInt() }
            ScreenDay(
                first + index, seconds.sum(), seconds,
                apps[index].mapValues { (it.value / 1000L).toInt() }.filterValues { it > 0 }, unlocks[index], nights[first + index],
            )
        }
    }

    // What was in front from when to when. Side by side, two apps are both there: the one that came
    // last counts, so that a minute stays a minute.
    private fun stretches(events: List<UseEvent>, now: Long): List<Stretch> {
        val found = ArrayList<Stretch>()
        val open = ArrayList<UseEvent>()
        var since = 0L
        fun close(at: Long) {
            val app = open.lastOrNull()?.app ?: return
            if (at > since) found += Stretch(app, since, at)
        }
        for (event in events) when (event.kind) {
            UseKind.Front -> {
                close(event.at)
                open.removeAll { it.app == event.app && it.page == event.page }
                open += event
                since = event.at
            }
            UseKind.Left -> {
                val index = open.indexOfFirst { it.app == event.app && it.page == event.page }
                if (index == open.lastIndex && index >= 0) {
                    close(event.at)
                    since = event.at
                }
                if (index >= 0) open.removeAt(index)
            }
            UseKind.Dark -> {
                close(event.at)
                open.clear()
            }
            UseKind.Unlocked -> {}
        }
        close(now)
        return found
    }

    // By the day they end on.
    private fun nights(stretches: List<Stretch>, zone: Zone): Map<Long, Night> {
        val uses = ArrayList<LongArray>()
        for (it in stretches) {
            val before = uses.lastOrNull()
            if (before != null && it.from - before[1] < PAUSE) before[1] = maxOf(before[1], it.to) else uses += longArrayOf(it.from, it.to)
        }
        val nights = HashMap<Long, Night>()
        var from: Long? = null
        var looks = 0
        for ((start, end) in uses) {
            // The clock looked at in the dark does not end a night.
            if (end - start < LOOK) {
                if (from != null) looks++
                continue
            }
            if (from != null) {
                val night = Night(from, start, looks)
                val day = StepLog.dayOf(start, zone)
                val midnight = day * DAY
                val slept = from + zone.getOffset(from)
                val woke = start + zone.getOffset(start)
                val fits = slept >= midnight - 6 * HOUR && slept <= midnight + 6 * HOUR && woke <= midnight + 14 * HOUR
                if (fits && night.millis >= SHORTEST_NIGHT && night.millis > (nights[day]?.millis ?: 0L)) nights[day] = night
            }
            from = end
            looks = 0
        }
        return nights
    }
}

/**
 * The [ScreenDay]s, kept in [settings] on this phone and nowhere else: Android forgets its own
 * record after a few days. The last [HOURS_KEPT] days keep their hours, the last [APPS_KEPT] their
 * apps, and every day its total.
 */
class ScreenLog(private val settings: SettingsStore) {
    private val recent = HashMap<Long, ScreenDay>()
    private val older = HashMap<Long, ScreenDay>()

    /** The last day that was put in, `null` before the first: from there on the phone is asked again. */
    var last: Long? = null
        private set

    init {
        for (key in settings.keys) if (key.startsWith(YEAR)) for (entry in settings[key].orEmpty().split(' ')) {
            val parts = entry.split(':').map { it.toLongOrNull() ?: 0L }
            if (parts.size == 3) older[parts[0]] = ScreenDay(parts[0], parts[1].toInt(), unlocks = parts[2].toInt())
        }
        val lines = settings[RECENT].orEmpty().split('\n')
        // What another version wrote is kept beside this one's (UPDATES-ROADMAP.md, rule 5).
        if (lines.first() == VERSION) for (line in lines.drop(1)) readLine(line)
        else if (RECENT in settings && UNREAD !in settings) settings[UNREAD] = settings[RECENT].orEmpty()
        for (day in recent.keys) older.remove(day)
        last = recent.keys.maxOrNull()
    }

    /** What is known of [day]: `null` for one the phone was not asked about. */
    operator fun get(day: Long): ScreenDay? = recent[day] ?: older[day]

    /** The seconds of [day], 0 where nothing is known. */
    fun seconds(day: Long): Int = get(day)?.seconds ?: 0

    /** The first day there is, `null` before it. */
    val firstDay: Long? get() = days.minOrNull()

    /** The days with a record, in no particular order. */
    val days: Set<Long> get() = recent.keys + older.keys

    /**
     * Takes [days] in and writes them down. A day only ever grows: one of which the phone has
     * forgotten a part already stays as it was.
     */
    fun put(days: List<ScreenDay>) {
        for (day in days) {
            val known = get(day.day)
            if (known == null || day.seconds >= known.seconds) recent[day.day] = day
        }
        // Days before the first use are days before the phone, or before what it still knows.
        val first = this.days.filter { seconds(it) > 0 }.minOrNull() ?: return
        recent.keys.removeAll { it < first }
        last = recent.keys.max()
        save()
    }

    /** Forgets every day. */
    fun clear() {
        recent.clear()
        older.clear()
        last = null
        for (key in settings.keys) if (key == RECENT || key == UNREAD || key.startsWith(YEAR)) settings.remove(key)
    }

    private fun save() {
        val newest = last ?: return
        val years = HashSet<Int>()
        for (day in recent.keys.filter { it <= newest - HOURS_KEPT }) {
            older[day] = recent.remove(day)!!.let { ScreenDay(day, it.seconds, unlocks = it.unlocks) }
            years += CalendarDate.ofEpochDay(day).year
        }
        for (year in years) settings[YEAR + year] =
            older.keys.filter { CalendarDate.ofEpochDay(it).year == year }.sorted().joinToString(" ") { "$it:${older[it]!!.seconds}:${older[it]!!.unlocks}" }
        settings[RECENT] = buildString {
            append(VERSION).append('\n')
            for (day in recent.keys.sorted()) {
                val it = recent.getValue(day)
                append(day).append(' ').append((it.hours ?: IntArray(24)).joinToString(",")).append(' ').append(it.unlocks).append(' ')
                val night = it.night
                if (night == null) append('-') else append(night.from).append(',').append(night.to).append(',').append(night.looks)
                if (day > newest - APPS_KEPT) {
                    for ((app, seconds) in it.apps.entries.sortedByDescending { it.value }.take(MOST_APPS)) append(' ').append(app).append('=').append(seconds)
                }
                append('\n')
            }
        }
    }

    private fun readLine(line: String) {
        val parts = line.split(' ')
        if (parts.size < 4) return
        val day = parts[0].toLongOrNull() ?: return
        val hours = parts[1].split(',').map { it.toIntOrNull()?.coerceAtLeast(0) ?: 0 }
        if (hours.size != 24) return
        val night = parts[3].split(',').mapNotNull { it.toLongOrNull() }.takeIf { it.size == 3 }?.let { Night(it[0], it[1], it[2].toInt()) }
        val apps = parts.drop(4).associate { it.substringBeforeLast('=') to (it.substringAfterLast('=').toIntOrNull() ?: 0) }
        recent[day] = ScreenDay(day, hours.sum(), hours.toIntArray(), apps, parts[2].toIntOrNull() ?: 0, night)
    }

    companion object {
        /** How many days keep their hours and their night. */
        const val HOURS_KEPT = 62L

        /** How many days keep what each app took. */
        const val APPS_KEPT = 14L
        private const val MOST_APPS = 20

        private const val VERSION = "kpui-screen 1"
        private const val RECENT = "screen.recent"
        private const val UNREAD = "screen.unread"
        private const val YEAR = "screen.year."
    }
}
