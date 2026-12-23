package dev.kpui.shell

import dev.kpui.*

/** How much of the screen's top edge the bar takes, and how high its islands are in it. */
const val BAR_HEIGHT = 42
private const val ISLAND = 32f

/**
 * The bar along the top edge: islands on the bare desktop, in kpui's drop shape. On the left the
 * launcher, the wallpapers, the monitors, the workspaces and the window's title, in the middle
 * the clock, on the right what plays, the tray and the state of the machine.
 *
 * The panels are popovers of this window. The bar's surface is only as high as the bar while
 * none is open; [roomy] says when it has grown for one, so a panel is never laid out in 42 pixels.
 *
 * There is one bar for each monitor, [screen] being its name; empty is the only one there is.
 */
class BarView(private val model: ShellModel, private val look: Themes, private val screen: String = "") : View() {
    private val launcher = LauncherPanel(model)
    private val wallpapers = WallpaperPanel(model)
    private val emoji = EmojiPanel(model)
    private val monitors = MonitorPanel(model)
    private val clipboard = ClipboardPanel(model)
    private val session = SessionPanel(model)
    private val settings = SettingsPanel(model, look)
    // Two, since the clock's hangs elsewhere and one may still fade out while the other opens.
    private val control = ControlCenter(model, look)
    private val calendar = ControlCenter(model, look)

    /** The open panel, once there is room for it. */
    private var open: Panel? = null

    /** Whether the open panel, if there is one, hangs from this bar. */
    private val here: Boolean get() = screen.isEmpty() || model.panelScreen == screen

    private fun shows(panel: Panel) = model.panel == panel && here

    override fun render(): Element {
        val roomy = windowSize().height > BAR_HEIGHT * 4
        open = model.panel.takeIf { roomy && here }
        return themed(look) {
            sizeFull(); col()
            textColor(theme.palette.text); textSize(13.px)
            // A press beside a panel closes it, on the other monitors too.
            if (roomy && model.panel != null && !here) div { id("elsewhere"); absolute(); inset(0.px); onMouseDown { model.close() } }
            div {
                row(); itemsCenter(); gap(8.px); h(BAR_HEIGHT.px); px(10.px); pt(4.px)
                div {
                    flex1(); row(); itemsCenter(); gap(8.px); minW(0.px)
                    island {
                        px(3.px); gap(1.px)
                        widget("launcher", ShellIcons.Drop, "Applications", shows(Panel.Launcher), filled = true, tint = theme.palette.accent) { model.toggle(Panel.Launcher, screen) }
                        widget("wallpapers", ShellIcons.Picture, "Wallpapers", shows(Panel.Wallpapers)) { model.toggle(Panel.Wallpapers, screen) }
                        widget("monitors", ShellIcons.Monitor, "Monitors", shows(Panel.Monitors)) { model.toggle(Panel.Monitors, screen) }
                        panel(Panel.Launcher, Placement.BelowStart, launcher)
                        panel(Panel.Emoji, Placement.BelowStart, emoji)
                        panel(Panel.Wallpapers, Placement.BelowStart, wallpapers)
                        panel(Panel.Monitors, Placement.BelowStart, monitors)
                    }
                    workspaces()
                    windowTitle()
                }
                clock()
                div {
                    flex1(); row(); itemsCenter(); justifyEnd(); gap(8.px); minW(0.px)
                    nowPlaying()
                    tray()
                    status()
                }
            }
        }
    }

    private fun Div.workspaces() {
        val palette = theme.palette
        island {
            id("workspaces"); px(5.px); gap(4.px)
            onScrollWheel { model.stepWorkspace(if (it.deltaY + it.deltaX > 0f) 1 else -1, screen) }
            for (workspace in model.workspacesOn(screen)) {
                val active = workspace.id == model.workspaceOn(screen)
                div {
                    id("workspace-${workspace.id}")
                    h(22.px); center(); row(); drop(9f); cursorPointer()
                    label("Workspace ${workspace.id}"); role(Role.Button)
                    animate(if (active) 38f else 22f, 180) { w(it.px) }
                    if (active) bg(palette.accent) else if (workspace.urgent) bg(palette.danger) else hover { bg(palette.surfacePressed) }
                    text("${workspace.id}") {
                        size(12.px); weight(FontWeight.Medium)
                        color(
                            when {
                                active -> palette.onAccent
                                workspace.urgent -> Color.White
                                workspace.windows > 0 -> palette.text
                                else -> palette.textMuted.withAlpha(0.55f)
                            },
                        )
                    }
                    onClick { model.focusWorkspace(workspace.id) }
                }
            }
        }
    }

    private fun Div.windowTitle() {
        val title = model.titleOn(screen)
        if (title.isEmpty()) return
        island {
            id("title"); px(12.px); shrink(); minW(0.px); maxW(260.px)
            text(title) { ellipsis(); color(theme.palette.textMuted) }
        }
    }

