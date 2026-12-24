package dev.kpui.examples.apps.health

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.clock.ClockTime
import dev.kpui.examples.apps.drop

/** The paths of kpui Health's own icons, on the 24-unit grid of [AppIcons]. */
object HealthIcons {
    const val Phone = "M8.500 2.500h7a2 2 0 0 1 2 2v15a2 2 0 0 1-2 2h-7a2 2 0 0 1-2-2v-15a2 2 0 0 1 2-2zM11 18.500h2"
    const val Moon = "M20 14.500A8.500 8.500 0 0 1 9.500 4a8.500 8.500 0 1 0 10.500 10.500z"
    const val Drop = "M12 3s6.500 7 6.500 11.500a6.500 6.500 0 0 1-13 0C5.500 10 12 3 12 3z"
    const val Forward = "M9 5l7 7-7 7"
    const val Plus = "M12 5v14M5 12h14"
    const val Minus = "M5 12h14"
    const val Settings = "M4 7h9M17 7h3M4 17h3M11 17h9M15 5a2 2 0 1 1 0 4 2 2 0 0 1 0-4zM9 15a2 2 0 1 1 0 4 2 2 0 0 1 0-4z"
}

// The pieces the pages of kpui Health are made of, the steps' among them.

internal fun ParentElement.healthCard(key: String, block: Div.() -> Unit) = div {
    id(key); col(); p(16.px); drop(theme.palette.surface, 20f); block()
}

/** The bar on top of a page below the overview: back, its [title], and what [actions] adds. */
internal fun Div.pageHeader(title: String, back: () -> Unit, actions: Div.() -> Unit = {}) = div {
    row(); itemsCenter(); h(60.px); px(8.px); gap(4.px); flexNone()
    roundButton("back", AppIcons.Back, "Back") { back() }
    text(title) { flex1(); size(20.px); weight(FontWeight.Medium) }
    actions()
}

/** The column under a header, which scrolls and stays as wide as a phone. */
internal fun Div.page(key: String, block: Div.() -> Unit) = div {
    id(key); col(); flex1(); minH(0.px); overflowYScroll(); itemsCenter()
    div { col(); wFull(); maxW(560.px); px(12.px); pb(24.px); gap(8.px); flexNone(); block() }
}

