package dev.kpui.examples.apps.maps

import dev.kpui.*
import dev.kpui.examples.apps.drop

/**
 * A journey over the map ([Journey]): a card at the top with what to do now (the leg, the stop
 * to get off at, the stops left, when the next line leaves), and a sheet at the bottom with the
 * arrival, the time left, "Next" and "End", and below them where the traveller is on the route
 * and the steps still ahead. On a phone the sheet runs along the bottom edge and goes down to
 * its header; in a wide window both stand in a column on the left, as the directions do. The
 * steps are drawn as in the route's details, by [routes].
 */
internal class JourneyPanels(val model: MapsModel, private val routes: DirectionsPanels) {
    private val journey get() = model.journey

    // A view of its own: while a finger drags it, and when the traveller gets on, it renders
    // again and the map's buttons do not.
    private val drag = SheetDrag()
    private val sheet = JourneySheet()
    private val steps = JourneySteps()

    /** How far the map's buttons move up, out of the sheet's way. */
    fun lift(width: Float, height: Float): Float = if (DirectionsPanels.beside(width, height)) 0f else shownSheet(height, journey.sheetOpen)

    fun Div.panels(width: Float, height: Float) {
        val wide = DirectionsPanels.beside(width, height)
        if (wide) {
            model.cover(DirectionsPanels.column(width) + 24f, 0f, 0f, DirectionsPanels.BUTTONS)
        } else {
            model.cover(0f, CARD + 12f + if (journey.trouble != null) TROUBLE else 0f, shownSheet(height, journey.sheetOpen), DirectionsPanels.BUTTONS)
        }
        div {
            id("journey"); absolute(); left(12.px); top(12.px); col(); gap(8.px)
            if (wide) {
                w(DirectionsPanels.column(width).px); bottom(12.px)
            } else {
                right(12.px)
            }
            animate(1f, IN, from = 0f) { t -> opacity(t); translate(0.px, ((t - 1f) * 12f).px) }
            card()
            if (wide) {
                div {
                    id("journey-panel"); col(); flex1(); minH(0.px); drop(16f); bg(theme.palette.surface); shadowLg(); overflowHidden()
                    bar()
                    child(steps)
                }
            }
        }
        if (!wide) child(sheet)
    }

    /** The sheet along a phone's bottom edge, dragged and drawn as the directions' sheet of routes. */
    private inner class JourneySheet : View() {
        override fun render(): Element = div {
            val height = mapBox().height
            val full = sheetHeight(height)
            val rest = if (journey.sheetOpen) 0f else full - BAR
            val offset = DirectionsPanels.sheetOffset(full, rest + drag.pull, BAR)
            absolute(); left(0.px); right(0.px); bottom(0.px); h(full.px); col()
            animate(offset, SNAP, held = drag.dragging, velocity = drag.speed, from = offset + 24f) { y -> translate(0.px, y.px) }
            animate(1f, IN, from = 0f) { t -> opacity(t) }
            div {
                val palette = theme.palette
                id("journey-sheet"); flex1(); minH(0.px); col()
                rounded(18.px, 18.px, 0.px, 0.px); bg(palette.surface); shadowLg(); overflowHidden()
                div {
                    id("journey-sheet-top"); col(); flexNone(); h(BAR.px)
                    role(Role.Button); label(spoken(journey.arrival, journey.remaining.replace(" · ", ", "), if (journey.sheetOpen) null else "show the route"))
                    drag.dragZone(this) { pull, velocity ->
                        // Below its header the sheet gives only a little, whatever the finger's speed.
                        if (rest + pull > full - BAR) drag.stand()
                        letGo(full, rest + pull, velocity)
                    }
                    onClick { if (!drag.wasDrag && !journey.sheetOpen) journey.raise() }
                    div { w(36.px); h(4.px); roundedFull(); selfCenter(); flexNone(); mt(8.px); bg(palette.borderStrong) }
                    bar()
                }
                child(steps)
            }
        }

        private fun letGo(full: Float, at: Float, velocity: Float) {
            when {
                velocity > SheetDrag.FLING -> journey.lower()
                velocity < -SheetDrag.FLING -> journey.raise()
                at > (full - BAR) / 2f -> journey.lower()
                else -> journey.raise()
            }
        }
    }