    private fun Div.clock() {
        val now = model.clock
        val shown = shows(Panel.Control) && model.anchor == CLOCK
        island {
            id(CLOCK); px(14.px); gap(8.px); flexNone(); role(Role.Button); cursorPointer()
            if (shown) bg(theme.palette.surfaceHover) else hover { bg(theme.palette.surface) }
            text(now.time) { size(14.px); weight(FontWeight.Medium) }
            text("${WEEKDAYS[now.weekday].take(2)} ${now.day} ${MONTHS[now.month - 1].take(3)}") { color(theme.palette.textMuted) }
            model.weather?.let { weather ->
                icon(weatherIcon(weather.code, weather.day)) { size(15.px); stroke(1.7f); color(theme.palette.textMuted) }
                text("${weather.temperature}°") { color(theme.palette.textMuted) }
            }
            onClick { model.toggle(Page.Calendar, CLOCK, screen) }
            panel(Panel.Control, Placement.BelowCenter, calendar, here = model.anchor == CLOCK)
        }
    }

    private fun Div.nowPlaying() {
        val media = model.media ?: return
        val palette = theme.palette
        island {
            id("media"); pl(6.px); pr(12.px); gap(6.px); shrink(); minW(0.px); maxW(220.px); cursorPointer(); hover { bg(palette.surface) }
            iconButton(if (media.playing) ShellIcons.Pause else ShellIcons.Play, if (media.playing) "Pause" else "Play", filled = true) {
                id("play"); size(24.px); p(6.px)
                onClick { model.media(MediaCommand.PlayPause) }
            }
            text(if (media.artist.isEmpty()) media.title else "${media.title} · ${media.artist}") { ellipsis(); color(palette.textMuted) }
            onClick { model.toggle(Page.Media, STATUS, screen) }
            onScrollWheel { model.media(if (it.deltaY > 0f) MediaCommand.Next else MediaCommand.Previous) }
        }
    }

    private fun Div.tray() {
        if (model.tray.isEmpty()) return
        island {
            id("tray"); px(4.px); gap(2.px); flexNone()
            for (item in model.tray) div {
                id("tray-${item.id}"); relative(); size(26.px); row(); center(); drop(9f); cursorPointer(); role(Role.Button); label(item.title)
                hover { bg(theme.palette.surfacePressed) }
                picture(model.system, item.icon, item.title, 17f)
                if (item.attention) div { absolute(); top(3.px); right(3.px); size(6.px); roundedFull(); bg(theme.palette.danger) }
                onClick { if (model.panel == Panel.Tray) model.close() else model.system.activate(item) }
                onContextMenu { model.openTrayMenu(item); if (item.menu != null) model.open(Panel.Tray, screen) }
                menu(open == Panel.Tray && model.trayItem?.id == item.id && model.trayMenu.isNotEmpty(), model::close, Placement.BelowEnd) {
                    entries(model.trayMenu)
                }
            }
        }
    }

    private fun MenuScope.entries(all: List<TrayEntry>) {
        for (entry in all) when {
            entry.separator -> separator()
            entry.children.isNotEmpty() -> submenu(entry.label, entry.enabled) { entries(entry.children) }
            else -> item(if (entry.checked) "✓ ${entry.label}" else entry.label, enabled = entry.enabled) { model.choose(entry) }
        }
    }

    private fun Div.status() {
        val palette = theme.palette
        fun shows(page: Page) = shows(Panel.Control) && model.anchor == STATUS && model.page == page
        island {
            id(STATUS); px(3.px); gap(1.px); flexNone()
            widget("notifications", if (model.quiet) ShellIcons.Quiet else ShellIcons.Bell, "Notifications", shows(Page.Notifications)) { model.toggle(Page.Notifications, STATUS, screen) }
                .also { bell ->
                    bell.onContextMenu { model.toggleQuiet() }
                    if (model.unread > 0) bell.div { absolute(); top(5.px); right(6.px); size(7.px); roundedFull(); bg(palette.accent) }
                }
            if (model.keyboardLayout.isNotEmpty()) widget("layout", ShellIcons.Keyboard, "Keyboard layout", false, model.keyboardLayout) { model.system.nextLayout() }
            widget("clipboard", ShellIcons.Clipboard, "Clipboard", shows(Panel.Clipboard)) { model.toggle(Panel.Clipboard, screen) }
            widget("network", networkIcon(model.network), "Network", shows(Page.Network), tint = if (model.network.kind == Network.Kind.Offline) palette.textMuted else null) { model.toggle(Page.Network, STATUS, screen) }
            model.bluetooth?.let { bluetooth ->
                val connected = bluetooth.devices.any { it.connected }
                widget("bluetooth", if (bluetooth.on) ShellIcons.Bluetooth else ShellIcons.BluetoothOff, "Bluetooth", shows(Page.Bluetooth), tint = if (connected) palette.accent else if (bluetooth.on) null else palette.textMuted) { model.toggle(Page.Bluetooth, STATUS, screen) }
            }
            model.volume?.let { volume ->
                widget("volume", if (model.muted) ShellIcons.Muted else ShellIcons.Volume, "Volume", shows(Page.Audio), percent(volume), tint = if (model.muted) palette.danger else null) { model.toggle(Page.Audio, STATUS, screen) }
                    .onContextMenu { model.toggleMuted() }
                    .onScrollWheel { event -> model.volume?.let { model.changeVolume(it - event.deltaY / 48f * 0.05f) } }
            }
            model.brightness?.let { brightness ->
                widget("brightness", ShellIcons.Sun, "Brightness", shows(Page.Display), percent(brightness)) { model.toggle(Page.Display, STATUS, screen) }
                    .onScrollWheel { event -> model.brightness?.let { model.changeBrightness(it - event.deltaY / 48f * 0.05f) } }
            }
            model.battery?.let { battery -> batteryGauge(battery, shows(Page.Power)) }
            widget("control", ShellIcons.Sliders, "Control center", shows(Page.Home)) { model.toggle(Page.Home, STATUS, screen) }
            widget("session", ShellIcons.Power, "Session", shows(Panel.Session)) { model.toggle(Panel.Session, screen) }
            panel(Panel.Control, Placement.BelowEnd, control, here = model.anchor == STATUS)
            panel(Panel.Clipboard, Placement.BelowEnd, clipboard)
            panel(Panel.Session, Placement.BelowEnd, session)
            panel(Panel.Settings, Placement.BelowEnd, settings)
        }
    }

