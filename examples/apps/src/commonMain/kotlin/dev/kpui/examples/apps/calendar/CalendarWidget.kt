package dev.kpui.examples.apps.calendar

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.drop

/** One line of the calendar's home-screen widget. Its [height] is fixed, so that the plan knows how many have room. */
sealed class CalendarWidgetLine(val height: Float) {
    /** An event, which a tap opens, in the colour [color] (`0xRRGGBB`). */
    data class Event(val event: CalendarEvent, val color: Int) : CalendarWidgetLine(EVENT)

    /** A day's name over its events, or what there is to say instead of one. */
    data class Words(val text: String) : CalendarWidgetLine(WORDS)

    companion object {
        /** The height of an event's row, and of a line of words. */
        const val EVENT = 40f
        const val WORDS = 22f
    }
}

/**
 * What the calendar's widget says (APPS-ROADMAP.md, W12) at the minute [now] in a size: today's
 * date, and beside or below it as many of the coming events as have room. An event is there
 * until it is over, once, on the first day that is left of it.
 */
class CalendarWidgetPlan private constructor(
    val now: Long,
    val is24Hour: Boolean,
    /** Whether the date stands beside the events; it stands above them in a narrow widget. */
    val wide: Boolean,
    val lines: List<CalendarWidgetLine>,
) {
    val today: Long get() = WallTime.day(now)

    /** The second line of [event]'s row: when it is, and where, for which a narrow widget has no room; with "AM" and "PM" not even for two times. */
    fun time(event: CalendarEvent): String {
        val thisYear = CalendarText.year(today)
        val time = when {
            event.lastDay > maxOf(event.firstDay, today) && event.firstDay <= today -> "Until " + CalendarText.medium(event.lastDay, thisYear)
            event.allDay -> CalendarWords.hours(event, is24Hour)
            event.start <= now && !event.isReminder -> (if (wide || is24Hour) "Now, until " else "Until ") + CalendarWords.time(WallTime.ofDay(event.end), is24Hour)
            wide || is24Hour -> CalendarWords.hours(event, is24Hour)
            else -> CalendarWords.time(WallTime.ofDay(event.start), is24Hour)
        }
        return if (event.location.isBlank() || !wide) time else "$time · ${event.location}"
    }

    companion object {
        /** The room left around everything, the height of the date above the events, and the date's width beside them. */
        const val PADDING = 12f
        const val TOP = 38f
        const val SIDE = 84f

        /** How far ahead the widget looks, in days. */
        const val DAYS = 90L

        private const val WIDE = 240f

        /** The plan for a widget of [width] × [height] with [events], coloured by [color], in any order. */
        fun of(events: List<CalendarEvent>, now: Long, width: Float, height: Float, is24Hour: Boolean, color: (CalendarEvent) -> Int): CalendarWidgetPlan {
            val today = WallTime.day(now)
            val wide = width >= WIDE
            val days = events.filter { !over(it, now) }
                .sortedWith(compareBy({ maxOf(it.firstDay, today) }, { !it.allDay }, { it.start }, { it.title }))
                .groupBy { maxOf(it.firstDay, today) }
            var room = height - 2 * PADDING - if (wide) 0f else TOP
            val lines = ArrayList<CalendarWidgetLine>()
            fun words(text: String) {
                lines += CalendarWidgetLine.Words(text)
                room -= CalendarWidgetLine.WORDS
            }
            if (days.isEmpty()) words("Nothing is planned.")
            for ((day, there) in days) {
                // Today's date stands beside its events already; a name with no event under it says nothing.
                if (day != today) {
                    if (lines.isEmpty() && room >= 2 * CalendarWidgetLine.WORDS + CalendarWidgetLine.EVENT) words("Nothing more today.")
                    if (room < CalendarWidgetLine.WORDS + CalendarWidgetLine.EVENT) break
                    words(if (day == today + 1) "Tomorrow" else CalendarText.medium(day, CalendarText.year(today)))
                }
                val all = there.size * CalendarWidgetLine.EVENT <= room
                val fit = if (all) there.size else ((room - CalendarWidgetLine.WORDS) / CalendarWidgetLine.EVENT).toInt().coerceIn(0, there.size)
                for (event in there.take(fit)) lines += CalendarWidgetLine.Event(event, color(event))
                room -= fit * CalendarWidgetLine.EVENT
                if (!all) {
                    if (fit > 0) {
                        words("${there.size - fit} more")
                    } else if (room >= CalendarWidgetLine.EVENT) {
                        // Room for one and not for the word that there are others.
                        lines += CalendarWidgetLine.Event(there.first(), color(there.first()))
                    } else if (lines.isEmpty()) {
                        words(if (there.size == 1) "1 event" else "${there.size} events")
                    }
                    break
                }
            }
            if (lines.isEmpty()) words("Nothing more today.")
            return CalendarWidgetPlan(now, is24Hour, wide, lines)
        }

        /** The next minute after [now] at which the widget says something else: an event begins or ends, or the day does. */
        fun nextChange(events: List<CalendarEvent>, now: Long): Long {
            var next = (WallTime.day(now) + 1) * WallTime.DAY
            for (event in events) {
                if (event.isDone) continue
                // A reminder has no length: it is over a minute after its time.
                val end = if (event.isReminder) event.end + 1 else event.end
                if (event.start in (now + 1) until next) next = event.start
                if (end in (now + 1) until next) next = end
            }
            return next
        }

        private fun over(event: CalendarEvent, now: Long): Boolean = when {
            // What is still to be done stays on its day.
            event.task != null -> event.isDone || event.lastDay < WallTime.day(now)
            event.allDay -> event.lastDay < WallTime.day(now)
            event.isReminder -> event.start < now
            else -> event.end <= now
        }
    }
}

