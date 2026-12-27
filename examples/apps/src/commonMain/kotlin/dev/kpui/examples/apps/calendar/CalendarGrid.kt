package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate

/** Where one event stands in a day's hours: from [top] to [bottom] minutes, in [column] of [columns] beside others. */
class Slot(val event: CalendarEvent, val top: Int, val bottom: Int, val column: Int, val columns: Int)

/**
 * One event in a week of the month: over the days [from] to [to] (0 to 6), in the line [lane]
 * from the top. [begins] and [ends] say whether it does so in this week or goes on beside it.
 */
class Bar(val event: CalendarEvent, val from: Int, val to: Int, val lane: Int, val begins: Boolean, val ends: Boolean)

/** The [bars] of a week that there is room for, and for each of its days how many events there are [more]. */
class WeekBars(val bars: List<Bar>, val more: IntArray)

/** The arithmetic of a day's hours, apart from the view so that a test can look at it. */
object CalendarGrid {
    /** The least a block takes, in minutes, so that a reminder and a short event can be read and tapped. */
    const val LEAST = 30

    /** The first and the last day the pages of the month, the week and the day all reach. */
    val FIRST = CalendarDate(1970, 1, 5)
    val LAST = CalendarDate(2199, 10, 31)

    /** Whether [event] stands above the hours: whole days, and what goes on for a day or more. */
    fun above(event: CalendarEvent): Boolean = event.allDay || event.end - event.start >= WallTime.DAY

    /**
     * Places the [events] of [day] that have a time. Events at the same time stand side by side
     * in as many columns as are needed at once, and one that overlaps nothing takes the width.
     */
    fun slots(events: List<CalendarEvent>, day: Long): List<Slot> {
        val midnight = day * WallTime.DAY
        class Block(val event: CalendarEvent, val top: Int, val bottom: Int) { var column = 0 }
        val blocks = events.filter { !above(it) }.map { event ->
            // One from the evening before starts at midnight here, and one into the night ends there.
            val bottom = (event.end - midnight).coerceAtMost(WallTime.DAY).toInt()
            val top = (event.start - midnight).coerceIn(0L, WallTime.DAY - LEAST).toInt()
            Block(event, top, maxOf(bottom, top + LEAST))
        }.sortedWith(compareBy({ it.top }, { -it.bottom }))
        val out = ArrayList<Slot>()
        var from = 0
        while (from < blocks.size) {
            // A group: everything that touches, directly or through another.
            var end = blocks[from].bottom
            var to = from + 1
            while (to < blocks.size && blocks[to].top < end) end = maxOf(end, blocks[to++].bottom)
            val ends = ArrayList<Int>()
            for (index in from until to) {
                val block = blocks[index]
                val free = ends.indexOfFirst { it <= block.top }
                block.column = if (free >= 0) free else ends.size
                if (free >= 0) ends[free] = block.bottom else ends += block.bottom
            }
            for (index in from until to) blocks[index].let { out += Slot(it.event, it.top, it.bottom, it.column, ends.size) }
            from = to
        }
        return out
    }

    /**
     * Places the events of the week that begins on [start] below its dates, in [lines] lines:
     * one that lasts for days is one bar in one line, and what ends a day before another begins
     * leaves its line to it. A day with more than fits says in its last line how many are missing.
     */
    fun week(start: Long, lines: Int, on: (Long) -> List<CalendarEvent>): WeekBars {
        val days = List(7) { on(start + it) }
        // As the days have them, whole days first and then by time; what lasts longer goes first.
        val events = days.flatten().distinctBy { it.id to it.start }
            .sortedWith(compareBy({ it.firstDay.coerceAtLeast(start) }, { -(it.lastDay.coerceAtMost(start + 6) - it.firstDay.coerceAtLeast(start)) }))
        val taken = List(7) { HashSet<Int>() }
        val bars = events.map { event ->
            val from = (event.firstDay - start).toInt().coerceIn(0, 6)
            val to = (event.lastDay - start).toInt().coerceIn(from, 6)
            var lane = 0
            while ((from..to).any { lane in taken[it] }) lane++
            for (day in from..to) taken[day] += lane
            Bar(event, from, to, lane, event.firstDay >= start, event.lastDay <= start + 6)
        }
        // The days that need their last line for the number.
        val full = BooleanArray(7) { day -> taken[day].any { it >= lines } }
        val (shown, hidden) = bars.partition { bar -> bar.lane < lines - 1 || bar.lane < lines && (bar.from..bar.to).none { full[it] } }
        val more = IntArray(7)
        for (bar in hidden) for (day in bar.from..bar.to) more[day]++
        return WeekBars(shown, more)
    }

    /** Months counted from January 1970, the pages of the month view. */
    fun monthIndex(day: Long): Int = CalendarDate.ofEpochDay(day).let { (it.year - 1970) * 12 + it.month - 1 }

    /** The first day of the month [index]. */
    fun monthOf(index: Int): CalendarDate = CalendarDate(1970 + index / 12, index % 12 + 1, 1)
}
