package dev.kpui.examples.apps.maps

import dev.kpui.*
import dev.kpui.examples.apps.drop

/**
 * A journey over the map ([Journey]): a card at the top with what to do now (the leg, the stop
 * to get off at, the stops left, when the next line leaves), and a bar at the bottom with the
 * arrival, the time left, "Next" and "End". On a phone the bar runs along the bottom edge; in a
 * wide window both stand in a column on the left, as the directions do.
 */
internal class JourneyPanels(val model: MapsModel) {
    private val journey get() = model.journey

    /** How far the map's buttons move up, out of the bar's way. */
    fun lift(width: Float): Float = if (width >= DirectionsPanels.WIDE) 0f else BAR

    fun Div.panels(width: Float) {
        val wide = width >= DirectionsPanels.WIDE
        if (wide) {
            model.cover(DirectionsPanels.PANEL_WIDTH + 24f, 0f, 0f, DirectionsPanels.BUTTONS)
        } else {
            model.cover(0f, CARD + 12f, BAR, DirectionsPanels.BUTTONS)
        }
        div {
            id("journey"); absolute(); left(12.px); top(12.px); col(); gap(8.px)
            if (wide) {
                w(DirectionsPanels.PANEL_WIDTH.px); bottom(12.px)
            } else {
                right(12.px)
            }
            animate(1f, IN, from = 0f) { t -> opacity(t); translate(0.px, ((t - 1f) * 12f).px) }
            card()
            if (wide) {
                div { flex1() }
                div {
                    drop(16f); bg(theme.palette.surface); shadowLg()
                    bar()
                }
            }
        }
        if (!wide) {
            div {
                id("journey-sheet"); absolute(); left(0.px); right(0.px); bottom(0.px)
                rounded(18.px, 18.px, 0.px, 0.px); bg(theme.palette.surface); shadowLg()
                animate(1f, IN, from = 0f) { t -> opacity(t); translate(0.px, ((1f - t) * 24f).px) }
                bar()
            }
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
            text(journey.instruction) { size(15.px) }
            if (journey.late > 0) text("+${journey.late}") { size(14.px); weight(FontWeight.Medium); color(palette.danger) }
        }
        journey.boarding?.let { text(it) { size(14.px); color(palette.textMuted) } }
        journey.stopsLeft?.let { text(it) { size(13.px); color(palette.textMuted) } }
        journey.nextRide?.let { ride ->
            div {
                id("journey-next-ride"); row(); itemsCenter(); gap(6.px); wrap()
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
        id("journey-bar"); row(); itemsCenter(); gap(8.px); px(16.px); py(12.px)
        div {
            col(); flex1(); minW(0.px)
            text(journey.arrival) { size(17.px); weight(FontWeight.Medium) }
            if (journey.remaining.isNotEmpty()) text(journey.remaining) { size(12.px); color(palette.textMuted); ellipsis() }
        }
        if (!journey.arrived) button("Next") { id("journey-next"); onClick { journey.next() } }
        button("End", ButtonVariant.Primary) { id("journey-end"); onClick { journey.end() } }
    }

    // The leg's sign: its way of going in a round plate of its colour.
    private fun Div.mark(path: String, fill: Color, ink: Color) = div {
        size(34.px); flexNone(); row(); center(); roundedFull(); bg(fill)
        icon(path) { size(19.px); stroke(2f); color(ink) }
    }

    companion object {
        /** About how tall the card is, for following the phone below it. */
        const val CARD = 128f

        /** How tall the bar along a phone's bottom edge is. */
        const val BAR = 72f

        private const val IN = 200
    }
}