/**
 * The picture of the calendar's home-screen widget: [plan] in the light or the [dark] theme.
 * `null` instead of a plan asks to open the app, which may not read the calendars yet. What a
 * tap does is the host's, by the ids: [ADD], and the [CalendarEvent] for an event's row.
 */
class CalendarWidget(private val plan: CalendarWidgetPlan?, dark: Boolean) : View() {
    private val look = calendarThemes().let { if (dark) it.dark else it.light }

    override fun render(): Element = themed(look) {
        val palette = theme.palette
        sizeFull(); drop(palette.surface, 24f); overflowHidden(); textColor(palette.text)
        val plan = plan
        if (plan == null) {
            row(); center(); gap(10.px); px(16.px)
            icon(CalendarIcons.Month) { size(26.px); stroke(1.8f); color(palette.accent); flexNone() }
            text("Open Calendar to see your events here") { size(14.px); minW(0.px); shrink() }
            return@themed
        }
        p(CalendarWidgetPlan.PADDING.px)
        val date = CalendarDate.ofEpochDay(plan.today)
        if (plan.wide) {
            row()
            div {
                w((CalendarWidgetPlan.SIDE - CalendarWidgetPlan.PADDING).px); flexNone(); hFull(); col(); pl(4.px)
                text(CalendarText.weekday(date).take(3)) { size(14.px); weight(FontWeight.Medium); color(palette.accent) }
                text(date.day.toString()) { size(40.px); weight(FontWeight.Light); lineHeight(1.1f) }
                div { flex1() }
                plus(below = CalendarWidgetPlan.PADDING).selfStart()
            }
            lines(plan)
        } else {
            col()
            div {
                row(); itemsCenter(); h(CalendarWidgetPlan.TOP.px); flexNone(); gap(6.px); pl(4.px)
                text(date.day.toString()) { size(28.px); weight(FontWeight.Light) }
                text(CalendarText.weekday(date).take(3)) { size(14.px); weight(FontWeight.Medium); color(palette.accent) }
                div { flex1() }
                plus(below = (CalendarWidgetPlan.TOP - PLUS) / 2)
            }
            lines(plan)
        }
    }

    // As large as a finger, out to the widget's corner, with the plus in its own place. [below] is
    // what is free under it, down to the edge or to the first line.
    private fun Div.plus(below: Float) = div {
        val room = CalendarWidgetPlan.PADDING.px
        id(ADD); label("New event"); onClick { }
        flexNone(); p(room); m(-room); pb(below.px); mb(-below.px)
        div {
            size(PLUS.px); row(); center(); drop(theme.palette.accent, 14f)
            icon(AppIcons.Plus) { size(20.px); stroke(2f); color(theme.palette.onAccent) }
        }
    }

    private fun Div.lines(plan: CalendarWidgetPlan) = div {
        val palette = theme.palette
        col(); flex1(); minW(0.px)
        for (line in plan.lines) div {
            row(); itemsCenter(); h(line.height.px); flexNone(); gap(10.px); px(4.px)
            if (line is CalendarWidgetLine.Event) {
                id(line.event); onClick { }
                label(line.event.title.ifBlank { "Untitled" } + ", " + plan.time(line.event))
            }
            when (line) {
                is CalendarWidgetLine.Words -> text(line.text) { size(12.px); weight(FontWeight.Medium); color(palette.textMuted); ellipsis() }
                is CalendarWidgetLine.Event -> {
                    div { size(8.px); roundedFull(); flexNone(); if (line.event.task != null) border(1.5.px, eventColor(line.color)) else bg(eventColor(line.color)) }
                    div {
                        col(); flex1(); minW(0.px)
                        text(line.event.title.ifBlank { "Untitled" }) { size(14.px); weight(FontWeight.Medium); lineHeight(1.28f); ellipsis() }
                        text(plan.time(line.event)) { size(12.px); lineHeight(1.33f); color(palette.textMuted); ellipsis() }
                    }
                }
            }
        }
    }

    companion object {
        /** The side of the plus, which a tap makes a new event with. */
        const val PLUS = 36f

        /** The id of the plus. */
        const val ADD = "add"
    }
}
