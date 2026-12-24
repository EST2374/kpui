package dev.kpui.examples.apps.steps

import dev.kpui.CalendarDate
import dev.kpui.SettingsStore
import java.util.TimeZone

/**
 * What the phone's step counter said once. The sensor counts from the phone's start and never
 * goes back until the next one, so steps are the difference of two readings.
 *
 * @property count the steps since the phone started.
 * @property at when it said so, in milliseconds since 1970 (the last step's time, not the time
 *   the reading arrived: Android keeps readings back to let the phone sleep).
 * @property boot which start of the phone this is; a reading of another one starts from zero.
 * @property bootedAt when the phone started, in milliseconds since 1970.
 */
class StepReading(val count: Long, val at: Long, val boot: Int = 0, val bootedAt: Long = 0L)

/** The steps of one [day] (an epoch day): in each of its 24 [hours], where that is still known. */
class StepDay(val day: Long, val total: Int, val hours: IntArray? = null)

/**
 * The steps of every day, made from the sensor's readings ([add]) and kept in [settings], on this
 * phone and nowhere else.
 *
 * The last [HOURS_KEPT] days are kept by the hour, older ones as a total. What the days hold and
 * the reading they were counted up to are one value in the settings, so a process that ends at
 * any moment never counts a step twice: either both are saved, or the next reading brings the
 * same steps again.
 */
class StepLog(private val settings: SettingsStore) {
    // By epoch day. The recent ones hold their hours, the others a total.
    private val recent = HashMap<Long, IntArray>()
    private val older = HashMap<Long, Int>()

    // The years whose totals changed since they were written.
    private val changedYears = HashSet<Int>()

    /** The reading that is counted already; the next one adds the difference. */
    var last: StepReading? = null
        private set

    /** The first and the last day with a record, `null` before the first reading. */
    var firstDay: Long? = null
        private set

    // The steps of the walk that is watched now, by the phone's counter and by [StepFinder].
    private var counted = 0L
    private var found = 0L

    /** When the first reading came, in milliseconds since 1970; that day began without the app. */
    var since: Long? = null
        private set

    init {
        read()
    }

    /** What is known of [day]: `null` for a day nothing was counted on. */
    operator fun get(day: Long): StepDay? =
        recent[day]?.let { StepDay(day, it.sum(), it) } ?: older[day]?.let { StepDay(day, it) }

    /** The steps of [day], 0 where nothing is known. */
    fun total(day: Long): Int = recent[day]?.sum() ?: older[day] ?: 0

    /** The days with a record, in no particular order. */
    val days: Set<Long> get() = recent.keys + older.keys

    /**
     * Counts [reading] and returns whether it brought steps. Steps since the reading before are
     * spread evenly over the time between, by the clock of [zone]: with a gap over midnight,
     * after hours without the app, that is the best guess at which day they belong to.
     */
    fun add(reading: StepReading, zone: TimeZone): Boolean {
        val before = last
        if (before == null) {
            // Steps before the first reading belong to nobody's day: the counter has gone since
            // the phone started, which may be weeks ago.
            last = reading
            if (since == null) since = reading.at
            val today = dayOf(reading.at, zone)
            if (firstDay == null) firstDay = today
            recent.getOrPut(today) { IntArray(24) }
            return true
        }
        val restarted = reading.boot != before.boot
        // The sensor's answer to being asked anew can be older than what is counted already.
        if (!restarted && reading.count <= before.count && reading.at <= before.at) return false
        var from = before.at
        val steps = when {
            restarted -> {
                from = maxOf(from, reading.bootedAt)
                reading.count.takeIf { believable(it, from, reading.at) } ?: 0L
            }
            reading.count >= before.count -> reading.count - before.count
            // The counter began again without a restart: the sensor's own chip did.
            else -> reading.count.takeIf { believable(it, from, reading.at) } ?: 0L
        }
        last = reading
        if (steps <= 0L) return false
        val known = maxOf(counted, found)
        counted += steps
        return give(maxOf(counted, found) - known, from, reading.at, zone)
    }

    /** The phone's motion is watched from now on: what [find] says and what [add] says are the same steps. */
    fun watch() {
        counted = 0L
        found = 0L
    }

    /**
     * Counts the [steps] that a [StepFinder] saw between [from] and [to], as far as the phone's own
     * counter did not tell of them since [watch], and returns whether that brought any. Of the two
     * the one that saw more of the walk is right: both leave steps out rather than making them up.
     */
    fun find(steps: Int, from: Long, to: Long, zone: TimeZone): Boolean {
        val known = maxOf(counted, found)
        found += steps
        return give(maxOf(counted, found) - known, from, to, zone)
    }

    private fun give(steps: Long, from: Long, to: Long, zone: TimeZone): Boolean {
        if (steps <= 0L) return false
        spread(steps, from, to, zone)
        return true
    }

    /** Forgets [last], so that what is walked from now until the next reading is not counted. */
    fun pause() {
        last = null
    }

    /** Forgets everything, the days too. */
    fun clear() {
        recent.clear()
        older.clear()
        changedYears.clear()
        last = null
        watch()
        since = null
        firstDay = null
        for (key in settings.keys) if (key == RECENT || key == UNREAD || key.startsWith(YEAR)) settings.remove(key)
    }

