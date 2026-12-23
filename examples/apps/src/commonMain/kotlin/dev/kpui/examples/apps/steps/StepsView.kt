package dev.kpui.examples.apps.steps

import dev.kpui.*
import dev.kpui.examples.apps.Access
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.Confirmation
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.confirmDialog
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.digits
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.kpuiThemes
import kotlin.math.roundToInt

/** The step counter's light and dark theme, starting in [mode]: the default apps' look and green. */
fun stepsThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode)

/** The paths of the step counter's own icons, on the 24-unit grid of [AppIcons]. */
object StepsIcons {
    /** Two footprints, one ahead of the other, each a sole and a heel. */
    const val Steps = "M8 3.5c2 0 3.200 1.900 3.200 4.300 0 1.900-.7 3.200-.9 4.700H6c-.2-1.500-1.200-2.800-1.200-4.700C4.800 5.400 6 3.500 8 3.500zM6.200 15h4a2 2 0 0 1-4 0z" +
        "M16 7c2 0 3.200 1.900 3.200 4.300 0 1.900-1 3.200-1.200 4.700h-4.300c-.2-1.500-.9-2.800-.9-4.700C12.800 8.900 14 7 16 7zM13.800 18.500h4a2 2 0 0 1-4 0z"
    const val Forward = "M9 5l7 7-7 7"
    const val Settings = "M4 7h9M17 7h3M4 17h3M11 17h9M15 5a2 2 0 1 1 0 4 2 2 0 0 1 0-4zM9 15a2 2 0 1 1 0 4 2 2 0 0 1 0-4z"
}

/**
 * The step counter's screen (APPS-ROADMAP.md, W13): a day's steps in a ring that closes at the
 * goal, its hours, the week around it to pick another day from, and what the days say together.
 * [access] is the permission to count, `null` where the phone asks for none.
 */
