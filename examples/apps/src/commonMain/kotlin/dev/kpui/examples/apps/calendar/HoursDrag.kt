package dev.kpui.examples.apps.calendar

import dev.kpui.DragEvent
import dev.kpui.Entity
import dev.kpui.GesturePhase
import dev.kpui.Haptic
import dev.kpui.PointerKind
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * What is dragged about in the hours of a week or a day: an event to another time or day, its
 * lower edge to a later or an earlier end, or a new one drawn from where it starts to where it
 * ends. A finger rests on the place first, so that a page of hours still scrolls and turns; the
 * mouse drags at once. Near the upper and the lower edge the hours scroll along.
 *
 * Nothing is written before it is let go, and of a series not before the user has said which of
 * its times are meant.
 */
internal class HoursDrag(private val view: CalendarView) : Entity() {
    private enum class Part { Whole, End, Days, New }

    /** The event that is dragged, as it is in the calendar. */
    var held: CalendarEvent? by state(null)
        private set

    /** What would become of it, or of the new one, if it were let go now. */
    var shown: CalendarEvent? by state(null)
        private set

    private var part = Part.Whole
    // The page's days, and the one it was picked up in.
    private var days = 1
    private var first = 0L
    private var day = 0L
    private var column = 1f
    // Where the finger is, and where in the hours it came down.
    private var x = 0f
    private var y = 0f
    private var startX = 0f
    private var startY = 0f
    private var startMinute = 0f
    // Where the hours are in the window, and how far they are scrolled.
    private var top = 0f
    private var scroll = 0f
    private var speed = 0f
    private var scrolling: Job? = null
    private var moved = false
    // Let go, and waiting for an answer or the calendar.
    private var writing = false

    /** Drags [event], which stands in [slot] on [day], one of the [days] of a page from [first] on. */
    fun event(drag: DragEvent, slot: Slot, day: Long, first: Long, days: Int) {
        val event = slot.event
        if (drag.phase == GesturePhase.Start) {
            if (writing) return drag.propagate()
            // The lowest strip is its end. A finger is not as fine as a mouse, and needs some of the event to hold it by.
            val strip = if (drag.pointer == PointerKind.Mouse) EDGE_MOUSE else minOf(EDGE_FINGER, drag.bounds.height * 0.3f)
            val low = drag.localPosition.y > drag.bounds.height - strip
            begin(drag, if (low && hasEnd(event, day)) Part.End else Part.Whole, day, first, days)
            column = (drag.bounds.width + 2f) * slot.columns
            top = drag.bounds.y - slot.top * HOUR / 60f - 1f + scroll
            startMinute = (startY + scroll - top) / HOUR * 60f
            held = event
            shown = event
        }
        follow(drag)
    }

    /** Drags [event] from [day] to another in the row above the hours, where whole days stand. */
    fun wholeDays(drag: DragEvent, event: CalendarEvent, day: Long, first: Long, days: Int) {
        if (drag.phase == GesturePhase.Start) {
            if (writing) return drag.propagate()
            begin(drag, Part.Days, day, first, days)
            column = drag.bounds.width + 2f
            held = event
            shown = event
        }
        follow(drag)
    }

    /** Draws a new event on [day] of a page of [days] from [first] on. */
    fun fresh(drag: DragEvent, day: Long, first: Long, days: Int) {
        if (drag.phase == GesturePhase.Start) {
            if (writing) return drag.propagate()
            begin(drag, Part.New, day, first, days)
            top = drag.bounds.y + scroll
            startMinute = (startY + scroll - top) / HOUR * 60f
            // An hour from the half hour it came down in, as a tap there makes one.
            val start = day * WallTime.DAY + (startMinute / 30f).toInt().coerceIn(0, 47) * 30
            shown = CalendarEvent("", "", "", start, start + 60)
        }
        follow(drag)
    }

    /** Whether the lower edge of [event] on [day] is its end, and one that can be dragged. */
    fun hasEnd(event: CalendarEvent, day: Long): Boolean = event.task == null && event.end > event.start && event.end <= (day + 1) * WallTime.DAY

    private fun begin(drag: DragEvent, part: Part, day: Long, first: Long, days: Int) {
        reset()
        this.part = part
        this.day = day
        this.first = first
        this.days = days
        startX = drag.position.x
        startY = drag.position.y
        scroll = view.hours.scrollY
        moved = false
    }

