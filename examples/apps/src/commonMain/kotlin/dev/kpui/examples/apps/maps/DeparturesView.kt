package dev.kpui.examples.apps.maps

import dev.kpui.*

/** The card of a stop: its name, and what leaves it, soonest first. [drag] is the finger on its header. */
internal class DeparturesPanel(private val model: MapsModel, private val drag: SheetDrag) {
    private val departures get() = model.departures

    /** The card for [place]; while it goes ([open] is false) nothing on it can be tapped. */
    fun Div.card(place: MapPlace, open: Boolean) = div {
        val palette = theme.palette
        id("place-card"); flex1(); minH(0.px); col()
        rounded(18.px, 18.px, 0.px, 0.px); bg(palette.surface); shadowLg(); overflowHidden()
        div {
            id("stop-header"); col(); flexNone(); px(16.px); pt(8.px); pb(8.px); borderB(1.px); borderColor(palette.border)
            // The list scrolls under a finger, so the header alone drags the card away.
            if (open) {
                drag.dragZone(this) { pull, velocity ->
                    if (pull > AWAY || velocity > SheetDrag.FLING) model.closePlace()
                }
            }
            div { w(36.px); h(4.px); roundedFull(); selfCenter(); flexNone(); mb(4.px); bg(palette.borderStrong) }
            div {
                row(); itemsCenter(); gap(4.px)
                div {
                    col(); flex1(); minW(0.px)
                    text(place.name) { size(18.px); weight(FontWeight.Medium); ellipsis() }
                    val asked = if (departures.askedAt > 0L && departures.stop == place) "Departures, as of ${departures.clockTime(departures.askedAt)}" else "Departures"
                    text(asked) { size(12.px); color(palette.textMuted) }
                }
                if (open) {
                    div {
                        id("departures-refresh"); size(36.px); flexNone(); row(); center(); roundedFull()
                        role(Role.Button); label("Refresh")
                        icon(RouteIcons.Refresh) { size(18.px); stroke(1.9f); color(palette.textMuted) }
                        if (departures.loading) {
                            opacity(0.4f)
                        } else {
                            cursorPointer()
                            active { bg(palette.surfacePressed) }
                            onClick { if (!drag.wasDrag) departures.refresh() }
                        }
                    }
                    placeClose(model, drag)
                }
            }
        }
        div {
            id("departures"); col(); flex1(); minH(0.px); overflowYScroll()
            list(place)
        }
        if (open) {
            div { px(16.px); py(10.px); col(); flexNone(); borderT(1.px); borderColor(palette.border); placeButtons(model, place, drag) }
        }
    }

    private fun Div.list(place: MapPlace) {
        val coming = departures.coming
        val note = departures.note
        if (coming.isEmpty()) {
            message(if (departures.loading) "Looking up what leaves here..." else note ?: "These have all left. Refresh for the next ones.")
            return
        }
        // What was there stays when nothing newer came.
        if (note != null) message(note)
        for ((index, departure) in coming.withIndex()) departureRow(index, departure, place)
        div {
            val palette = theme.palette
            row(); itemsCenter(); flexNone(); px(8.px); py(4.px)
            div {
                id("departures-credit"); flex1(); minW(0.px); px(8.px); py(8.px); cursorPointer()
                role(Role.Button); label("The timetables' sources")
                onClick { model.directions.openSources() }
                text("${model.routes?.credit ?: ""} · Sources") { size(11.px); color(palette.textMuted) }
            }
            if (departures.hasLater) {
                button("Later ›", ButtonVariant.Ghost, enabled = !departures.loading) { id("departures-later"); onClick { departures.more() } }
            }
        }
    }

    private fun Div.message(words: String) {
        text(words) { p(16.px); size(14.px); color(theme.palette.textMuted) }
    }

    private fun Div.departureRow(index: Int, departure: Departure, place: MapPlace) = div {
        val palette = theme.palette
        id("departure-$index"); row(); itemsCenter(); gap(10.px); px(16.px); py(8.px); flexNone()
        div { w(BADGE_WIDTH.px); flexNone(); row(); lineBadge(departure.mode, departure.line, departure.color, departure.textColor) }
        div {
            col(); flex1(); minW(0.px)
            text(departure.headsign.ifEmpty { departure.mode.label }) {
                size(14.px); weight(FontWeight.Medium); ellipsis()
                if (departure.cancelled) {
                    lineThrough(); color(palette.textMuted)
                }
            }
            val facts = buildList {
                departure.track?.let { add("Platform $it") }
                // A square's lines leave from several stops; the one tapped needs no second naming.
                if (place.name !in departure.stop && departure.stop !in place.name) add(departure.stop)
            }
            if (facts.isNotEmpty()) text(facts.joinToString(" · ")) { size(12.px); color(palette.textMuted); ellipsis() }
        }
        div {
            col(); itemsEnd(); flexNone()
            if (departure.cancelled) {
                text("Cancelled") { size(13.px); weight(FontWeight.Medium); color(palette.danger) }
                text(departures.clockTime(departure.scheduled)) { size(11.px); color(palette.textMuted); lineThrough() }
            } else {
                val late = departure.delayMinutes > 0
                val leaves = departures.whenText(departure)
                val clock = departures.clockTime(departure.time)
                text(leaves) { size(14.px); weight(FontWeight.Medium); color(if (late) palette.danger else palette.text) }
                div {
                    row(); gap(4.px)
                    if (late) text(departures.clockTime(departure.scheduled)) { size(11.px); color(palette.textMuted); lineThrough() }
                    // From an hour on the line above is the time already.
                    if (clock != leaves) text(clock) { size(11.px); color(palette.textMuted) }
                }
            }
        }
    }

    private companion object {
        // How far the header is dragged down for the card to go.
        const val AWAY = 80f

        // The badges stand in a column; a train's longer name is as wide as it is.
        const val BADGE_WIDTH = 64f
    }
}
