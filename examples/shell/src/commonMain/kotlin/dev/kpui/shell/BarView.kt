package dev.kpui.shell

import dev.kpui.*

/** How much of the screen's top edge the bar takes, and how high its islands are in it. */
const val BAR_HEIGHT = 42
private const val ISLAND = 32f

/**
 * The bar along the top edge: islands on the bare desktop, in kpui's drop shape. What is on it,
 * where and in which colour is [ShellModel.bar]'s to say. As it comes, the launcher, the
 * wallpapers, the monitors, the workspaces and the window's title are on the left, the clock is in
 * the middle, and what plays, the tray and the state of the machine are on the right.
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
    // One for each side, since one may still fade out while another opens.
    private val controls = BarSide.entries.map { ControlCenter(model, look) }
    private val panels = listOf(
        Panel.Launcher to launcher, Panel.Emoji to emoji, Panel.Wallpapers to wallpapers, Panel.Monitors to monitors,
        Panel.Clipboard to clipboard, Panel.Session to session, Panel.Settings to settings,
    )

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
            if (roomy) widgetMenu()
            div {
                id("bar"); row(); itemsCenter(); gap(8.px); h(BAR_HEIGHT.px); px(10.px); pt(4.px)
                // Also the way back for whoever hid the button that leads to the settings.
                onContextMenu { model.toggle(Panel.Settings, screen) }
                for (side in BarSide.entries) div {
                    id("side-${side.name}"); row(); itemsCenter(); gap(8.px); h(ISLAND.px); minW(0.px)
                    when (side) {
                        BarSide.Start -> flex1()
                        BarSide.Middle -> {}
                        BarSide.End -> { flex1(); justifyEnd() }
                    }
                    items(model.bar.filter { it.side == side && it.shown && present(it.item) })
                    // They hang from the side and not from their button, which may be hidden: keys open them too.
                    for ((panel, content) in panels) panel(panel, side, content)
                    panel(Panel.Control, side, controls[side.ordinal])
                }
            }
        }
    }

    /** The menu of a widget on the desktop, over which this surface lies while a panel is open. */
    private fun Div.widgetMenu() {
        val which = model.widgetMenu ?: return
        val at = model.desktop[which] ?: return
        val size = windowSize()
        div {
            id("widget-menu"); placeWidget(which, at, size)
            menu(open == Panel.Widget, model::close, Placement.BelowCenter) {
                item("Arrange widgets") { model.close(); model.arrangeWidgets(true) }
                item("Hide") { model.close(); model.toggleWidget(which) }
            }
        }
    }

    /** Whether there is anything to show for [item] now: a machine without a battery has no gauge for it. */
    private fun present(item: BarItem): Boolean = when (item) {
        BarItem.Title -> model.titleOn(screen).isNotEmpty()
        // A desktop that tells of no workspaces, KDE's for one, has none to show.
        BarItem.Workspaces -> model.workspacesOn(screen).isNotEmpty()
        BarItem.Media -> model.media != null
        BarItem.Tray -> model.tray.isNotEmpty()
        BarItem.Layout -> model.keyboardLayout.isNotEmpty()
        BarItem.Bluetooth -> model.bluetooth != null
        BarItem.Volume -> model.volume != null
        BarItem.Brightness -> model.brightness != null
        BarItem.Battery -> model.battery != null
        else -> true
    }

    /** One side of the bar: buttons beside each other share an island, everything else has its own. */
    private fun Div.items(places: List<BarPlace>) {
        var next = 0
        while (next < places.size) {
            val place = places[next]
            val color = own(place)
            when (place.item) {
                BarItem.Workspaces -> workspaces(color)
                BarItem.Title -> windowTitle(color)
                BarItem.Clock -> clock(color)
                BarItem.Media -> nowPlaying(color)
                BarItem.Tray -> tray()
                else -> {
                    val buttons = places.drop(next).takeWhile { it.item !in ISLANDS }
                    island {
                        id("buttons-${place.item.name}"); px(3.px); gap(1.px); flexNone()
                        for (button in buttons) button(button.item, own(button))
                    }
                    next += buttons.size - 1
                }
            }
            next++
        }
    }

    /** The colour somebody gave [place], so that it can be seen on this theme. */
    private fun own(place: BarPlace): Color? = place.color?.let { theme.palette.run { it.seenOn(window, surface, text) } }

    private fun Div.workspaces(own: Color?) {
        val palette = theme.palette
        island {
            id("workspaces"); px(5.px); gap(4.px)
            onScrollWheel { model.stepWorkspace(if (it.deltaY + it.deltaX > 0f) 1 else -1, screen) }
            for (workspace in model.workspacesOn(screen)) {
                val active = workspace.id == model.workspaceOn(screen)
                div {
                    id("workspace-${workspace.id}")
                    h(22.px); center(); row(); drop(9f); cursorPointer()
                    label("Workspace ${workspace.shown}"); role(Role.Button)
                    animate(if (active) 38f else 22f, 180) { w(it.px) }
                    if (active) bg(own ?: palette.accent) else if (workspace.urgent) bg(palette.danger) else hover { bg(palette.surfacePressed) }
                    text("${workspace.shown}") {
                        size(12.px); weight(FontWeight.Medium)
                        color(
                            when {
                                active -> if (own != null) inkOn(own) else palette.onAccent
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

    private fun Div.windowTitle(own: Color?) {
        val title = model.titleOn(screen)
        island {
            id("title"); px(12.px); shrink(); minW(0.px); maxW(260.px)
            text(title) { ellipsis(); color(own ?: theme.palette.textMuted) }
        }
    }

    private fun Div.clock(own: Color?) {
        val now = model.clock
        val shown = shows(Panel.Control) && model.anchor == CLOCK
        island {
            id(CLOCK); px(14.px); gap(8.px); flexNone(); role(Role.Button); cursorPointer()
            if (shown) bg(theme.palette.surfaceHover) else hover { bg(theme.palette.surface) }
            text(now.time) { size(14.px); weight(FontWeight.Medium); if (own != null) color(own) }
            text("${WEEKDAYS[now.weekday].take(2)} ${now.day} ${MONTHS[now.month - 1].take(3)}") { color(theme.palette.textMuted) }
            model.weather?.let { weather ->
                icon(weatherIcon(weather.code, weather.day)) { size(15.px); stroke(1.7f); color(theme.palette.textMuted) }
                text("${weather.temperature}°") { color(theme.palette.textMuted) }
            }
            onClick { model.toggle(Page.Calendar, CLOCK, screen) }
        }
    }

    private fun Div.nowPlaying(own: Color?) {
        val media = model.media ?: return
        val palette = theme.palette
        island {
            id("media"); pl(6.px); pr(12.px); gap(6.px); shrink(); minW(0.px); maxW(220.px); cursorPointer(); hover { bg(palette.surface) }
            iconButton(if (media.playing) ShellIcons.Pause else ShellIcons.Play, if (media.playing) "Pause" else "Play", filled = true) {
                id("play"); size(24.px); p(6.px)
                onClick { model.media(MediaCommand.PlayPause) }
            }
            text(if (media.artist.isEmpty()) media.title else "${media.title} · ${media.artist}") { ellipsis(); color(own ?: palette.textMuted) }
            onClick { model.toggle(Page.Media, STATUS, screen) }
            onScrollWheel { model.media(if (it.deltaY > 0f) MediaCommand.Next else MediaCommand.Previous) }
        }
    }

    private fun Div.tray() {
        island {
            id("tray"); px(4.px); gap(2.px); flexNone()
            for (item in model.tray) div {
                id("tray-${item.id}"); relative(); size(26.px); row(); center(); drop(9f); cursorPointer(); role(Role.Button); label(item.title)
                hover { bg(theme.palette.surfacePressed) }
                picture(model.system, item.icon, PictureKind.Passing, item.title, 17f)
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

    /** A button of the bar. [own] is the colour somebody gave it, which gives way only to what is wrong: sound off, no network. */
    private fun Div.button(item: BarItem, own: Color?) {
        val palette = theme.palette
        fun shows(page: Page) = shows(Panel.Control) && model.anchor == STATUS && model.page == page
        when (item) {
            BarItem.Launcher -> widget("launcher", ShellIcons.Drop, "Applications", shows(Panel.Launcher), filled = true, tint = own ?: palette.accent) { model.toggle(Panel.Launcher, screen) }
            BarItem.Wallpapers -> widget("wallpapers", ShellIcons.Picture, "Wallpapers", shows(Panel.Wallpapers), tint = own) { model.toggle(Panel.Wallpapers, screen) }
            BarItem.Monitors -> widget("monitors", ShellIcons.Monitor, "Monitors", shows(Panel.Monitors), tint = own) { model.toggle(Panel.Monitors, screen) }
            BarItem.Notifications -> widget("notifications", if (model.quiet) ShellIcons.Quiet else ShellIcons.Bell, "Notifications", shows(Page.Notifications), tint = own) { model.toggle(Page.Notifications, STATUS, screen) }
                .also { bell ->
                    bell.onContextMenu { model.toggleQuiet() }
                    if (model.unread > 0) bell.div { absolute(); top(5.px); right(6.px); size(7.px); roundedFull(); bg(palette.accent) }
                }
            BarItem.Layout -> widget("layout", ShellIcons.Keyboard, "Keyboard layout", false, model.keyboardLayout, tint = own) { model.system.nextLayout() }
            BarItem.Clipboard -> widget("clipboard", ShellIcons.Clipboard, "Clipboard", shows(Panel.Clipboard), tint = own) { model.toggle(Panel.Clipboard, screen) }
            BarItem.Network -> widget("network", networkIcon(model.network), "Network", shows(Page.Network), tint = if (model.network.kind == Network.Kind.Offline) palette.textMuted else own) { model.toggle(Page.Network, STATUS, screen) }
            BarItem.Bluetooth -> model.bluetooth?.let { bluetooth ->
                val connected = bluetooth.devices.any { it.connected }
                widget("bluetooth", if (bluetooth.on) ShellIcons.Bluetooth else ShellIcons.BluetoothOff, "Bluetooth", shows(Page.Bluetooth), tint = if (!bluetooth.on) palette.textMuted else own ?: if (connected) palette.accent else null) { model.toggle(Page.Bluetooth, STATUS, screen) }
            }
            BarItem.Volume -> model.volume?.let { volume ->
                widget("volume", if (model.muted) ShellIcons.Muted else ShellIcons.Volume, "Volume", shows(Page.Audio), percent(volume), tint = if (model.muted) palette.danger else own) { model.toggle(Page.Audio, STATUS, screen) }
                    .onContextMenu { model.toggleMuted() }
                    .onScrollWheel { event -> model.volume?.let { model.changeVolume(it - event.deltaY / 48f * 0.05f) } }
            }
            BarItem.Brightness -> model.brightness?.let { brightness ->
                widget("brightness", ShellIcons.Sun, "Brightness", shows(Page.Display), percent(brightness), tint = own) { model.toggle(Page.Display, STATUS, screen) }
                    .onScrollWheel { event -> model.brightness?.let { model.changeBrightness(it - event.deltaY / 48f * 0.05f) } }
            }
            BarItem.Battery -> model.battery?.let { batteryGauge(it, shows(Page.Power), own) }
            BarItem.Control -> widget("control", ShellIcons.Sliders, "Control center", shows(Page.Home), tint = own) { model.toggle(Page.Home, STATUS, screen) }
            BarItem.Session -> widget("session", ShellIcons.Power, "Session", shows(Panel.Session), tint = own) { model.toggle(Panel.Session, screen) }
            BarItem.Workspaces, BarItem.Title, BarItem.Clock, BarItem.Media, BarItem.Tray -> error("$item has an island of its own")
        }
    }

    private fun Div.batteryGauge(battery: Battery, shown: Boolean, own: Color?) {
        val palette = theme.palette
        val low = battery.percent <= 15 && !battery.charging
        val color = if (low) palette.danger else own ?: if (battery.charging) palette.accent else palette.text
        div {
            id("battery"); row(); itemsCenter(); gap(5.px); h(26.px); px(6.px); drop(9f); pressable(shown); role(Role.Button); label("Battery")
            // Cut as every surface is, so that it follows the shape chosen in the settings.
            div {
                w(24.px); h(12.px); p(2.px); smallDrop(4f); border(1.5f.px, color)
                div { hFull(); w(Fraction(battery.percent / 100f)); smallDrop(2f); bg(color) }
            }
            if (battery.charging) icon(ShellIcons.Bolt) { size(11.px); color(color) }
            text("${battery.percent}%") { color(if (low) palette.danger else own ?: palette.text) }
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

    /** A panel in the shell's shape hanging from the [side] of the bar it is added to. */
    private fun Div.panel(which: Panel, side: BarSide, content: View) {
        popover(open == which && model.panelSide == side, model::close, side.placement, gap = 8f) {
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

        /** What is no button among others. */
        val ISLANDS = setOf(BarItem.Workspaces, BarItem.Title, BarItem.Clock, BarItem.Media, BarItem.Tray)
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
