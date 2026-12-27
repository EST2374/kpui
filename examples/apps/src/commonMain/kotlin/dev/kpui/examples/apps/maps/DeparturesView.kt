package dev.kpui.examples.apps.maps

import dev.kpui.*
import dev.kpui.examples.apps.AppIcons

/**
 * The card of a stop: its name, and what leaves it, soonest first; after a tap on a departure
 * the stops of its way instead. [drag] is the finger on its header, and [onThrow] takes the
 * card away once that finger has thrown it down.
 */
internal class DeparturesPanel(private val model: MapsModel, private val drag: SheetDrag, private val onThrow: () -> Unit) {
    private val departures get() = model.departures

    /** The card for [place]; while it goes ([open] is false) nothing on it can be tapped. */
    fun Div.card(place: MapPlace, open: Boolean) = div {
        val palette = theme.palette
        val followed = departures.followed
        id("place-card"); flex1(); minH(0.px); col()
        rounded(18.px, 18.px, 0.px, 0.px); bg(palette.surface); shadowLg(); overflowHidden()
        div {
            id("stop-header"); col(); flexNone(); px(16.px); pt(8.px); pb(8.px); borderB(1.px); borderColor(palette.border)
            // The list scrolls under a finger, so the header alone drags the card away.
            if (open) {
                drag.dragZone(this) { pull, velocity ->
                    if (pull > AWAY || velocity > SheetDrag.FLING) onThrow()
                }
            }
            div { w(36.px); h(4.px); roundedFull(); selfCenter(); flexNone(); mb(4.px); bg(palette.borderStrong) }
            div {
                row(); itemsCenter(); gap(4.px)
                // From a route's details the card is a step down, not a place looked up.
                val parked = model.directions.parked
                if (followed == null && parked) backButton("route-return", "Back to the route", open) { model.closePlace() }
                if (followed != null) wayTitle(followed, open) else div {
                    col(); flex1(); minW(0.px)
                    // The card came up at a tap elsewhere: a screen reader says what it is, and the time after "Refresh".
                    liveRegion()
                    text(place.name) { size(18.px); weight(FontWeight.Medium); ellipsis(); role(Role.Heading) }
                    val from = departures.from?.takeIf { departures.stop == place }?.let { " from ${model.directions.momentOf(it)}" }.orEmpty()
                    val asked = if (departures.askedAt > 0L && departures.stop == place) "Departures$from, as of ${departures.clockTime(departures.askedAt)}" else "Departures$from"
                    text(asked) { size(12.px); ellipsis(); color(palette.textMuted) }
                }
                if (open) {
                    div {
                        id("departures-refresh"); size(36.px); flexNone(); row(); center(); roundedFull()
                        role(Role.Button); label("Refresh")
                        icon(RouteIcons.Refresh) { size(18.px); stroke(1.9f); color(palette.textMuted) }
                        if (if (followed != null) departures.wayLoading else departures.loading) {
                            opacity(0.4f)
                        } else {
                            cursorPointer()
                            active { bg(palette.surfacePressed) }
                            onClick { if (!drag.wasDrag) departures.refresh() }
                        }
                    }
                    if (followed == null) placeStar(model, place, drag)
                    if (!parked) placeClose(model, drag)
                }
            }
        }
        div {
            // Each with its own place in the scrolling: back from a way, the list is where it was.
            id(if (followed != null) "line-way" else "departures"); col(); flex1(); minH(0.px); overflowYScroll()
            if (followed != null) wayStops(departures, open) { model.choose(it, remember = false) } else list(place)
        }
        if (open && followed == null) {
            div { px(16.px); py(10.px); col(); flexNone(); borderT(1.px); borderColor(palette.border); placeButtons(model, place, drag) }
        }
    }

    private fun Div.backButton(key: String, name: String, open: Boolean, onTap: () -> Unit) = div {
        val palette = theme.palette
        id(key); size(36.px); ml((-8).px); flexNone(); row(); center(); roundedFull()
        role(Role.Button); label(name)
        if (open) {
            cursorPointer()
            active { bg(palette.surfacePressed) }
            onClick { if (!drag.wasDrag) onTap() }
        }
        icon(AppIcons.Back) { size(20.px); stroke(1.8f); color(palette.text) }
    }

