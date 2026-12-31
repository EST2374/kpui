package dev.kpui.examples.apps.steps

import dev.kpui.*
import dev.kpui.examples.apps.accessRoom
import dev.kpui.examples.apps.Access
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.accessGate
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.digits
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.health.*
import dev.kpui.examples.apps.kpuiThemes
import kotlin.math.roundToInt

/** The step counter's light and dark theme, starting in [mode]: the default apps' look and green. */
fun stepsThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode)

/** The paths of the step counter's own icons, on the 24-unit grid of [AppIcons]. */
object StepsIcons {
    /** Two footprints, one ahead of the other, each a sole and a heel. */
    const val Steps = "M8 3.5c2 0 3.200 1.900 3.200 4.300 0 1.900-.7 3.200-.9 4.700H6c-.2-1.500-1.200-2.800-1.200-4.700C4.800 5.400 6 3.500 8 3.500zM6.200 15h4a2 2 0 0 1-4 0z" +
        "M16 7c2 0 3.200 1.900 3.200 4.300 0 1.900-1 3.200-1.200 4.700h-4.300c-.2-1.500-.9-2.800-.9-4.700C12.800 8.900 14 7 16 7zM13.800 18.500h4a2 2 0 0 1-4 0z"
}

/**
 * The step counter's screen (APPS-ROADMAP.md, W13): a day's steps in a ring that closes at the
 * goal, its hours, the week around it to pick another day from, and what the days say together.
 * [access] is the permission to count, `null` where the phone asks for none. Inside kpui Health
 * it is a page: [onBack] leads out of it, and the theme is the one around it.
 */
