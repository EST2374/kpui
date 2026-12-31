package dev.kpui.examples.apps.calendar

import dev.kpui.*
import dev.kpui.examples.apps.Access
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.clock.WEEKDAY_LETTER
import dev.kpui.examples.apps.clock.WEEKDAY_SHORT
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.pageWidth

// The edges of a page of text and settings: no line grows wider than a hand's width on a desktop.
internal fun sides(): Px = ((pageWidth() - 640f) / 2f).coerceAtLeast(20f).px

/**
 * Which times of a repeating event are meant: the question, its [scopes], what the answer does and what none does.
 * Where the answer [loses] something for good, the focus starts on "Cancel", as in a `confirmDialog`.
 */
internal class ScopeQuestion(
    val title: String,
    val scopes: List<EditScope>,
    val cancelled: () -> Unit = {},
    val loses: Boolean = false,
    val run: (EditScope) -> Unit,
)

internal fun ParentElement.scopeDialog(asking: ScopeQuestion?, close: () -> Unit) =
    dialog(asking != null, onClose = { close(); asking?.cancelled?.invoke() }, title = asking?.title) {
        if (asking == null) return@dialog
        text("This event repeats.") { color(theme.palette.textMuted) }
        div {
            col(); gap(8.px)
            for (scope in asking.scopes) button(
                when (scope) {
                    EditScope.One -> "Only this one"
                    EditScope.Following -> "This and the following"
                    EditScope.All -> "All of them"
                },
            ) {
                id("scope-${scope.name.lowercase()}"); h(44.px)
                onClick { close(); asking.run(scope) }
            }
            button("Cancel", ButtonVariant.Ghost) { id("scope-cancel"); h(44.px); if (asking.loses) autoFocus(); onClick { close(); asking.cancelled() } }
        }
    }

// ---------------------------------------------------------------------------------------------
// The page of one event
// ---------------------------------------------------------------------------------------------

// The calendar's pages run on under their bars and the status bar (docs/LOOK.md, "The top is the page's").
internal fun Div.eventPage(view: CalendarView) = underTop(height = HEADER.px, bar = { eventBar(view) }) { room -> eventBody(view, room) }

private fun Div.eventBar(view: CalendarView) {
    val model = view.model
    val event = model.opened
    div {
        row(); itemsCenter(); h(60.px); px(12.px); flexNone()
        topActions { iconButton("back", AppIcons.Back, "Back") { view.back() } }
        div { flex1() }
        // A task is one's own; hardly any calendar would know what to do with it.
        val shares = event != null && event.task == null
        val edits = event != null && model.canEditOpened
        if (event != null && (shares || edits || model.canCopyOpened)) topActions {
            if (shares) iconButton("event-share", CalendarIcons.Share, "Share") {
                if (event.repeats) view.askingScope = ScopeQuestion("Share which?", listOf(EditScope.One, EditScope.All)) { model.shareOpened(it) } else model.shareOpened(EditScope.All)
            }
            if (model.canCopyOpened) iconButton("event-copy", AppIcons.Copy, "Make a copy") { model.copyOpened() }
            if (edits) {
                iconButton("event-delete", CalendarIcons.Trash, "Delete") { askDelete(view, event) }
                iconButton("event-edit", AppIcons.Edit, "Edit") { model.editOpened() }
            }
        }
    }
}

