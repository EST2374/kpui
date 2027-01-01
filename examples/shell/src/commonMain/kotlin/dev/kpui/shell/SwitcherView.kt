package dev.kpui.shell

import dev.kpui.*

/**
 * The open windows, the one used last first, in the middle of the screen: SUPER+Tab goes on to the
 * next, letting go of SUPER takes it. Tab and the arrows, Enter, Escape and the pointer work too.
 */
class SwitcherView(private val model: ShellModel, private val look: Themes) : View() {
    override fun render(): Element = themed(look) {
        val palette = theme.palette
        sizeFull(); col(); center(); textColor(palette.text); textSize(13.px); autoFocus()
        onMouseDown { model.cancelSwitch() }
        onKeyDown { event ->
            when (event.key) {
                Keys.Tab -> model.switchWindow(if (event.modifiers.shift) -1 else 1)
                Keys.Right -> model.switchWindow(1)
                Keys.Left -> model.switchWindow(-1)
                Keys.Down -> model.switchWindow(COLUMNS)
                Keys.Up -> model.switchWindow(-COLUMNS)
                Keys.Enter -> model.takeWindow()
                Keys.Escape -> model.cancelSwitch()
                else -> event.propagate()
            }
        }
        val chosen = model.switching ?: return@themed
        val windows = model.switchable
        div {
            id("switcher"); col(); gap(10.px); p(14.px); drop(24f); bg(palette.window); border(1.px, palette.border); shadowLg()
            // Pressing between two is not pressing beside it all.
            onMouseDown { }
            for (line in windows.indices.chunked(COLUMNS)) div {
                row(); gap(6.px)
                for (index in line) tile(windows[index], index == chosen, index)
            }
            text(windows.getOrNull(chosen)?.title.orEmpty()) { ellipsis(); textCenter(); w((minOf(windows.size, COLUMNS) * (TILE + 6f) - 6f).px); weight(FontWeight.Medium) }
        }
    }

    private fun Div.tile(window: OpenWindow, shown: Boolean, index: Int) = div {
        val palette = theme.palette
        val app = model.appOf(window)
        id("window-${window.id}"); col(); itemsCenter(); gap(8.px); w(TILE.px); p(12.px); drop(18f); minW(0.px); cursorPointer(); role(Role.Button); label(window.title)
        if (shown) { bg(palette.surfacePressed); border(1.5f.px, palette.accent) } else { border(1.5f.px, Color.Transparent); hover { bg(palette.surface) } }
        picture(model.system, app?.icon ?: window.app, PictureKind.Kept, app?.name ?: window.app, 52f)
        text(app?.name ?: window.app) { size(12.px); ellipsis(); textCenter(); wFull() }
        val number = window.workspace.takeIf { it > 0 } ?: model.workspaces.find { it.id == window.workspace && it.named }?.shown
        muted(if (number != null) "Workspace $number" else "Hidden") { size(11.px) }
        onClick { model.takeWindow(index) }
    }

    private companion object {
        const val COLUMNS = 7
        const val TILE = 124f
    }
}
