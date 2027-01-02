package dev.kpui.examples.apps.maps

import dev.kpui.*
import dev.kpui.examples.apps.loadingRows
import kotlin.math.roundToInt
import dev.kpui.examples.apps.AppIcons

/**
 * What a row of the search says about [place], the same under the map's field and under those of
 * a route: a sign that tells a stop from a shop of its name, the name, where it is, and how far
 * from [here], where the phone is, once that is known. One of the [recent] places keeps the clock
 * as its sign, since that is why it comes first.
 */
internal fun Div.placeRow(place: MapPlace, here: GeoPoint?, recent: Boolean) {
    val marks = if (place.kind == PlaceKind.Stop) place.lines else emptyList()
    val leads = !recent && marks.isNotEmpty()
    if (leads) {
        mark(marks[0], SIGN)
    } else {
        val sign = if (recent) MapsIcons.Recent else if (place.kind == PlaceKind.Stop) RouteIcons.Transit else MapsIcons.Pin
        icon(sign) { size(SIGN.px); stroke(1.7f); color(theme.palette.textMuted); flexNone() }
    }
    val small = if (leads) marks.drop(1) else marks
    rowWords(place.name, place.detail, place.awayFrom(here)) { for (mode in small) mark(mode, SMALL_SIGN) }
}

/** Where the places a search finds will be, laid out as their rows are. */
internal fun Div.loadingPlaces() = loadingRows("Searching", lead = SIGN.px) { gap(12.px); px(16.px); h(56.px) }

/** The words of a row: [name], under it [marks] and [detail], and [away] at the end. */
internal fun Div.rowWords(name: String, detail: String, away: String? = null, marks: Div.() -> Unit = {}) {
    val palette = theme.palette
    div {
        col(); flex1(); minW(0.px)
        text(name) { size(15.px); ellipsis() }
        div {
            row(); itemsCenter(); gap(4.px)
            marks()
            if (detail.isNotEmpty()) text(detail) { size(12.px); flex1(); minW(0.px); ellipsis(); color(palette.textMuted) }
        }
    }
    if (away != null) text(away) { size(12.px); flexNone(); color(palette.textMuted) }
}

/** Whether what a line stands for is folded out under it ([open]): an arrow at the line's end. */
internal fun Div.foldSign(open: Boolean, ink: Color): Icon =
    icon(if (open) AppIcons.ChevronUp else AppIcons.ChevronDown) { size(13.px); stroke(2f); color(ink); flexNone() }

/** The words of a button that goes to what was before ([back]) or comes after, with an arrow on that side. */
internal fun Div.pageWords(words: String, back: Boolean) {
    if (back) icon(AppIcons.Back) { size(14.px); stroke(2f) }
    text(words)
    if (!back) icon(AppIcons.Chevron) { size(14.px); stroke(2f) }
}

private fun Div.mark(mode: LegMode, size: Float) {
    val edge = theme.palette.surface
    canvas({ size(size.px); flexNone() }) { stopMark(mode, size / 2f, size / 2f, size, edge) }
}

/** The row for a screen reader: what the sign and the end of the row say, in words. */
internal fun MapPlace.spoken(here: GeoPoint?): String =
    listOfNotNull(name, lines.joinToString(", ") { it.stopName }.ifEmpty { null }, detail.ifEmpty { null }, awayFrom(here)?.let { "$it away" })
        .joinToString(", ")

private val LegMode.stopName: String get() = if (this == LegMode.RegionalRail) "Train" else label

/**
 * How far this place is from [here] as the crow flies, "350 m", "4.2 km", "310 km"; `null` where
 * that says nothing: with no [here], and inside a town or a country that was found.
 */
internal fun MapPlace.awayFrom(here: GeoPoint?): String? {
    if (here == null) return null
    if (box != null && here.latitude in box.south..box.north && here.longitude in box.west..box.east) return null
    val metres = here.metresTo(point)
    return when {
        metres < 10.0 -> "10 m"
        metres < 9_950.0 -> Directions.distance(metres)
        else -> "${(metres / 1000.0).roundToInt()} km"
    }
}

private const val SIGN = 20f
private const val SMALL_SIGN = 14f
