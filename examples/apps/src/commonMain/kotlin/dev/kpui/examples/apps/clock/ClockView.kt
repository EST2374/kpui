package dev.kpui.examples.apps.clock

import dev.kpui.*
import dev.kpui.examples.apps.Confirmation
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.confirmDialog
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.phone.drop
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The clock's accent: kpui's calm green. */
private val clockAccent = rgb(0x2E8B57)

/** The clock's light and dark theme, starting in [mode]. */
fun clockThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(clockAccent, onAccent = Color.White).let {
        it.copy(palette = it.palette.copy(window = rgb(0xF4F4F2), surface = Color.White, text = rgb(0x111111)))
    },
    dark = Theme.dark().withAccent(clockAccent, onAccent = Color.White).let {
        it.copy(palette = it.palette.copy(window = rgb(0x111111), surface = rgb(0x1F1F1F)))
    },
    mode = mode,
)

/** The paths of the clock's own icons, on the 24-unit grid of [AppIcons]. */
object ClockIcons {
    const val Alarm = "M12 7v5l3 2M12 4.5a8 8 0 1 1 0 16 8 8 0 0 1 0-16zM4 5l3-2.5M20 5l-3-2.5"
    const val Globe = "M12 3.5a8.5 8.5 0 1 1 0 17 8.5 8.5 0 0 1 0-17zM3.5 12h17M12 3.5c2.5 2.4 3.5 5.2 3.5 8.5s-1 6.1-3.5 8.5c-2.5-2.4-3.5-5.2-3.5-8.5s1-6.1 3.5-8.5z"
    const val Stopwatch = "M12 7.5a6.5 6.5 0 1 1 0 13 6.5 6.5 0 0 1 0-13zM12 14V11M10 3.5h4M12 3.5v4M18 7l1.5-1.5"
    const val Hourglass = "M7 3.5h10M7 20.5h10M8 3.5c0 4 8 5 8 8.5s-8 4.5-8 8.5M16 3.5c0 4-8 5-8 8.5s8 4.5 8 8.5"
    const val Close = "M6 6l12 12M18 6 6 18"
}

/**
 * The clock app's screen (APPS-ROADMAP.md, W1): alarms, the world clock, the stopwatch and the
 * timer, switched by a bar at the bottom; an alarm's editor and the city list over them. What
 * rings covers everything ([RingingView]).
 */
class ClockView(val model: ClockModel, val themes: Themes = clockThemes()) : View() {
    // Wishes and bugs, as an issue of the project (Feedback.kt).
    private val feedback = FeedbackButton("Clock")

    // What a delete asks before it happens (Confirm.kt).
    private var asking: Confirmation? by state(null)

    // The editor's dial: the minutes rather than the hours.
    private var pickingMinutes by state(false)