    private fun follow(drag: DragEvent) {
        if (shown == null || writing) return
        x = drag.position.x
        y = drag.position.y
        if (abs(drag.movedX) > SLOP || abs(drag.movedY) > SLOP) moved = true
        if (drag.phase == GesturePhase.End) {
            stopScrolling()
            if (drag.cancelled) reset() else drop()
            return
        }
        if (scrolling == null) scroll = view.hours.scrollY
        update(drag.pointer == PointerKind.Touch)
        if (part != Part.Days) scrollNear()
    }

    // What the finger's place means for the event.
    private fun update(felt: Boolean = false) {
        if (!moved) return
        val minute = (y + scroll - top) / HOUR * 60f
        val by = minute - startMinute
        val event = held
        val before = shown
        val aside = if (part == Part.New || part == Part.End) 0L else ((x - startX) / column).roundToInt().toLong().coerceIn(first - day, first + days - 1 - day) * WallTime.DAY
        val now = when (part) {
            Part.Whole -> event!!.let {
                val midnight = it.firstDay * WallTime.DAY
                at(it, snapped(it.start, by).coerceIn(midnight, midnight + WallTime.DAY - STEP) + aside)
            }
            Part.Days -> at(event!!, event.start + aside)
            Part.End -> event!!.copy(end = snapped(event.end, by).coerceIn(event.start + STEP, maxOf(event.start + STEP, (day + 1) * WallTime.DAY)))
            Part.New -> {
                val midnight = day * WallTime.DAY
                val from = (startMinute / STEP).toLong().coerceIn(0L, WallTime.DAY / STEP - 1) * STEP
                val to = ((minute / STEP).roundToLong() * STEP).coerceIn(0L, WallTime.DAY)
                before!!.copy(start = midnight + minOf(from, to), end = midnight + maxOf(from + STEP, to))
            }
        }
        if (now == before) return
        shown = now
        if (felt) view.performHaptic(Haptic.Tick)
    }

    private fun at(event: CalendarEvent, start: Long) = event.copy(start = start, end = start + event.end - event.start)

    // A time that is [by] minutes on, at a quarter of an hour; one that hardly moved stays what it was.
    private fun snapped(from: Long, by: Float): Long = if (abs(by) < STEP / 2f) from else ((from + by.toDouble()) / STEP).roundToLong() * STEP

    // Scrolls the hours while the finger is near their edge, the faster the nearer.
    private fun scrollNear() {
        val hours = view.hours
        val height = 24 * HOUR - hours.maxScrollY
        val zone = minOf(ZONE, height / 4f)
        val at = y - top
        val into = when {
            !moved -> 0f
            at < zone -> -((zone - at) / zone).coerceAtMost(1f)
            at > height - zone -> ((at - height + zone) / zone).coerceAtMost(1f)
            else -> 0f
        }
        speed = into * SPEED
        if (speed == 0f) return stopScrolling()
        if (scrolling != null) return
        scrolling = launch {
            while (true) {
                delay(FRAME)
                val next = (scroll + speed * FRAME / 1000f).coerceIn(0f, hours.maxScrollY)
                if (next == scroll) continue
                scroll = next
                hours.scrollToY(next)
                update()
            }
        }
    }

    private fun stopScrolling() {
        scrolling?.cancel()
        scrolling = null
    }

    private fun drop() {
        val model = view.model
        val from = held
        val to = shown ?: return
        when {
            from == null -> {
                reset()
                model.create(EventDraft(start = to.start, end = to.end, notify = listOf(15)))
            }
            to == from -> {
                reset()
                // It was only pressed for long.
                if (!moved) model.open(from)
            }
            else -> {
                writing = true
                launch {
                    val draft = model.draftOf(from) ?: return@launch reset()
                    val scopes = EventEditorModel.scopesOf(draft)
                    if (scopes.isEmpty()) write(draft, to, EditScope.All)
                    else view.askingScope = ScopeQuestion("Move which?".takeIf { part != Part.End } ?: "Change which?", scopes, ::reset) { scope -> launch { write(draft, to, scope) } }
                }
            }
        }
    }

    private suspend fun write(draft: EventDraft, to: CalendarEvent, scope: EditScope) {
        try {
            view.model.move(draft, to.start, to.end, scope)
        } finally {
            reset()
        }
    }

    private fun reset() {
        stopScrolling()
        held = null
        shown = null
        writing = false
    }

    private companion object {
        // Minutes from one place to the next.
        const val STEP = 15L
        const val EDGE_MOUSE = 7f
        const val EDGE_FINGER = 20f
        const val SLOP = 3f
        const val ZONE = 56f
        const val SPEED = 520f
        const val FRAME = 16L
    }
}