    // Nobody takes more than about five steps a second: a count above that after the counter
    // began anew is not what was walked since.
    private fun believable(steps: Long, from: Long, to: Long): Boolean = steps <= (to - from).coerceAtLeast(0L) / 1000L * 5L + 20L

    private fun spread(steps: Long, from: Long, to: Long, zone: TimeZone) {
        val start = maxOf(from, to - LONGEST_GAP)
        val length = to - start
        if (length <= 0L) {
            // The phone's clock was put back: the steps are of now, whatever it says.
            put(to, steps, zone)
            return
        }
        var at = start
        var given = 0L
        while (at < to) {
            val local = at + zone.getOffset(at)
            val end = minOf(at + HOUR - local.mod(HOUR), to)
            val until = if (end == to) steps else (steps.toDouble() * (end - start) / length).toLong()
            if (until > given) put(at, until - given, zone)
            given = until
            at = end
        }
    }

    private fun put(at: Long, steps: Long, zone: TimeZone) {
        val local = at + zone.getOffset(at)
        val day = local.floorDiv(DAY)
        val hours = recent[day]
        val old = older[day]
        // A day whose hours are gone gets the steps on its total.
        if (hours == null && old != null) {
            older[day] = old + steps.toInt()
            changedYears += yearOf(day)
        } else {
            val into = hours ?: IntArray(24).also { recent[day] = it }
            into[(local.mod(DAY) / HOUR).toInt()] += steps.toInt()
        }
        if (day < (firstDay ?: Long.MAX_VALUE)) firstDay = day
    }

    // -----------------------------------------------------------------------------------------
    // Keeping it
    // -----------------------------------------------------------------------------------------

    /** Writes what [add] changed into the settings. */
    fun save() {
        val newest = recent.keys.maxOrNull() ?: 0L
        for (day in recent.keys.filter { it <= newest - HOURS_KEPT }) {
            older[day] = recent.remove(day)!!.sum()
            changedYears += yearOf(day)
        }
        // The totals first: until the hours are written without them, both say the same.
        for (year in changedYears) saveYear(year)
        changedYears.clear()
        settings[RECENT] = buildString {
            append(VERSION).append('\n')
            append("since ").append(since ?: "-").append('\n')
            val last = last
            if (last == null) append("last -\n")
            else append("last ").append(last.count).append(' ').append(last.at).append(' ').append(last.boot).append(' ').append(last.bootedAt).append('\n')
            for (day in recent.keys.sorted()) append(day).append(' ').append(recent.getValue(day).joinToString(",")).append('\n')
        }
    }

    private fun saveYear(year: Int) {
        settings[YEAR + year] = older.keys.filter { yearOf(it) == year }.sorted().joinToString(" ") { "$it:${older[it]}" }
    }

    private fun yearOf(day: Long): Int = CalendarDate.ofEpochDay(day).year

    private fun read() {
        for (key in settings.keys) {
            if (!key.startsWith(YEAR)) continue
            for (entry in settings[key].orEmpty().split(' ')) {
                val day = entry.substringBefore(':').toLongOrNull() ?: continue
                older[day] = entry.substringAfter(':', "").toIntOrNull()?.coerceAtLeast(0) ?: continue
            }
        }
        val text = settings[RECENT]
        if (text != null) {
            val lines = text.split('\n')
            // Another version wrote this (a newer build that was put back): it is kept beside what
            // this one begins, and never overwritten (UPDATES-ROADMAP.md, rule 5).
            if (lines.first() != VERSION) {
                if (UNREAD !in settings) settings[UNREAD] = text
            } else {
                for (line in lines.drop(1)) readLine(line)
            }
        }
        for (day in recent.keys) older.remove(day)
        firstDay = days.minOrNull()
    }

    private fun readLine(line: String) {
        val key = line.substringBefore(' ')
        val value = line.substringAfter(' ', "")
        when (key) {
            "since" -> since = value.toLongOrNull()
            "last" -> {
                val parts = value.split(' ').mapNotNull { it.toLongOrNull() }
                if (parts.size == 4) last = StepReading(parts[0], parts[1], parts[2].toInt(), parts[3])
            }
            else -> {
                val day = key.toLongOrNull() ?: return
                val hours = value.split(',').map { it.toIntOrNull()?.coerceAtLeast(0) ?: 0 }
                if (hours.size == 24) recent[day] = hours.toIntArray()
            }
        }
    }

    companion object {
        /** How many days keep their hours. */
        const val HOURS_KEPT = 62L

        /** The longest time steps are spread over: a phone that did not run the app for a year. */
        private const val LONGEST_GAP = 366L * 86_400_000L

        private const val HOUR = 3_600_000L
        private const val DAY = 86_400_000L
        private const val VERSION = "kpui-steps 1"
        private const val RECENT = "recent"
        private const val UNREAD = "recent.unread"
        private const val YEAR = "year."

        /** The epoch day [millis] falls on in [zone]. */
        fun dayOf(millis: Long, zone: TimeZone): Long = (millis + zone.getOffset(millis)).floorDiv(DAY)
    }
}