    // The city whose menu is open on the world clock.
    private var cityMenu: String? by state(null)

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        confirmDialog(asking) { asking = null }
        val ringing = model.ringing
        if (ringing != null) {
            ringingScreen(model, ringing)
            return@surface
        }
        navHost(model.nav, back = { if (model.nav.top == ClockScreen.EditAlarm) model.closeEditor() else model.nav.pop(); true }) { screen ->
            when (screen) {
                ClockScreen.Pages -> pages()
                ClockScreen.EditAlarm -> model.draft?.let { editor(it) }
                ClockScreen.AddCity -> addCity()
            }
        }
    }

    private fun Div.pages() {
        div {
            col(); flex1(); minH(0.px)
            when (model.tab) {
                ClockTab.Alarms -> alarmsPage()
                ClockTab.World -> worldPage()
                ClockTab.Stopwatch -> stopwatchPage()
                ClockTab.Timer -> timerPage()
            }
        }
        div {
            row(); h(60.px); flexNone(); px(8.px); py(4.px)
            tab("tab-alarms", ClockIcons.Alarm, "Alarms", ClockTab.Alarms)
            tab("tab-world", ClockIcons.Globe, "World", ClockTab.World)
            tab("tab-stopwatch", ClockIcons.Stopwatch, "Stopwatch", ClockTab.Stopwatch)
            tab("tab-timer", ClockIcons.Hourglass, "Timer", ClockTab.Timer)
        }
    }

    private fun ParentElement.tab(key: String, path: String, label: String, page: ClockTab) = div {
        id(key); flex1(); col(); center(); gap(4.px); cursorPointer()
        label(label)
        onClick { model.tab = page }
        val chosen = model.tab == page
        if (chosen) drop(theme.palette.surface, 16f)
        val color = if (chosen) theme.palette.text else theme.palette.textMuted
        icon(path) { size(22.px); stroke(1.8f); color(color) }
        text(label) { size(11.px); weight(FontWeight.Medium); color(color) }
    }

    /** A page's title with an optional round button at its end. */
    private fun ParentElement.header(title: String, action: Pair<String, () -> Unit>? = null) = div {
        row(); itemsCenter(); h(64.px); pl(20.px); pr(12.px); flexNone()
        text(title) { flex1(); size(26.px); weight(FontWeight.Normal) }
        child(feedback)
        if (action != null) roundButton(action.first, AppIcons.Plus, "Add") { action.second() }
    }

    private fun ParentElement.roundButton(key: String, path: String, label: String, onTap: () -> Unit) = div {
        id(key); w(48.px); h(48.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
        label(label)
        active { bg(theme.palette.surfacePressed) }
        onClick { onTap() }
        icon(path) { size(24.px); stroke(1.8f) }
    }

    // -----------------------------------------------------------------------------------------
    // Alarms
    // -----------------------------------------------------------------------------------------

    private fun Div.alarmsPage() {
        val palette = theme.palette
        header("Alarms", "alarm-new" to { model.newAlarm() })
        val next = model.nextAlarm
        text(next?.let { untilText(model.now, it.second) } ?: "No alarm is on") {
            px(20.px); pb(12.px); size(14.px); color(palette.textMuted)
        }
        val alarms = model.alarms
        if (alarms.isEmpty()) {
            div {
                col(); flex1(); center(); gap(12.px); px(32.px)
                icon(ClockIcons.Alarm) { size(48.px); stroke(1.5f); color(palette.textMuted) }
                text("No alarms yet. The + adds one.") { size(15.px); color(palette.textMuted) }
            }
            return
        }
        list(count = alarms.size, key = { alarms[it].id }, estimatedHeight = 92.px, block = { id("alarms"); flex1(); px(12.px) }) { index ->
            alarmRow(alarms[index])
        }
    }

    private fun Div.alarmRow(alarm: Alarm) {
        val palette = theme.palette
        div {
            id("alarm-${alarm.id}"); row(); itemsCenter(); gap(12.px); mb(8.px); px(16.px); py(14.px); cursorPointer()
            drop(palette.surface, 20f)
            active { bg(palette.surfacePressed) }
            onClick { model.edit(alarm) }
            val muted = if (alarm.on) palette.text else palette.textMuted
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

    // "Today" or "Tomorrow" for an alarm that rings once.
    private fun dayOf(alarm: Alarm): String {
        val at = alarm.next(model.now, model.time.zone) ?: return "Once"
        return if (dayNumber(at) == dayNumber(model.now)) "Today" else "Tomorrow"
    }

    private fun dayNumber(millis: Long): Long = (millis + model.time.zone.getOffset(millis)).floorDiv(86_400_000L)

    // -----------------------------------------------------------------------------------------
    // The alarm's editor
    // -----------------------------------------------------------------------------------------

    private fun Div.editor(alarm: Alarm) {
        val palette = theme.palette
        div {
            row(); itemsCenter(); h(60.px); px(8.px); gap(4.px); flexNone()
            div {
                id("edit-cancel"); w(48.px); h(48.px); row(); center(); roundedFull(); cursorPointer()
                label("Cancel")
                active { bg(palette.surfacePressed) }
                onClick { model.closeEditor() }
                icon(ClockIcons.Close) { size(22.px); stroke(2f) }
            }
            text(if (model.draftIsNew) "New alarm" else "Edit alarm") { flex1(); size(20.px) }
            button("Save") { id("edit-save"); onClick { pickingMinutes = false; model.saveDraft() } }
        }
        div {
            id("editor"); col(); flex1(); minH(0.px); overflowYScroll(); px(20.px); pb(24.px); gap(20.px)
            val at = alarm.copy(on = true, snoozedUntil = 0L).next(model.now, model.time.zone)
            text(at?.let { untilText(model.now, it).replaceFirst("Alarm", "Rings") } ?: "") {
                size(14.px); color(palette.textMuted); selfCenter()
            }
            timeHeader(alarm)
            dial(alarm)
            daysRow(alarm)
            textField(alarm.label, placeholder = "Label", style = { id("edit-label") }) { text ->
                model.changeDraft { it.copy(label = text.replace('\n', ' ').replace('\t', ' ')) }
            }
            settingRow("edit-sound", "Sound", model.soundName(alarm.sound)) { model.pickSound() }
            div {
                row(); itemsCenter(); h(52.px)
                text("Vibrate") { flex1(); size(16.px) }
                switch(alarm.vibrate, style = { id("edit-vibrate") }) { on -> model.changeDraft { it.copy(vibrate = on) } }
            }
            if (!model.draftIsNew) {
                button("Delete alarm", ButtonVariant.Ghost) { id("edit-delete"); onClick {
                    pickingMinutes = false
                    asking = Confirmation("Delete this alarm?", "It will not ring again.") { model.deleteDraft() }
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
    }

    /** "7 : 30" in large type; a tap on the hours or the minutes turns the dial to them. */
    private fun ParentElement.timeHeader(alarm: Alarm) = div {
        row(); center(); gap(4.px)
        part("edit-hour", two(alarm.hour), !pickingMinutes) { pickingMinutes = false }
        text(":") { size(56.px); weight(FontWeight.Thin) }
        part("edit-minute", two(alarm.minute), pickingMinutes) { pickingMinutes = true }
    }

    private fun ParentElement.part(key: String, value: String, chosen: Boolean, onTap: () -> Unit) = div {
        id(key); px(12.px); cursorPointer()
        if (chosen) drop(theme.palette.accent.withAlpha(0.14f), 18f)
        onClick { onTap() }
        text(value) { size(56.px); weight(FontWeight.Light); color(if (chosen) theme.palette.accent else theme.palette.text) }
    }

    /**
     * The dial: hours on two rings (1 to 12 outside, 13 to 00 inside), or minutes every five.
     * A tap or a drag chooses; letting go of an hour turns the dial to the minutes.
     */
    private fun ParentElement.dial(alarm: Alarm) = div {
        val palette = theme.palette
        val size = DIAL
        val c = size / 2f
        id("dial"); relative(); w(size.px); h(size.px); selfCenter(); roundedFull(); bg(palette.surface); flexNone()
        val choose = { event: MouseEvent, done: Boolean ->
            val x = event.localPosition.x - c
            val y = event.localPosition.y - c
            val angle = (atan2(x, -y) + 2 * PI) % (2 * PI)
            if (pickingMinutes) {
                val minute = (angle / (2 * PI) * 60).roundToInt() % 60
                model.changeDraft { it.copy(minute = minute) }
            } else {
                val step = (angle / (2 * PI) * 12).roundToInt() % 12
                val inner = sqrt(x * x + y * y) < (OUTER + INNER) / 2
                val hour = if (inner) (if (step == 0) 0 else step + 12) else (if (step == 0) 12 else step)
                model.changeDraft { it.copy(hour = hour) }
                if (done) pickingMinutes = true
            }
        }
        onMouseDown { choose(it, false) }
        onMouseMove { if (it.isDragging) choose(it, false) }
        onMouseUp { choose(it, true) }
        // The hand, from the middle to what is chosen.
        val (handAngle, handRadius) = if (pickingMinutes) {
            alarm.minute / 60.0 * 2 * PI to OUTER
        } else {
            (alarm.hour % 12) / 12.0 * 2 * PI to if (alarm.hour == 0 || alarm.hour > 12) INNER else OUTER
        }
        val accent = palette.accent
        canvas({ absolute(); left(0.px); top(0.px); w(size.px); h(size.px) }) {
            val ex = c + handRadius * sin(handAngle).toFloat()
            val ey = c - handRadius * cos(handAngle).toFloat()
            // The line ends at the circle around the chosen number.
            val reach = (handRadius - 20f) / handRadius
            line(Point(c, c), Point(c + (ex - c) * reach, c + (ey - c) * reach), accent, 2f)
            quad(Rect(c - 4f, c - 4f, 8f, 8f), accent, radius = 4f)
            quad(Rect(ex - 20f, ey - 20f, 40f, 40f), accent, radius = 20f)
        }
        if (pickingMinutes) {
            for (i in 0 until 12) number(i, OUTER, two(i * 5), alarm.minute == i * 5)
        } else {
            for (i in 0 until 12) number(i, OUTER, (if (i == 0) 12 else i).toString(), alarm.hour == (if (i == 0) 12 else i))
            for (i in 0 until 12) number(i, INNER, if (i == 0) "00" else (i + 12).toString(), alarm.hour == (if (i == 0) 0 else i + 12), small = true)
        }
    }

    private fun Div.number(step: Int, radius: Float, label: String, chosen: Boolean, small: Boolean = false) {
        val c = DIAL / 2f
        val angle = step / 12.0 * 2 * PI
        val x = c + radius * sin(angle).toFloat()
        val y = c - radius * cos(angle).toFloat()
        val palette = theme.palette
        div {
            absolute(); left((x - 20f).px); top((y - 20f).px); w(40.px); h(40.px); row(); center()
            text(label) {
                size(if (small) 13.px else 16.px)
                color(if (chosen) palette.onAccent else if (small) palette.textMuted else palette.text)
            }
        }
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

    private fun Div.worldPage() {
        val palette = theme.palette
        header("World clock", "city-new" to { model.openAddCity() })
        val now = model.now
        val zone = model.time.zone
        div {
            col(); itemsCenter(); pt(8.px); pb(20.px); flexNone()
            text(model.timeText(model.hourOf(now), model.minuteOf(now))) { size(64.px); weight(FontWeight.Thin) }
            text(dayText(now, zone) + " · " + ClockModel.cityName(zone.id)) { size(14.px); color(palette.textMuted) }
        }
        val cities = model.cities
        if (cities.isEmpty()) {
            text("Add a city with the + to see its time.") { px(20.px); size(15.px); color(palette.textMuted) }
            return
        }
        list(count = cities.size, key = { cities[it] }, estimatedHeight = 80.px, block = { id("cities"); flex1(); px(12.px) }) { index ->
            cityRow(cities[index])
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
            onLongPress { cityMenu = id }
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

    private fun Div.addCity() {
        val palette = theme.palette
        div {
            row(); itemsCenter(); h(60.px); px(8.px); gap(8.px); flexNone()
            div {
                id("city-back"); w(48.px); h(48.px); row(); center(); roundedFull(); cursorPointer()
                label("Back")
                active { bg(palette.surfacePressed) }
                onClick { model.nav.pop() }
                icon(AppIcons.Back) { size(22.px); stroke(2f) }
            }
            textField(model.cityQuery, placeholder = "Search a city", style = { id("city-search"); flex1(); autoFocus() }) { model.cityQuery = it }
        }
        val found = model.foundCities
        list(count = found.size, key = { found[it] }, estimatedHeight = 56.px, block = { id("city-list"); flex1() }) { index ->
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

    private fun Div.stopwatchPage() {
        val palette = theme.palette
        header("Stopwatch")
        div {
            col(); itemsCenter(); pt(24.px); pb(24.px); flexNone()
            digits(stopwatchText(model.stopwatchTime), 64f, "stopwatch-time")
        }
        val laps = model.laps
        if (laps.isNotEmpty()) {
            val shown = laps.size + if (model.stopwatchRuns) 1 else 0
            list(count = shown, key = { shown - it }, estimatedHeight = 44.px, block = { id("laps"); flex1(); px(24.px) }) { index ->
                // Newest first; the running lap on top.
                val number = shown - index
                val end = if (number > laps.size) model.stopwatchTime else laps[number - 1]
                val start = if (number >= 2) laps[number - 2] else 0L
                div {
                    row(); itemsCenter(); h(44.px); borderB(1.px); borderColor(palette.border)
                    text("Lap $number") { w(80.px); size(15.px); color(palette.textMuted) }
                    text(stopwatchText(end - start)) { flex1(); size(16.px) }
                    text(stopwatchText(end)) { size(15.px); color(palette.textMuted) }
                }
            }
        } else {
            div { flex1() }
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

    /**
     * [value] with each digit in a box of its own width, so that the numbers do not shift as
     * they change: kpui's text has no tabular figures (FEEDBACK.md, apps 79).
     */
    private fun ParentElement.digits(value: String, size: Float, key: String) = div {
        id(key); row(); itemsBaseline()
        label(value)
        for (char in value) {
            val width = if (char.isDigit()) size * 0.6f else size * 0.3f
            div {
                w(width.px); row(); justifyCenter()
                text(char.toString()) { size(size.px); weight(FontWeight.Light) }
            }
        }
    }

    private fun ParentElement.bigButton(key: String, label: String, primary: Boolean, enabled: Boolean = true, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); flex1(); h(60.px); row(); center()
        label(label)
        drop(if (primary) palette.accent else palette.surface, 22f)
        if (enabled) {
            cursorPointer()
            active { opacity(0.8f) }
            onClick { onTap() }
        } else {
            opacity(0.5f)
        }
        text(label) { size(17.px); weight(FontWeight.Medium); color(if (primary) palette.onAccent else palette.text) }
    }

    // -----------------------------------------------------------------------------------------
    // Timer
    // -----------------------------------------------------------------------------------------

    private fun Div.timerPage() {
        val palette = theme.palette
        header("Timer")
        if (model.timerSet) {
            val remaining = model.timerRemaining
            val length = model.timerLength.coerceAtLeast(remaining).coerceAtLeast(1L)
            val accent = palette.accent
            val track = palette.border
            div {
                col(); flex1(); center()
                div {
                    id("timer-ring"); relative(); w(RING.px); h(RING.px); row(); center()
                    canvas({ absolute(); left(0.px); top(0.px); w(RING.px); h(RING.px) }) {
                        val r = RING / 2f - 8f
                        val c = RING / 2f
                        path(circle(c, c, r), stroke = track, strokeWidth = 6f)
                        val part = remaining.toFloat() / length
                        if (part > 0f) path(arc(c, c, r, part), stroke = accent, strokeWidth = 6f)
                    }
                    digits(durationText(remaining), 56f, "timer-left")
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
        div {
            id("timer-keys"); col(); flex1(); px(32.px); gap(8.px); justifyCenter()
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
        div {
            row(); px(24.px); pb(16.px); pt(8.px); flexNone()
            bigButton("timer-start", "Start", primary = true, enabled = model.timerLength > 0L) { model.timerStart() }
        }
    }

    companion object {
        private const val DIAL = 280f
        private const val OUTER = 112f
        private const val INNER = 74f
        private const val RING = 280f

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
        col(); bg(theme.palette.window)
        val ringing = model.ringing
        if (ringing != null) ringingScreen(model, ringing) else div { flex1() }
    }
}

private fun Div.ringingScreen(model: ClockModel, ringing: Ringing) {
    val palette = theme.palette
    div {
        id("ringing"); col(); flex1(); itemsCenter(); px(24.px); pt(96.px); pb(48.px); gap(12.px)
        when (ringing) {
            is Ringing.AlarmRings -> {
                icon(ClockIcons.Alarm) { size(40.px); stroke(1.6f); color(palette.accent) }
                text(model.timeText(model.hourOf(model.now), model.minuteOf(model.now))) { size(88.px); weight(FontWeight.Thin) }
                text(ringing.alarm.label.ifEmpty { "Alarm" }) { size(22.px); color(palette.textMuted) }
            }
            is Ringing.TimerEnds -> {
                icon(ClockIcons.Hourglass) { size(40.px); stroke(1.6f); color(palette.accent) }
                text("Time's up") { size(44.px); weight(FontWeight.Light) }
                text("−" + durationText((model.now - ringing.at).coerceAtLeast(0L))) { size(22.px); color(palette.textMuted) }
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