private fun Div.eventBody(view: CalendarView, room: Px) {
    val model = view.model
    val palette = theme.palette
    val event = model.opened ?: return
    val shown = CalendarEvent(event.id.orEmpty(), event.calendar, event.title, event.start, event.end, event.allDay, event.location, event.color, task = event.task)
    div {
        id("event"); col(); flex1(); minH(0.px); overflowYScroll(); px(sides()); pt(room); pb(24.px); gap(4.px); scrollPadding(top = room)
        div {
            row(); gap(14.px); pb(12.px)
            div { size(14.px); mt(11.px); roundedFull(); flexNone(); bg(eventColor(model.colorOf(shown))) }
            div {
                col(); flex1(); minW(0.px); gap(4.px)
                text(event.title.ifBlank { "Untitled" }) { size(26.px); weight(FontWeight.Medium); if (shown.isDone) { lineThrough(); color(palette.textMuted) } }
                if (event.task?.dated == false) text("No date") { size(16.px); color(palette.textMuted) }
                // The day and the hours on a line each, so that neither breaks in the middle.
                else for (part in CalendarWords.whole(shown, model.is24Hour, model.thisYear).split(" · ")) text(part) { size(16.px); color(palette.textMuted) }
            }
        }
        event.task?.let { task ->
            val late = task.done == null && task.dated && shown.lastDay < model.today
            if (late) text("This was due before today.") { size(14.px); color(palette.danger); pb(8.px) }
            task.done?.takeIf { it > 0L }?.let { line(AppIcons.Check, "Done on " + CalendarText.long(WallTime.day(it), model.thisYear), key = "task-done") }
            if (model.canEditOpened) div {
                row(); pb(8.px)
                button(if (task.done != null) "Not done yet" else "Mark as done", if (task.done != null) ButtonVariant.Default else ButtonVariant.Primary) {
                    id("task-tick"); h(44.px); onClick { model.tickOpened() }
                }
            }
        }
        val first = WallTime.day(event.start)
        if (event.repeats) line(AppIcons.Repeat, event.repeat?.text(first) ?: "Repeats by a rule of its own", key = "event-repeat")
        val person = event.id?.let(JoinedCalendars::person)
        model.platform.openPerson?.let { open -> if (person != null) line(CalendarIcons.Person, "Show the contact", key = "event-person", onTap = { open(person) }) }
        if (event.location.isNotBlank()) line(CalendarIcons.Place, event.location, key = "event-place", onTap = model.platform.openPlace?.let { open -> { open(event.location) } })
        for (lead in event.notify.sorted()) line(CalendarIcons.Bell, CalendarWords.lead(lead, event.allDay, model.is24Hour))
        if (!model.canRingOpened) model.openedRing?.let { line(CalendarIcons.Alarm, "Alarm: " + CalendarWords.lead(it, event.allDay, model.is24Hour).replaceFirstChar(Char::lowercase), key = "event-ring") }
        model.calendar(event.calendar)?.let { info ->
            line(CalendarIcons.Month, info.name + if (info.account.isBlank()) "" else " · ${info.account}")
        }
        if (event.notes.isNotBlank()) line(CalendarIcons.Notes, event.notes.trim())
        if (model.canRingOpened) div {
            col(); pt(12.px)
            group {
                val ring = model.openedRing
                leadChooser(view, "ring", "Alarm", CalendarWords.choices(ring, event.allDay), ring, event.allDay) { model.ringOpened(it) }
                text(if (event.repeats) "It rings each time like an alarm, until you stop it." else "It rings like an alarm until you stop it.") { size(13.px); color(palette.textMuted); pb(8.px) }
            }
        }
    }
}

private fun ParentElement.line(path: String, words: String, key: String? = null, onTap: (() -> Unit)? = null) = div {
    val palette = theme.palette
    if (key != null) id(key)
    row(); gap(14.px); py(12.px); minH(44.px)
    if (onTap != null) {
        cursorPointer(); rounded(12.px); active { bg(palette.surfacePressed) }
        onClick { onTap() }
    }
    icon(path) { size(20.px); stroke(1.8f); color(palette.textMuted); flexNone() }
    text(words) { flex1(); minW(0.px); size(16.px); color(if (onTap != null) palette.accent else palette.text) }
}

private fun askDelete(view: CalendarView, event: EventDraft) {
    val scopes = EventEditorModel.scopesOf(event)
    val what = if (event.task != null) "task" else if (event.isReminder) "reminder" else "event"
    if (scopes.isEmpty()) {
        view.asking = Confirmation("Delete this $what?", event.title.ifBlank { "Untitled" }, "Delete") { view.model.deleteOpened(EditScope.All) }
    } else {
        view.askingScope = ScopeQuestion("Delete which?", scopes, loses = true) { view.model.deleteOpened(it) }
    }
}

// ---------------------------------------------------------------------------------------------
// The editor
// ---------------------------------------------------------------------------------------------

internal fun Div.eventEditor(view: CalendarView, editor: EventEditorModel) =
    underTop(height = HEADER.px, bar = { editorBar(view, editor) }) { room -> editorBody(view, editor, room) }

private fun Div.editorBar(view: CalendarView, editor: EventEditorModel) {
    div {
        row(); itemsCenter(); h(60.px); px(12.px); gap(6.px); flexNone()
        val what = editor.kind.label.lowercase()
        topHeading(back = { iconButton("edit-cancel", AppIcons.Close, "Cancel") { view.back() } }) { text(if (editor.isNew) "New $what" else "Edit $what") { minW(0.px); size(20.px); ellipsis() } }
        button("Save", ButtonVariant.Primary, enabled = !editor.saving) {
            id("edit-save"); h(44.px)
            onClick {
                view.openSelect = null
                val scopes = editor.scopes
                if (scopes.isEmpty()) editor.save() else view.askingScope = ScopeQuestion("Change which?", scopes) { editor.save(it) }
            }
        }
    }
}

