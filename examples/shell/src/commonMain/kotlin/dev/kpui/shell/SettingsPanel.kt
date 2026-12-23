package dev.kpui.shell

import dev.kpui.*

/** What can be set about the shell itself. The network, sound and monitors have pages of their own. */
class SettingsPanel(private val model: ShellModel, private val look: Themes) : View() {
    // What is typed, which is no time yet while somebody is typing it.
    private var from by state("")
    private var until by state("")
    private var hex by state("")

    init {
        observe(model) { if (it.panel != Panel.Settings) { from = ""; until = ""; hex = "" } }
    }

    override fun render(): Element = div {
        id("settings"); col(); gap(10.px); p(14.px); w(500.px); maxH((windowSize().height - 90f).coerceIn(300f, 860f).px); overflowYScroll(); autoFocus()
        title("Settings")
        box("Look") {
            segmentedButton(ThemeMode.entries, look.mode, label = { it.name }, style = { id("mode"); wFull() }) { model.chooseMode(it, look) }
            div {
                row(); wrap(); gap(6.px)
                for (scheme in SCHEMES) scheme(scheme)
            }
            accents()
        }
        night()
        box("When nobody is there") {
            minutes("lock after", "Lock after minutes", model.idleLock) { model.changeIdle(lock = it) }
            minutes("screens off after", "Screens off after minutes", model.idleOff) { model.changeIdle(off = it) }
            muted("Not while a video plays, nor with caffeine on.")
        }
        box("Desktop") {
            switchRow("dock switch", "Dock", model.dock) { model.toggleDock() }
            for (widget in DesktopWidget.entries) switchRow("widget ${widget.name}", widget.label, widget in model.desktop) { model.toggleWidget(widget) }
            muted("Widgets lie on the wallpaper; drag them where they should be.")
        }
    }

    private fun Div.scheme(scheme: Scheme) = chip(scheme.name, selected = scheme.name == model.scheme) {
        id("scheme-${scheme.name}")
        onClick { model.chooseScheme(scheme, look) }
    }

    private fun Div.accents() = div {
        row(); itemsCenter(); gap(7.px)
        muted("Accent") { flex1(); minW(48.px) }
        val own = SCHEMES.first { it.name == model.scheme }
        swatch("The scheme's own", (if (theme.isDark) own.dark else own.light).accent, model.accent == null) { hex = ""; model.chooseAccent(null, look) }
        div { w(1.px); h(18.px); bg(theme.palette.border) }
        for ((name, color) in ACCENTS) swatch(name, color, model.accent == color) { hex = ""; model.chooseAccent(color, look) }
        val typed = hex.ifEmpty { model.accent?.hex().orEmpty() }
        textField(typed, placeholder = "#4C8DF5", style = {
            id("accent"); w(88.px); minW(88.px); label("Accent colour"); if (typed.isNotEmpty() && colorOf(typed) == null) border(1.px, theme.palette.danger)
        }) { text -> hex = text.take(7); colorOf(hex)?.let { model.chooseAccent(it, look) } }
    }

    private fun Div.swatch(name: String, color: Color, chosen: Boolean, onChoose: () -> Unit) = div {
        id("accent-$name"); size(24.px); row(); center(); roundedFull(); cursorPointer(); role(Role.Button); label(name)
        border(2.px, if (chosen) theme.palette.text else Color.Transparent)
        div { size(16.px); roundedFull(); bg(color) }
        onClick { onChoose() }
        tooltip(name)
    }

    private fun Div.night() = box("Night light") {
        switchRow("night now", "Now", model.nightLight) { model.toggleNightLight() }
        segmentedButton(NightPlan.entries, model.nightPlan, label = { it.label }, style = { id("night plan"); wFull() }) { model.planNight(it) }
        when (model.nightPlan) {
            NightPlan.Manual -> {}
            NightPlan.Sun -> muted(model.weather?.takeIf { it.sunset.isNotEmpty() }?.let { "From ${it.sunset} until ${it.sunrise}" } ?: "Waits for the weather, which knows when the sun sets")
            NightPlan.Times -> div {
                row(); itemsCenter(); gap(8.px)
                muted("From")
                time("night from", from.ifEmpty { model.nightFrom }) { from = it; if (minuteOf(it) != null) model.planNight(NightPlan.Times, from = it) }
                muted("until")
                time("night until", until.ifEmpty { model.nightUntil }) { until = it; if (minuteOf(it) != null) model.planNight(NightPlan.Times, until = it) }
            }
        }
        div {
            row(); itemsCenter(); gap(8.px)
            muted("Temperature") { flexNone() }
            slider(model.nightKelvin.toFloat(), 2_500f..6_000f, style = { id("temperature"); flex1(); label("Temperature") }) { model.changeWarmth(it.toInt()) }
            muted("${model.nightKelvin} K") { w(52.px); textEnd() }
        }
    }

    private fun Div.time(id: String, value: String, onChange: (String) -> Unit) =
        textField(value, style = { id(id); w(72.px); minW(72.px); label(id); if (minuteOf(value) == null) border(1.px, theme.palette.danger) }) { onChange(it.take(5)) }

    private fun Div.minutes(id: String, name: String, value: Int, onChange: (Int) -> Unit) = div {
        row(); itemsCenter(); gap(10.px)
        text(name) { flex1() }
        segmentedButton(IDLE_MINUTES, value, label = { if (it == 0) "Off" else "$it" }, style = { id(id); w(250.px) }) { onChange(it) }
    }

    private companion object {
        val IDLE_MINUTES = listOf(0, 5, 10, 15, 30)
    }
}