class StepsView(
    val model: StepsModel,
    private val access: AccessModel? = null,
    val themes: Themes = stepsThemes(),
    private val onBack: (() -> Unit)? = null,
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

    override fun render(): Element =
        if (onBack != null) div { flex1(); minH(0.px); col(); screens() } else surface(themes) { col(); screens() }

    private fun Div.screens() {
        bg(theme.palette.window)
        confirmDialog(asking, onClose = { asking = null })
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

    private fun Div.dayScreen() = underHeader({
        div {
            // The default apps' header (docs/LOOK.md): 60 px, a 24 px title in Medium.
            row(); itemsCenter(); h(60.px); px(12.px); gap(6.px); flexNone()
            if (onBack == null) topTitle("Steps") else topHeading(back = { roundButton("steps-back", AppIcons.Back, "Back") { onBack() } }) {
                text("Steps") { size(20.px); weight(FontWeight.Medium) }
            }
            if (onBack == null || model.hasSensor) topActions {
                if (onBack == null) child(feedback)
                if (model.hasSensor) roundButton("settings", HealthIcons.Settings, "Settings") { model.nav.push(StepsScreen.Settings) }
            }
        }
    }) { room -> dayBody(room) }

    private fun Div.dayBody(room: Px) {
        val access = access
        when {
            !model.hasSensor -> div {
                id("no-sensor"); col(); flex1(); center(); gap(12.px); p(32.px); pt((room.value + 32f).px)
                icon(StepsIcons.Steps) { size(48.px); stroke(1.5f); color(theme.palette.textMuted) }
                text("This phone has no step sensor, so there is nothing to count with.") {
                    size(15.px); color(theme.palette.textMuted); textCenter(); maxW(320.px)
                }
            }
            // What was counted before stays to be seen when the permission is taken away.
            access == null || model.log.firstDay != null -> days(room)
            else -> accessGate(
                access, "Count your steps",
                "Your phone has a sensor that counts steps. Android asks whether kpui may read it. " +
                    "The steps stay on this phone: no account, no server.",
                StepsIcons.Steps,
                top = room,
            ) { days(accessRoom(access, room)) }
        }
    }

    private fun Div.days(room: Px) = page("days", room) {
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

    private fun ParentElement.dayCard() = healthCard("day") {
        val palette = theme.palette
        val day = model.day
        val steps = model.log.total(day)
        val goal = model.goal
        dayArrows(day, model.today, model.hasBefore(day)) { model.show(it) }
        div {
            relative(); size(RING.px); row(); center(); selfCenter(); mt(8.px)
            progressCircle(steps / goal.toFloat(), RING.px, 14.px) { absolute(); left(0.px); top(0.px); label(RING_NAME) }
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
            text("Counted since ${clockName(since, model.time)}") { size(13.px); color(palette.textMuted); textCenter(); mt(12.px) }
        }
    }

    private fun ParentElement.hoursCard() {
        val hours = model.log[model.day]?.hours ?: return
        val most = hours.max()
        if (most == 0) return
        val palette = theme.palette
        healthCard("hours") {
            val busiest = hours.indexOf(most)
            div {
                row(); itemsBaseline()
                text("Through the day") { flex1(); size(17.px); weight(FontWeight.Medium) }
                text("Most from ${hourName(busiest, model.time)} to ${hourName((busiest + 1) % 24, model.time)}") { size(13.px); color(palette.textMuted) }
            }
            div { h(16.px); flexNone() }
            hourBars(hours, 72f, model.time) { "${model.number(it)} steps" }
        }
    }

    private fun ParentElement.weekCard() = healthCard("week") {
        val palette = theme.palette
        val start = model.weekStart(model.day)
        val days = (start until start + 7).toList()
        val counted = days.filter { model.log[it] != null }
        div {
            row(); itemsCenter()
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(weekName(start, model.weekStart(model.today), model.today)) { size(17.px); weight(FontWeight.Medium) }
                val sum = counted.sumOf { model.log.total(it) }
                text("${model.number(sum)} steps, ${model.distance(sum)}") { size(13.px); color(palette.textMuted) }
            }
            arrow("week-before", AppIcons.Back, "The week before", model.hasBefore(start)) {
                // The same weekday, or the first day there is.
                model.show(maxOf(model.day - 7, model.log.firstDay ?: 0L))
            }
            arrow("week-after", HealthIcons.Forward, "The week after", start + 7 <= model.today) { model.show(model.day + 7) }
        }
        weekBars(days, model.day, model.today, model.goal, { model.log.total(it) }, { "${model.number(it)} steps" }) { model.show(it) }
    }

    private fun ParentElement.allDaysCard() {
        val best = model.best() ?: return
        healthCard("all-days") {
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
        underHeader({ pageHeader(if (onBack == null) "Settings" else "Steps settings", { model.nav.pop() }) }) { room -> page("settings-list", room) {
            healthCard("goal") {
                settingLine("Goal", "${model.number(model.goal)} steps a day")
                val range = StepsModel.GOALS.first.toFloat()..StepsModel.GOALS.last.toFloat()
                slider(model.goal.toFloat(), range, StepsModel.GOAL_STEP.toFloat(), thumbSize = 28.px, style = { id("goal-slider"); my(6.px); label("Goal") }) {
                    model.changeGoal(it.roundToInt())
                }
            }
            healthCard("step-length") {
                settingLine("Length of a step", "${model.stepLength} cm")
                val range = StepsModel.STEP_LENGTHS.first.toFloat()..StepsModel.STEP_LENGTHS.last.toFloat()
                slider(model.stepLength.toFloat(), range, 1f, thumbSize = 28.px, style = { id("length-slider"); my(6.px); label("Length of a step") }) {
                    model.changeStepLength(it.roundToInt())
                }
                text("For the distance. Walk ten steps and measure them: a tenth of it is one step. Most people's are 60 to 80 cm.") {
                    size(13.px); color(palette.textMuted)
                }
            }
            healthCard("counting") {
                settingSwitch("count", "Count steps", "Turned off, the steps you take are not made up for later.", model.counting) { model.count(it) }
                if (model.counting) settingSwitch(
                    "all-day", "Count all day",
                    "Shows today's steps as a quiet notification, which Android asks for in return. " +
                        "Without it steps can be missing while kpui is closed.",
                    model.allDay,
                ) { model.countAllDay(it) }
            }
            healthCard("data") {
                text("Your steps are kept on this phone only. kpui sends them nowhere, and uninstalling the app deletes them.") {
                    size(14.px); color(palette.textMuted)
                }
                button("Delete all steps", ButtonVariant.Ghost) {
                    id("delete"); h(44.px); selfStart(); mt(8.px); textColor(palette.danger)
                    onClick {
                        asking = Confirmation("Delete all steps?", "Every day counted so far is gone for good.", "Delete") { model.deleteAll() }
                    }
                }
            }
        } }
    }

    private companion object {
        const val RING = 220f
    }
}