    private fun Div.batteryGauge(battery: Battery, shown: Boolean) {
        val palette = theme.palette
        val low = battery.percent <= 15 && !battery.charging
        val color = if (low) palette.danger else if (battery.charging) palette.accent else palette.text
        div {
            id("battery"); row(); itemsCenter(); gap(5.px); h(26.px); px(6.px); drop(9f); pressable(shown); role(Role.Button); label("Battery")
            div {
                w(24.px); h(12.px); p(2.px); rounded(4.px, 2.px, 4.px, 4.px); border(1.5f.px, color)
                div { hFull(); w(Fraction(battery.percent / 100f)); rounded(2.px, 1.px, 2.px, 2.px); bg(color) }
            }
            if (battery.charging) icon(ShellIcons.Bolt) { size(11.px); color(color) }
            text("${battery.percent}%") { color(if (low) palette.danger else palette.text) }
            onClick { model.toggle(Page.Power, STATUS, screen) }
            onContextMenu { model.nextProfile() }
        }
    }

    /** One of the bar's buttons: an icon and perhaps a value beside it. */
    private fun Div.widget(
        id: String, path: String, name: String, shown: Boolean, value: String? = null,
        filled: Boolean = false, tint: Color? = null, onClick: () -> Unit,
    ): Div = div {
        id(id); row(); center(); gap(5.px); h(26.px); minW(28.px); px(6.px); drop(9f); flexNone(); relative()
        pressable(shown); role(Role.Button); label(name)
        icon(path) { size(16.px); if (!filled) stroke(1.8f); color(tint ?: theme.palette.text) }
        if (value != null) text(value) { color(tint ?: theme.palette.text) }
        onClick { onClick() }
        // Only where the surface goes on below the bar, and not over what the press opened.
        if (model.panel == null && windowSize().height > BAR_HEIGHT * 4) tooltip(name, placement = Placement.BelowCenter)
    }

    /** A panel in the shell's shape hanging from the island it is added to. */
    private fun Div.panel(which: Panel, placement: Placement, content: View, here: Boolean = true) {
        popover(open == which && here, model::close, placement, gap = 8f) {
            val palette = theme.palette
            bg(palette.window); border(1.px, palette.border); drop(20f); shadowLg()
            overflowHidden()
            child(content)
            // A click on the panel is not one on the island below it in the tree.
            onClick { }
            onContextMenu { }
            onScrollWheel { }
        }.motion(theme.motion.menu)
    }

    private companion object {
        const val STATUS = "status"
    }
}

fun networkIcon(network: Network): String = when (network.kind) {
    Network.Kind.Offline -> ShellIcons.Offline
    Network.Kind.Wifi -> ShellIcons.Wifi
    Network.Kind.Cable -> ShellIcons.Cable
}

private fun Div.island(block: Div.() -> Unit): Div = div {
    val palette = theme.palette
    row(); itemsCenter(); h(ISLAND.px); drop(12f)
    bg(palette.window.withAlpha(0.92f)); border(1.px, palette.border.withAlpha(0.7f))
    block()
}

private fun Div.pressable(shown: Boolean) {
    cursorPointer()
    if (shown) bg(theme.palette.surfacePressed) else hover { bg(theme.palette.surfaceHover) }
}

/** The clock's id, below which the control center opens as a calendar. */
internal const val CLOCK = "clock"
