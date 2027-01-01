package dev.kpui.shell

import dev.kpui.*

/** How much of the screen's lower edge the dock takes, and how high its surface is: a menu opens above it. */
const val DOCK_HEIGHT = 64
const val DOCK_SURFACE = 320

/**
 * The applications along the lower edge: those kept there and those that run. A click starts one
 * or goes to its window, the next one with each further click; the other button has a menu.
 */
class DockView(private val model: ShellModel, private val look: Themes, private val screen: String = "") : View() {
    override fun render(): Element = themed(look) {
        val palette = theme.palette
        sizeFull(); col(); justifyEnd(); itemsCenter(); pb(8.px); textColor(palette.text); textSize(13.px)
        val items = model.docked
        if (items.isEmpty()) return@themed
        div {
            id("dock"); row(); gap(4.px); p(5.px); drop(18f); bg(palette.window.withAlpha(0.94f)); border(1.px, palette.border.withAlpha(0.8f))
            for (item in items) entry(item)
        }
    }

    private fun Div.entry(item: DockItem) = div {
        val palette = theme.palette
        val menu = "$screen ${item.name}"
        // The picture stands a little above the middle, whether its program runs or not: the
        // marks under it then have air on both sides instead of lying on the entry's edge.
        id("dock-${item.name}"); relative(); size(44.px); row(); center(); pb(MARK_ROOM.px); drop(14f); cursorPointer(); role(Role.Button); label(item.name)
        if (item.windows.any { it.active }) bg(palette.surfacePressed) else hover { bg(palette.surfaceHover) }
        picture(model.system, item.app?.icon ?: item.name, PictureKind.Kept, item.name, 32f)
        if (item.windows.isNotEmpty()) div {
            absolute(); bottom(MARK_ROOM.px); left(0.px); right(0.px); row(); justifyCenter(); gap(2.px)
            // A dot for each window, a bar for the one in front. With more than three windows the
            // one in front keeps its mark.
            val shown = item.windows.take(MARKS).let { first -> if (first.any { it.active } || item.windows.none { it.active }) first else first.dropLast(1) + item.windows.first { it.active } }
            for (window in shown) div { w((if (window.active) ACTIVE_MARK else MARK).px); h(MARK.px); roundedFull(); bg(palette.accent) }
        }
        onClick { if (model.dockMenu != null) model.dockMenu = null else model.press(item) }
        onContextMenu { model.dockMenu = menu }
        menu(model.dockMenu == menu, { model.dockMenu = null }, Placement.AboveCenter) {
            if (item.app != null) {
                item(if (item.windows.isEmpty()) "Open" else "New window") { model.dockMenu = null; model.launch(item.app) }
                item(if (item.kept) "Do not keep in the dock" else "Keep in the dock") { model.dockMenu = null; model.keepInDock(item, !item.kept) }
            }
            if (item.windows.isNotEmpty()) item(if (item.windows.size == 1) "Close" else "Close ${item.windows.size} windows") {
                model.dockMenu = null
                item.windows.forEach(model.system::closeWindow)
            }
        }
        if (model.dockMenu == null) tooltip(item.name, placement = Placement.AboveCenter)
    }

    private companion object {
        /** How many windows of a program have a mark. */
        const val MARKS = 3
        const val MARK = 4f
        const val ACTIVE_MARK = 10f

        /** Under the marks, and how far the picture is lifted for them. */
        const val MARK_ROOM = 2f
    }
}
