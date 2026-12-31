package dev.kpui.examples.apps.clock

import dev.kpui.*
import dev.kpui.examples.apps.topNotices
import dev.kpui.examples.apps.HEADER
import dev.kpui.examples.apps.Access
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.discardChanges
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.navigationBeside
import dev.kpui.examples.apps.pageColumn
import dev.kpui.examples.apps.saidBar
import dev.kpui.examples.apps.withAppNavigation
import dev.kpui.examples.apps.digits
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.heldSideways
import dev.kpui.examples.apps.moving
import dev.kpui.examples.apps.whatsNew
import dev.kpui.examples.apps.kpuiThemes
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The clock's light and dark theme, starting in [mode]: the default apps' look and green. */
fun clockThemes(mode: ThemeMode = ThemeMode.System): Themes =
    kpuiThemes(mode, snackbars = true, style = { it.withAppNavigation().withClockDial() })

/** The time picker's chosen part as a drop, the apps' shape. */
private fun Theme.withClockDial(): Theme = styled {
    rule("timepicker.part.selected") { drop(18f) }
}

/** The paths of the clock's own icons, on the 24-unit grid of [AppIcons]. */
object ClockIcons {
    const val Alarm = "M12 7v5l3 2M12 4.5a8 8 0 1 1 0 16 8 8 0 0 1 0-16zM4 5l3-2.5M20 5l-3-2.5"
    const val Globe = "M12 3.5a8.5 8.5 0 1 1 0 17 8.5 8.5 0 0 1 0-17zM3.5 12h17M12 3.5c2.5 2.4 3.5 5.2 3.5 8.5s-1 6.1-3.5 8.5c-2.5-2.4-3.5-5.2-3.5-8.5s1-6.1 3.5-8.5z"
    const val Stopwatch = "M12 7.5a6.5 6.5 0 1 1 0 13 6.5 6.5 0 0 1 0-13zM12 14V11M10 3.5h4M12 3.5v4M18 7l1.5-1.5"
    const val Hourglass = "M7 3.5h10M7 20.5h10M8 3.5c0 4 8 5 8 8.5s-8 4.5-8 8.5M16 3.5c0 4-8 5-8 8.5s8 4.5 8 8.5"
    const val Close = "M6 6l12 12M18 6 6 18"
    const val Chevron = "M9 5l7 7-7 7"
}

/**
 * The clock app's screen (APPS-ROADMAP.md, W1): alarms, the world clock, the stopwatch and the
 * timer, switched by a bar at the bottom or, on a low or wide window, by a rail at the side; an alarm's editor and the city list over them. What
 * rings covers everything ([RingingView]).
 */