    /**
     * Where the traveller is and what is still ahead. What lies behind is folded away, so that
     * the sign for "here" is at the top whenever the sheet is looked at.
     */
    private inner class JourneySteps : View() {
        override fun render(): Element = div {
            val palette = theme.palette
            id("journey-steps"); col(); flex1(); minH(0.px); overflowYScroll(); px(12.px); py(10.px); borderT(1.px); borderColor(palette.border)
            val route = journey.route ?: return@div
            val place = journey.place
            val done = if (journey.arrived) route.legs.size else journey.leg
            if (done > 0) {
                div {
                    id("journey-done"); row(); itemsCenter(); gap(4.px); py(4.px); flexNone(); cursorPointer()
                    role(Role.Button); label(spoken("$done ${if (done == 1) "step" else "steps"} done", if (journey.showsDone) "hide" else "show"))
                    onClick { journey.toggleDone() }
                    text("$done ${if (done == 1) "step" else "steps"} done") { size(12.px); color(palette.accent) }
                    text(if (journey.showsDone) "▴" else "▾") { size(12.px); color(palette.accent) }
                }
                if (journey.showsDone) {
                    div {
                        col(); flexNone(); opacity(DirectionsPanels.PASSED)
                        for (index in 0 until done) with(routes) { step(route, index) }
                    }
                }
            }
            if (journey.arrived) {
                place?.let { here(it) }
            } else {
                for (index in journey.leg until route.legs.size) {
                    val current = index == journey.leg
                    with(routes) { step(route, index, at = place.takeIf { current }) { place?.let { here(it) } } }
                }
            }
            // By hand as well: what went wrong is not always in the live data.
            if (!journey.arrived && journey.trouble == null) {
                button("Find another way", ButtonVariant.Ghost) { id("journey-other"); selfStart(); flexNone(); mt(6.px); onClick { journey.replan() } }
            }
            if (route.realTime) text("Times with live data from the operators.") { pt(10.px); size(11.px); color(palette.textMuted); flexNone() }
        }
    }

    // The traveller on the route: the dot of the map, and where that is in words.
    private fun Div.here(place: JourneyPlace) = div {
        id("journey-here"); row(); itemsCenter(); gap(10.px); py(6.px); flexNone()
        // On the line of the stops' rings; aboard, it stands among the stops beside that line.
        if (!place.aboard) div { w(DirectionsPanels.TIME_WIDTH.px); flexNone() }
        div { size(16.px); flexNone(); roundedFull(); bg(hereBlue); border(3.px, theme.palette.surface); shadowMd() }
        div {
            col(); flex1(); minW(0.px)
            readAs(spoken(if (place.seen) "You are here" else "By the timetable you are here", place.words))
            text(if (place.seen) "You are here" else "By the timetable you are here") { size(11.px); color(theme.palette.textMuted) }
            text(place.words) { size(14.px); weight(FontWeight.Medium); ellipsis() }
        }
    }