private fun Div.editorBody(view: CalendarView, editor: EventEditorModel, room: Px) {
    val model = view.model
    val palette = theme.palette
    val draft = editor.draft
    div {
        id("editor"); col(); flex1(); minH(0.px); overflowYScroll(); px(sides()); pt((room.value + 4f).px); pb(32.px); gap(12.px); scrollPadding(top = room)
        editor.problem?.let { text(it) { size(14.px); color(palette.danger) } }
        if (editor.isNew) segmentedButton(
            editor.kinds, editor.kind, label = { it.label },
            style = { id("edit-kind"); h(44.px) },
        ) { editor.make(it) }
        textField(draft.title, placeholder = if (editor.reminder) "What to do" else "Title", style = {
            id("edit-title"); h(48.px)
            // One that is filled in already, a copy, has other things to change first.
            if (editor.isNew && editor.original.title.isEmpty()) autoFocus()
            onSubmit { editor.take() }
        }) { editor.setTitle(it) }
        suggestion(model, editor)

        group {
            if (editor.kind == EventKind.Task) switchRow("edit-dated", "Due on a day", editor.dated) { editor.setDated(it) }
            if (!editor.dated) return@group
            switchRow("edit-allday", "All day", draft.allDay) { editor.setAllDay(it) }
            whenRow(view, editor, if (editor.kind == EventKind.Task) "Due" else if (editor.reminder) "On" else "Starts", Picking.StartDay, Picking.StartTime, editor.firstDay, WallTime.ofDay(draft.start))
            if (!editor.reminder) whenRow(view, editor, "Ends", Picking.EndDay, Picking.EndTime, editor.lastDay, WallTime.ofDay(draft.end))
        }

        if (editor.dated) group { repeatRows(view, editor) }

        if (editor.dated) group {
            notificationRows(view, editor)
            if (model.platform.canRing) {
                leadChooser(view, "ring", "Alarm", editor.ringLeads, editor.ring, draft.allDay) { editor.ring = it }
                if (editor.ring != null) text("It rings like an alarm until you stop it.") { size(13.px); color(palette.textMuted); pb(8.px) }
            }
        }

        val calendars = if (editor.kind == EventKind.Task) model.taskCalendars else model.writable
        group {
            if (editor.isNew && calendars.size > 1) {
                chooser(view, "calendar", "Calendar", calendars, calendars.firstOrNull { it.id == draft.calendar }, { it?.name.orEmpty() }) { it?.let { editor.setCalendar(it.id) } }
            }
            colorRows(model, editor)
        }
        textField(draft.location, placeholder = "Place", style = { id("edit-place"); h(48.px) }) { editor.setLocation(it) }
        textArea(draft.notes, placeholder = "Notes", minLines = 3, style = { id("edit-notes") }) { editor.setNotes(it) }
    }
}

// What the title says of the time, to take over with a tap. It grows out of the title and goes back into it.
private fun ParentElement.suggestion(model: CalendarModel, editor: EventEditorModel) {
    val entry = editor.suggested ?: return
    val shown = editor.suggestion != null
    val palette = theme.palette
    val words = entry.whenText(model.is24Hour, model.today, moment = editor.reminder)
    div {
        id("edit-suggestion"); row(); itemsCenter(); gap(10.px); px(14.px); flexNone(); overflowHidden()
        drop(palette.accent.withAlpha(0.14f))
        animate(if (shown) 1f else 0f, 160, Easing.EaseOut, from = 0f) { t ->
            // At nothing it takes no room, not even the gap above it.
            h((44f * t).px); mt((-12f * (1f - t)).px); opacity(t)
            if (t == 0f) hidden()
        }
        icon(AppIcons.Clock) { size(20.px); stroke(1.8f); color(palette.accent); flexNone() }
        text(words) { flex1(); minW(0.px); size(16.px); ellipsis() }
        text("Set") { size(16.px); weight(FontWeight.Medium); color(palette.accent); flexNone() }
        if (!shown) return@div
        cursorPointer(); role(Role.Button)
        active { bg(palette.accent.withAlpha(0.22f)) }
        onClick { editor.take() }
    }
}

// Settings that belong together, on one drop.
internal fun ParentElement.group(content: Div.() -> Unit) = div {
    col(); px(16.px); py(4.px); flexNone()
    drop(theme.palette.surface, 18f)
    content()
}