    // The line in the stop's place, with the way back to the list before it.
    private fun Div.wayTitle(followed: Departure, open: Boolean) {
        val palette = theme.palette
        backButton("way-back", "Back to the departures", open) { departures.unfollow() }
        div {
            col(); flex1(); minW(0.px); gap(2.px); liveRegion()
            div {
                row(); itemsCenter(); gap(8.px)
                role(Role.Heading); label(spokenLine(followed.mode, followed.line, followed.headsign))
                lineBadge(followed.mode, followed.line, followed.color, followed.textColor)
                text(followed.headsign.ifEmpty { followed.mode.label }) { size(16.px); weight(FontWeight.Medium); flex1(); minW(0.px); ellipsis() }
            }
            val cancelled = followed.cancelled || departures.way?.leg?.cancelled == true
            text(if (cancelled) "Cancelled" else departures.way?.leg?.agency ?: followed.mode.label) {
                size(12.px); ellipsis(); color(if (cancelled) palette.danger else palette.textMuted)
            }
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
        notices()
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

    // What the operators say about the lines, behind one line: the departures are what the stop
    // was tapped for, and at a big station there are a dozen notices.
    private fun Div.notices() {
        val palette = theme.palette
        val notices = departures.notices
        if (notices.isEmpty()) return
        val open = departures.noticesOpen
        val count = notices.sumOf { it.alerts.size }
        val warns = !notices[0].alerts[0].quiet
        val ink = if (warns) DirectionsPanels.warnInk() else palette.textMuted
        div {
            col(); flexNone(); gap(8.px); px(16.px); pt(10.px); pb(6.px)
            val words = if (count == 1) "1 notice" else "$count notices"
            val names = notices.flatMap { it.lines }.mapNotNull { it.line }.distinct().joinToString(", ")
            div {
                id("departures-notices"); row(); itemsCenter(); gap(6.px); cursorPointer()
                role(Role.Button); label(spoken(words, "about $names".takeIf { names.isNotEmpty() }, if (open) "hide" else "show"))
                onClick { departures.toggleNotices() }
                icon(RouteIcons.Warning) { size(15.px); stroke(1.9f); flexNone(); color(ink) }
                text(words) { size(13.px); weight(FontWeight.Medium); flexNone(); color(ink) }
                text(if (open || names.isEmpty()) "" else "about $names") { size(13.px); flex1(); minW(0.px); ellipsis(); color(palette.textMuted) }
                text(if (open) "▴" else "▾") { size(12.px); flexNone(); color(ink) }
            }
            if (open) for ((group, about) in notices.withIndex()) {
                div {
                    row(); wrap(); gap(4.px)
                    for (line in about.lines) lineBadge(line.mode, line.line, line.color, line.textColor)
                }
                for ((index, alert) in about.alerts.withIndex()) {
                    noticeBox("$group-$index", alert, !alert.quiet, alert.title in departures.openedNotices, { departures.toggleNotice(alert) }) {
                        model.directions.openNotice(alert)
                    }
                }
            }
        }
    }

    private fun Div.message(words: String) = div {
        flexNone(); liveRegion()
        text(words) { p(16.px); size(14.px); color(theme.palette.textMuted) }
    }

    private fun Div.departureRow(index: Int, departure: Departure, place: MapPlace) = div {
        val palette = theme.palette
        id("departure-$index"); row(); itemsCenter(); gap(10.px); px(16.px); py(8.px); flexNone()
        if (departure.trip != null) {
            cursorPointer(); role(Role.Button); label(words(departure))
            active { bg(palette.surfacePressed) }
            onClick { departures.follow(departure) }
        }
        div { minW(BADGE_WIDTH.px); flexNone(); row(); lineBadge(departure.mode, departure.line, departure.color, departure.textColor) }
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

    // The row in words, since as a button it is read as one.
    private fun words(departure: Departure): String = spoken(
        spokenLine(departure.mode, departure.line, departure.headsign),
        departure.track?.let { "platform $it" },
        if (departure.cancelled) "cancelled" else departures.whenText(departure),
        if (departure.cancelled) null else spokenLate(departure.delayMinutes),
        "show its stops",
    )

    private companion object {
        // How far the header is dragged down for the card to go.
        const val AWAY = 80f

        // The badges stand in a column; a longer name makes its own wider and the destination begins after it.
        const val BADGE_WIDTH = 64f
    }
}
