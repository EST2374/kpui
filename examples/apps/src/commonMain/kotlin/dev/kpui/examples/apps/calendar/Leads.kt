package dev.kpui.examples.apps.calendar

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.asButton
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.pageWidth

/** What a time before an event is counted in: [minutes] each, and [most] of them to choose from. */
enum class LeadUnit(val one: String, val many: String, val minutes: Int, val most: Int) {
    Minutes("minute", "minutes", 1, 99),
    Hours("hour", "hours", 60, 48),
    Days("day", "days", 1440, CustomLead.MOST_DAYS),
    Weeks("week", "weeks", 10080, CustomLead.MOST_DAYS / 7),
}

/**
 * A time of the user's own before an event, while it is being set: a number and its unit, or for
 * an event that takes whole days ([allDay]) a number of days and the time on that day. It begins
 * with [set], what was chosen before, and [done] gets the minutes before the start, as
 * [EventDraft.notify] counts them. [title] says what comes then.
 */
class CustomLead(val title: String, val allDay: Boolean, set: Int?, private val done: (Int) -> Unit) : Entity() {
    /** The unit of an event with a time, and how many of it. */
    var unit: LeadUnit by state(LeadUnit.Minutes)
        private set
    var count: Int by state(30)
        private set

    /** How many days before a whole day, and the minute of that day. */
    var days: Int by state(1)
        private set
    var minuteOfDay: Int by state(9 * 60)

    init {
        if (set != null && allDay) {
            days = (-(-set).floorDiv(1440)).coerceIn(0, MOST_DAYS)
            minuteOfDay = (-set).mod(1440)
        } else if (set != null && set > 0) {
            // The largest unit that says it without a rest; one that no unit can say comes close.
            unit = LeadUnit.entries.lastOrNull { set % it.minutes == 0 && set / it.minutes <= it.most }
                ?: LeadUnit.entries.first { set / it.minutes <= it.most || it == LeadUnit.Weeks }
            count = (set / unit.minutes).coerceIn(1, unit.most)
        }
    }

    /** The minutes before the start that this is. */
    val minutes: Int get() = if (allDay) days * 1440 - minuteOfDay else count * unit.minutes

    fun countIn(unit: LeadUnit) {
        this.unit = unit
        count = count.coerceAtMost(unit.most)
    }

    fun countTo(count: Int) { this.count = count.coerceIn(1, unit.most) }

    fun daysBefore(days: Int) { this.days = days.coerceIn(0, MOST_DAYS) }

    fun take() = done(minutes)

    companion object {
        /** Calendars remind four weeks ahead at most, those of other programs and [CalendarReminders] too. */
        const val MOST_DAYS = 28
    }
}

// Stands for "Custom…" among the leads to choose from, which are minutes; none is as far away.
private const val CUSTOM = Int.MAX_VALUE

/** A list of [leads] to choose from, with a way to one of the user's own ([customLeadDialog]). */
internal fun ParentElement.leadChooser(view: CalendarView, key: String, words: String, leads: List<Int?>, selected: Int?, allDay: Boolean, onChange: (Int?) -> Unit) =
    chooser(view, key, words, leads + CUSTOM, selected, { if (it == CUSTOM) "Custom…" else CalendarWords.lead(it, allDay, view.model.is24Hour) }) {
        if (it == CUSTOM) view.customLead = CustomLead(if (key == "ring") "Alarm" else "Notification", allDay, selected, onChange) else onChange(it)
    }

