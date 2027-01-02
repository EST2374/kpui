package dev.kpui.examples.apps.calendar

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.barButton
import dev.kpui.examples.apps.CARD_GAP
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.drop

/** The events of a calendar file, and the calendar they are to be added to. */
internal fun Div.importPage(view: CalendarView, file: CalendarImport) =
    underTop(height = HEADER.px, bar = { importBar(view, file) }) { room -> importBody(view, file, room) }

private fun Div.importBar(view: CalendarView, file: CalendarImport) {
    val model = view.model
    val calendars = model.writable
    val new = file.new.size
    div {
        row(); itemsCenter(); h(60.px); px(12.px); gap(6.px); flexNone()
        topHeading(back = { barButton("import-cancel", AppIcons.Close, "Cancel") { view.back() } }) { text("Add to calendar") { minW(0.px); ellipsis() } }
        button(if (new > 1) "Add $new" else "Add", ButtonVariant.Primary, enabled = new > 0 && !file.adding && calendars.isNotEmpty()) {
            id("import-add")
            onClick { view.openSelect = null; model.importAll() }
        }
    }
}

private fun Div.importBody(view: CalendarView, file: CalendarImport, room: Px) {
    val model = view.model
    val palette = theme.palette
    val calendars = model.writable
    val new = file.new.size
    val there = file.there
    // A timetable of a year has hundreds: the list lays out the ones in sight.
    list(count = file.events.size + 1, key = { if (it == 0) "top" else file.events[it - 1].uid }, estimatedHeight = 70.px, block = { id("import"); flex1(); px(sides()); pt(room); pb(24.px); scrollPadding(top = room) }) { index ->
        if (index == 0) {
            col(); gap(12.px); pt(4.px); pb(16.px)
            if (calendars.size > 1) group {
                chooser(view, "import-calendar", "Calendar", calendars, calendars.firstOrNull { it.id == file.calendar }, { it?.name.orEmpty() }) { it?.let { model.importTo(it.id) } }
            }
            val count = if (file.events.size == 1) "1 event" else "${file.events.size} events"
            val name = model.calendar(file.calendar)?.name.orEmpty()
            text(
                "$count in ${file.name}" + when {
                    calendars.isEmpty() -> ". There is no calendar here that events can be added to."
                    there.isNullOrEmpty() -> if (calendars.size == 1) ", for the calendar $name." else ""
                    new == 0 -> ". " + if (file.events.size == 1) "It is in $name already." else "They are all in $name already."
                    else -> ". ${there.size} of them are in $name already and are left out."
                },
            ) { px(12.px); size(14.px); color(palette.textMuted) }
        } else {
            col(); pb(CARD_GAP.px)
            fileEvent(model, file, file.events[index - 1])
        }
    }
}

private fun ParentElement.fileEvent(model: CalendarModel, file: CalendarImport, item: FileEvent) = div {
    val palette = theme.palette
    val event = item.event
    row(); itemsCenter(); gap(12.px); px(16.px); py(12.px); minH(52.px)
    drop(palette.surface, 18f)
    if (file.there?.contains(item) == true) opacity(0.55f)
    div { size(10.px); roundedFull(); flexNone(); bg(eventColor(model.calendar(file.calendar)?.color ?: 0x7A7A7A)) }
    div {
        col(); flex1(); minW(0.px); gap(2.px)
        text(event.title.ifBlank { "Untitled" }) { size(16.px); ellipsis() }
        val shown = CalendarEvent("", "", event.title, event.start, event.end, event.allDay, event.location)
        text(CalendarWords.whole(shown, model.is24Hour, model.thisYear)) { size(13.px); color(palette.textMuted) }
        if (event.repeats) text(event.repeat?.text(WallTime.day(event.start)) ?: "Repeats by a rule of its own") { size(13.px); color(palette.textMuted) }
        if (event.location.isNotBlank()) text(event.location) { size(13.px); color(palette.textMuted); ellipsis() }
    }
    if (event.isReminder) icon(CalendarIcons.Bell) { size(18.px); stroke(1.8f); color(palette.textMuted); flexNone() }
}
