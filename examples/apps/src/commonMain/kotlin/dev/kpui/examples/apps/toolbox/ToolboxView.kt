package dev.kpui.examples.apps.toolbox

import dev.kpui.*
import dev.kpui.examples.apps.drop
import dev.kpui.examples.apps.kpuiThemes

/** The toolbox's light and dark theme, starting in [mode]: the default apps' look and green. */
fun toolboxThemes(mode: ThemeMode = ThemeMode.System): Themes = kpuiThemes(mode, snackbars = true)

/**
 * The toolbox's page: its name and the search field on top, below them a tile for every app
 * and tool, in as many columns as the window has room for. A click, or Enter on a tile, starts
 * the app; Enter in the search field starts the first one found. A dot marks what is open.
 */
class ToolboxView(
    val model: ToolboxModel,
    val themes: Themes = toolboxThemes(),
) : View() {
    override fun render(): Element = surface(themes) {
        col(); relative()
        val palette = theme.palette
        val open = model.running.size
        // A narrow window has the search field below the name, at its whole width.
        val narrow = windowSize().width < NARROW
        div {
            if (narrow) col() else row().itemsCenter()
            gap(14.px); px(PAGE.px); pt(20.px); pb(16.px); flexNone()
            div {
                row(); itemsCenter(); gap(14.px); minW(0.px)
                // Beside the field it takes the room that is left; above it, its own height.
                if (narrow) flexNone() else flex1()
                appIcon(ToolboxIcons.Toolbox, 44.px)
                div {
                    col(); flex1(); minW(0.px); gap(2.px)
                    text("kpui Toolbox") { size(24.px); weight(FontWeight.Medium); role(Role.Heading) }
                    caption(
                        "${model.apps.size} apps and tools" + when (open) {
                            0 -> ""
                            else -> ", $open open"
                        },
                    )
                }
            }
            searchField(
                model.query, placeholder = "Search apps", onSubmit = { model.openFirst() },
                field = { id("search"); autoFocus() }, style = { if (narrow) wFull() else w(260.px).flexNone() },
            ) { model.query = it }
        }
        div {
            id("apps"); col(); flex1(); minH(0.px); overflowYScroll(); gap(20.px); px(PAGE.px); pb(PAGE.px)
            // As many columns as fit tiles of at least TILE_MIN; all of one width, so a section
            // with few apps does not stretch them.
            val columns = (((windowSize().width - 2 * PAGE + TILE_GAP) / (TILE_MIN + TILE_GAP)).toInt()).coerceAtLeast(1)
            var any = false
            for (group in ToolboxGroup.entries) {
                val apps = model.shown(group)
                if (apps.isEmpty()) continue
                any = true
                div {
                    col(); gap(10.px); flexNone()
                    text(group.title) { size(13.px); weight(FontWeight.Medium); color(palette.textMuted); role(Role.Heading) }
                    div {
                        gridCols(columns); gap(TILE_GAP.px)
                        for (app in apps) tile(app)
                    }
                }
            }
            if (!any) {
                div {
                    id("nothing"); col(); itemsCenter(); pt(48.px); gap(4.px)
                    text("No app matches “${model.query.trim()}”") { size(15.px) }
                    caption("Escape clears the search")
                }
            }
        }
        model.failure?.let { failure ->
            div {
                absolute(); left(0.px); right(0.px); bottom(16.px); row(); justifyCenter()
                snackbar(failure, action = "OK", onAction = { model.failure = null }, style = { id("failure") })
            }
        }
    }

    /** An app's tile: its icon, its name and a line about it, and a dot while it is open. */
    private fun ParentElement.tile(app: ToolboxApp) = div {
        val palette = theme.palette
        val running = model.isRunning(app)
        id(app.id)
        row(); itemsCenter(); gap(12.px); p(12.px); minW(0.px); relative(); cursorPointer()
        drop(palette.surface); border(1.px, palette.border)
        hover { bg(palette.surfaceHover); border(1.px, palette.borderStrong) }
        active { bg(palette.surfacePressed) }
        focusable()
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        role(Role.Button); label(if (running) "${app.name}, open. ${app.about}" else "${app.name}. ${app.about}")
        onClick { model.open(app) }
        appIcon(app.icon, 44.px)
        div {
            col(); flex1(); minW(0.px); gap(2.px)
            text(app.name) { size(15.px); weight(FontWeight.Medium) }
            caption(app.about) { maxLines(2) }
        }
        if (running) {
            div {
                id("${app.id}.open"); absolute(); top(10.px); right(10.px); size(8.px); roundedFull(); bg(palette.accent)
            }
        }
    }

    private companion object {
        /** The page's margin, the least width of a tile and the gap between two, in pixels. */
        const val PAGE = 24f
        const val TILE_MIN = 220f
        const val TILE_GAP = 12f

        /** Below this width of the window the search field goes under the name. */
        const val NARROW = 560f
    }
}