/** The notifications of the event in the editor, a line each, and one to add another. */
internal fun Div.notificationRows(view: CalendarView, editor: EventEditorModel) {
    val palette = theme.palette
    val set = editor.draft.notify
    for (index in 0 until set.size.coerceAtLeast(1)) {
        leadChooser(
            view, if (index == 0) "notify" else "notify-$index", if (index == 0) "Notification" else "And",
            editor.leads(index), set.getOrNull(index), editor.draft.allDay,
        ) { editor.notifyBefore(it, index) }
    }
    val next = editor.nextLead ?: return
    div {
        id("notify-add"); row(); itemsCenter(); gap(10.px); h(48.px); cursorPointer(); asButton()
        active { opacity(0.6f) }
        onClick { editor.notifyBefore(next, set.size) }
        icon(AppIcons.Plus) { size(20.px); stroke(1.8f); color(palette.accent); flexNone() }
        text("Add a notification") { flex1(); minW(0.px); size(16.px); color(palette.accent); ellipsis() }
    }
}

/** Sets [lead], a time before the event that the list does not have. */
internal fun ParentElement.customLeadDialog(lead: CustomLead?, close: () -> Unit) = dialog(
    lead != null, onClose = close, title = lead?.title,
    // Its own width, not the least of a dialog: at that the line with the days would be as high as if it had no room.
    style = { w((pageWidth() - 16f).coerceAtMost(332f).px) },
) {
    if (lead == null) return@dialog
    if (lead.allDay) {
        stepper("lead-days", if (lead.days == 0) "On the day" else "Before", if (lead.days == 1) "1 day" else "${lead.days} days", lead.days) { lead.daysBefore(it) }
        div {
            row(); justifyCenter()
            timeWheels(lead.minuteOfDay / 60, lead.minuteOfDay % 60) { hour, minute -> lead.minuteOfDay = hour * 60 + minute }
        }
    } else div {
        relative(); row(); center(); gap(4.px)
        div { absolute(); left(0.px); right(0.px); top(LEAD_ROW.px); h(LEAD_ROW.px); drop(18f); bg(theme.palette.accent.withAlpha(0.14f)) }
        // Numbers begin at one: "0 hours before" is "At the time" in the list.
        leadWheel("lead-count", "Number", 76.px, lead.unit.most, lead.count - 1, endless = lead.unit.most > 9, { (it + 1).toString() }) { lead.countTo(it + 1) }
        leadWheel("lead-unit", "Unit", 116.px, LeadUnit.entries.size, lead.unit.ordinal, endless = false, { index ->
            LeadUnit.entries[index].let { if (lead.count == 1) it.one else it.many }
        }) { lead.countIn(LeadUnit.entries[it]) }
        text("before") { size(18.px); color(theme.palette.textMuted); flexNone() }
    }
    div {
        row(); gap(8.px); justifyEnd()
        button("Cancel", ButtonVariant.Ghost) { id("lead-cancel"); onClick { close() } }
        button("Set", ButtonVariant.Primary) { id("lead-set"); onClick { close(); lead.take() } }
    }
}

private const val LEAD_ROW = 52f

private fun ParentElement.leadWheel(key: String, spoken: String, width: Px, count: Int, index: Int, endless: Boolean, shown: (Int) -> String, onChange: (Int) -> Unit) {
    val palette = theme.palette
    // To the next item, and around only where the wheel goes around.
    fun turn(by: Int) = onChange(if (endless) (index + by).mod(count) else (index + by).coerceIn(0, count - 1))
    wheel(
        count, index, onIndexChange = onChange, rowHeight = LEAD_ROW.px, endless = endless,
        block = {
            id(key); w(width); cursorPointer(); rounded(14.px); textSize(24.px); textColor(palette.text)
            focusable(); role(Role.Slider); label(spoken); valueText(shown(index)); rangeValue(index.toFloat(), 0f..(count - 1).toFloat())
            onAccessibilityAction(AccessibilityAction.Increment) { turn(1) }
            onAccessibilityAction(AccessibilityAction.Decrement) { turn(-1) }
            onKeyDown { event ->
                when (event.key) {
                    Keys.Up, Keys.Right -> turn(1)
                    Keys.Down, Keys.Left -> turn(-1)
                    else -> event.propagate()
                }
            }
            focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        },
    ) { text(shown(it)) }
}
