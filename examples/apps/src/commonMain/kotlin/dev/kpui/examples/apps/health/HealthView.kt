package dev.kpui.examples.apps.health

import dev.kpui.*
import dev.kpui.examples.apps.Access
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.FeedbackButton
import dev.kpui.examples.apps.counted
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.kpuiThemes
import dev.kpui.examples.apps.settings.formatUse
import dev.kpui.examples.apps.steps.RING_NAME
import dev.kpui.examples.apps.steps.StepsIcons
import dev.kpui.examples.apps.steps.StepsScreen
import dev.kpui.examples.apps.steps.StepsView
import kotlin.math.roundToInt

/** kpui Health's light and dark theme, starting in [mode]: the default apps' look and green. */
fun healthThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode)

/**
 * kpui Health (APPS-ROADMAP.md, W13): today at a glance, a card each for the steps, how long the
 * phone was used, the night and what was drunk, and a page behind the steps and the screen time.
 * [access] is the permission to count steps, `null` where the phone asks for none.
 */
class HealthView(
    val model: HealthModel,
    private val access: AccessModel? = null,
    val themes: Themes = healthThemes(),
) : View() {
    private val feedback = FeedbackButton("Health")
    private val steps = StepsView(model.steps, access, themes, onBack = { model.nav.pop() })

    private var asking: Confirmation? by state(null)

    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        confirmDialog(asking, onClose = { asking = null })
        navHost(model.nav) { screen ->
            when (screen) {
                HealthScreen.Today -> overview()
                HealthScreen.Steps -> child(steps)
                HealthScreen.ScreenTime -> screenTimePage()
                HealthScreen.Settings -> settingsPage()
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Today
    // -----------------------------------------------------------------------------------------

    private fun Div.overview() = underHeader({
        div {
            // The default apps' header (docs/LOOK.md): 60 px, a 24 px title in Medium.
            row(); itemsCenter(); h(60.px); pl(20.px); pr(8.px); flexNone()
            text("Health") { flex1(); size(24.px); weight(FontWeight.Medium) }
            child(feedback)
            roundButton("settings", HealthIcons.Settings, "Settings") { model.nav.push(HealthScreen.Settings) }
        }
    }) { room ->
        page("overview", room) {
            for (card in HealthCard.entries) if (card in model.cards) when (card) {
                HealthCard.Steps -> stepsCard()
                HealthCard.ScreenTime -> if (model.knowsUse) screenTimeCard()
                HealthCard.Night -> if (model.knowsUse && model.useAllowed) nightCard()
                HealthCard.Water -> waterCard()
            }
            if (model.cards.isEmpty()) text("Every card is turned off. The settings bring them back.") {
                size(15.px); color(theme.palette.textMuted); textCenter(); p(32.px)
            }
        }
    }

    // A card of the overview: what it is about, and the page behind it where there is one.
    private fun ParentElement.topic(card: HealthCard, path: String, onTap: (() -> Unit)?, block: Div.() -> Unit) = healthCard("card-${card.name}") {
        if (onTap != null) {
            cursorPointer(); onClick { onTap() }
            active { bg(theme.palette.surfacePressed) }
        }
        div {
            row(); itemsCenter(); gap(8.px); mb(8.px)
            icon(path) { size(18.px); stroke(1.8f); color(theme.palette.accent) }
            text(card.title) { flex1(); size(15.px); color(theme.palette.textMuted) }
            if (onTap != null) icon(HealthIcons.Forward) { size(16.px); stroke(2f); color(theme.palette.textMuted) }
        }
        block()
    }

    private fun Div.big(value: String) = text(value) { size(28.px); weight(FontWeight.Medium); lineHeight(1.2f) }

    private fun Div.small(says: String) = text(says) { size(14.px); lineHeight(1.35f); color(theme.palette.textMuted) }

    private fun Div.stepsCard() {
        val steps = model.steps
        val open = { model.nav.push(HealthScreen.Steps) }
        val asked = access == null || access.access == Access.Granted || access.access == Access.Partly
        when {
            !steps.hasSensor -> topic(HealthCard.Steps, StepsIcons.Steps, null) { small("This phone has no step sensor.") }
            // Nothing was counted yet, and nothing is: the page says what it takes.
            steps.log.firstDay == null && (!asked || !steps.counting) -> topic(HealthCard.Steps, StepsIcons.Steps, open) { small("Count your steps with the phone's own sensor. Tap to begin.") }
            else -> topic(HealthCard.Steps, StepsIcons.Steps, open) {
                val today = steps.log.total(model.today)
                div {
                    row(); itemsCenter(); gap(16.px)
                    div {
                        col(); flex1(); minW(0.px)
                        big(steps.number(today))
                        small(
                            if (!steps.counting || !asked) "Counting is turned off"
                            else "of ${steps.number(steps.goal)}, ${steps.distance(today)}",
                        )
                    }
                    progressCircle(today / steps.goal.toFloat(), 56.px, 6.px) { label(RING_NAME) }
                }
            }
        }
    }

    private fun Div.screenTimeCard() {
        val open = { model.nav.push(HealthScreen.ScreenTime) }
        topic(HealthCard.ScreenTime, HealthIcons.Phone, open) {
            if (!model.useAllowed) {
                small("See how long you used the phone, and which apps. Tap to begin.")
                return@topic
            }
            val today = model.screen[model.today]
            big(useName(today?.seconds ?: 0))
            val most = today?.apps?.entries?.filter { it.key in model.apps }?.maxByOrNull { it.value }
            val unlocks = today?.unlocks ?: 0
            val says = listOfNotNull(
                if (unlocks > 0) "Unlocked ${times(unlocks)}" else null,
                most?.let { "most in ${model.apps.getValue(it.key).label}" },
            ).joinToString(", ")
            if (says.isNotEmpty()) small(says.replaceFirstChar { it.uppercase() })
            val hours = today?.hours
            if (hours != null && today.seconds > 0) {
                div { h(12.px); flexNone() }
                hourBars(hours, 40f, model.time) { useName(it) }
            }
        }
    }

    private fun Div.nightCard() = topic(HealthCard.Night, HealthIcons.Moon, null) {
        val night = model.screen[model.today]?.night
        if (night == null) {
            // The evening before has to be known for a night to be seen.
            val known = (model.screen.firstDay ?: model.today) < model.today
            small(
                when {
                    !known -> "The first night shows tomorrow."
                    hourOf(model.time.now(), model.time) < MORNING -> "This night shows here in the morning."
                    else -> "No three hours in a row without the phone last night."
                },
            )
            return@topic
        }
        big(formatUse(night.millis))
        small(nightWords(night))
    }

    private fun nightWords(night: Night): String =
        "Without the phone, ${clockName(night.from, model.time)} to ${clockName(night.to, model.time)}" + looks(night)

    private fun looks(night: Night): String = if (night.looks == 0) "" else ", looked at ${times(night.looks)}"

    private fun Div.waterCard() = topic(HealthCard.Water, HealthIcons.Drop, null) {
        val drunk = model.water()
        div {
            row(); itemsCenter(); gap(8.px)
            div {
                col(); flex1(); minW(0.px)
                big(model.litres(drunk))
                small("of ${model.litres(model.waterGoal)}")
            }
            glassButton("water-less", HealthIcons.Minus, "A glass less", drunk > 0) { model.drink(-1) }
            glassButton("water-more", HealthIcons.Plus, "A glass of ${model.litres(model.glass)} more", true) { model.drink(1) }
        }
        progressBar(drunk / model.waterGoal.toFloat()) { mt(12.px); label("Water") }
    }

    private fun Div.glassButton(key: String, path: String, says: String, on: Boolean, onTap: () -> Unit) = div {
        id(key); size(48.px); row(); center(); drop(24f); flexNone(); enabled(on)
        role(Role.Button); label(says)
        if (on) {
            bg(theme.palette.accent.withAlpha(0.14f))
            cursorPointer(); onClick { onTap() }
            active { bg(theme.palette.accent.withAlpha(0.28f)) }
        } else {
            // Off is neutral and keeps its outline, as the components' disabled buttons: a faded
            // accent on a dark card was nearly gone.
            bg(theme.palette.track); border(1.px, theme.palette.border)
        }
        icon(path) { size(22.px); stroke(2f); color(if (on) theme.palette.accent else theme.palette.textMuted) }
    }

    // -----------------------------------------------------------------------------------------
    // Screen time
    // -----------------------------------------------------------------------------------------

    private fun Div.screenTimePage() = underHeader({ pageHeader("Screen time", { model.nav.pop() }) }) { room -> screenTimeBody(room) }

    private fun Div.screenTimeBody(room: Px) {
        if (!model.useAllowed) {
            div {
                id("use-gate"); col(); flex1(); center(); gap(12.px); p(32.px); pt((room.value + 32f).px)
                icon(HealthIcons.Phone) { size(48.px); stroke(1.5f); color(theme.palette.accent) }
                text("See how you use the phone") { size(20.px); weight(FontWeight.Medium); textCenter() }
                text(
                    "Android keeps a record of which app was open when, and shows it only to apps you allow to. " +
                        "Turn on \"Usage access\" for kpui on the next page and come back. " +
                        "What kpui reads stays on this phone: no account, no server.",
                ) { size(15.px); color(theme.palette.textMuted); textCenter(); maxW(340.px) }
                button("Open Android's page", ButtonVariant.Primary) { id("use-allow"); h(48.px); mt(8.px); onClick { model.askForUse() } }
            }
            return
        }
        page("screen-time", room) {
            useDayCard()
            useWeekCard()
            useAppsCard()
        }
    }

    private fun Div.useDayCard() = healthCard("use-day") {
        val palette = theme.palette
        val day = model.day
        val use = model.screen[day]
        dayArrows(day, model.today, (model.screen.firstDay ?: Long.MAX_VALUE) < day) { model.show(it) }
        text(useName(use?.seconds ?: 0)) { size(40.px); weight(FontWeight.Light); textCenter(); mt(8.px) }
        val average = model.averageScreenTime()
        if (average != null) text("${useName(average)} a day on average") { size(14.px); color(palette.textMuted); textCenter() }
        val hours = use?.hours
        if (hours != null && use.seconds > 0) {
            div { h(16.px); flexNone() }
            hourBars(hours, 72f, model.time) { useName(it) }
        }
        val unlocks = use?.unlocks ?: 0
        val night = use?.night
        if (unlocks > 0 || night != null) div {
            row(); mt(16.px)
            if (unlocks > 0) figure("unlocks", unlocks.toString(), if (unlocks == 1) "Unlock" else "Unlocks")
            if (night != null) figure("night", formatUse(night.millis), "Night without it")
        }
        if (night != null) text("The night was from ${clockName(night.from, model.time)} to ${clockName(night.to, model.time)}" + looks(night)) {
            size(13.px); color(palette.textMuted); textCenter(); mt(12.px)
        }
    }

    private fun Div.useWeekCard() = healthCard("use-week") {
        val palette = theme.palette
        val steps = model.steps
        val start = steps.weekStart(model.day)
        val days = (start until start + 7).toList()
        val first = model.screen.firstDay ?: model.today
        div {
            row(); itemsCenter()
            div {
                col(); flex1(); minW(0.px); gap(2.px)
                text(weekName(start, steps.weekStart(model.today), model.today)) { size(17.px); weight(FontWeight.Medium) }
                text("${useName(days.sumOf { model.screen.seconds(it) })} together") { size(13.px); color(palette.textMuted) }
            }
            arrow("week-before", AppIcons.Back, "The week before", first < start) { model.show(maxOf(model.day - 7, first)) }
            arrow("week-after", HealthIcons.Forward, "The week after", start + 7 <= model.today) { model.show(model.day + 7) }
        }
        weekBars(days, model.day, model.today, null, { model.screen.seconds(it) }, { useName(it) }) { model.show(it) }
    }

    private fun Div.useAppsCard() {
        val all = model.screen[model.day]?.apps.orEmpty()
        val used = all.entries.filter { it.key in model.apps && it.value >= 60 }.sortedByDescending { it.value }.take(APPS)
        // The rest together, so that the list adds up: the short ones, and those without a name,
        // which are gone from the phone or belong to Android itself.
        val rest = all.values.sum() - used.sumOf { it.value }
        if (used.isEmpty()) return
        healthCard("use-apps") {
            text("Apps") { size(17.px); weight(FontWeight.Medium); mb(4.px) }
            val most = maxOf(used.first().value, rest).toFloat()
            for ((id, seconds) in used) useLine("app-$id", model.apps.getValue(id), seconds, seconds / most)
            if (rest >= 60) useLine("app-rest", UsedApp("Everything else"), rest, rest / most)
        }
    }

    private fun Div.useLine(key: String, app: UsedApp, seconds: Int, share: Float) = div {
        val palette = theme.palette
        id(key); row(); itemsCenter(); gap(14.px); minH(56.px)
        val icon = app.icon
        if (icon != null) img(icon) { size(36.px); flexNone() }
        else div {
            size(36.px); flexNone(); row(); center(); drop(11f); bg(palette.textMuted.withAlpha(0.18f))
            text(app.label.take(1).uppercase()) { size(16.px); weight(FontWeight.Medium); color(palette.textMuted) }
        }
        div {
            col(); flex1(); minW(0.px); gap(6.px)
            div {
                row(); itemsCenter(); gap(12.px)
                text(app.label) { flex1(); minW(0.px); size(15.px); ellipsis() }
                text(useName(seconds)) { size(14.px); color(palette.textMuted); flexNone() }
            }
            div { h(4.px); w(Fraction(share)); roundedFull(); bg(palette.accent) }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Settings
    // -----------------------------------------------------------------------------------------

    private fun Div.settingsPage() {
        val palette = theme.palette
        underHeader({ pageHeader("Settings", { model.nav.pop() }) }) { room -> page("settings-list", room) {
            healthCard("cards") {
                text("On the first page") { size(17.px); weight(FontWeight.Medium); mb(4.px) }
                for (card in HealthCard.entries) {
                    if (!model.knowsUse && (card == HealthCard.ScreenTime || card == HealthCard.Night)) continue
                    settingSwitch("show-${card.name}", card.title, card.says, card in model.cards) { model.show(card, it) }
                }
            }
            if (model.steps.hasSensor) healthCard("steps-settings") {
                row(); itemsCenter(); minH(28.px); cursorPointer(); role(Role.Button)
                active { bg(palette.surfacePressed) }
                onClick {
                    model.nav.push(HealthScreen.Steps)
                    if (!model.steps.nav.canPop) model.steps.nav.push(StepsScreen.Settings)
                }
                text("Goal, length and counting of the steps") { flex1(); size(16.px) }
                icon(HealthIcons.Forward) { size(16.px); stroke(2f); color(palette.textMuted) }
            }
            if (HealthCard.Water in model.cards) healthCard("water-settings") {
                settingLine("Water a day", model.litres(model.waterGoal))
                val goals = HealthModel.WATER_GOALS.first.toFloat()..HealthModel.WATER_GOALS.last.toFloat()
                slider(model.waterGoal.toFloat(), goals, 250f, thumbSize = 28.px, style = { id("water-goal"); my(6.px); label("Water a day") }) {
                    model.changeWaterGoal(it.roundToInt())
                }
                settingLine("One glass", model.litres(model.glass))
                val glasses = HealthModel.GLASSES.first.toFloat()..HealthModel.GLASSES.last.toFloat()
                slider(model.glass.toFloat(), glasses, 50f, thumbSize = 28.px, style = { id("glass"); my(6.px); label("One glass") }) {
                    model.changeGlass(it.roundToInt())
                }
            }
            healthCard("health-data") {
                text("Everything here is kept on this phone only. kpui sends it nowhere, and uninstalling the app deletes it.") {
                    size(14.px); color(palette.textMuted)
                }
                if (model.knowsUse) delete("delete-use", "Delete the screen time", "Every day kpui has written down is gone for good. Android's own record stays.") { model.deleteUse() }
                delete("delete-water", "Delete the water", "Every glass so far is gone for good.") { model.deleteWater() }
            }
        } }
    }

    private fun Div.delete(key: String, name: String, says: String, then: () -> Unit) = button(name, ButtonVariant.Ghost) {
        id(key); h(44.px); selfStart(); mt(4.px); textColor(theme.palette.danger)
        onClick { asking = Confirmation("$name?", says, "Delete") { then() } }
    }

    // -----------------------------------------------------------------------------------------
    // Words
    // -----------------------------------------------------------------------------------------

    private fun useName(seconds: Int): String = formatUse(seconds * 1000L)

    private fun times(count: Int): String = when (count) {
        1 -> "once"
        2 -> "twice"
        else -> counted(count, "time")
    }

    private companion object {
        /** How many apps the page lists. */
        const val APPS = 12
    }
}
