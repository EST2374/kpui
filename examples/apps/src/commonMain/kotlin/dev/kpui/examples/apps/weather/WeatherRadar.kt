package dev.kpui.examples.apps.weather

import dev.kpui.*
import dev.kpui.examples.apps.CARD_EDGE
import dev.kpui.examples.apps.CARD_GAP

/**
 * The rain radar as the weather app knows it; [RadarModel] is the only one there is. An app without
 * one has no way to the radar's page.
 */
interface WeatherRadar {
    /** The place the radar's page is about; `null` before it was opened. */
    val place: Place?

    /** Whether the radar has anything to show for [place]. */
    fun covers(place: Place): Boolean

    /** Shows the rain around [place]. */
    fun open(place: Place)

    /** Stops what runs by itself on the page. */
    fun stop()

    /** The radar's page below its bar, with times on the clock of the place's [forecast]. */
    fun view(forecast: () -> Forecast?): View
}

/** What the radar's page is called, on it and on the way to it. */
internal const val RADAR_TITLE = "Rain radar"

/** Rings around a point, with a drop in the middle: the radar. */
private const val RADAR_ICON = "M12 7.5c1.9 2.3 3 3.9 3 5.4a3 3 0 0 1-6 0c0-1.5 1.1-3.1 3-5.4zM6 6a8.5 8.5 0 0 0 0 12M18 6a8.5 8.5 0 0 1 0 12"

/** The way to the radar: a row of glass among the page's cards. */
internal fun Div.radarRow(open: () -> Unit) {
    val palette = theme.palette
    div {
        id("open-radar"); row(); itemsCenter(); gap(14.px); mx(CARD_EDGE.px); mb(CARD_GAP.px); px(16.px); h(64.px); flexNone(); cursorPointer(); glass()
        role(Role.Button); label(RADAR_TITLE)
        active { bg(palette.surfacePressed) }
        onClick { open() }
        icon(RADAR_ICON) { size(24.px); flexNone(); stroke(1.6f); color(palette.text) }
        div {
            col(); flex1(); minW(0.px); gap(1.px)
            text(RADAR_TITLE) { size(16.px) }
            text("Where it rains in the next three hours") { size(13.px); color(palette.textMuted) }
        }
    }
}
