package dev.kpui.examples.apps.gallery

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons
import dev.kpui.examples.apps.accessGate

/** The gallery's light and dark theme, starting in [mode]: the phone's own gallery is plain. */
fun galleryThemes(mode: ThemeMode = ThemeMode.System): Themes = Themes(
    light = Theme.light().withAccent(rgb(0x3B6FE0)),
    dark = Theme.dark().withAccent(rgb(0x8AB4F8), onAccent = rgb(0x0B1E3F)),
    mode = mode,
)

/** The space between cells, as thin as the phone's gallery has it. */
private const val GAP = 2f

/** The narrowest a cell gets before the grid takes another column; a phone has four. */
private const val MIN_CELL = 110f

/**
 * The gallery's screen (APPS-ROADMAP.md, G1): the photos and videos as a grid, newest first,
 * under a header for each day. Until it may read them it explains why it needs them.
 */
class GalleryView(val model: GalleryModel, val themes: Themes = galleryThemes()) : View() {
    override fun render(): Element = surface(themes) {
        col(); bg(theme.palette.window)
        div {
            row(); itemsCenter(); h(56.px); px(20.px); flexNone()
            text("Photos") { size(22.px); weight(FontWeight.SemiBold) }
        }
        accessGate(
            model.access,
            title = "Your photos and videos",
            why = "The app shows the photos and videos on this phone. Nothing leaves the phone.",
            icon = AppIcons.Photo,
        ) {
            grid()
        }
    }

    private fun Div.grid() {
        if (model.loaded && model.media.isEmpty()) {
            div {
                col(); flex1(); center()
                text("No photos yet.") { color(theme.palette.textMuted) }
            }
            return
        }
        val width = windowSize().width
        val columns = maxOf(4, (width / MIN_CELL).toInt())
        val side = (width - GAP * (columns - 1)) / columns
        val rows = model.rows(columns)
        list(count = rows.size, key = { rows[it].key }, estimatedHeight = side.px,
            block = { id("grid"); flex1() }) { index ->
            when (val row = rows[index]) {
                is GridRow.Header -> header(row)
                is GridRow.Cells -> cells(row, side)
            }
        }
    }

    private fun Div.header(row: GridRow.Header) {
        row(); itemsEnd(); h(44.px); px(16.px); pb(10.px)
        text(row.label) { size(15.px); weight(FontWeight.SemiBold) }
    }

    private fun Div.cells(row: GridRow.Cells, side: Float) {
        row(); gap(GAP.px); h((side + GAP).px); pb(GAP.px)
        for (item in row.items) cell(item, side)
    }

    private fun Div.cell(item: MediaItem, side: Float) {
        val palette = theme.palette
        div {
            id("media-${item.id}")
            w(side.px); h(side.px); flexNone()
            img(model.source.thumbnail(item)) { size(side.px); bg(palette.surfacePressed) }
            if (item.video) {
                // As the phone's gallery: a play mark and the length, bottom left, on a shade
                // that keeps it readable on a white picture.
                div {
                    absolute(); left(6.px); bottom(6.px)
                    row(); itemsCenter(); gap(3.px); px(5.px); py(2.px); rounded(4.px)
                    bg(rgb(0x000000).withAlpha(0.35f))
                    icon(AppIcons.Play) { size(10.px); color(rgb(0xFFFFFF)) }
                    text(model.durationOf(item.durationMillis)) { size(11.px); weight(FontWeight.SemiBold); color(rgb(0xFFFFFF)) }
                }
            }
        }
    }
}
