package dev.kpui.shell

import dev.kpui.*

/** Where on the bar something is, and which way the panels opened there hang. */
enum class BarSide(val title: String, val placement: Placement) {
    Start("Left", Placement.BelowStart), Middle("Middle", Placement.BelowCenter), End("Right", Placement.BelowEnd)
}

/** What the bar can show, in its usual order. [colored] is false for what has colours of its own. */
enum class BarItem(val title: String, val path: String, val side: BarSide, val colored: Boolean = true) {
    Launcher("Applications", ShellIcons.Drop, BarSide.Start),
    Wallpapers("Wallpapers", ShellIcons.Picture, BarSide.Start),
    Monitors("Monitors", ShellIcons.Monitor, BarSide.Start),
    Workspaces("Workspaces", ShellIcons.Grid, BarSide.Start),
    Title("Window title", ShellIcons.Letter, BarSide.Start),
    Clock("Clock", ShellIcons.Calendar, BarSide.Middle),
    Media("What plays", ShellIcons.Disc, BarSide.End),
    Tray("Tray", ShellIcons.Tray, BarSide.End, colored = false),
    Notifications("Notifications", ShellIcons.Bell, BarSide.End),
    Layout("Keyboard layout", ShellIcons.Keyboard, BarSide.End),
    Clipboard("Clipboard", ShellIcons.Clipboard, BarSide.End),
    Network("Network", ShellIcons.Wifi, BarSide.End),
    Bluetooth("Bluetooth", ShellIcons.Bluetooth, BarSide.End),
    Volume("Volume", ShellIcons.Volume, BarSide.End),
    Brightness("Brightness", ShellIcons.Sun, BarSide.End),
    Battery("Battery", ShellIcons.Battery, BarSide.End),
    Control("Control center", ShellIcons.Sliders, BarSide.End),
    Session("Session", ShellIcons.Power, BarSide.End),
}

/** Whether [item] is on the bar, on which [side], and in which [color]; null is its usual one. */
data class BarPlace(val item: BarItem, val side: BarSide = item.side, val shown: Boolean = true, val color: Color? = null)

/** The bar as it comes. */
val USUAL_BAR: List<BarPlace> = BarItem.entries.map { BarPlace(it) }

/** One step to the left or right of [item]'s place; past the last on its side it goes over to the next. */
fun List<BarPlace>.moved(item: BarItem, right: Boolean): List<BarPlace> {
    val sides = BarSide.entries.map { side -> filter { it.side == side }.toMutableList() }
    val place = find { it.item == item } ?: return this
    val from = sides[place.side.ordinal]
    val at = from.indexOf(place)
    val to = at + if (right) 1 else -1
    if (to in from.indices) {
        from[at] = from[to]
        from[to] = place
    } else {
        val side = BarSide.entries.getOrNull(place.side.ordinal + if (right) 1 else -1) ?: return this
        from.removeAt(at)
        sides[side.ordinal].let { it.add(if (right) 0 else it.size, place.copy(side = side)) }
    }
    return sides.flatten()
}

/** As it stands in the settings file: "Clock:Middle:shown:#4C8DF5 Tray:End:hidden:" */
fun List<BarPlace>.saved(): String =
    joinToString(" ") { "${it.item.name}:${it.side.name}:${if (it.shown) "shown" else "hidden"}:${it.color?.hex().orEmpty()}" }

/** What [saved] wrote. What it does not name, since it is newer than the file, stands at the end of its usual side. */
fun barOf(text: String): List<BarPlace> {
    val read = text.split(' ').mapNotNull { entry ->
        val parts = entry.split(':')
        val item = BarItem.entries.find { it.name == parts[0] } ?: return@mapNotNull null
        val side = BarSide.entries.find { it.name == parts.getOrNull(1) } ?: return@mapNotNull null
        BarPlace(item, side, parts.getOrNull(2) != "hidden", colorOf(parts.getOrNull(3).orEmpty()))
    }.distinctBy { it.item }
    val all = read + USUAL_BAR.filter { usual -> read.none { it.item == usual.item } }
    return BarSide.entries.flatMap { side -> all.filter { it.side == side } }
}

/** What opens [panel], or the control center at [page]. */
fun barItemOf(panel: Panel, page: Page): BarItem = when (panel) {
    Panel.Launcher, Panel.Emoji -> BarItem.Launcher
    Panel.Wallpapers -> BarItem.Wallpapers
    Panel.Monitors -> BarItem.Monitors
    Panel.Clipboard -> BarItem.Clipboard
    Panel.Session -> BarItem.Session
    Panel.Tray -> BarItem.Tray
    // It hangs from no button; in the middle it covers no corner with notifications.
    Panel.Widget -> BarItem.Clock
    Panel.Settings -> BarItem.Control
    Panel.Control -> when (page) {
        Page.Media -> BarItem.Media
        Page.Audio -> BarItem.Volume
        Page.Display -> BarItem.Brightness
        Page.Power -> BarItem.Battery
        Page.Network -> BarItem.Network
        Page.Bluetooth -> BarItem.Bluetooth
        Page.Notifications -> BarItem.Notifications
        Page.Home, Page.System, Page.Weather, Page.Calendar -> BarItem.Control
    }
}