private fun ParentElement.switchRow(key: String, words: String, on: Boolean, onChange: (Boolean) -> Unit) = div {
    // The whole row takes the tap, as a settings row does; the switch keeps its own for the keyboard.
    id("$key-row"); row(); itemsCenter(); minH(52.px); gap(12.px); cursorPointer()
    onClick { onChange(!on) }
    text(words) { flex1(); minW(0.px); size(16.px) }
    switch(on, style = { id(key); label(words) }) { onChange(it) }
}

private fun ParentElement.whenRow(view: CalendarView, editor: EventEditorModel, words: String, dayPart: Picking, timePart: Picking, day: Long, minute: Int) {
    val model = view.model
    val end = dayPart == Picking.EndDay
    // With large text the day and the time need the whole line: the words go above them.
    val stacked = largeText()
    if (stacked) text(words) { size(16.px); pt(10.px) }
    div {
        row(); itemsCenter(); minH(52.px); gap(4.px)
        if (stacked) wrap() else text(words) { flex1(); size(16.px) }
        value(if (end) "edit-end-day" else "edit-start-day", CalendarText.medium(day, model.thisYear), editor.picking == dayPart) { editor.pick(dayPart) }
        if (!editor.draft.allDay) {
            value(if (end) "edit-end-time" else "edit-start-time", CalendarWords.time(minute, model.is24Hour), editor.picking == timePart) { editor.pick(timePart) }
        }
    }
    if (editor.picking == dayPart) dayPicker(model, editor, day) { if (end) editor.endOn(it) else editor.startOn(it) }
    if (editor.picking == timePart) div {
        row(); justifyCenter(); pb(12.px)
        timeWheels(minute / 60, minute % 60) { hour, min ->
            if (end) editor.endAt(hour * 60 + min) else editor.startAt(hour * 60 + min)
        }
    }
}

private fun ParentElement.dayPicker(model: CalendarModel, editor: EventEditorModel, day: Long, onChange: (Long) -> Unit) = div {
    row(); justifyCenter(); pb(12.px)
    datePicker(
        CalendarDate.ofEpochDay(day), editor.month, onMonthChange = { editor.month = it; model.reach(it) },
        today = CalendarDate.ofEpochDay(model.today), firstDayOfWeek = model.firstDayOfWeek,
        part = editor.part, onPartChange = { editor.part = it },
        // What else is on that day already, as the month's page shows it.
        below = { date -> h(10.px); pt(3.px); dots(model, model.on(date.epochDay)) },
        style = { bg(Color.Transparent); border(0.px, Color.Transparent) },
    ) {
        editor.month = it
        model.reach(it)
        onChange(it.epochDay)
    }
}

/** Whether the system's text is so large that a row's words and its value no longer fit beside each other on a phone. */
private fun largeText(): Boolean = SystemAppearance.fontScale.scale(16f) >= 20f && windowSizeClass() == SizeClass.Compact

// A value that is changed by a tap on it.
private fun ParentElement.value(key: String, words: String, open: Boolean, onTap: () -> Unit) = div {
    id(key); row(); center(); h(44.px); px(12.px); cursorPointer(); drop(14f); flexNone()
    if (open) bg(theme.palette.accent.withAlpha(0.14f))
    active { bg(theme.palette.surfacePressed) }
    onClick { onTap() }
    text(words) { size(16.px); color(theme.palette.accent) }
}

internal fun <T> ParentElement.chooser(view: CalendarView, key: String, words: String, options: List<T>, selected: T, label: (T) -> String, onChange: (T) -> Unit) = div {
    val stacked = largeText()
    if (stacked) { col(); pt(10.px); pb(8.px); gap(6.px) } else { row(); itemsCenter(); minH(52.px); gap(12.px) }
    text(words) { if (!stacked) { flex1(); minW(0.px) }; size(16.px); ellipsis() }
    // The options by their number: "Off" is null, which a select takes for nothing chosen.
    select(
        options.indices.toList(), options.indexOf(selected).takeIf { it >= 0 }, view.openSelect == key, { view.openSelect = if (it) key else null },
        label = { label(options[it]) }, name = words, style = { id("edit-$key"); minH(44.px); if (stacked) wFull() else maxW(216.px) },
    ) {
        view.openSelect = null
        onChange(options[it])
    }
}

