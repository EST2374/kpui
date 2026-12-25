package dev.kpui.shell

import dev.kpui.*

/** What can be set about the shell itself. The network, sound and monitors have pages of their own. */
class SettingsPanel(private val model: ShellModel, private val look: Themes) : View() {
    // What is typed, which is no time yet while somebody is typing it.
    private var from by state("")
    private var until by state("")
    private var hex by state("")
    private var barHex by state("")

    /** The button of the bar that is being changed. */
    private var picked by state<BarItem?>(null)

    init {
        observe(model) { if (it.panel != Panel.Settings) { from = ""; until = ""; hex = ""; barHex = ""; picked = null } }
    }

    override fun render(): Element = div {
        id("settings"); col(); gap(10.px); p(14.px); w(500.px); maxH((windowSize().height - 90f).coerceIn(300f, 860f).px); overflowYScroll(); autoFocus()
        title("Settings")
        box("Look") {
            segmentedButton(ThemeMode.entries, look.mode, label = { it.name }, style = { id("mode"); wFull() }) { model.chooseMode(it, look) }
            div {
                row(); wrap(); gap(6.px)
                for (scheme in SCHEMES) scheme(scheme.name)
                scheme(WALLPAPER_SCHEME)
            }
            accents()
            div {
                row(); gap(6.px)
                for (shape in ShellShape.entries) shape(shape)
            }
        }
        bar()
        night()
        notifications()
        box("When nobody is there") {
            minutes("lock after", "Lock after minutes", model.idleLock) { model.changeIdle(lock = it) }
            minutes("screens off after", "Screens off after minutes", model.idleOff) { model.changeIdle(off = it) }
            muted("Not while a video plays, nor with caffeine on.")
        }
        box("Desktop") {
            switchRow("dock switch", "Dock", model.dock) { model.toggleDock() }
            for (widget in DesktopWidget.entries) switchRow("widget ${widget.name}", widget.label, widget in model.desktop) { model.toggleWidget(widget) }
            if (DesktopWidget.Animation in model.desktop) animations()
            // The clock has none, and an animation brings its own.
            if (model.desktop.keys.any { it != DesktopWidget.Clock && it != DesktopWidget.Animation }) div {
                row(); itemsCenter(); gap(10.px)
                text("Background of the widgets") { flex1() }
                segmentedButton(WidgetGround.entries, model.widgetGround, label = { it.title }, style = { id("widget ground"); label("Background of the widgets"); w(210.px) }) { model.chooseWidgetGround(it) }
            }
            if (model.desktop.isNotEmpty()) div {
                row(); itemsCenter(); gap(10.px)
                muted(if (model.arranging) "Drag them on a workspace without windows." else "They stay where they are until you arrange them.") { flex1(); minW(0.px) }
                button(if (model.arranging) "Done" else "Arrange widgets") { id("arrange"); flexNone(); onClick { model.arrangeWidgets(!model.arranging) } }
            }
        }
    }

    /** Which Lottie plays on the desktop. */
    private fun Div.animations() = div {
        col(); gap(8.px)
        div {
            row(); wrap(); gap(6.px)
            for (name in listOf("") + model.animations) chip(if (name.isEmpty()) "Sunset" else name.substringBeforeLast('.'), selected = name == model.animation) {
                id("animation-$name")
                onClick { model.chooseAnimation(name) }
            }
        }
        if (model.animationFailed) text("${model.animation} is not a Lottie that can be read") { size(12.px); color(theme.palette.danger) }
        muted("Lottie files (.json) for it go into ${model.animationFolder}")
    }

    private fun Div.scheme(scheme: String) = chip(scheme, selected = scheme == model.scheme) {
        id("scheme-$scheme")
        onClick { model.chooseScheme(scheme, look) }
    }

    /** A shape to choose: its name below a surface cut with it, whatever shape everything else has. */
    private fun Div.shape(shape: ShellShape) = div {
        val palette = theme.palette
        val chosen = shape == model.shape
        id("shape-${shape.name}"); col(); itemsCenter(); gap(6.px); flex1(); minW(0.px); pt(9.px); pb(7.px)
        corners(12.px, shape.corners); cursorPointer(); focusable(); role(Role.RadioButton); label(shape.title); checked(chosen)
        border(1.5f.px, if (chosen) palette.accent else palette.border)
        hover { bg(palette.surfaceHover) }
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        div {
            size(36.px, 20.px)
            if (shape.corners == CornerStyle.Pill) roundedFull() else corners(9.px, shape.corners)
            // Material's usual button is a tint, which sets it apart from the plain pill.
            bg(if (shape == ShellShape.Material) palette.accent.withAlpha(0.35f) else palette.accent)
        }
        text(shape.title) { size(11.px); if (!chosen) color(palette.textMuted) }
        onClick { model.chooseShape(shape, look) }
    }

    private fun Div.accents() {
        val own = model.schemeInUse
        colors("accent", "Accent", "The scheme's own", (if (theme.isDark) own.dark else own.light).accent, model.accent, hex, { hex = it }) { model.chooseAccent(it, look) }
    }