class ClockView(
    val model: ClockModel,
    val themes: Themes = clockThemes(),
    /**
     * Whether the app may show notifications, where that is asked for (Android 13 on): without
     * them an alarm sounds and nothing on the screen stops it, so the pages say so.
     */
    private val notifications: AccessModel? = null,
) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Clock")

    // What a delete asks before it happens.
    private var asking: Confirmation? by state(null)

    // The editor's dial: the minutes rather than the hours.
    private var pickingMinutes by state(false)

    // Whether the rail beside the pages shows its labels beside the icons.
    private var railExpanded by state(false)

    // The city whose menu is open on the world clock.
    private var cityMenu: String? by state(null)

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        confirmDialog(asking, onClose = { asking = null })
        val ringing = model.ringing
        if (ringing != null) {
            pageColumn()
            ringingScreen(model, ringing)
            return@surface
        }
        navHost(model.nav, back = { if (model.nav.top == ClockScreen.EditAlarm) leaveEditor() else model.nav.pop(); true }) { screen ->
            when (screen) {
                ClockScreen.Pages -> pages()
                ClockScreen.EditAlarm -> model.draft?.let { pageColumn(); editor(it) }
                ClockScreen.AddCity -> { pageColumn(); addCity() }
            }
        }
        saidBar(model.said)
    }

    /** Closes the alarm's editor without saving; one with something changed asks first. */
    private fun leaveEditor() {
        fun leave() {
            pickingMinutes = false
            model.closeEditor()
        }
        if (!model.draftChanged) leave()
        else asking = discardChanges(if (model.draftIsNew) "The new alarm is not saved yet." else "What you changed is not saved yet.") { leave() }
    }

    /**
     * The four pages: over a bar at the foot of a phone held upright, and beside a rail wherever the
     * window is low or wide, where a bar would cost height and be far from the hand.
     */
    private fun Div.pages() {
        val beside = navigationBeside()
        if (beside) {
            row()
            // Held sideways there is no height for a button that only widens the rail.
            val wide = railExpanded && !heldSideways()
            navigationRail(wide, onExpandedChange = if (heldSideways()) null else { it -> railExpanded = it }) { tabs() }
        }
        div {
            col(); flex1(); minW(0.px); minH(0.px)
            div {
                // In the middle of what the rail leaves, as `pageColumn` has it for a whole window.
                col(); flex1(); minH(0.px); w(100.percent); maxW(720.px); mxAuto()
                when (model.tab) {
                    ClockTab.Alarms -> alarmsPage()
                    ClockTab.World -> worldPage()
                    ClockTab.Stopwatch -> stopwatchPage()
                    ClockTab.Timer -> timerPage()
                }
            }
        }
        if (!beside) navigationBar { tabs() }
    }

    private fun Div.tabs() {
        tab("tab-alarms", ClockIcons.Alarm, "Alarms", ClockTab.Alarms)
        tab("tab-world", ClockIcons.Globe, "World", ClockTab.World)
        tab("tab-stopwatch", ClockIcons.Stopwatch, "Stopwatch", ClockTab.Stopwatch)
        tab("tab-timer", ClockIcons.Hourglass, "Timer", ClockTab.Timer)
    }

    private fun ParentElement.tab(key: String, path: String, label: String, page: ClockTab) =
        navigationItem(label, path, selected = model.tab == page, style = { id(key) }) { model.tab = page }

    /** A page's title with an optional round button at its end. */
    private fun ParentElement.header(title: String, action: Pair<String, () -> Unit>? = null) = div {
        // The default apps' header (docs/LOOK.md): 60 px, a 24 px title in Medium.
        row(); itemsCenter(); h(60.px); px(12.px); gap(6.px); flexNone()
        topTitle(title)
        topActions {
            child(feedback)
            if (action != null) roundButton(action.first, AppIcons.Plus, "Add") { action.second() }
        }
    }

    private fun ParentElement.roundButton(key: String, path: String, label: String, onTap: () -> Unit) = div {
        id(key); w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
        label(label)
        active { bg(theme.palette.surfacePressed) }
        onClick { onTap() }
        icon(path) { size(24.px); stroke(1.8f) }
    }

    /** Asks for the notifications as soon as something would ring without them ([rings]). */
    private fun ParentElement.notificationsNotice(rings: Boolean) {
        val access = notifications ?: return
        val forGood = access.access == Access.DeniedForGood
        if (!rings || !forGood && access.access != Access.Denied) return
        div {
            id("clock-notifications"); row(); itemsCenter(); gap(8.px); mx(12.px); mb(12.px); pl(16.px); pr(6.px); py(8.px); flexNone()
            drop(theme.palette.surface, 14f)
            text("Allow notifications. Without them nothing shows on the screen to stop what rings.") { flex1(); minW(0.px); size(14.px) }
            button(if (forGood) "Settings" else "Allow", ButtonVariant.Ghost) { id("clock-allow"); onClick { access.request() } }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Alarms
    // -----------------------------------------------------------------------------------------

    /**
     * A page of the clock under its [title]: what [content] shows runs on under it and the status
     * bar (docs/LOOK.md, "The top is the page's"), leaving the room it gets at its top.
     */
    private fun Div.page(title: String, action: Pair<String, () -> Unit>? = null, content: Div.(room: Px) -> Unit) =
        underTop(height = HEADER.px, bar = { header(title, action) }, content = content)

    private fun Div.alarmsPage() = page("Alarms", "alarm-new" to { model.newAlarm() }) { room -> alarmsBody(room) }

    private fun Div.alarmsBody(room: Px) {
        val palette = theme.palette
        val next = model.nextAlarm
        val top = topNotices(room) {
            whatsNew { mx(12.px); mb(12.px) }
            moving { mx(12.px); mb(12.px) }
            notificationsNotice(rings = next != null)
        }
        val until = next?.let { untilText(model.now, it.second) } ?: "No alarm is on"
        val alarms = model.ownAlarms
        val linked = model.linkedAlarms
        if (alarms.isEmpty() && linked.isEmpty()) {
            text(until) { px(20.px); pt(top); pb(12.px); size(14.px); color(palette.textMuted) }
            div {
                col(); flex1(); center(); gap(12.px); px(32.px)
                icon(ClockIcons.Alarm) { size(48.px); stroke(1.5f); color(palette.textMuted) }
                text("No alarms yet. The + adds one.") { size(15.px); color(palette.textMuted) }
            }
            return
        }
        // The calendar's alarms under a heading of their own, after the clock's; the time until
        // the next alarm first, which scrolls with them up under the header.
        val heading = if (linked.isEmpty()) 0 else 1
        list(
            count = 1 + alarms.size + heading + linked.size,
            key = { at ->
                val it = at - 1
                if (it < 0) "until" else if (it < alarms.size) alarms[it].id else if (it == alarms.size) "linked" else linked[it - alarms.size - 1].id
            },
            estimatedHeight = 92.px, block = { id("alarms"); flex1(); fadeFoot(); px(12.px); pt(top); scrollPadding(top = top) },
        ) { at ->
            val index = at - 1
            when {
                index < 0 -> text(until) { px(8.px); pb(12.px); size(14.px); color(palette.textMuted) }
                index < alarms.size -> alarmRow(alarms[index])
                index == alarms.size -> {
                    px(8.px); pt(12.px); pb(8.px)
                    text("From the calendar") { size(13.px); weight(FontWeight.Medium); color(palette.textMuted) }
                }
                else -> linkedRow(linked[index - alarms.size - 1])
            }
        }
    }

    private fun Div.alarmRow(alarm: Alarm) {
        val palette = theme.palette
        div {
            id("alarm-${alarm.id}"); row(); itemsCenter(); gap(12.px); mb(8.px); px(16.px); py(14.px); cursorPointer()
            drop(palette.surface, 20f)
            active { bg(palette.surfacePressed) }
            onClick { model.edit(alarm) }
            // An alarm that is off is still read and tapped: its thin, large time is paler than one
            // that rings, but not as pale as the line below it.
            val muted = if (alarm.on) palette.text else palette.textMuted.mix(palette.text, 0.35f)
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(model.timeText(alarm.hour, alarm.minute)) { size(36.px); weight(FontWeight.Light); color(muted) }
                val under = listOfNotNull(
                    alarm.label.ifEmpty { null },
                    daysText(alarm.days) ?: if (alarm.on) dayOf(alarm) else "Once",
                    if (alarm.snoozedUntil > model.now) "Snoozed to " + model.timeText(model.hourOf(alarm.snoozedUntil), model.minuteOf(alarm.snoozedUntil)) else null,
                ).joinToString(" · ")
                text(under) { size(13.px); color(palette.textMuted); ellipsis() }
            }
            switch(alarm.on, style = { id("alarm-${alarm.id}-on"); label("On") }) { model.setOn(alarm, it) }
        }
    }

    // An alarm the calendar asked for: its day and what for; a tap shows the event, where the host can.
    private fun Div.linkedRow(alarm: Alarm) {
        val palette = theme.palette
        val open = model.openLinked
        div {
            id("alarm-${alarm.id}"); row(); itemsCenter(); gap(12.px); mb(8.px); px(16.px); py(12.px)
            drop(palette.surface, 20f)
            if (open != null) {
                cursorPointer()
                active { bg(palette.surfacePressed) }
                onClick { open(alarm.link) }
            }
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(alarm.label.ifEmpty { "Reminder" }) { size(17.px); color(if (alarm.on) palette.text else palette.textMuted); ellipsis() }
                val at = Alarm.moment(alarm.date!!, alarm.hour, alarm.minute, model.time.zone)
                val day = when (dayNumber(at) - dayNumber(model.now)) {
                    0L -> "Today"
                    1L -> "Tomorrow"
                    else -> dayText(at, model.time.zone)
                }
                val snoozed = if (alarm.snoozedUntil > model.now) " · Snoozed to " + model.timeText(model.hourOf(alarm.snoozedUntil), model.minuteOf(alarm.snoozedUntil)) else ""
                text("$day, ${model.timeText(alarm.hour, alarm.minute)}$snoozed") { size(13.px); color(palette.textMuted); ellipsis() }
            }
            switch(alarm.on, style = { id("alarm-${alarm.id}-on"); label("On") }) { model.setOn(alarm, it) }
        }
    }

    // "Today" or "Tomorrow" for an alarm that rings once.
    private fun dayOf(alarm: Alarm): String {
        val at = alarm.next(model.now, model.time.zone) ?: return "Once"
        return if (dayNumber(at) == dayNumber(model.now)) "Today" else "Tomorrow"
    }

    private fun dayNumber(millis: Long): Long = (millis + model.time.zone.getOffset(millis)).floorDiv(86_400_000L)

    // -----------------------------------------------------------------------------------------
    // The alarm's editor
    // -----------------------------------------------------------------------------------------

    private fun Div.editor(alarm: Alarm) = underTop(height = HEADER.px, bar = { editorBar() }) { room -> editorBody(alarm, room) }

    private fun Div.editorBar() {
        val palette = theme.palette
        div {
            row(); itemsCenter(); h(60.px); px(12.px); gap(6.px); flexNone()
            topHeading(back = {
                div {
                    id("edit-cancel"); w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer()
                    label("Cancel")
                    active { bg(palette.surfacePressed) }
                    onClick { leaveEditor() }
                    icon(ClockIcons.Close) { size(22.px); stroke(2f) }
                }
            }) { text(if (model.draftIsNew) "New alarm" else "Edit alarm") { size(20.px); ellipsis() } }
            // The page's one way on: filled, or it reads as switched off beside the bold title.
            button("Save", ButtonVariant.Primary) { id("edit-save"); onClick { pickingMinutes = false; model.saveDraft() } }
        }
    }

    private fun Div.editorBody(alarm: Alarm, room: Px) {
        val palette = theme.palette
        div {
            id("editor"); col(); flex1(); minH(0.px); overflowYScroll(); px(20.px); pt(room); pb(24.px); gap(20.px); scrollPadding(top = room)
            val at = alarm.copy(on = true, snoozedUntil = 0L).next(model.now, model.time.zone)
            // Beside each other, so that the way to delete the alarm stays in view under the dial.
            div {
                row(); itemsCenter(); gap(12.px); flexNone()
                text(at?.let { untilText(model.now, it).replaceFirst("Alarm", "Rings") } ?: "") {
                    flex1(); size(14.px); color(palette.textMuted)
                }
                segmentedButton(TimeInput.entries, model.timeInput, label = { it.title }, style = { id("time-input"); flexNone() }) {
                    pickingMinutes = false
                    model.timeInput = it
                }
            }
            when (model.timeInput) {
                TimeInput.Dial -> timePicker(
                    alarm.hour, alarm.minute,
                    if (pickingMinutes) TimePart.Minutes else TimePart.Hours,
                    onPartChange = { pickingMinutes = it == TimePart.Minutes },
                ) { hour, minute -> model.changeDraft { it.copy(hour = hour, minute = minute) } }
                TimeInput.Wheels -> timeWheels(alarm.hour, alarm.minute, style = { selfCenter() }) { hour, minute ->
                    model.changeDraft { it.copy(hour = hour, minute = minute) }
                }
            }
            daysRow(alarm)
            textField(alarm.label, placeholder = "Label", style = { id("edit-label"); includeComposition() }) { text ->
                model.changeDraft { it.copy(label = text.replace('\n', ' ').replace('\t', ' ')) }
            }
            settingRow("edit-sound", "Sound", model.soundName(alarm.sound)) { model.pickSound() }
            div {
                // The whole row takes the tap, as a settings row does; the switch keeps its own for the keyboard.
                id("edit-vibrate-row"); row(); itemsCenter(); h(52.px); cursorPointer()
                onClick { model.changeDraft { it.copy(vibrate = !it.vibrate) } }
                text("Vibrate") { flex1(); size(16.px) }
                switch(alarm.vibrate, style = { id("edit-vibrate") }) { on -> model.changeDraft { it.copy(vibrate = on) } }
            }
            if (!model.draftIsNew) {
                button("Delete alarm", ButtonVariant.Ghost) { id("edit-delete"); onClick {
                    pickingMinutes = false
                    asking = Confirmation("Delete this alarm?", "It will not ring again.", "Delete") { model.deleteDraft() }
                } }
            }
        }
    }

    private fun ParentElement.settingRow(key: String, label: String, value: String, onTap: () -> Unit) = div {
        id(key); row(); itemsCenter(); h(52.px); cursorPointer(); rounded(12.px)
        active { bg(theme.palette.surfacePressed) }
        onClick { onTap() }
        text(label) { flex1(); size(16.px) }
        text(value) { size(15.px); color(theme.palette.accent); ellipsis() }
        // It opens a list to choose from.
        icon(ClockIcons.Chevron) { size(18.px); stroke(2f); color(theme.palette.textMuted); flexNone(); ml(4.px) }
    }

    private fun ParentElement.daysRow(alarm: Alarm) = div {
        id("edit-days"); row(); justifyBetween()
        for (day in 0..6) {
            val on = alarm.ringsOn(day)
            div {
                id("day-$day"); w(40.px); h(40.px); row(); center(); roundedFull(); cursorPointer()
                label(WEEKDAY_SHORT[day])
                if (on) bg(theme.palette.accent) else border(1.px, theme.palette.border)
                onClick { model.changeDraft { it.copy(days = it.days xor (1 shl day)) } }
                text(WEEKDAY_LETTER[day]) { size(14.px); weight(FontWeight.Medium); color(if (on) theme.palette.onAccent else theme.palette.text) }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // World clock
    // -----------------------------------------------------------------------------------------

    private fun Div.worldPage() = page("World clock", "city-new" to { model.openAddCity() }) { room -> worldBody(room) }

    private fun Div.worldBody(room: Px) {
        val palette = theme.palette
        val now = model.now
        val zone = model.time.zone
        // The time here, which scrolls with the cities up under the header.
        fun Div.here() {
            col(); itemsCenter(); pt(8.px); pb(20.px); flexNone()
            text(model.timeText(model.hourOf(now), model.minuteOf(now))) { size(64.px); weight(FontWeight.Thin) }
            text(dayText(now, zone) + " · " + ClockModel.cityName(zone.id)) { size(14.px); color(palette.textMuted) }
        }
        val cities = model.cities
        if (cities.isEmpty()) {
            // The room is a box of its own: `here` has a padding at its top, which would take its place.
            div { col(); flexNone(); pt(room); div { here() } }
            text("Tap + to add a city.") { px(20.px); size(15.px); color(palette.textMuted) }
            return
        }
        list(count = cities.size + 1, key = { if (it == 0) "here" else cities[it - 1] }, estimatedHeight = 80.px, block = { id("cities"); flex1(); fadeFoot(); px(12.px); pt(room); scrollPadding(top = room) }) { index ->
            if (index == 0) here() else cityRow(cities[index - 1])
        }
    }

    private fun Div.cityRow(id: String) {
        val palette = theme.palette
        val zone = TimeZone.getTimeZone(id)
        val now = model.now
        val local = model.time.zone
        val shift = (zone.getOffset(now) - local.getOffset(now)) / 60_000
        val dayShift = dayNumberIn(now, zone) - dayNumberIn(now, local)
        val day = when {
            dayShift > 0 -> "Tomorrow"
            dayShift < 0 -> "Yesterday"
            else -> "Today"
        }
        val minutes = ((now + zone.getOffset(now)).mod(86_400_000L) / 60_000L).toInt()
        div {
            id("city-$id"); row(); itemsCenter(); gap(12.px); mb(8.px); px(16.px); py(14.px); cursorPointer()
            drop(palette.surface, 20f)
            active { bg(palette.surfacePressed) }
            // There is one thing to do with a city, so a tap offers it as a held finger does, and a
            // mouse with either button.
            onClick { cityMenu = id }
            onLongPress { cityMenu = id }
            onContextMenu { cityMenu = id }
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(ClockModel.cityName(id)) { size(17.px); ellipsis() }
                text("$day, ${offsetText(shift)}") { size(13.px); color(palette.textMuted) }
            }
            text(model.timeText(minutes / 60, minutes % 60)) { size(30.px); weight(FontWeight.Light) }
        }.apply {
            menu(cityMenu == id, onClose = { cityMenu = null }, placement = Placement.BelowEnd) {
                item("Remove") { cityMenu = null; model.removeCity(id) }
            }
        }
    }

    private fun dayNumberIn(millis: Long, zone: TimeZone): Long = (millis + zone.getOffset(millis)).floorDiv(86_400_000L)

    private fun offsetText(minutes: Int): String {
        if (minutes == 0) return "same time"
        val sign = if (minutes > 0) "+" else "−"
        val h = kotlin.math.abs(minutes) / 60
        val m = kotlin.math.abs(minutes) % 60
        return "$sign$h h" + if (m != 0) " $m min" else ""
    }

    // "Saturday, 5 December"
    private fun dayText(millis: Long, zone: TimeZone): String {
        val calendar = java.util.Calendar.getInstance(zone)
        calendar.timeInMillis = millis
        val weekday = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")[Alarm.weekdayOf(calendar)]
        val month = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")[calendar.get(java.util.Calendar.MONTH)]
        return "$weekday, ${calendar.get(java.util.Calendar.DAY_OF_MONTH)} $month"
    }

    private fun Div.addCity() = underTop(height = HEADER.px, bar = { cityBar() }) { room -> cityList(room) }

    private fun Div.cityBar() {
        val palette = theme.palette
        div {
            row(); itemsCenter(); h(60.px); px(12.px); gap(8.px); flexNone()
            topActions {
                div {
                    id("city-back"); w(44.px); h(44.px); row(); center(); roundedFull(); cursorPointer()
                    label("Back")
                    active { bg(palette.surfacePressed) }
                    onClick { model.nav.pop() }
                    icon(AppIcons.Back) { size(22.px); stroke(2f) }
                }
            }
            textField(model.cityQuery, placeholder = "Search a city", style = { id("city-search"); includeComposition(); flex1(); autoFocus() }) { model.cityQuery = it }
        }
    }

    private fun Div.cityList(room: Px) {
        val palette = theme.palette
        val found = model.foundCities
        list(count = found.size, key = { found[it] }, estimatedHeight = 56.px, block = { id("city-list"); flex1(); pt(room); scrollPadding(top = room) }) { index ->
            val id = found[index]
            div {
                id("add-$id"); row(); itemsCenter(); h(56.px); px(20.px); cursorPointer()
                active { bg(palette.surfacePressed) }
                onClick { model.addCity(id) }
                div {
                    col(); flex1(); minW(0.px)
                    text(ClockModel.cityName(id)) { size(16.px); ellipsis() }
                    text(id.substringBefore('/')) { size(12.px); color(palette.textMuted) }
                }
                val zone = TimeZone.getTimeZone(id)
                val minutes = ((model.now + zone.getOffset(model.now)).mod(86_400_000L) / 60_000L).toInt()
                text(model.timeText(minutes / 60, minutes % 60)) { size(15.px); color(palette.textMuted) }
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Stopwatch
    // -----------------------------------------------------------------------------------------

    private fun Div.stopwatchPage() = page("Stopwatch") { room -> stopwatchBody(room) }

    private fun Div.stopwatchBody(room: Px) {
        val palette = theme.palette
        val laps = model.laps
        div {
            // Without laps the time stands in the middle of the page below the top, as the timer's
            // does; the first lap moves it up to make room for the list.
            col(); itemsCenter(); pt((room.value + 24f).px); pb(24.px)
            if (laps.isEmpty()) { flex1(); justifyCenter() } else flexNone()
            digits(stopwatchText(model.stopwatchTime), 64f, "stopwatch-time")
        }
        if (laps.isNotEmpty()) {
            val shown = laps.size + if (model.stopwatchRuns) 1 else 0
            list(count = shown, key = { shown - it }, estimatedHeight = 44.px, block = { id("laps"); flex1(); fadeFoot(); px(24.px) }) { index ->
                // Newest first; the running lap on top.
                val number = shown - index
                val end = if (number > laps.size) model.stopwatchTime else laps[number - 1]
                val start = if (number >= 2) laps[number - 2] else 0L
                div {
                    row(); itemsCenter(); h(44.px); borderB(1.px); borderColor(palette.border)
                    text("Lap $number") { w(80.px); size(15.px); color(palette.textMuted) }
                    text(stopwatchText(end - start)) { flex1(); size(16.px); tabularNums() }
                    text(stopwatchText(end)) { size(15.px); color(palette.textMuted); tabularNums() }
                }
            }
        }
        div {
            row(); gap(16.px); px(24.px); pb(16.px); pt(8.px); flexNone()
            val runs = model.stopwatchRuns
            val started = runs || model.stopwatchTime > 0L
            bigButton("stopwatch-second", if (runs) "Lap" else "Reset", primary = false, enabled = started) {
                if (runs) model.lap() else model.stopwatchReset()
            }
            bigButton("stopwatch-toggle", if (runs) "Stop" else if (started) "Resume" else "Start", primary = !runs) { model.stopwatchToggle() }
        }
    }

    private fun ParentElement.bigButton(key: String, label: String, primary: Boolean, enabled: Boolean = true, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); flex1(); h(60.px); row(); center()
        // Also while it is off: a screen reader then says that it is there and cannot be used yet.
        role(Role.Button); label(label); enabled(enabled)
        // Off is neutral, as the components' disabled buttons are, not a faded accent with
        // text that no longer reads on it.
        drop(if (!enabled) palette.track else if (primary) palette.accent else palette.surface, 22f)
        if (enabled) {
            cursorPointer()
            active { opacity(0.8f) }
            onClick { onTap() }
        }
        val ink = if (!enabled) palette.textMuted else if (primary) palette.onAccent else palette.text
        text(label) { size(17.px); weight(FontWeight.Medium); color(ink) }
    }

    // -----------------------------------------------------------------------------------------
    // Timer
    // -----------------------------------------------------------------------------------------

    private fun Div.timerPage() = page("Timer") { room -> timerBody(room) }

    private fun Div.timerBody(room: Px) {
        val palette = theme.palette
        val sideways = heldSideways()
        pt(room)
        notificationsNotice(rings = model.timerSet)
        if (model.timerSet) {
            val remaining = model.timerRemaining
            val length = model.timerLength.coerceAtLeast(remaining).coerceAtLeast(1L)
            val accent = palette.accent
            val track = palette.border
            // Held sideways the page has no height for the whole ring.
            val ring = if (sideways) LOW_RING else RING
            div {
                col(); flex1(); minH(0.px); center()
                div {
                    id("timer-ring"); relative(); w(ring.px); h(ring.px); flexNone(); row(); center()
                    canvas({ absolute(); left(0.px); top(0.px); w(ring.px); h(ring.px) }) {
                        val r = ring / 2f - 8f
                        val c = ring / 2f
                        path(circle(c, c, r), stroke = track, strokeWidth = 6f)
                        val part = remaining.toFloat() / length
                        if (part > 0f) path(arc(c, c, r, part), stroke = accent, strokeWidth = 6f)
                    }
                    digits(durationText(remaining), if (sideways) 28f else 56f, "timer-left")
                }
                if (model.timerEndsAt == null) text("Paused") { mt(12.px); size(15.px); color(palette.textMuted) }
            }
            div {
                row(); gap(16.px); px(24.px); pb(16.px); pt(8.px); flexNone()
                bigButton("timer-cancel", "Cancel", primary = false) { model.timerCancel() }
                val runs = model.timerEndsAt != null
                bigButton("timer-toggle", if (runs) "Pause" else "Resume", primary = !runs) {
                    if (runs) model.timerPause() else model.timerStart()
                }
            }
            return
        }
        if (!sideways) {
            timerEntry()
            timerKeys()
            timerStart()
            return
        }
        // Held sideways, the keys beside what they type: above each other they have no height left.
        div {
            row(); flex1(); minH(0.px); pb(8.px)
            div {
                col(); flex1(); minW(0.px); justifyCenter()
                timerEntry()
                timerStart()
            }
            timerKeys()
        }
    }

    /** The hours, minutes and seconds typed so far. */
    private fun Div.timerEntry() {
        val palette = theme.palette
        val digits = model.timerDigits.padStart(6, '0')
        div {
            id("timer-entry"); row(); center(); gap(6.px); pt(16.px); pb(16.px); flexNone()
            val typed = model.timerDigits.length
            for ((i, unit) in listOf("h", "m", "s").withIndex()) {
                // A pair that nothing was typed into yet stays faint.
                val filled = typed > 4 - 2 * i
                text(digits.substring(2 * i, 2 * i + 2)) { size(52.px); weight(FontWeight.Light); color(if (filled) palette.text else palette.textMuted) }
                text(unit) { size(18.px); color(palette.textMuted); mr(8.px) }
            }
        }
    }

    private fun Div.timerKeys() {
        val palette = theme.palette
        div {
            id("timer-keys"); col(); flex1(); minW(0.px); minH(0.px); px(32.px); gap(8.px); justifyCenter()
            for (row in listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("00", "0", "⌫"))) {
                div {
                    row(); gap(8.px); flex1(); maxH(72.px)
                    for (key in row) {
                        div {
                            id("timer-key-$key"); flex1(); row(); center(); roundedFull(); cursorPointer()
                            label(if (key == "⌫") "Delete" else key)
                            active { bg(palette.surfacePressed) }
                            onClick { model.timerKey(key) }
                            if (key == "⌫") icon(AppIcons.Backspace) { size(26.px); stroke(1.8f) }
                            else text(key) { size(28.px); weight(FontWeight.Light) }
                        }
                    }
                }
            }
        }
    }

    private fun Div.timerStart() {
        div {
            row(); px(24.px); pb(16.px); pt(8.px); flexNone()
            bigButton("timer-start", "Start", primary = true, enabled = model.timerLength > 0L) { model.timerStart() }
        }
    }

    companion object {
        private const val RING = 280f
        private const val LOW_RING = 120f

        /** A full circle as a path. */
        internal fun circle(cx: Float, cy: Float, r: Float): Path = Path().moveTo(cx, cy - r)
            .arcTo(r, r, 0f, false, true, cx, cy + r)
            .arcTo(r, r, 0f, false, true, cx, cy - r)

        /** The part [part] of a circle, clockwise from the top. */
        internal fun arc(cx: Float, cy: Float, r: Float, part: Float): Path {
            if (part >= 0.999f) return circle(cx, cy, r)
            val angle = part * 2 * PI
            val x = cx + r * sin(angle).toFloat()
            val y = cy - r * cos(angle).toFloat()
            return Path().moveTo(cx, cy - r).arcTo(r, r, 0f, part > 0.5f, true, x, y)
        }
    }
}

/**
 * What rings, over everything: an alarm with its time and label, Snooze and Dismiss; or the
 * timer that ran out, with +1 min and Stop. The ringing activity shows it over the lock screen.
 */
class RingingView(val model: ClockModel, val themes: Themes = clockThemes(ThemeMode.Dark)) : View() {
    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window); pageColumn()
        val ringing = model.ringing
        if (ringing != null) ringingScreen(model, ringing) else div { flex1() }
    }
}

