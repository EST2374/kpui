package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate

/** Where one event stands in a day's hours: from [top] to [bottom] minutes, in [column] of [columns] beside others. */
class Slot(val event: CalendarEvent, val top: Int, val bottom: Int, val column: Int, val columns: Int)

/** The arithmetic of a day's hours, apart from the view so that a test can look at it. */
object CalendarGrid {
    /** The least a block takes, in minutes, so that a reminder and a short event can be read and tapped. */
    const val LEAST = 30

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

    /** Months counted from January 1970, the pages of the month view. */
    fun monthIndex(day: Long): Int = CalendarDate.ofEpochDay(day).let { (it.year - 1970) * 12 + it.month - 1 }

    /** The first day of the month [index]. */
    fun monthOf(index: Int): CalendarDate = CalendarDate(1970 + index / 12, index % 12 + 1, 1)
}