// The event's own colour, or its calendar's, and under them those there are to choose from.
private fun Div.colorRows(model: CalendarModel, editor: EventEditorModel) {
    val own = editor.draft.color
    val calendars = model.calendar(editor.draft.calendar)?.color ?: model.colorOf(CalendarEvent("", "", "", 0L, 0L))
    val open = editor.picking == Picking.Color
    div {
        id("edit-color"); row(); itemsCenter(); minH(52.px); gap(10.px); cursorPointer(); role(Role.Button)
        onClick { editor.pick(Picking.Color) }
        text("Colour") { flex1(); minW(0.px); size(16.px) }
        div { size(16.px); roundedFull(); flexNone(); bg(eventColor(own ?: calendars)) }
        text(if (own == null) "The calendar's" else EventColors.words(own)) { size(16.px); color(theme.palette.accent); flexNone() }
    }
    if (!open) return
    div {
        id("edit-colors"); row(); wrap(); gap(8.px); pb(12.px)
        // Its calendar's in words, since that may look the same as one of the others.
        div {
            wFull(); row()
            div {
                id("color-calendar"); h(44.px); row(); itemsCenter(); gap(10.px); pl(7.px); pr(18.px); roundedFull(); cursorPointer()
                role(Role.RadioButton); checked(own == null)
                if (own == null) border(2.px, theme.palette.text)
                onClick { editor.setColor(null) }
                div { size(30.px); roundedFull(); flexNone(); bg(eventColor(calendars)) }
                text("The calendar's") { size(16.px) }
            }
        }
        // One that another program gave it stays to be chosen.
        val other = own?.takeIf { rgb -> EventColors.choices.none { it.rgb == rgb } }?.let { EventColor("${EventColors.words(it)}, as it is now", it) }
        for (color in EventColors.choices + listOfNotNull(other)) {
            colorDot("color-${color.rgb.toString(16)}", color.words, color.rgb, own == color.rgb) { editor.setColor(color.rgb) }
        }
    }
}

private fun ParentElement.colorDot(key: String, words: String, color: Int, chosen: Boolean, onChoose: () -> Unit) = div {
    id(key); size(44.px); row(); center(); roundedFull(); cursorPointer()
    role(Role.RadioButton); checked(chosen); label(words)
    if (chosen) border(2.px, theme.palette.text)
    onClick { onChoose() }
    div { size(30.px); roundedFull(); bg(eventColor(color)) }
}

private fun Div.repeatRows(view: CalendarView, editor: EventEditorModel) {
    val model = view.model
    val palette = theme.palette
    val repeat = editor.draft.repeat
    val units = listOf<RepeatUnit?>(null) + RepeatUnit.entries
    if (editor.draft.otherRule != null) {
        div {
            row(); itemsCenter(); minH(52.px); gap(12.px)
            div {
                col(); flex1(); minW(0.px)
                text("Repeats") { size(16.px) }
                text("By a rule this editor cannot show; it stays as it is.") { size(13.px); color(palette.textMuted) }
            }
            value("edit-rule-remove", "Remove", false) { editor.repeatBy(null) }
        }
        return
    }
    chooser(view, "repeat", "Repeats", units, repeat?.unit, { it?.let { unit -> "Every ${unit.one}" } ?: "Never" }) { editor.repeatBy(it) }
    if (repeat == null) return
    stepper("edit-every", "Every", if (repeat.every == 1) repeat.unit.one else "${repeat.every} ${repeat.unit.many}", repeat.every) { editor.repeatEvery(it) }
    if (repeat.unit == RepeatUnit.Week) div {
        id("edit-days"); row(); justifyBetween(); py(6.px)
        for (column in 0..6) {
            val day = (model.firstDayOfWeek - 1 + column) % 7
            val on = editor.repeatDays and (1 shl day) != 0
            div {
                id("repeat-$day"); size(40.px); row(); center(); roundedFull(); cursorPointer(); selected(on)
                label(WEEKDAY_SHORT[day])
                if (on) bg(palette.accent) else border(1.px, palette.border)
                onClick { editor.toggleDay(day) }
                text(WEEKDAY_LETTER[day]) { size(14.px); weight(FontWeight.Medium); color(if (on) palette.onAccent else palette.text) }
            }
        }
    }
    if (repeat.unit == RepeatUnit.Month) {
        val date = CalendarDate.ofEpochDay(editor.firstDay)
        chooser(view, "month", "On", editor.monthChoices, repeat.nth, { if (it == 0) "Day ${date.day}" else "The " + Repeat.nthText(it, date) }) { editor.repeatNth(it) }
    }
    chooser(view, "end", "Ends", RepeatEnd.entries, editor.repeatEnd, { it.label }) { editor.endRepeat(it) }
    repeat.until?.let { until ->
        div {
            row(); itemsCenter(); minH(48.px)
            text("Last day") { flex1(); size(16.px) }
            value("edit-until", CalendarText.medium(until, model.thisYear), editor.picking == Picking.Until) { editor.pick(Picking.Until) }
        }
        if (editor.picking == Picking.Until) dayPicker(model, editor, until) { editor.repeatUntil(it) }
    }
    repeat.count?.let { count -> stepper("edit-times", "Times", count.toString(), count) { editor.repeatTimes(it) } }
}