    private fun Div.card() = div {
        val palette = theme.palette
        val leg = journey.current ?: return@div
        val arrived = journey.arrived
        id("journey-card"); col(); gap(6.px); p(14.px); drop(16f); bg(palette.surface); shadowLg(); flexNone()
        // A TalkBack user hears the next step when the journey moves on by itself (FEEDBACK 193).
        liveRegion()
        div {
            row(); itemsCenter(); gap(10.px)
            when {
                arrived -> mark(MapsIcons.Pin, palette.accent, theme.palette.onAccent)
                leg.mode.transit -> lineBadge(leg, large = true)
                else -> mark(leg.mode.icon(), leg.color, Color.White)
            }
            text(journey.headline) { flex1(); minW(0.px); size(19.px); weight(FontWeight.Medium) }
        }
        div {
            row(); itemsCenter(); gap(6.px); wrap()
            readAs(spoken(journey.instruction.replace(" · ", ", "), spokenLate(journey.late)))
            text(journey.instruction) { size(15.px) }
            if (journey.late > 0) text("+${journey.late}") { size(14.px); weight(FontWeight.Medium); color(palette.danger) }
        }
        journey.boarding?.let { text(it) { size(14.px); color(palette.textMuted) } }
        journey.stopsLeft?.let { text(it) { size(13.px); color(palette.textMuted) } }
        if (journey.getsOff) {
            div {
                id("journey-exit"); px(10.px); py(8.px); rounded(10.px); bg(palette.accent.withAlpha(0.14f))
                text("Get off at the next stop") { size(15.px); weight(FontWeight.Medium); color(palette.accent) }
            }
        }
        val trouble = journey.trouble
        val notice = journey.notice
        if (trouble != null) {
            val ink = if (trouble.ended) palette.danger else DirectionsPanels.warnInk()
            div {
                id("journey-trouble"); col(); gap(8.px); px(10.px); py(8.px); rounded(10.px); bg(ink.withAlpha(0.12f))
                div {
                    row(); gap(6.px)
                    icon(RouteIcons.Warning) { size(17.px); stroke(1.9f); flexNone(); mt(1.px); color(ink) }
                    text(trouble.words) { size(14.px); flex1(); minW(0.px); weight(FontWeight.Medium); color(ink) }
                }
                button("Find another way") { id("journey-replan"); selfStart(); onClick { journey.replan() } }
            }
        } else if (notice != null) {
            div {
                id("journey-notice"); row(); itemsCenter(); gap(6.px); cursorPointer()
                role(Role.Button); label(notice.title)
                onClick { journey.raise() }
                icon(RouteIcons.Warning) { size(15.px); stroke(1.9f); flexNone(); color(DirectionsPanels.warnInk()) }
                text(notice.title.lineSequence().first()) { size(13.px); minW(0.px); ellipsis(); color(DirectionsPanels.warnInk()) }
            }
        }
        journey.nextRide?.let { ride ->
            div {
                id("journey-next-ride"); row(); itemsCenter(); gap(6.px); wrap()
                readAs(spoken("Then ${spokenLine(ride.mode, ride.line, ride.headsign)}", "at ${model.directions.clockTime(ride.start)}", spokenLate(ride.delayMinutes)))
                text("Then") { size(13.px); color(palette.textMuted) }
                lineBadge(ride)
                ride.headsign?.let { text("→ $it") { size(13.px); ellipsis(); minW(0.px) } }
                text("at ${model.directions.clockTime(ride.start)}") { size(13.px); weight(FontWeight.Medium) }
                if (ride.delayMinutes > 0) text("+${ride.delayMinutes}") { size(13.px); weight(FontWeight.Medium); color(palette.danger) }
            }
        }
    }

    private fun Div.bar() = div {
        val palette = theme.palette
        id("journey-bar"); row(); itemsCenter(); gap(8.px); px(16.px); py(10.px); flexNone()
        div {
            col(); flex1(); minW(0.px)
            text(journey.arrival) { size(17.px); weight(FontWeight.Medium) }
            if (journey.remaining.isNotEmpty()) text(journey.remaining) { size(12.px); color(palette.textMuted); ellipsis() }
        }
        if (!journey.arrived) button("Next") { id("journey-next"); onClick { if (!drag.wasDrag) journey.next() } }
        button("End", ButtonVariant.Primary) { id("journey-end"); onClick { if (!drag.wasDrag) journey.end() } }
    }

    // The leg's sign: its way of going in a round plate of its colour.
    private fun Div.mark(path: String, fill: Color, ink: Color) = div {
        size(34.px); flexNone(); row(); center(); roundedFull(); bg(fill)
        icon(path) { size(19.px); stroke(2f); color(ink) }
    }

    companion object {
        /** About how tall the card is, for following the phone below it. */
        const val CARD = 128f

        /** How much taller it is while it says what is wrong. */
        const val TROUBLE = 88f

        /** How tall the sheet's header is: its handle and the bar with the arrival. */
        const val BAR = 76f

        /** The least of the map, between the card and the sheet, that a phone keeps. */
        private const val MAP = 150f

        /** How tall the sheet is on a map [height] pixels tall; no more than its header where there is no room. */
        fun sheetHeight(height: Float): Float = minOf(DirectionsPanels.sheetHeight(height), height - CARD - MAP).coerceAtLeast(BAR)

        /** How much of the map the sheet covers. */
        fun shownSheet(height: Float, open: Boolean): Float = if (open) sheetHeight(height) else BAR

        private const val IN = 200
        private val SNAP = Spring(300)
    }
}