    /** A colour to choose: the [usual] one, one of the [ACCENTS], or any other by its number, which is [typed] as long as somebody writes it. */
    private fun Div.colors(key: String, title: String, usualName: String, usual: Color, chosen: Color?, typed: String, onType: (String) -> Unit, onChoose: (Color?) -> Unit) = div {
        row(); itemsCenter(); gap(7.px)
        muted(title) { flex1(); minW(48.px) }
        swatch("$key-$usualName", usualName, usual, chosen == null) { onType(""); onChoose(null) }
        div { w(1.px); h(18.px); bg(theme.palette.border) }
        for ((name, color) in ACCENTS) swatch("$key-$name", name, color, chosen == color) { onType(""); onChoose(color) }
        val shown = typed.ifEmpty { chosen?.hex().orEmpty() }
        textField(shown, placeholder = "#4C8DF5", style = {
            id(key); w(88.px); minW(88.px); px(9.px); label("$title colour"); if (shown.isNotEmpty() && colorOf(shown) == null) border(1.px, theme.palette.danger)
        }) { text -> text.take(7).let { onType(it); colorOf(it)?.let(onChoose) } }
    }

    private fun Div.swatch(id: String, name: String, color: Color, chosen: Boolean, onChoose: () -> Unit) = div {
        id(id); size(24.px); row(); center(); roundedFull(); cursorPointer(); role(Role.Button); label(name)
        border(2.px, if (chosen) theme.palette.text else Color.Transparent)
        div { size(16.px); roundedFull(); bg(color) }
        onClick { onChoose() }
        tooltip(name)
    }

    /** The bar as its three sides, and below them what can be done with the button that was picked. */
    private fun Div.bar() = box("Bar") {
        for (side in BarSide.entries) div {
            row(); gap(8.px)
            muted(side.title) { w(42.px); flexNone(); pt(8.px) }
            div {
                row(); wrap(); gap(4.px); flex1(); minW(0.px); minH(32.px)
                for (place in model.bar) if (place.side == side) button(place)
            }
        }
        val place = picked?.let(model::placeOf)
        if (place == null) muted("Pick a button to move it, hide it or give it a colour.")
        else {
            div {
                row(); itemsCenter(); gap(4.px)
                text(place.item.title) { flex1(); minW(0.px); ellipsis() }
                iconButton(ShellIcons.Back, "Further left", enabled = model.bar.moved(place.item, right = false) != model.bar) { id("bar left"); onClick { model.moveOnBar(place.item, right = false) } }
                iconButton(ShellIcons.Forward, "Further right", enabled = model.bar.moved(place.item, right = true) != model.bar) { id("bar right"); onClick { model.moveOnBar(place.item, right = true) } }
                muted("Shown") { pl(6.px); pr(4.px) }
                switch(place.shown, style = { id("bar shown"); label("Shown") }) { model.showOnBar(place.item, it) }
            }
            if (place.item.colored) {
                val usual = if (place.item == BarItem.Launcher || place.item == BarItem.Workspaces) theme.palette.accent else theme.palette.text
                colors("colour", "Colour", "The usual one", usual, place.color, barHex, { barHex = it }) { model.colorOnBar(place.item, it) }
            }
        }
        if (model.bar != USUAL_BAR) button("As it was", ButtonVariant.Ghost) { id("bar usual"); onClick { barHex = ""; model.arrange(USUAL_BAR) } }
        muted("A right click on the bar opens these settings, whatever is hidden.")
    }

    private fun Div.button(place: BarPlace) = div {
        val palette = theme.palette
        val chosen = picked == place.item
        id("bar-${place.item.name}"); size(32.px); row(); center(); drop(9f); cursorPointer(); focusable(); role(Role.RadioButton); label(place.item.title); checked(chosen)
        border(1.5f.px, if (chosen) palette.accent else palette.border)
        hover { bg(palette.surfaceHover) }
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        val color = place.color?.seenOn(palette.window, palette.surface, palette.text) ?: palette.text
        icon(place.item.path) { size(16.px); stroke(1.8f); color(if (place.shown) color else color.withAlpha(0.3f)) }
        onClick { picked = place.item; barHex = "" }
        tooltip(place.item.title)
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

    private fun Div.notifications() = box("Notifications") {
        div {
            row(); itemsCenter(); gap(14.px)
            screen()
            div {
                col(); gap(8.px); flex1(); minW(0.px)
                text("Gone after seconds")
                segmentedButton(TOAST_SECONDS, model.toastSeconds, label = { if (it == 0) "Off" else "$it" }, style = { id("toast seconds"); label("Gone after seconds"); wFull() }) { model.changeToasts(seconds = it) }
            }
        }
        switchRow("toasts alike", "Also where an application wants another time", model.toastsAlike) { model.changeToasts(alike = !model.toastsAlike) }
        muted("Urgent ones stay until they are closed, and none goes while the pointer is on it.")
    }

    /** A small screen with its four corners to choose from. */
    private fun Div.screen() = div {
        val palette = theme.palette
        id("toast corner"); size(128.px, 76.px); flexNone(); col(); corners(10.px, CornerStyle.Round); border(1.5f.px, palette.border); overflowHidden()
        label("Corner")
        for (bottom in listOf(false, true)) div {
            row(); flex1(); minH(0.px)
            for (corner in ToastCorner.entries) if (corner.bottom == bottom) div {
                val chosen = corner == model.toastCorner
                id("corner-$corner"); flex1(); row(); p(7.px); cursorPointer(); focusable(); role(Role.RadioButton); label(corner.title); checked(chosen)
                if (bottom) itemsEnd() else itemsStart()
                if (corner.side == BarSide.End) justifyEnd()
                hover { bg(palette.surfaceHover) }
                focusVisible { bg(palette.surfaceHover) }
                div { size(34.px, 12.px); corners(4.px, CornerStyle.Round); bg(if (chosen) palette.accent else palette.border) }
                onClick { model.changeToasts(corner = corner) }
                tooltip(corner.title)
            }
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