internal fun ParentElement.stepper(key: String, words: String, shown: String, count: Int, onChange: (Int) -> Unit) = div {
    row(); itemsCenter(); minH(48.px)
    text(words) { flex1(); size(16.px) }
    iconButton("$key-less", CalendarIcons.Minus, "Less") { onChange(count - 1) }
    text(shown) { size(16.px); minW(64.px); textCenter() }
    iconButton("$key-more", AppIcons.Plus, "More") { onChange(count + 1) }
}

// ---------------------------------------------------------------------------------------------
// The search
// ---------------------------------------------------------------------------------------------

internal fun Div.searchPage(view: CalendarView) = underTop(height = HEADER.px, bar = { searchBar(view) }) { room -> searchBody(view, room) }

private fun Div.searchBar(view: CalendarView) {
    val model = view.model
    div {
        row(); itemsCenter(); h(60.px); px(12.px); gap(8.px); flexNone()
        topActions { iconButton("back", AppIcons.Back, "Back") { view.back() } }
        textField(model.query, placeholder = if (model.keepsTasks) "Search events, tasks and places" else "Search events and places", style = { includeComposition(); id("search-field"); flex1(); minW(0.px); h(44.px); autoFocus() }) { model.query = it }
    }
}

private fun Div.searchBody(view: CalendarView, room: Px) {
    val model = view.model
    val hits = model.hits
    when {
        model.query.isBlank() -> nothing(AppIcons.Search, "Finds what was in the last year and what comes in the next two.")
        hits.isEmpty() -> nothing(AppIcons.Search, "No event matches.")
        else -> list(count = hits.size, key = { hits[it].let { event -> "${event.id}-${event.start}" } }, estimatedHeight = 70.px, block = { id("hits"); flex1(); px(12.px); pt((room.value + 4f).px); pb(24.px); scrollPadding(top = room) }) { index ->
            val event = hits[index]
            eventRow(model, event, event.firstDay, taskTime(model, event))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The calendars
// ---------------------------------------------------------------------------------------------

/** What the dialog of a calendar holds: a new one, or the name and colour of one of the app's own. */
internal class CalendarNaming(val calendar: CalendarInfo?) : Entity() {
    var name: String by state(calendar?.name.orEmpty())
    var color: Int by state(calendar?.color ?: COLORS.first())
    var leads: CalendarLeads by state(calendar?.from?.leads ?: CalendarLeads())

    companion object {
        val COLORS = listOf(0x3367D6, 0x2E8B57, 0xD9822B, 0xB3475E, 0x8E44AD, 0x00838F, 0x6D4C41)
    }
}

internal fun ParentElement.namingDialog(view: CalendarView) {
    val naming = view.naming
    val close = {
        view.openSelect = null
        view.naming = null
    }
    dialog(naming != null, onClose = close, title = if (naming?.calendar == null) "New calendar" else "Calendar") {
        if (naming == null) return@dialog
        val palette = theme.palette
        fun save() {
            if (naming.name.isBlank()) return
            close()
            view.model.saveCalendar(naming.calendar?.id, naming.name, naming.color)
            naming.calendar?.let { old -> if (old.from != null && old.from.leads != naming.leads) view.model.remindOf(old.id, naming.leads) }
        }
        textField(naming.name, placeholder = "Name", style = { includeComposition(); id("calendar-name"); h(44.px); autoFocus(); onSubmit { save() } }) { naming.name = it.take(200) }
        div {
            row(); wrap(); gap(8.px)
            // Its own colour stays to be chosen when another program gave it one that is not among these.
            for (color in (CalendarNaming.COLORS + (naming.calendar?.color ?: naming.color)).distinct()) {
                colorDot("color-${color.toString(16)}", "Colour ${CalendarNaming.COLORS.indexOf(color) + 1}", color, color == naming.color) { naming.color = color }
            }
        }
        val from = naming.calendar?.from
        if (from != null && view.model.platform.reminds) {
            val leads = naming.leads
            val words = { lead: Int?, allDay: Boolean -> CalendarWords.lead(lead, allDay, view.model.is24Hour) }
            // Bins are emptied on a day, lessons begin at an hour: only a calendar with both asks for both.
            if (from.timed) chooser(view, "remind-timed", "Remind", CalendarWords.choices(leads.timed, false), leads.timed, { words(it, false) }) {
                naming.leads = leads.copy(timed = it)
            }
            if (from.wholeDays) chooser(view, "remind-days", if (from.timed) "Whole days" else "Remind", CalendarWords.choices(leads.wholeDays, true), leads.wholeDays, { words(it, true) }) {
                naming.leads = leads.copy(wholeDays = it)
            }
        }
        div {
            row(); itemsCenter(); gap(8.px)
            val old = naming.calendar
            if (old != null) button(if (old.from != null) "Remove" else "Delete", ButtonVariant.Ghost) {
                id("calendar-delete")
                onClick {
                    close()
                    if (JoinedCalendars.isBirthdays(old.id)) {
                        view.asking = Confirmation("Remove “${old.name}”?", "The birthdays do not show here any more. The contacts keep them.", "Remove") { view.model.deleteCalendar(old.id) }
                        return@onClick
                    }
                    if (JoinedCalendars.holidays(old.id) != null) {
                        view.asking = Confirmation("Remove “${old.name}”?", "They do not show here any more. You can add them again under “Public holidays”.", "Remove") { view.model.deleteCalendar(old.id) }
                        return@onClick
                    }
                    if (old.from != null) {
                        view.asking = Confirmation("Remove “${old.name}”?", "Its events do not show here any more. You can add it again with its link.", "Remove") { view.model.deleteCalendar(old.id) }
                        return@onClick
                    }
                    val where = if (view.sync?.signedIn == true) ", on all your devices." else "."
                    view.asking = Confirmation("Delete “${old.name}”?", "Every event in it is deleted too$where", "Delete") { view.model.deleteCalendar(old.id) }
                }
            }
            div { flex1() }
            button("Cancel") { id("calendar-cancel"); onClick { close() } }
            button("Save", ButtonVariant.Primary, enabled = naming.name.isNotBlank()) { id("calendar-save"); onClick { save() } }
        }
    }
}

/** Asks for the permission to read the phone's calendars, in the settings once it was refused for good. */
internal fun ParentElement.allowPhone(model: CalendarModel) {
    val access = model.access
    button(if (access.access == Access.DeniedForGood) "Settings" else "Allow", ButtonVariant.Ghost, enabled = access.access != Access.Asking) {
        id("allow-phone"); h(44.px); flexNone(); onClick { access.request() }
    }
}

/** Asks for the address of a calendar on the web. */
internal fun ParentElement.subscribeDialog(model: CalendarModel) {
    val asked = model.subscribing
    dialog(asked != null, onClose = model::closeSubscribe, title = "Calendar from the web") {
        if (asked == null) return@dialog
        val palette = theme.palette
        text("Paste the link that a school, a club or a city gives for its calendar. It often ends in .ics. What changes there shows up here by itself.") { size(14.px); color(palette.textMuted) }
        textField(asked.address, placeholder = "https://…", style = {
            includeComposition(); id("subscribe-address"); h(44.px); label("Address"); autoFocus(); onSubmit { model.subscribe() }
        }) { asked.address = it; asked.problem = null }
        asked.problem?.let { text(it) { size(14.px); color(palette.danger) } }
        div {
            row(); justifyEnd(); gap(8.px)
            button("Cancel") { id("subscribe-cancel"); onClick { model.closeSubscribe() } }
            button(if (asked.busy) "Looking…" else "Add", ButtonVariant.Primary, enabled = !asked.busy && asked.address.isNotBlank()) { id("subscribe-add"); onClick { model.subscribe() } }
        }
    }
}

// "school.example.org · today at 9:41", or that it could not be fetched since then; "24 birthdays".
private fun CalendarOrigin.words(model: CalendarModel): String {
    if (fetched == null) return server
    val day = WallTime.day(fetched)
    val at = CalendarWords.time(WallTime.ofDay(fetched), model.is24Hour)
    val time = when (day) {
        model.today -> "today at $at"
        model.today - 1 -> "yesterday at $at"
        else -> CalendarText.medium(day, model.thisYear)
    }
    return "$server · " + if (failed) "not updated since $time" else time
}

internal fun Div.calendarsPage(view: CalendarView) =
    underTop(height = HEADER.px, bar = { titledBar(view, "Calendars") }) { room -> calendarsBody(view, room) }

/** The bar of a page that has only a [title] and the way back. */
internal fun Div.titledBar(view: CalendarView, title: String) = div {
    row(); itemsCenter(); h(60.px); px(12.px); gap(6.px); flexNone()
    topHeading(back = { iconButton("back", AppIcons.Back, "Back") { view.back() } }) { text(title) { size(20.px); ellipsis() } }
}

private fun Div.calendarsBody(view: CalendarView, room: Px) {
    val model = view.model
    val palette = theme.palette
    div {
        id("calendars"); col(); flex1(); minH(0.px); overflowYScroll(); px(sides()); pt((room.value + 4f).px); pb(32.px); gap(12.px); scrollPadding(top = room)
        for ((account, calendars) in model.calendars.groupBy { it.account }) {
            if (account.isNotBlank()) text(account) { px(4.px); size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
            group {
                for (info in calendars) div {
                    row(); itemsCenter(); minH(52.px); gap(12.px)
                    div { size(14.px); roundedFull(); flexNone(); bg(eventColor(info.color)) }
                    div {
                        col(); flex1(); minW(0.px); minH(44.px); justifyCenter()
                        if (info.own) {
                            id("name-${info.id}"); cursorPointer(); role(Role.Button); label("Change ${info.name}")
                            onClick { view.naming = CalendarNaming(info) }
                        }
                        text(info.name) { size(16.px); ellipsis() }
                        val from = info.from
                        if (from != null) text(from.words(model)) { size(13.px); color(if (from.failed) palette.danger else palette.textMuted) }
                        else if (!info.writable) text("Only to read") { size(13.px); color(palette.textMuted) }
                    }
                    if (model.lacksContacts && JoinedCalendars.isBirthdays(info.id)) button("Allow", ButtonVariant.Ghost) { id("allow-contacts"); h(44.px); flexNone(); onClick { model.addBirthdays() } }
                    switch(model.shows(info), style = { id("show-${info.id}"); label(info.name) }) { model.show(info, it) }
                }
            }
        }
        if (model.lacksPhone) {
            text("This phone") { px(4.px); size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
            group {
                div {
                    row(); itemsCenter(); minH(52.px); gap(12.px)
                    text("Its calendars do not show here, since the app may not read them.") { flex1(); minW(0.px); py(8.px); size(14.px); color(palette.textMuted) }
                    allowPhone(model)
                }
            }
        }
        if (model.makesCalendars || model.subscribes || model.offersBirthdays || model.holidayCountries.isNotEmpty()) div {
            row(); wrap(); gap(8.px)
            if (model.makesCalendars) button("New calendar") { id("new-calendar"); h(44.px); onClick { view.naming = CalendarNaming(null) } }
            if (model.subscribes) button("Add from the web") { id("subscribe"); h(44.px); onClick { model.askSubscribe() } }
            if (model.offersBirthdays) button("Add birthdays") { id("add-birthdays"); h(44.px); onClick { model.addBirthdays() } }
            if (model.holidayCountries.isNotEmpty()) button("Public holidays") { id("holidays"); h(44.px); onClick { model.nav.push(CalendarScreen.Holidays) } }
        }
        if (model.platform.canNotify || model.platform.reminds) group {
            switchRow("notifies", "Remind of events", model.notifies) { model.notifies = it }
            val other = model.platform.otherReminder
            // On a phone the switch's name says it all; a computer adds when it can remind.
            val about = when {
                other != null -> "$other is installed too and reminds of the same events. Switch this on once you turned its notifications off, or every event comes twice."
                model.platform.canNotify -> null
                model.platform.remindsClosed -> "Also while the calendar is closed."
                else -> "Only while the calendar is open."
            }
            if (about != null) text(about) { size(13.px); color(palette.textMuted); pb(12.px) }
        }
        val sync = view.sync
        text(
            when {
                sync == null -> "To keep a calendar on your own server in step (CalDAV: Nextcloud, or kpui's backend), add it with the free app DAVx⁵. It then shows up here."
                !sync.signedIn -> "To have the same calendars on your phone and your computer, sign in to your kpui server under Sync in the menu." +
                    if (model.platform.canNotify) " Calendars on another server (CalDAV, such as Nextcloud) show up here with the free app DAVx⁵." else ""
                else -> "Tap a calendar to give it another name or colour. What changes here is on all your devices" +
                    if (model.platform.canNotify) ", and its events always remind you here. Do not add the same server in DAVx⁵ as well, or every event shows twice." else "."
            },
        ) { px(4.px); size(13.px); color(palette.textMuted) }
    }
}