internal fun ParentElement.roundButton(key: String, path: String, label: String, onTap: () -> Unit) = div {
    id(key); size(48.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
    role(Role.Button); label(label)
    active { bg(theme.palette.surfacePressed) }
    onClick { onTap() }
    icon(path) { size(22.px); stroke(1.8f) }
}

internal fun ParentElement.arrow(key: String, path: String, label: String, enabled: Boolean, onTap: () -> Unit) = div {
    id(key); size(44.px); row(); center(); roundedFull(); flexNone(); enabled(enabled)
    role(Role.Button); label(label)
    whenDisabled { opacity(0.25f) }
    if (enabled) {
        cursorPointer()
        active { bg(theme.palette.surfacePressed) }
        onClick { onTap() }
    }
    icon(path) { size(20.px); stroke(2f) }
}

/** The name of a day between the arrows to its neighbours. */
internal fun ParentElement.dayArrows(day: Long, today: Long, hasBefore: Boolean, show: (Long) -> Unit) = div {
    row(); itemsCenter(); justifyBetween()
    arrow("day-before", AppIcons.Back, "The day before", hasBefore) { show(day - 1) }
    text(dayName(day, today)) { size(17.px); weight(FontWeight.Medium) }
    arrow("day-after", HealthIcons.Forward, "The day after", day < today) { show(day + 1) }
}

/** One number with what it is below it, beside others in a row. */
internal fun ParentElement.figure(key: String, value: String, says: String) = div {
    id(key); col(); flex1(); minW(0.px); itemsCenter(); gap(2.px)
    text(value) { size(18.px); weight(FontWeight.Medium) }
    text(says) { size(13.px); color(theme.palette.textMuted); textCenter() }
}

internal fun ParentElement.notice(key: String, says: String, action: String, onTap: () -> Unit) = div {
    id(key); row(); itemsCenter(); gap(8.px); pl(16.px); pr(8.px); py(6.px)
    drop(theme.palette.surface, 20f)
    text(says) { flex1(); size(14.px); color(theme.palette.textMuted) }
    button(action, ButtonVariant.Ghost) { id("$key-action"); h(44.px); onClick { onTap() } }
}

/** A bar for each of the 24 [values] of a day, and the hours below. */
internal fun ParentElement.hourBars(values: IntArray, height: Float, time: ClockTime) {
    val palette = theme.palette
    val bar = palette.accent
    val empty = palette.track
    val most = values.max().coerceAtLeast(1)
    canvas({ h(height.px); wFull() }) {
        val slot = width / 24f
        val thick = minOf(slot * 0.6f, 14f)
        for (hour in 0 until 24) {
            val x = slot * hour + (slot - thick) / 2f
            val value = values[hour]
            // An hour without anything is a dot, so that the row still reads as a day.
            val tall = if (value == 0) minOf(thick, 4f) else maxOf(this.height * value / most, 6f)
            quad(Rect(x, this.height - tall, thick, tall), if (value == 0) empty else bar, radius = minOf(thick, tall) / 2f)
        }
    }
    div {
        row(); mt(6.px)
        for (hour in 0 until 24 step 6) text(hourName(hour, time)) { flex1(); size(12.px); color(palette.textMuted) }
    }
}

/**
 * A bar for each of the seven [days], the [chosen] one in the accent, with the [line] of a goal
 * across them where there is one. A tap on a day shows it.
 */
internal fun ParentElement.weekBars(
    days: List<Long>,
    chosen: Long,
    today: Long,
    line: Int?,
    value: (Long) -> Int,
    says: (Int) -> String,
    show: (Long) -> Unit,
) {
    val palette = theme.palette
    // The bars leave room above the goal for the best of days.
    val top = maxOf(days.maxOf(value), ((line ?: 0) * 1.15f).toInt(), 1).toFloat()
    div {
        relative(); row(); h(WEEK_BARS.px); mt(16.px)
        if (line != null) div { absolute(); left(0.px); right(0.px); bottom((WEEK_BARS * line / top).px); h(1.px); bg(palette.borderStrong) }
        for (day in days) div {
            val amount = value(day)
            val open = day <= today
            id("bar-$day"); flex1(); hFull(); col(); justifyEnd(); itemsCenter()
            role(Role.Button); enabled(open)
            label("${dayName(day, today)}, ${says(amount)}")
            if (open) {
                cursorPointer()
                onClick { show(day) }
            }
            div {
                w(24.px); h(if (amount == 0) 4.px else (WEEK_BARS * amount / top).coerceAtLeast(8f).px)
                rounded(8.px, 3.px, 3.px, 3.px)
                // The chosen day in the accent, the others in a quieter shade of it.
                bg(if (amount == 0) palette.track else if (day == chosen) palette.accent else palette.surface.mix(palette.accent, 0.42f))
            }
        }
    }
    div {
        row(); mt(6.px)
        for (day in days) text(DateNames.English.weekdays[CalendarDate.ofEpochDay(day).dayOfWeek - 1].take(3)) {
            flex1(); size(12.px); textCenter()
            if (day == chosen) weight(FontWeight.SemiBold)
            color(if (day == chosen) palette.text else palette.textMuted)
        }
    }
}

/** The name of a setting and what it is set to, above its slider. */
internal fun ParentElement.settingLine(name: String, value: String) = div {
    row(); itemsCenter(); gap(12.px)
    text(name) { flex1(); size(16.px) }
    text(value) { size(15.px); color(theme.palette.accent) }
}

internal fun ParentElement.settingSwitch(key: String, name: String, says: String?, on: Boolean, change: (Boolean) -> Unit) = div {
    // The whole row takes the tap, as a settings row does; the switch keeps its own for the keyboard.
    id("$key-row"); row(); itemsCenter(); gap(16.px); py(8.px); minH(44.px); cursorPointer()
    onClick { change(!on) }
    div {
        col(); flex1(); minW(0.px); gap(2.px)
        text(name) { size(16.px) }
        if (says != null) text(says) { size(13.px); color(theme.palette.textMuted) }
    }
    switch(on, style = { id(key); label(name) }) { change(it) }
}

private const val WEEK_BARS = 96f

internal fun dayName(day: Long, today: Long): String = when (day) {
    today -> "Today"
    today - 1 -> "Yesterday"
    else -> CalendarText.medium(day, CalendarText.year(today))
}

/** What the week from [start] is called, [current] being the start of this one. */
internal fun weekName(start: Long, current: Long, today: Long): String {
    val year = CalendarText.year(today)
    return when (start) {
        current -> "This week"
        current - 7 -> "Last week"
        else -> "${CalendarText.short(start, year)} to ${CalendarText.short(start + 6, year)}"
    }
}

/** "14:00", or "2 PM" where the phone shows twelve hours. */
internal fun hourName(hour: Int, time: ClockTime): String =
    if (time.is24Hour) "$hour:00" else "${(hour + 11) % 12 + 1} ${if (hour < 12) "AM" else "PM"}"

/** The time of day at [millis]: "7:05", or "7:05 AM". */
internal fun clockName(millis: Long, time: ClockTime): String {
    val minutes = ((millis + time.zone.getOffset(millis)).mod(86_400_000L) / 60_000L).toInt()
    val hour = minutes / 60
    val minute = (minutes % 60).toString().padStart(2, '0')
    return if (time.is24Hour) "$hour:$minute" else "${(hour + 11) % 12 + 1}:$minute ${if (hour < 12) "AM" else "PM"}"
}