class StepsView(
    val model: StepsModel,
    private val access: AccessModel? = null,
    val themes: Themes = stepsThemes(),
) : View() {
    private val feedback = FeedbackButton("Steps")

    private var asking: Confirmation? by state(null)

    init {
        if (access != null) observe(access) { heard() }
    }

    // What the question found, once it did; a question that is still open says nothing.
    private fun heard() {
        when (access?.access) {
            Access.Granted, Access.Partly -> model.allowed(true)
            Access.Denied, Access.DeniedForGood -> model.allowed(false)
            else -> {}
        }
    }

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        confirmDialog(asking) { asking = null }
        navHost(model.nav, back = { model.nav.pop(); true }) { screen ->
            when (screen) {
                StepsScreen.Day -> dayScreen()
                StepsScreen.Settings -> settingsScreen()
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The day
    // -----------------------------------------------------------------------------------------

    private fun Div.dayScreen() {
        div {
            // The default apps' header (docs/LOOK.md): 60 px, a 24 px title in Medium.
            row(); itemsCenter(); h(60.px); pl(20.px); pr(8.px); flexNone()
            text("Steps") { flex1(); size(24.px); weight(FontWeight.Medium) }
            child(feedback)
            if (model.hasSensor) roundButton("settings", StepsIcons.Settings, "Settings") { model.nav.push(StepsScreen.Settings) }
        }
        val access = access
        when {
            !model.hasSensor -> div {
                id("no-sensor"); col(); flex1(); center(); gap(12.px); p(32.px)
                icon(StepsIcons.Steps) { size(48.px); stroke(1.5f); color(theme.palette.textMuted) }
                text("This phone has no step sensor, so there is nothing to count with.") {
                    size(15.px); color(theme.palette.textMuted); textCenter(); maxW(320.px)
                }
            }
            // What was counted before stays to be seen when the permission is taken away.
            access == null || model.log.firstDay != null -> days()
            else -> accessGate(
                access, "Count your steps",
                "Your phone has a sensor that counts steps. Android asks whether kpui may read it. " +
                    "The steps stay on this phone: no account, no server.",
                StepsIcons.Steps,
            ) { days() }
        }
    }

    private fun Div.days() = div {
        id("days"); col(); flex1(); minH(0.px); overflowYScroll(); itemsCenter()
        div {
            col(); wFull(); maxW(560.px); px(12.px); pb(24.px); gap(8.px); flexNone()
            val access = access
            if (access != null && (access.access == Access.Denied || access.access == Access.DeniedForGood)) {
                notice("not-allowed", "Android no longer allows kpui to count your steps.", if (access.access == Access.DeniedForGood) "Settings" else "Allow") { access.request() }
            } else if (!model.counting) {
                notice("paused", "Counting is turned off.", "Turn on") { model.count(true) }
            }
            dayCard()
            hoursCard()
            weekCard()
            allDaysCard()
        }
    }

    private fun ParentElement.notice(key: String, says: String, action: String, onTap: () -> Unit) = div {
        id(key); row(); itemsCenter(); gap(8.px); pl(16.px); pr(8.px); py(6.px)
        drop(theme.palette.surface, 20f)
        text(says) { flex1(); size(14.px); color(theme.palette.textMuted) }
        button(action, ButtonVariant.Ghost) { id("$key-action"); h(44.px); onClick { onTap() } }
    }

    private fun ParentElement.card(key: String, block: Div.() -> Unit) = div {
        id(key); col(); p(16.px); drop(theme.palette.surface, 20f); block()
    }

    private fun ParentElement.dayCard() = card("day") {
        val palette = theme.palette
        val day = model.day
        val steps = model.log.total(day)
        val goal = model.goal
        div {
            row(); itemsCenter(); justifyBetween()
            arrow("day-before", AppIcons.Back, "The day before", model.hasBefore(day)) { model.show(day - 1) }
            text(dayName(day)) { size(17.px); weight(FontWeight.Medium) }
            arrow("day-after", StepsIcons.Forward, "The day after", day < model.today) { model.show(day + 1) }
        }
        div {
            relative(); size(RING.px); row(); center(); selfCenter(); mt(8.px)
            progressCircle(steps / goal.toFloat(), RING.px, 14.px) { absolute(); left(0.px); top(0.px) }
            div {
                col(); itemsCenter()
                digits(model.number(steps), 46f, "steps")
                text("of ${model.number(goal)}") { size(14.px); color(palette.textMuted) }
            }
        }
        div {
            row(); mt(16.px)
            figure("distance", model.distance(steps), "Distance")
            val left = goal - steps
            when {
                left <= 0 -> figure("left", "Reached", "Goal")
                day == model.today -> figure("left", model.number(left), "To your goal")
                else -> figure("left", model.number(left), "Short of the goal")
            }
        }
        // The first day began without the app: say why it holds so little.
        val since = model.log.since
        if (since != null && StepLog.dayOf(since, model.time.zone) == day) {
            text("Counted since ${clock(since)}") { size(13.px); color(palette.textMuted); textCenter(); mt(12.px) }
        }
    }

    private fun ParentElement.figure(key: String, value: String, says: String) = div {
        id(key); col(); flex1(); minW(0.px); itemsCenter(); gap(2.px)
        text(value) { size(18.px); weight(FontWeight.Medium) }
        text(says) { size(13.px); color(theme.palette.textMuted); textCenter() }
    }

    private fun ParentElement.arrow(key: String, path: String, label: String, enabled: Boolean, onTap: () -> Unit) = div {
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

    private fun ParentElement.hoursCard() {
        val hours = model.log[model.day]?.hours ?: return
        val most = hours.max()
        if (most == 0) return
        val palette = theme.palette
        card("hours") {
            val busiest = hours.indexOf(most)
            div {
                row(); itemsBaseline()
                text("Through the day") { flex1(); size(17.px); weight(FontWeight.Medium) }
                text("Most from ${hourName(busiest)} to ${hourName((busiest + 1) % 24)}") { size(13.px); color(palette.textMuted) }
            }
            val bar = palette.accent
            val empty = palette.track
            canvas({ h(72.px); wFull(); mt(16.px) }) {
                val slot = width / 24f
                val thick = minOf(slot * 0.6f, 14f)
                for (hour in 0 until 24) {
                    val x = slot * hour + (slot - thick) / 2f
                    val steps = hours[hour]
                    // An hour without steps is a dot, so that the row still reads as a day.
                    val tall = if (steps == 0) minOf(thick, 4f) else maxOf(height * steps / most, 6f)
                    quad(Rect(x, height - tall, thick, tall), if (steps == 0) empty else bar, radius = minOf(thick, tall) / 2f)
                }
            }
            div {
                row(); mt(6.px)
                for (hour in 0 until 24 step 6) text(hourName(hour)) { flex1(); size(12.px); color(palette.textMuted) }
            }
        }
    }

    private fun ParentElement.weekCard() = card("week") {
        val palette = theme.palette
        val start = model.weekStart(model.day)
        val days = (start until start + 7).toList()
        val counted = days.filter { model.log[it] != null }
        div {
            row(); itemsCenter()
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(weekName(start)) { size(17.px); weight(FontWeight.Medium) }
                val sum = counted.sumOf { model.log.total(it) }
                text("${model.number(sum)} steps, ${model.distance(sum)}") { size(13.px); color(palette.textMuted) }
            }
            arrow("week-before", AppIcons.Back, "The week before", model.hasBefore(start)) {
                // The same weekday, or the first day there is.
                model.show(maxOf(model.day - 7, model.log.firstDay ?: 0L))
            }
            arrow("week-after", StepsIcons.Forward, "The week after", start + 7 <= model.today) { model.show(model.day + 7) }
        }
        // The goal is a line across the bars, which leave room above it for the best of days.
        val top = maxOf(days.maxOf { model.log.total(it) }, (model.goal * 1.15f).toInt()).toFloat()
        div {
            relative(); row(); h(BARS.px); mt(16.px)
            div { absolute(); left(0.px); right(0.px); bottom((BARS * model.goal / top).px); h(1.px); bg(palette.borderStrong) }
            for (day in days) weekBar(day, top)
        }
        div {
            row(); mt(6.px)
            for (day in days) {
                val chosen = day == model.day
                text(DateNames.English.weekdays[CalendarDate.ofEpochDay(day).dayOfWeek - 1].take(3)) {
                    flex1(); size(12.px); textCenter()
                    if (chosen) weight(FontWeight.SemiBold)
                    color(if (chosen) palette.text else palette.textMuted)
                }
            }
        }
    }

    private fun ParentElement.weekBar(day: Long, top: Float) = div {
        val palette = theme.palette
        val steps = model.log.total(day)
        val open = day <= model.today
        id("bar-$day"); flex1(); hFull(); col(); justifyEnd(); itemsCenter()
        role(Role.Button); enabled(open)
        label("${dayName(day)}, ${model.number(steps)} steps")
        if (open) {
            cursorPointer()
            onClick { model.show(day) }
        }
        div {
            w(24.px); h(if (steps == 0) 4.px else (BARS * steps / top).coerceAtLeast(8f).px)
            rounded(8.px, 3.px, 3.px, 3.px)
            // The chosen day in the accent, the others in a quieter shade of it.
            bg(if (steps == 0) palette.track else if (day == model.day) palette.accent else palette.surface.mix(palette.accent, 0.42f))
        }
    }

    private fun ParentElement.allDaysCard() {
        val best = model.best() ?: return
        card("all-days") {
            text("All days") { size(17.px); weight(FontWeight.Medium); mb(4.px) }
            line("average", "Average of the last ${StepsModel.AVERAGE_DAYS} days", model.average()?.let { model.number(it) } ?: "Tomorrow")
            line("streak", "Goal reached in a row", counted(model.streak(), "day"))
            line("best", "Best day, ${CalendarText.short(best.day, CalendarText.year(model.today))}", model.number(best.total)) { model.show(best.day) }
        }
    }

    private fun ParentElement.line(key: String, says: String, value: String, onTap: (() -> Unit)? = null) = div {
        id(key); row(); itemsCenter(); gap(12.px); minH(44.px)
        if (onTap != null) {
            cursorPointer(); onClick { onTap() }
            active { opacity(0.6f) }
        }
        text(says) { flex1(); minW(0.px); size(15.px); color(theme.palette.textMuted) }
        text(value) { size(16.px); weight(FontWeight.Medium) }
    }

    // -----------------------------------------------------------------------------------------
    // Settings
    // -----------------------------------------------------------------------------------------

    private fun Div.settingsScreen() {
        val palette = theme.palette
        div {
            row(); itemsCenter(); h(60.px); px(8.px); gap(4.px); flexNone()
            roundButton("back", AppIcons.Back, "Back") { model.nav.pop() }
            text("Settings") { size(20.px); weight(FontWeight.Medium) }
        }
        div {
            id("settings-list"); col(); flex1(); minH(0.px); overflowYScroll(); itemsCenter()
            div {
                col(); wFull(); maxW(560.px); px(12.px); pb(24.px); gap(8.px); flexNone()
                card("goal") {
                    setting("Goal", "${model.number(model.goal)} steps a day")
                    val range = StepsModel.GOALS.first.toFloat()..StepsModel.GOALS.last.toFloat()
                    slider(model.goal.toFloat(), range, StepsModel.GOAL_STEP.toFloat(), thumbSize = 28.px, style = { id("goal-slider"); my(6.px); label("Goal") }) {
                        model.changeGoal(it.roundToInt())
                    }
                }
                card("step-length") {
                    setting("Length of a step", "${model.stepLength} cm")
                    val range = StepsModel.STEP_LENGTHS.first.toFloat()..StepsModel.STEP_LENGTHS.last.toFloat()
                    slider(model.stepLength.toFloat(), range, 1f, thumbSize = 28.px, style = { id("length-slider"); my(6.px); label("Length of a step") }) {
                        model.changeStepLength(it.roundToInt())
                    }
                    text("For the distance. Walk ten steps and measure them: a tenth of it is one step. Most people's are 60 to 80 cm.") {
                        size(13.px); color(palette.textMuted)
                    }
                }
                card("counting") {
                    toggle("count", "Count steps", "Turned off, the steps you take are not made up for later.", model.counting) { model.count(it) }
                    if (model.counting) toggle(
                        "all-day", "Count all day",
                        "Shows today's steps as a quiet notification, which Android asks for in return. " +
                            "Without it steps can be missing while kpui is closed.",
                        model.allDay,
                    ) { model.countAllDay(it) }
                }
                card("data") {
                    text("Your steps are kept on this phone only. kpui sends them nowhere, and uninstalling the app deletes them.") {
                        size(14.px); color(palette.textMuted)
                    }
                    button("Delete all steps", ButtonVariant.Ghost) {
                        id("delete"); h(44.px); selfStart(); mt(8.px); textColor(palette.danger)
                        onClick {
                            asking = Confirmation("Delete all steps?", "Every day counted so far is gone for good.") { model.deleteAll() }
                        }
                    }
                }
            }
        }
    }

    private fun ParentElement.setting(name: String, value: String) = div {
        row(); itemsCenter(); gap(12.px)
        text(name) { flex1(); size(16.px) }
        text(value) { size(15.px); color(theme.palette.accent) }
    }

    private fun ParentElement.toggle(key: String, name: String, says: String, on: Boolean, change: (Boolean) -> Unit) = div {
        row(); itemsCenter(); gap(16.px); py(8.px)
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text(name) { size(16.px) }
            text(says) { size(13.px); color(theme.palette.textMuted) }
        }
        switch(on, style = { id(key); label(name) }) { change(it) }
    }

    private fun ParentElement.roundButton(key: String, path: String, label: String, onTap: () -> Unit) = div {
        id(key); size(48.px); row(); center(); roundedFull(); cursorPointer(); flexNone()
        label(label)
        active { bg(theme.palette.surfacePressed) }
        onClick { onTap() }
        icon(path) { size(22.px); stroke(1.8f) }
    }

    // -----------------------------------------------------------------------------------------
    // Words
    // -----------------------------------------------------------------------------------------

    private fun dayName(day: Long): String = when (day) {
        model.today -> "Today"
        model.today - 1 -> "Yesterday"
        else -> CalendarText.medium(day, CalendarText.year(model.today))
    }

    private fun weekName(start: Long): String {
        val year = CalendarText.year(model.today)
        return when (start) {
            model.weekStart(model.today) -> "This week"
            model.weekStart(model.today) - 7 -> "Last week"
            else -> "${CalendarText.short(start, year)} to ${CalendarText.short(start + 6, year)}"
        }
    }

    /** "14:00", or "2 PM" where the phone shows twelve hours. */
    private fun hourName(hour: Int): String =
        if (model.time.is24Hour) "$hour:00" else "${(hour + 11) % 12 + 1} ${if (hour < 12) "AM" else "PM"}"

    private fun clock(millis: Long): String {
        val minutes = ((millis + model.time.zone.getOffset(millis)).mod(86_400_000L) / 60_000L).toInt()
        val hour = minutes / 60
        val minute = (minutes % 60).toString().padStart(2, '0')
        return if (model.time.is24Hour) "$hour:$minute" else "${(hour + 11) % 12 + 1}:$minute ${if (hour < 12) "AM" else "PM"}"
    }

    private companion object {
        const val RING = 220f
        const val BARS = 96f
    }
}