private fun Div.ringingScreen(model: ClockModel, ringing: Ringing) {
    val palette = theme.palette
    div {
        id("ringing"); col(); flex1(); itemsCenter(); px(24.px); gap(12.px)
        // Held sideways the air above and below went over the page's end, and the buttons with it.
        if (heldSideways()) { pt(8.px); pb(16.px); gap(4.px) } else { pt(96.px); pb(48.px) }
        when (ringing) {
            is Ringing.AlarmRings -> {
                icon(ClockIcons.Alarm) { size(40.px); stroke(1.6f); color(palette.accent) }
                // "12:23 AM" in one size is wider than a phone; the hour is what a sleepy eye looks for.
                val whole = model.timeText(model.hourOf(model.now), model.minuteOf(model.now))
                val time = whole.split(' ')
                div {
                    id("ring-time"); label(whole); row(); itemsBaseline(); gap(8.px)
                    text(time[0]) { size(84.px); weight(FontWeight.Thin); singleLine() }
                    if (time.size > 1) text(time[1]) { size(28.px); weight(FontWeight.Light); singleLine() }
                }
                text(ringing.alarm.label.ifEmpty { "Alarm" }) { size(22.px); color(palette.textMuted) }
            }
            is Ringing.TimerEnds -> {
                icon(ClockIcons.Hourglass) { size(40.px); stroke(1.6f); color(palette.accent) }
                text("Time's up") { size(44.px); weight(FontWeight.Light) }
                text("−" + durationText((model.now - ringing.at).coerceAtLeast(0L))) { size(22.px); color(palette.textMuted); tabularNums() }
            }
        }
        div { flex1() }
        div {
            row(); gap(16.px); w(100.percent)
            val (second, secondLabel) = if (ringing is Ringing.AlarmRings) "ring-snooze" to "Snooze" else "ring-more" to "+1 min"
            div {
                id(second); flex1(); h(64.px); row(); center(); cursorPointer()
                label(secondLabel)
                drop(palette.surface, 24f)
                active { opacity(0.8f) }
                onClick { if (ringing is Ringing.AlarmRings) model.snooze() else model.timerAddMinute() }
                text(secondLabel) { size(18.px); weight(FontWeight.Medium) }
            }
            div {
                id("ring-dismiss"); flex1(); h(64.px); row(); center(); cursorPointer()
                val label = if (ringing is Ringing.AlarmRings) "Dismiss" else "Stop"
                label(label)
                drop(palette.accent, 24f)
                active { opacity(0.8f) }
                onClick { model.dismiss() }
                text(label) { size(18.px); weight(FontWeight.Medium); color(palette.onAccent) }
            }
        }
    }
}
